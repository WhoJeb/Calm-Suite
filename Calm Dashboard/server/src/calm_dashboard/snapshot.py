"""Builds the shift snapshot (spec §6) from the sources and the shift engine.

1. Fetch the sources concurrently (each one live, stale, unavailable or not connected).
2. Turn the raw payloads into the engine's plain inputs (`shift.Entry`, `shift.Event`, ...).
3. Run `shift.compute`.
4. Turn the result into the JSON every theme draws: ISO instants in the snapshot's
   time zone, project references, no preformatted strings.
"""

from __future__ import annotations

import asyncio
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Any
from zoneinfo import ZoneInfo

from sqlalchemy import select
from sqlalchemy.orm import sessionmaker

from . import shift
from .calm_client import CalmClient
from .db import SOURCES, Commitment, DashboardSettings, FlagAck
from .settings_store import load_settings
from .sources import PanelStore, SourceResult, TimePlan, TimeSource, settle

SNAPSHOT_VERSION = 1

# Calm Time's defaults (calm-server/src/calm_server/time/models.py), used while
# the time source has never answered.
TIME_DEFAULTS = {
    "currency": "AUD", "default_rate_cents": 10000, "week_start": 1, "home_timezone": None,
    "long_timer_hours": 3, "daily_goal_minutes": 480, "weekly_goal_minutes": 2400,
}


@dataclass
class Context:
    sessions: sessionmaker
    client: CalmClient
    store: PanelStore
    time_source: TimeSource


# --------------------------------------------------------------------------
# Parsing raw payloads
# --------------------------------------------------------------------------


def parse_instant(value: str | None) -> datetime | None:
    if not value:
        return None
    text = value.strip()
    if text.endswith(("Z", "z")):
        text = text[:-1] + "+00:00"
    dt = datetime.fromisoformat(text)
    return dt if dt.tzinfo is not None else dt.replace(tzinfo=ZoneInfo("UTC"))


def _is_date(value: Any) -> bool:
    return isinstance(value, str) and len(value.strip()) == 10


def effective_rate(entry: dict, catalog: "Catalog", settings: dict) -> int | None:
    """calm-server's rule (time/rules.py effective_rate_cents): task → project → client → default."""
    project = catalog.projects.get(entry.get("project_id")) or {}
    if project.get("fee_type") == "fixed":
        return None
    task = catalog.tasks.get(entry.get("task_id")) or {}
    client = catalog.clients.get(project.get("client_id")) or {}
    for rate in (task.get("rate_cents"), project.get("rate_cents"), client.get("rate_cents"),
                 settings.get("default_rate_cents")):
        if rate is not None:
            return rate
    return None


class Catalog:
    def __init__(self, time_payload: dict | None):
        p = time_payload or {}
        self.projects = {r["id"]: r for r in p.get("projects", []) if r.get("id")}
        self.tasks = {r["id"]: r for r in p.get("tasks", []) if r.get("id")}
        self.clients = {r["id"]: r for r in p.get("clients", []) if r.get("id")}
        # Entries carry a brief {"id","name","glyph"} of their project, which covers
        # archived projects the catalog (active only) leaves out.
        self.entry_projects: dict[str, dict] = {}
        self.entry_tasks: dict[str, dict] = {}
        for e in p.get("entries", []) + ([p["timer"]] if p.get("timer") else []):
            if isinstance(e.get("project"), dict):
                self.entry_projects.setdefault(e["project"]["id"], e["project"])
            if isinstance(e.get("task"), dict):
                self.entry_tasks.setdefault(e["task"]["id"], e["task"])

    def project_ref(self, pid: str | None) -> dict | None:
        if not pid:
            return None
        p = self.projects.get(pid) or self.entry_projects.get(pid)
        if p is None:
            return {"id": pid, "name": None, "colour": None, "glyph": None}
        return {"id": pid, "name": p.get("name"), "colour": p.get("colour"), "glyph": p.get("glyph")}

    def task_ref(self, tid: str | None) -> dict | None:
        """{"id","name"}: the estimates' task reference (spec §6)."""
        if not tid:
            return None
        t = self.tasks.get(tid) or self.entry_tasks.get(tid) or {}
        return {"id": tid, "name": t.get("name")}

    def entry_task_ref(self, tid: str | None, pid: str | None) -> dict | None:
        """Entries' and the timer's task, shaped like a project ref (the web app's
        `ProjectRef`): tasks have no colour of their own, so they wear their project's."""
        ref = self.task_ref(tid)
        if ref is None:
            return None
        project = self.project_ref(pid) or {}
        return {**ref, "colour": project.get("colour"), "glyph": project.get("glyph")}

    def client_name(self, pid: str | None) -> str | None:
        p = self.projects.get(pid) if pid else None
        if not p:
            return None
        if isinstance(p.get("client"), dict):
            return p["client"].get("name")
        c = self.clients.get(p.get("client_id"))
        return c.get("name") if c else None


