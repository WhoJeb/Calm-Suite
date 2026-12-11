"""What Calm Time can do, as plain functions over a database session.

REST routes (`routes.py`) and Ada's MCP tools (`mcp.py`) are both thin
wrappers around these functions, so a timer started from Ada behaves exactly
like one started with curl. Every write goes through the sync engine
(`calm_server.time.sync.apply_changes`), so devices see REST/MCP changes on their next
pull, and the rules in `rules.py` run in one place: the after-batch hook at
the top of this file.

Errors are raised as `CalmError` (not_found / invalid / ambiguous); the
REST layer turns them into JSON and the MCP layer into tool errors.
"""

from __future__ import annotations

import difflib
import uuid
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from typing import Any

from sqlalchemy import and_, func, or_, select
from sqlalchemy.orm import Session

from calm_server.time import config, sync
from calm_server.time.errors import CalmError, invalid, not_found
from calm_server.time.sync import Change, after_batch, row_to_dict
from calm_server.time.timeutil import (
    is_timezone,
    local_midnight,
    now_utc,
    parse_day,
    parse_iso,
    to_iso,
    zone,
)
from calm_server.time import rules
from calm_server.time.models import SETTINGS_ID, Client, Entry, Project, Settings, Tag, Task

# --------------------------------------------------------------------------
# Rules that must hold after every write (R1 and the R3 snapshot)
# --------------------------------------------------------------------------


@after_batch
def enforce_time_rules(batch: sync.Batch) -> None:
    """Runs after every batch of changes, from any source, before commit."""
    if not any(table == "entries" for table, _ in batch.touched):
        return
    session = batch.session

    # R1: at most one running timer. The rule also needs the entries an
    # earlier run stopped as a conflict (see rules.resolve_running_conflicts).
    # Only conflict stops later than the earliest running start can move.
    earliest = session.scalar(
        select(func.min(Entry.start_at)).where(Entry.stop_at.is_(None), Entry.deleted_at.is_(None))
    )
    if earliest is None:
        running = []
    else:
        running = session.scalars(
            select(Entry).where(
                Entry.deleted_at.is_(None),
                or_(
                    Entry.stop_at.is_(None),
                    and_(Entry.stopped_by == "conflict", Entry.stop_at > earliest),
                ),
            )
        ).all()
    by_id = {e.id: e for e in running}
    for change in rules.resolve_running_conflicts(running):
        batch.write(by_id[change["id"]], {"stop_at": change["stop_at"], "stopped_by": change["stopped_by"]})

    # R3: freeze the rate on entries that are now stopped and have none yet.
    touched = [obj for (table, _), obj in list(batch.touched.items()) if table == "entries"]
    for entry in touched:
        if entry.deleted_at is None and entry.stop_at is not None and entry.rate_cents_snapshot is None:
            rate = rate_for_entry(session, entry)
            if rate is not None:
                batch.write(entry, {"rate_cents_snapshot": rate})


def rate_for_entry(session: Session, entry: Any) -> int | None:
    # Read settings without creating them: this runs inside a batch, and
    # creating the row here would start a second batch inside the first.
    settings = session.get(Settings, SETTINGS_ID)
    default_rate = settings.default_rate_cents if settings else settings_defaults()["default_rate_cents"]
    project = session.get(Project, entry.project_id) if entry.project_id else None
    task = session.get(Task, entry.task_id) if entry.task_id else None
    client = session.get(Client, project.client_id) if project is not None and project.client_id else None
    return rules.effective_rate_cents(default_rate, client, project, task)


# --------------------------------------------------------------------------
# Settings
# --------------------------------------------------------------------------


def settings_defaults() -> dict[str, Any]:
    fields = {name: f.default for name, f in Settings.__sync_fields__.items()}
    tz = config.home_timezone()
    fields["home_timezone"] = tz if is_timezone(tz) else config.DEFAULT_TIMEZONE
    return fields


def ensure_settings(session: Session) -> Settings:
    """Create the single settings row on first start (through the sync engine)."""
    row = session.get(Settings, SETTINGS_ID)
    if row is None:
        sync.apply_changes(session, [Change("settings", SETTINGS_ID, fields=settings_defaults())])
        row = session.get(Settings, SETTINGS_ID)
    return row


def get_settings(session: Session) -> Settings:
    return session.get(Settings, SETTINGS_ID) or ensure_settings(session)


def zone_or_home(session: Session, tz: str | None) -> str:
    if tz:
        if not is_timezone(tz):
            raise invalid(f"unknown timezone: {tz!r}")
        return tz
    return get_settings(session).home_timezone


# --------------------------------------------------------------------------
# Looking things up by name
# --------------------------------------------------------------------------

KINDS: dict[str, type] = {"project": Project, "task": Task, "tag": Tag, "client": Client}


def brief(obj: Any) -> dict[str, Any]:
    out = {"id": obj.id, "name": obj.name}
    if isinstance(obj, Project):
        out["glyph"] = obj.glyph
    return out


def search(session: Session, kind: str, query: str, project_id: str | None = None) -> list[Any]:
    """Live rows whose name matches: exact first, then prefix, then contains."""
    model = KINDS[kind]
    stmt = select(model).where(model.deleted_at.is_(None))
    if kind == "task" and project_id:
        stmt = stmt.where(Task.project_id == project_id)
    rows = list(session.scalars(stmt))
    q = query.strip().lower()
    exact = [r for r in rows if r.name.lower() == q]
    prefix = [r for r in rows if r.name.lower().startswith(q) and r not in exact]
    contains = [r for r in rows if q in r.name.lower() and r not in exact and r not in prefix]
    return exact + prefix + contains


def resolve(session: Session, kind: str, value: str, project_id: str | None = None) -> Any:
    """A name or id -> exactly one live row, or a helpful error.

    Never creates anything: an unknown name is an error listing the closest
    names, and a name matching several rows lists them all (`ambiguous`).
    """
    model = KINDS[kind]
    if not isinstance(value, str) or not value.strip():
        raise invalid(f"{kind} must be a name or id")
    by_id = session.get(model, value)
    if by_id is not None and by_id.deleted_at is None:
        return by_id
    stmt = select(model).where(model.deleted_at.is_(None))
    if kind == "task" and project_id:
        stmt = stmt.where(Task.project_id == project_id)
    rows = list(session.scalars(stmt))
    q = value.strip().lower()
    levels = [
        [r for r in rows if r.name.lower() == q],
        [r for r in rows if r.name.lower().startswith(q)],
        [r for r in rows if q in r.name.lower()],
    ]
    for matches in levels:
        if len(matches) == 1:
            return matches[0]
        if len(matches) > 1:
            raise CalmError(
                "ambiguous",
                f"{kind} {value!r} matches {len(matches)} items; say which one",
                [brief(m) for m in matches],
            )
    names = {r.name.lower(): r for r in rows}
    close = difflib.get_close_matches(q, list(names), n=5, cutoff=0.4)
    raise not_found(f"no {kind} called {value!r}", [brief(names[n]) for n in close])


# --------------------------------------------------------------------------
# Lookups for rich output
# --------------------------------------------------------------------------


class Catalog:
    """Projects, tasks, tags, clients and settings, loaded once per request."""

    def __init__(self, session: Session):
        self.settings = get_settings(session)
        self.projects = {p.id: p for p in session.scalars(select(Project))}
        self.tasks = {t.id: t for t in session.scalars(select(Task))}
        self.tags = {t.id: t for t in session.scalars(select(Tag))}
        self.clients = {c.id: c for c in session.scalars(select(Client))}

    def rate(self, entry: Any) -> int | None:
        project = self.projects.get(entry.project_id)
        client = self.clients.get(project.client_id) if project is not None and project.client_id else None
        return rules.effective_rate_cents(
            self.settings.default_rate_cents, client, project, self.tasks.get(entry.task_id)
        )

    def entry_rate(self, entry: Any) -> int | None:
        """The frozen snapshot if there is one, else today's effective rate."""
        if entry.rate_cents_snapshot is not None:
            return entry.rate_cents_snapshot
        return self.rate(entry)

    def money(self, cents: int) -> str:
        return rules.format_money(cents, self.settings.currency)