def to_entries(time_payload: dict | None, catalog: Catalog, settings: dict) -> list[shift.Entry]:
    out = []
    for e in (time_payload or {}).get("entries", []):
        start = parse_instant(e.get("start_at"))
        if start is None:
            continue
        stop = parse_instant(e.get("stop_at"))
        rate = e.get("rate_cents_snapshot")
        if rate is None and stop is None:
            rate = effective_rate(e, catalog, settings)
        out.append(shift.Entry(
            id=e["id"], start=start, end=stop, description=e.get("description") or "",
            project_id=e.get("project_id"), task_id=e.get("task_id"), billable=bool(e.get("billable")),
            rate_cents=rate, earnings_cents=e.get("earnings_cents"), duration_seconds=e.get("duration_seconds"),
            updated_at=e.get("updated_at") or "",
        ))
    return out


def to_events(calendar_payload: dict | None, tz: str) -> list[shift.Event]:
    out = []
    for ev in (calendar_payload or {}).get("events", []):
        all_day = bool(ev.get("all_day"))
        eid = ev.get("occurrence_id") or ev.get("id")
        if not eid:
            continue
        common = dict(id=eid, title=ev.get("title") or "", all_day=all_day, calendar=ev.get("calendar"),
                      occurrence_id=ev.get("occurrence_id"))
        try:
            if all_day:
                s, e = ev.get("start"), ev.get("end")
                s_date = date.fromisoformat(s) if _is_date(s) else parse_instant(s).astimezone(ZoneInfo(tz)).date()
                e_date = (date.fromisoformat(e) if _is_date(e) else parse_instant(e).astimezone(ZoneInfo(tz)).date()) \
                    if e else s_date + timedelta(days=1)
                out.append(shift.Event(start_date=s_date, end_date=e_date, **common))
            else:
                start, end = parse_instant(ev.get("start")), parse_instant(ev.get("end"))
                if start is None:
                    continue
                out.append(shift.Event(start=start, end=end or start, **common))
        except (ValueError, TypeError, AttributeError):
            continue
    return out


def to_actuals(summary: dict | None) -> dict[tuple[str, str], int]:
    """calm-server's summary report (group_by=project,task) → {("project"|"task", id): seconds}."""
    out: dict[tuple[str, str], int] = {}
    for g in (summary or {}).get("groups", []):
        if g.get("key") == "project" and g.get("id"):
            out[("project", g["id"])] = out.get(("project", g["id"]), 0) + int(g.get("total_seconds", 0))
        for sub in g.get("groups", []) or []:
            if sub.get("key") == "task" and sub.get("id"):
                out[("task", sub["id"])] = out.get(("task", sub["id"]), 0) + int(sub.get("total_seconds", 0))
    return out


def rules_from(time_settings: dict, dash: dict) -> shift.Rules:
    s = {**TIME_DEFAULTS, **{k: v for k, v in time_settings.items() if v is not None}}
    return shift.Rules(
        rollover_hour=dash["rollover_hour"], gap_min_minutes=dash["gap_min_minutes"],
        long_timer_hours=s["long_timer_hours"], daily_goal_minutes=s["daily_goal_minutes"],
        weekly_goal_minutes=s["weekly_goal_minutes"], week_start=s["week_start"],
    )


# --------------------------------------------------------------------------
# Building
# --------------------------------------------------------------------------


def _load_local(ctx: Context) -> tuple[dict, list[shift.Commitment], dict[str, str]]:
    with ctx.sessions() as s:
        dash = load_settings(s)
        rows = s.scalars(select(Commitment).where(Commitment.active.is_(True))
                         .order_by(Commitment.sort, Commitment.created_at)).all()
        commitments = [shift.Commitment(id=c.id, name=c.name, project_id=c.project_id, period=c.period,
                                        target_minutes=c.target_minutes, plan_prefix=c.plan_prefix) for c in rows]
        acks = {a.entry_id: a.entry_updated_at for a in s.scalars(select(FlagAck))}
    return dash, commitments, acks


async def build_snapshot(ctx: Context, *, now: datetime, tz_param: str | None = None) -> dict[str, Any]:
    dash, commitments, acks = _load_local(ctx)
    enabled = {**{s: False for s in SOURCES}, **dash["sources_enabled"]}

    cached_time = ctx.store.load("time")
    cached_home = ((cached_time[0] or {}).get("settings") or {}).get("home_timezone") if cached_time else None

    def plan_for(time_settings: dict) -> TimePlan:
        tz = shift.resolve_tz(tz_param, dash["tz_override"], time_settings.get("home_timezone"))
        rules = rules_from(time_settings, dash)
        day = shift.shift_day(now, tz, rules.rollover_hour)
        first = min(shift.week_start_date(day, rules.week_start), day) - timedelta(days=1)
        return TimePlan(tz=tz, first_date=first, last_date=day + timedelta(days=1), today=day)

    # The calendar's window needs a zone before Calm Time's settings arrive: the
    # browser's (it always sends one), the override, or the last known home zone.
    # It is wide enough for any week start and for tomorrow.
    tz_guess = shift.resolve_tz(tz_param, dash["tz_override"], cached_home)
    day_guess = shift.shift_day(now, tz_guess, dash["rollover_hour"])
    cal_from = shift.shift_bounds(day_guess - timedelta(days=8), tz_guess, dash["rollover_hour"])[0]
    cal_to = shift.shift_bounds(day_guess + timedelta(days=8), tz_guess, dash["rollover_hour"])[1]

    async def time_task() -> SourceResult:
        if not enabled["time"]:
            return SourceResult("not_connected")
        return settle("time", await ctx.time_source.fetch(plan_for), ctx.store)

    async def calendar_task() -> SourceResult:
        if not enabled["calendar"]:
            return SourceResult("not_connected")
        result = await ctx.client.calendar_events(cal_from.isoformat(), cal_to.isoformat(), tz_guess)
        return settle("calendar", result, ctx.store)

    async def notes_task() -> SourceResult:
        if not enabled["notes"]:
            return SourceResult("not_connected")
        return settle("notes", await ctx.client.notes_home(5), ctx.store)

    time_src, cal_src, notes_src = await asyncio.gather(time_task(), calendar_task(), notes_task())
    screen_src = SourceResult("not_connected")  # Phase 5

    time_payload = time_src.payload if time_src.has_data else None
    time_settings = {**TIME_DEFAULTS, **((time_payload or {}).get("settings") or {})}
    tz = shift.resolve_tz(tz_param, dash["tz_override"], time_settings.get("home_timezone"))
    rules = rules_from(time_settings, dash)
    catalog = Catalog(time_payload)

    engine_input = shift.ShiftInput(
        now=now, tz=tz, rules=rules,
        entries=to_entries(time_payload, catalog, time_settings),
        events=to_events(cal_src.payload if cal_src.has_data else None, tz),
        commitments=commitments, acks=acks,
        track_gaps=time_payload is not None,
        projects=list(catalog.projects.values()), tasks=list(catalog.tasks.values()),
        actuals=to_actuals((time_payload or {}).get("summary")),
    )
    result = shift.compute(engine_input)
    zone = ZoneInfo(tz)
    return render(result, zone=zone, tz=tz, now=now, currency=time_settings.get("currency") or "AUD",
                  catalog=catalog, dash=dash, has_time=time_payload is not None,
                  sources={"time": time_src, "calendar": cal_src, "notes": notes_src, "screen": screen_src},
                  notes_payload=notes_src.payload if notes_src.has_data else None)


# --------------------------------------------------------------------------
# Rendering the JSON
# --------------------------------------------------------------------------