def rich_entry(entry: Entry, cat: Catalog, now: datetime, overlaps: dict[str, list[str]] | None = None) -> dict:
    """The raw row plus the things a human or agent wants to read (spec section 5)."""
    out = row_to_dict(entry)
    project = cat.projects.get(entry.project_id)
    task = cat.tasks.get(entry.task_id)
    out["project"] = {"id": project.id, "name": project.name, "glyph": project.glyph} if project else None
    out["task"] = {"id": task.id, "name": task.name} if task else None
    out["tags"] = [{"id": t, "name": cat.tags[t].name} for t in entry.tag_ids or [] if t in cat.tags]
    seconds = rules.duration_seconds(entry.start_at, entry.stop_at, now)
    cents = rules.earnings_cents(seconds, entry.billable, cat.entry_rate(entry))
    out["duration_seconds"] = seconds
    out["duration"] = rules.format_duration(seconds)
    out["earnings_cents"] = cents
    out["earnings"] = cat.money(cents)
    out["running"] = entry.stop_at is None
    out["day"] = rules.entry_day(entry.start_at, entry.timezone).isoformat()
    if overlaps is not None:
        out["overlaps_with"] = overlaps.get(entry.id, [])
    return out


# --------------------------------------------------------------------------
# Reading user-typed times
# --------------------------------------------------------------------------


def parse_user_time(value: str, tz: str, on_day: date | None = None) -> datetime:
    """Accept what people and agents actually type.

    - `2026-12-11T09:30:00Z` or with an offset: that exact instant.
    - `2026-12-11T09:30` (no zone): 09:30 local time in `tz`.
    - `09:30`: 09:30 local time on `on_day` (default: today in `tz`).
    """
    if not isinstance(value, str) or not value.strip():
        raise invalid("time must be a string")
    text = value.strip()
    try:
        if len(text) <= 5 and ":" in text:
            clock = time.fromisoformat(text.zfill(5))
            day = on_day or now_utc().astimezone(zone(tz)).date()
            return parse_iso(datetime.combine(day, clock, tzinfo=zone(tz)))
        try:
            return parse_iso(text)
        except ValueError:
            naive = datetime.fromisoformat(text)
            if naive.tzinfo is not None:
                raise
            return parse_iso(naive.replace(tzinfo=zone(tz)))
    except ValueError as exc:
        raise invalid(f"can't read time {value!r} (use HH:MM or ISO 8601)") from exc


# --------------------------------------------------------------------------
# Turning request bodies into entry fields
# --------------------------------------------------------------------------

ALIASES = {
    "project_id": "project",
    "task_id": "task",
    "tag_ids": "tags",
    "started_at": "start_at",
    "start": "start_at",
    "stopped_at": "stop_at",
    "stop": "stop_at",
    "end": "stop_at",
    "tz": "timezone",
}
PASS_THROUGH = {"description", "billable", "source", "device_id", "stopped_by", "rate_cents_snapshot"}


def entry_fields(session: Session, body: dict[str, Any], tz: str, existing: Entry | None = None) -> dict:
    """Request body (names or ids, friendly keys) -> validated entry fields.

    Accepts `project`/`project_id`, `task`/`task_id`, `tags`/`tag_ids` as
    names or ids, and `start_at`/`started_at`/`start`, `stop_at`/`stopped_at`/
    `stop`/`end`, `timezone`/`tz`. Anything else is an error, so typos don't
    vanish silently.
    """
    raw: dict[str, Any] = {}
    for key, value in body.items():
        name = ALIASES.get(key, key)
        if name not in PASS_THROUGH and name not in {"project", "task", "tags", "start_at", "stop_at", "timezone"}:
            raise invalid(f"unknown field: {key}")
        raw[name] = value

    out: dict[str, Any] = {}
    for key in PASS_THROUGH & raw.keys():
        out[key] = raw[key]
    if "description" in out and out["description"] is None:
        out["description"] = ""

    entry_tz = raw.get("timezone") or (existing.timezone if existing else tz)
    if "timezone" in raw:
        if not is_timezone(raw["timezone"]):
            raise invalid(f"unknown timezone: {raw['timezone']!r}")
        out["timezone"] = raw["timezone"]

    project_id = existing.project_id if existing else None
    if "project" in raw:
        project_id = resolve(session, "project", raw["project"]).id if raw["project"] else None
        out["project_id"] = project_id
    if "task" in raw:
        if raw["task"]:
            task = resolve(session, "task", raw["task"], project_id=project_id)
            out["task_id"] = task.id
            if project_id is None:
                out["project_id"] = task.project_id
        else:
            out["task_id"] = None
    elif "project" in raw and existing is not None and existing.task_id:
        # Moving to another project drops a task that belongs to the old one.
        task = session.get(Task, existing.task_id)
        if task is not None and task.project_id != project_id:
            out["task_id"] = None
    if "tags" in raw:
        tags = raw["tags"] or []
        if isinstance(tags, str):
            tags = [tags]
        if not isinstance(tags, list):
            raise invalid("tags must be a list of names or ids")
        ids: list[str] = []
        for t in tags:
            tag_id = resolve(session, "tag", t).id
            if tag_id not in ids:
                ids.append(tag_id)
        out["tag_ids"] = ids

    day = None
    if existing is not None:
        day = rules.entry_day(existing.start_at, existing.timezone)
    for key in ("start_at", "stop_at"):
        if key in raw:
            if raw[key] is None:
                if key == "start_at":
                    raise invalid("start_at can't be empty")
                out[key] = None
            elif isinstance(raw[key], str):
                out[key] = to_iso(parse_user_time(raw[key], entry_tz, day))
            else:
                raise invalid(f"{key} must be a time string")
    # A stop time someone sets by hand is theirs: mark it "user" so R1 never
    # treats it as a provisional conflict stop and pulls it back (e.g. the
    # "Undo" that extends an entry the other device's timer cut short).
    if out.get("stop_at") is not None and "stopped_by" not in raw:
        out["stopped_by"] = "user"
    return out