def render(r: dict, *, zone: ZoneInfo, tz: str, now: datetime, currency: str, catalog: Catalog, dash: dict,
           has_time: bool, sources: dict[str, SourceResult], notes_payload: dict | None) -> dict[str, Any]:
    has_calendar = sources["calendar"].has_data
    def iso(dt: datetime | None) -> str | None:
        return dt.astimezone(zone).isoformat() if dt is not None else None

    def day(d: date | None) -> str | None:
        return d.isoformat() if d is not None else None

    def event(item: dict | None) -> dict | None:
        if item is None:
            return None
        ev: shift.Event = item["event"]
        cal = ev.calendar or {}
        return {
            "id": ev.id, "title": ev.title,
            "start": day(ev.start_date) if not ev.timed else iso(ev.start),
            "end": day(ev.end_date) if not ev.timed else iso(ev.end),
            "all_day": not ev.timed,
            "calendar": {"name": cal.get("name"), "colour": cal.get("colour"), "glyph": cal.get("glyph")} if cal else None,
            "status": item["status"], "commitment_id": item["commitment_id"], "missed": item["missed"],
        }

    timer = None
    if r["timer"]:
        e: shift.Entry = r["timer"]["entry"]
        timer = {"entry_id": e.id, "description": e.description, "project": catalog.project_ref(e.project_id),
                 "task": catalog.entry_task_ref(e.task_id, e.project_id), "billable": e.billable, "start": iso(e.start),
                 "elapsed": r["timer"]["elapsed"]}

    notes_items = []
    if notes_payload:
        scheme = dash.get("notes_link_scheme")
        pinned = list(notes_payload.get("pinned") or [])  # favourite order, as calm-server gives it
        recent = sorted(notes_payload.get("recent") or [], key=lambda n: n.get("edited_at") or "", reverse=True)
        for kind, rows in (("pinned", pinned), ("recent", recent)):
            for n in rows:
                url = None
                if scheme and n.get("id"):
                    url = scheme.replace("{id}", n["id"]) if "{id}" in scheme else f"{scheme}{n['id']}"
                notes_items.append({"id": n.get("id"), "title": n.get("title"), "kind": kind,
                                    "edited_at": n.get("edited_at"), "url": url})

    links = dash.get("links") or {}
    today, week = r["today"], r["week"]
    return {
        "version": SNAPSHOT_VERSION,
        "generated_at": iso(now),
        "tz": tz,
        "currency": currency,
        "shift": {"day": day(r["day"]), "start": iso(r["start"]), "end": iso(r["end"]),
                  "rollover_hour": r["rollover_hour"], "active_start": iso(r["active_start"]), "left": r["left"]},
        "sources": {name: {"state": s.state, "as_of": iso(s.as_of), "error": s.error} for name, s in sources.items()},
        "timer": timer,
        "entries": [{
            "id": x["entry"].id, "start": iso(x["entry"].start), "end": iso(x["entry"].end),
            "running": x["entry"].running, "seconds": x["seconds"], "description": x["entry"].description,
            "project": catalog.project_ref(x["entry"].project_id),
            "task": catalog.entry_task_ref(x["entry"].task_id, x["entry"].project_id),
            "billable": x["entry"].billable, "earnings_cents": x["earnings_cents"], "flag": x["flag"],
        } for x in r["entries"]],
        "gaps": [{"start": iso(g["start"]), "end": iso(g["end"]), "seconds": g["seconds"], "longest": g["longest"],
                  "overlaps": g["overlaps"]} for g in r["gaps"]],
        "flags": [{
            "kind": f["kind"], "entry_id": f["entry"].id, "description": f["entry"].description,
            "project": catalog.project_ref(f["entry"].project_id), "start": iso(f["entry"].start),
            "end": iso(f["entry"].end), "seconds": f["seconds"], "held_out": f["held_out"], "running": f["running"],
        } for f in r["flags"]],
        "calendar": {
            "today": [event(i) for i in r["calendar"]["today"]],
            "next": event(r["calendar"]["next"]),
            "tomorrow": [event(i) for i in r["calendar"]["tomorrow"]],
        },
        "totals": {
            "today": dict(today),
            "week": {**{k: v for k, v in week.items() if k != "days"}, "start": day(week["start"]),
                     "end": day(week["end"]),
                     "days": [{**d, "day": day(d["day"])} for d in week["days"]]},
        },
        "projects": [{
            "project": catalog.project_ref(p["project_id"]), "client": catalog.client_name(p["project_id"]),
            "today": p["today"], "week": p["week"], "billable_week": p["billable_week"],
            "earnings_week_cents": p["earnings_week_cents"],
        } for p in r["projects"]],
        "estimates": [{
            "kind": x["kind"], "label": x["label"], "project": catalog.project_ref(x["project_id"]),
            "task": catalog.task_ref(x.get("task_id")),
            "estimate": x["estimate"], "actual": x["actual"], "ratio": x["ratio"],
        } for x in r["estimates"]],
        "goals": {**r["goals"], "streak": {**r["goals"]["streak"],
                                            "met_days": [day(d) for d in r["goals"]["streak"]["met_days"]]}},
        "commitments": [{
            "id": c["id"], "name": c["name"], "project": catalog.project_ref(c["project_id"]), "period": c["period"],
            "target": c["target"], "tracked": c["tracked"],
            # Without calendar data there is no plan side: null, not 0.
            "planned": c["planned"] if has_calendar else None,
            "streak_days": c["streak_days"], "last_tracked_day": day(c["last_tracked_day"]),
            "missed_event_ids": c["missed_event_ids"] if has_calendar else [],
        } for c in r["commitments"]],
        "notes": {"items": notes_items},
        "screen": None,
        "hours": r["hours"] if has_time else None,
        "links": {"time": links.get("time"), "calendar": links.get("calendar"), "notes": links.get("notes")},
    }