def _apply(session: Session, changes: list[Change], device_id: str | None) -> list[sync.Result]:
    """Write through the sync engine, all or nothing; rejections become `invalid`."""
    results = sync.apply_changes(session, changes, device_id, atomic=True)
    for result in results:
        if result.status == "rejected":
            raise invalid(result.error or "rejected")
    return results


def _new_entry_fields(**values: Any) -> dict[str, Any]:
    fields = {name: (list(f.default) if isinstance(f.default, list) else f.default)
              for name, f in Entry.__sync_fields__.items()}
    fields.update(values)
    return fields


def _live_entry(session: Session, entry_id: str) -> Entry:
    entry = session.get(Entry, entry_id)
    if entry is None or entry.deleted_at is not None:
        raise not_found(f"no entry with id {entry_id}")
    return entry


def running_entry(session: Session) -> Entry | None:
    return session.scalars(
        select(Entry)
        .where(Entry.stop_at.is_(None), Entry.deleted_at.is_(None))
        .order_by(Entry.start_at.desc(), Entry.id.desc())
    ).first()


def _rich(session: Session, entry: Entry | None) -> dict | None:
    if entry is None:
        return None
    session.refresh(entry)
    return rich_entry(entry, Catalog(session), now_utc())


# --------------------------------------------------------------------------
# Timer
# --------------------------------------------------------------------------


def timer_status(session: Session) -> dict:
    return {"running": _rich(session, running_entry(session))}


def start_timer(
    session: Session,
    *,
    description: str = "",
    project: str | None = None,
    task: str | None = None,
    tags: list[str] | None = None,
    billable: bool | None = None,
    started_at: str | None = None,
    tz: str | None = None,
    source: str = "api",
    device_id: str | None = None,
) -> dict:
    """Start a new running entry. A timer already running is stopped (by the
    user, not as a conflict) at the new start time."""
    tz = zone_or_home(session, tz)
    body: dict[str, Any] = {"description": description or ""}
    if project:
        body["project"] = project
    if task:
        body["task"] = task
    if tags:
        body["tags"] = tags
    fields = entry_fields(session, body, tz)
    start = parse_user_time(started_at, tz) if started_at else now_utc()
    if billable is None:
        proj = session.get(Project, fields["project_id"]) if fields.get("project_id") else None
        billable = bool(proj.billable_default) if proj else False

    changes = []
    stopped: Entry | None = None
    current = running_entry(session)
    if current is not None and parse_iso(current.start_at) <= start:
        stopped = current
        changes.append(Change("entries", current.id, fields={"stop_at": to_iso(start), "stopped_by": "user"}))
    new_id = str(uuid.uuid4())
    changes.append(Change("entries", new_id, fields=_new_entry_fields(
        **fields, start_at=to_iso(start), stop_at=None, timezone=tz, billable=billable,
        source=source, device_id=None, stopped_by=None,
    )))
    _apply(session, changes, device_id)
    return {"entry": _rich(session, session.get(Entry, new_id)), "stopped": _rich(session, stopped)}


def stop_timer(
    session: Session, *, stopped_at: str | None = None, tz: str | None = None, device_id: str | None = None
) -> dict:
    current = running_entry(session)
    if current is None:
        raise not_found("no timer is running")
    tz = tz or current.timezone
    stop = parse_user_time(stopped_at, tz) if stopped_at else now_utc()
    if stop < parse_iso(current.start_at):
        raise invalid("stopped_at is before the timer started")
    _apply(session, [Change("entries", current.id, fields={"stop_at": to_iso(stop), "stopped_by": "user"})], device_id)
    return {"entry": _rich(session, current)}


# --------------------------------------------------------------------------
# Listing entries
# --------------------------------------------------------------------------


@dataclass
class EntryFilter:
    start: date
    end: date
    tz: str
    project_ids: set[str] | None = None
    task_ids: set[str] | None = None
    tag_ids: set[str] | None = None
    client_ids: set[str] | None = None
    billable: bool | None = None
    text: str | None = None


def build_filter(
    session: Session,
    *,
    date: str | None = None,
    from_: str | None = None,
    to: str | None = None,
    project: str | None = None,
    task: str | None = None,
    tag: str | None = None,
    client: str | None = None,
    billable: bool | None = None,
    q: str | None = None,
    tz: str | None = None,
    default: str = "today",
) -> EntryFilter:
    """Query parameters -> an `EntryFilter`. Relative dates use `tz`, else home."""
    tz = zone_or_home(session, tz)
    try:
        if date:
            start = end = parse_day(date, tz)
        elif from_ or to:
            start = parse_day(from_ or to, tz)
            end = parse_day(to or from_, tz)
        else:
            start = end = parse_day(default, tz)
    except ValueError as exc:
        raise invalid(str(exc)) from exc
    if end < start:
        raise invalid("`to` is before `from`")
    flt = EntryFilter(start=start, end=end, tz=tz, billable=billable, text=q or None)
    if project:
        flt.project_ids = {resolve(session, "project", project).id}
    if task:
        project_id = next(iter(flt.project_ids)) if flt.project_ids else None
        flt.task_ids = {resolve(session, "task", task, project_id=project_id).id}
    if tag:
        flt.tag_ids = {resolve(session, "tag", tag).id}
    if client:
        flt.client_ids = {resolve(session, "client", client).id}
    return flt


def select_entries(session: Session, cat: Catalog, flt: EntryFilter) -> list[Entry]:
    """Live entries whose day (R5, in each entry's own timezone) is in range.

    The database narrows by instant with a day of margin each side (zones run
    from UTC-12 to UTC+14), then the exact R5 day check happens in Python.
    """
    lo = to_iso(local_midnight(flt.start, "UTC") - timedelta(days=1))
    hi = to_iso(local_midnight(flt.end, "UTC") + timedelta(days=2))
    rows = session.scalars(
        select(Entry)
        .where(Entry.deleted_at.is_(None), Entry.start_at >= lo, Entry.start_at < hi)
        .order_by(Entry.start_at, Entry.id)
    ).all()
    out = []
    for e in rows:
        if not flt.start <= rules.entry_day(e.start_at, e.timezone) <= flt.end:
            continue
        if flt.project_ids is not None and e.project_id not in flt.project_ids:
            continue
        if flt.task_ids is not None and e.task_id not in flt.task_ids:
            continue
        if flt.tag_ids is not None and not flt.tag_ids & set(e.tag_ids or []):
            continue
        if flt.client_ids is not None:
            project = cat.projects.get(e.project_id)
            if project is None or project.client_id not in flt.client_ids:
                continue
        if flt.billable is not None and bool(e.billable) != flt.billable:
            continue
        if flt.text and flt.text.lower() not in (e.description or "").lower():
            continue
        out.append(e)
    return out


def list_entries(session: Session, flt: EntryFilter, limit: int | None = None) -> dict:
    cat = Catalog(session)
    now = now_utc()
    entries = select_entries(session, cat, flt)
    overlaps = rules.find_overlaps(entries, now)
    rich = [rich_entry(e, cat, now, overlaps) for e in entries]
    total = sum(r["duration_seconds"] for r in rich)
    billable = sum(r["duration_seconds"] for r in rich if r["billable"])
    earnings = sum(r["earnings_cents"] for r in rich)
    if limit is not None and limit >= 0:
        rich = rich[-limit:] if limit else []
    return {
        "from": flt.start.isoformat(),
        "to": flt.end.isoformat(),
        "tz": flt.tz,
        "entries": rich,
        "total_seconds": total,
        "total": rules.format_duration(total),
        "billable_seconds": billable,
        "earnings_cents": earnings,
        "earnings": cat.money(earnings),
    }


def recent_entries(session: Session, limit: int = 10) -> dict:
    """Distinct (description, project, task, tags, billable), newest first."""
    cat = Catalog(session)
    seen: set[tuple] = set()
    out = []
    rows = session.scalars(
        select(Entry).where(Entry.deleted_at.is_(None)).order_by(Entry.start_at.desc()).limit(500)
    )
    for e in rows:
        key = (e.description, e.project_id, e.task_id, tuple(e.tag_ids or []), bool(e.billable))
        if key in seen:
            continue
        seen.add(key)
        project = cat.projects.get(e.project_id)
        task = cat.tasks.get(e.task_id)
        out.append({
            "description": e.description,
            "project": brief(project) if project else None,
            "task": brief(task) if task else None,
            "tags": [brief(cat.tags[t]) for t in e.tag_ids or [] if t in cat.tags],
            "billable": bool(e.billable),
            "last_started_at": e.start_at,
        })
        if len(out) >= limit:
            break
    return {"recent": out}


# --------------------------------------------------------------------------
# Editing entries
# --------------------------------------------------------------------------


def put_entry(
    session: Session, entry_id: str, body: dict, *, tz: str | None = None,
    source: str = "api", device_id: str | None = None,
) -> dict:
    """Create or fully replace an entry with this id. Repeating it changes nothing."""
    tz = zone_or_home(session, tz)
    fields = entry_fields(session, body, tz)
    if "start_at" not in fields:
        raise invalid("start_at is required")
    full = _new_entry_fields(timezone=tz, source=source)
    del full["rate_cents_snapshot"]  # keep a frozen rate unless one is given
    if "billable" not in fields and fields.get("project_id"):
        project = session.get(Project, fields["project_id"])
        full["billable"] = bool(project and project.billable_default)
    full.update(fields)
    full["deleted_at"] = None
    _apply(session, [Change("entries", entry_id, fields=full)], device_id)
    return {"entry": _rich(session, session.get(Entry, entry_id))}


def patch_entry(
    session: Session, entry_id: str, body: dict, *, tz: str | None = None, device_id: str | None = None
) -> dict:
    entry = _live_entry(session, entry_id)
    fields = entry_fields(session, body, zone_or_home(session, tz), existing=entry)
    if fields:
        _apply(session, [Change("entries", entry_id, fields=fields)], device_id)
    return {"entry": _rich(session, entry)}


def delete_entry(session: Session, entry_id: str, *, device_id: str | None = None) -> dict:
    entry = _live_entry(session, entry_id)
    _apply(session, [Change("entries", entry_id, op="delete")], device_id)
    return {"deleted": True, "entry": _rich(session, entry)}


def split_entry(
    session: Session, entry_id: str, at: str, *, tz: str | None = None, device_id: str | None = None
) -> dict:
    """Cut an entry in two at `at`. The first part keeps the id."""
    entry = _live_entry(session, entry_id)
    day = rules.entry_day(entry.start_at, entry.timezone)
    cut = parse_user_time(at, tz or entry.timezone, day)
    end = parse_iso(entry.stop_at) if entry.stop_at else now_utc()
    if not parse_iso(entry.start_at) < cut < end:
        raise invalid("the split time must be inside the entry")
    new_id = str(uuid.uuid4())
    second = {name: getattr(entry, name) for name in Entry.__sync_fields__}
    second.update(start_at=to_iso(cut), source="split", tag_ids=list(entry.tag_ids or []))
    first = {"stop_at": to_iso(cut), "stopped_by": entry.stopped_by or "user"}
    _apply(session, [Change("entries", entry.id, fields=first), Change("entries", new_id, fields=second)], device_id)
    return {"entries": [_rich(session, entry), _rich(session, session.get(Entry, new_id))]}


def continue_entry(
    session: Session, entry_id: str, *, tz: str | None = None, source: str = "api", device_id: str | None = None
) -> dict:
    """Start a new running entry with the same details as an old one."""
    entry = _live_entry(session, entry_id)
    project = session.get(Project, entry.project_id) if entry.project_id else None
    task = session.get(Task, entry.task_id) if entry.task_id else None
    tags = [t for t in entry.tag_ids or [] if (row := session.get(Tag, t)) is not None and row.deleted_at is None]
    return start_timer(
        session,
        description=entry.description,
        project=project.id if project is not None and project.deleted_at is None else None,
        task=task.id if task is not None and task.deleted_at is None else None,
        tags=tags,
        billable=entry.billable,
        tz=tz or entry.timezone,
        source=source,
        device_id=device_id,
    )


def log_entry(
    session: Session,
    *,
    description: str = "",
    project: str | None = None,
    task: str | None = None,
    tags: list[str] | None = None,
    billable: bool | None = None,
    date: str | None = None,
    start: str | None = None,
    end: str | None = None,
    duration_minutes: int | None = None,
    tz: str | None = None,
    source: str = "ada",
    device_id: str | None = None,
) -> dict:
    """Add a finished entry. Give start+end, start+duration, end+duration, or
    just a duration: then it goes right after the day's last finished entry,
    or at 09:00 local if the day has none. The answer says where it went."""
    tz = zone_or_home(session, tz)
    try:
        day = parse_day(date or "today", tz)
    except ValueError as exc:
        raise invalid(str(exc)) from exc
    s = parse_user_time(start, tz, day) if start else None
    e = parse_user_time(end, tz, day) if end else None
    dur = timedelta(minutes=duration_minutes) if duration_minutes is not None else None
    if dur is not None and duration_minutes <= 0:
        raise invalid("duration_minutes must be more than 0")
    where = None
    if s and e:
        pass
    elif s and dur:
        e = s + dur
    elif e and dur:
        s = e - dur
    elif dur:
        cat = Catalog(session)
        finished = [x for x in select_entries(session, cat, EntryFilter(day, day, tz)) if x.stop_at]
        if finished:
            s = max(parse_iso(x.stop_at) for x in finished)
            where = "right after the day's last entry"
        else:
            s = datetime.combine(day, time(9, 0), tzinfo=zone(tz))
            s = parse_iso(s)
            where = "at 09:00, the day had no entries"
        e = s + dur
    else:
        raise invalid("give start and end, or a duration (with start, end, or neither)")
    if e < s:
        raise invalid("end is before start")

    body: dict[str, Any] = {"description": description or ""}
    if project:
        body["project"] = project
    if task:
        body["task"] = task
    if tags:
        body["tags"] = tags
    fields = entry_fields(session, body, tz)
    if billable is None:
        proj = session.get(Project, fields["project_id"]) if fields.get("project_id") else None
        billable = bool(proj.billable_default) if proj else False
    new_id = str(uuid.uuid4())
    _apply(session, [Change("entries", new_id, fields=_new_entry_fields(
        **fields, start_at=to_iso(s), stop_at=to_iso(e), timezone=tz, billable=billable,
        source=source, stopped_by=None,
    ))], device_id)

    entry = session.get(Entry, new_id)
    cat = Catalog(session)
    now = now_utc()
    same_day = select_entries(session, cat, EntryFilter(day, day, tz))
    rich = rich_entry(entry, cat, now, rules.find_overlaps(same_day, now))
    local = zone(tz)
    span = f"{s.astimezone(local):%H:%M}–{e.astimezone(local):%H:%M} on {s.astimezone(local):%A %-d %B}"
    placed = f"Logged {span}" + (f" ({where})" if where else "") + "."
    if rich["overlaps_with"]:
        placed += f" It overlaps {len(rich['overlaps_with'])} other entr{'y' if len(rich['overlaps_with']) == 1 else 'ies'}."
    return {"entry": rich, "placed": placed}


# --------------------------------------------------------------------------
# Projects, tasks, clients, tags
# --------------------------------------------------------------------------

CATALOG_TABLES: dict[str, type] = {"projects": Project, "tasks": Task, "clients": Client, "tags": Tag}


def _tracked_seconds(session: Session, column: str) -> dict[str, int]:
    now = now_utc()
    totals: dict[str, int] = {}
    for e in session.scalars(select(Entry).where(Entry.deleted_at.is_(None))):
        key = getattr(e, column)
        if key:
            totals[key] = totals.get(key, 0) + rules.duration_seconds(e.start_at, e.stop_at, now)
    return totals


def catalog_row(session: Session, obj: Any, tracked: dict[str, int] | None = None, cat: Catalog | None = None) -> dict:
    out = row_to_dict(obj)
    if isinstance(obj, (Project, Task)):
        seconds = (tracked if tracked is not None else _tracked_seconds(
            session, "project_id" if isinstance(obj, Project) else "task_id")).get(obj.id, 0)
        out["tracked_seconds"] = seconds
        out["tracked"] = rules.format_duration(seconds)
        est = obj.estimate_minutes
        out["estimate_progress"] = round(seconds / (est * 60), 4) if est else None
    if isinstance(obj, Project):
        cat = cat or Catalog(session)
        client = cat.clients.get(obj.client_id)
        out["client"] = brief(client) if client else None
    return out


def list_catalog(session: Session, table: str, *, include_archived: bool = False, project: str | None = None) -> dict:
    model = CATALOG_TABLES[table]
    stmt = select(model).where(model.deleted_at.is_(None))
    if not include_archived:
        if model is Project:
            stmt = stmt.where(Project.active.is_(True))
        elif model is Client:
            stmt = stmt.where(Client.archived.is_(False))
    if model is Task and project:
        stmt = stmt.where(Task.project_id == resolve(session, "project", project).id)
    rows = list(session.scalars(stmt.order_by(model.name)))
    tracked = None
    if model in (Project, Task):
        tracked = _tracked_seconds(session, "project_id" if model is Project else "task_id")
    cat = Catalog(session) if model is Project else None
    return {table: [catalog_row(session, r, tracked, cat) for r in rows]}


def _catalog_fields(session: Session, model: type, body: dict) -> dict:
    """Body -> fields; also accepts `client` (projects) / `project` (tasks) by name."""
    body = dict(body)
    body.pop("id", None)
    if model is Project and "client" in body:
        client = body.pop("client")
        body["client_id"] = resolve(session, "client", client).id if client else None
    if model is Task and "project" in body:
        body["project_id"] = resolve(session, "project", body.pop("project")).id
    try:
        return sync.clean_fields(model, body)
    except ValueError as exc:
        raise invalid(str(exc)) from exc


def create_catalog(session: Session, table: str, body: dict, *, device_id: str | None = None) -> dict:
    model = CATALOG_TABLES[table]
    row_id = body.get("id") or str(uuid.uuid4())
    if session.get(model, row_id) is not None:
        raise invalid(f"{table} row {row_id} already exists")
    fields = _catalog_fields(session, model, body)
    _apply(session, [Change(table, row_id, fields=fields)], device_id)
    return catalog_row(session, session.get(model, row_id))


def _live_catalog(session: Session, model: type, row_id: str) -> Any:
    obj = session.get(model, row_id)
    if obj is None or obj.deleted_at is not None:
        raise not_found(f"no {model.__tablename__} row with id {row_id}")
    return obj


def update_catalog(session: Session, table: str, row_id: str, body: dict, *, device_id: str | None = None) -> dict:
    model = CATALOG_TABLES[table]
    obj = _live_catalog(session, model, row_id)
    fields = _catalog_fields(session, model, body)
    if fields:
        _apply(session, [Change(table, row_id, fields=fields)], device_id)
    session.refresh(obj)
    return catalog_row(session, obj)


def delete_catalog(session: Session, table: str, row_id: str, *, device_id: str | None = None) -> dict:
    model = CATALOG_TABLES[table]
    _live_catalog(session, model, row_id)
    _apply(session, [Change(table, row_id, op="delete")], device_id)
    return {"deleted": True, "id": row_id}


def resolve_matches(session: Session, kind: str, query: str) -> dict:
    """All matches for a name (for pickers and agents), never an error."""
    return {"matches": [brief(r) for r in search(session, kind, query)]}
