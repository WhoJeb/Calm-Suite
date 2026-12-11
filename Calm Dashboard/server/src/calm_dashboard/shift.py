"""The shift engine (spec §5): pure functions, no I/O.

Inputs are plain data (entries, calendar events, commitments, settings, `now`,
a time zone); the output is plain data with `datetime`/`date` values and ids.
`snapshot.py` turns it into the JSON of spec §6 (ISO strings, project refs).

Words (spec §2):
- The **shift day** D runs from D at R:00 to D+1 at R:00 local time (R = rollover hour).
- The **active window** runs from the earliest start of a counted entry or a timed
  calendar event in the shift, to min(now, shift end).
- A **gap** is a stretch of the active window covered by no entry, at least
  `gap_min_minutes` long.

Choices the spec leaves open, made here:
- Nothing counts after `now`: an entry's end is capped at now (a running entry
  runs to now), so a snapshot is always "as of now", also with a fake now.
- A held-out long timer covers its time (never a gap) but does not open the active
  window: it isn't tracked time, so it can't say when the shift's work began.
- Only things that have started by now open the active window.
"""

from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass, field, replace
from datetime import UTC, date, datetime, time, timedelta
from typing import Any, Iterable, Mapping
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

HISTORY_DAYS = 90


# --------------------------------------------------------------------------
# Inputs
# --------------------------------------------------------------------------


@dataclass(frozen=True)
class Entry:
    id: str
    start: datetime
    end: datetime | None  # None = running
    description: str = ""
    project_id: str | None = None
    task_id: str | None = None
    billable: bool = False
    rate_cents: int | None = None  # the entry's frozen rate, if any
    earnings_cents: int | None = None  # the server's value for the whole entry
    duration_seconds: int | None = None  # the server's duration the earnings belong to
    updated_at: str = ""

    @property
    def running(self) -> bool:
        return self.end is None


@dataclass(frozen=True)
class Event:
    id: str
    title: str = ""
    start: datetime | None = None  # timed events
    end: datetime | None = None
    all_day: bool = False
    start_date: date | None = None  # all-day events: [start_date, end_date)
    end_date: date | None = None
    calendar: Mapping[str, Any] | None = None
    occurrence_id: str | None = None

    @property
    def timed(self) -> bool:
        return not self.all_day and self.start is not None and self.end is not None


@dataclass(frozen=True)
class Commitment:
    id: str
    name: str
    project_id: str
    period: str  # day | week
    target_minutes: int
    plan_prefix: str | None = None


@dataclass(frozen=True)
class Rules:
    rollover_hour: int = 6
    gap_min_minutes: int = 15
    long_timer_hours: float = 3
    daily_goal_minutes: int = 480
    weekly_goal_minutes: int = 2400
    week_start: int = 1  # ISO: 1 = Monday ... 7 = Sunday (0 = Sunday too)


@dataclass(frozen=True)
class ShiftInput:
    now: datetime
    tz: str
    rules: Rules = field(default_factory=Rules)
    entries: list[Entry] = field(default_factory=list)
    events: list[Event] = field(default_factory=list)
    commitments: list[Commitment] = field(default_factory=list)
    acks: Mapping[str, str] = field(default_factory=dict)  # entry id -> entry updated_at when acked
    track_gaps: bool = True  # False when entries are unknown (time source down, no cache)
    # For estimates (rule 10): Calm Time's projects and tasks, and all-time actuals
    # {("project"|"task", id): seconds} from its summary report.
    projects: list[Mapping[str, Any]] = field(default_factory=list)
    tasks: list[Mapping[str, Any]] = field(default_factory=list)
    actuals: Mapping[tuple[str, str], int] = field(default_factory=dict)


# --------------------------------------------------------------------------
# Time zones and shift days
# --------------------------------------------------------------------------


def is_timezone(name: object) -> bool:
    if not isinstance(name, str) or not name.strip():
        return False
    try:
        ZoneInfo(name)
        return True
    except (ZoneInfoNotFoundError, ValueError):
        return False


def resolve_tz(query: str | None, override: str | None, home: str | None) -> str:
    """Rule 1: the browser's zone, else the dashboard override, else Calm Time's home zone.

    A value that isn't a real IANA zone is skipped (a dashboard should still draw).
    """
    for candidate in (query, override, home):
        if is_timezone(candidate):
            return candidate  # type: ignore[return-value]
    return "UTC"


def local_at(day: date, hour: int, tz: str) -> datetime:
    """The instant (in UTC) when the local clock in `tz` shows `hour`:00 on `day`.

    Everything inside the engine is UTC: Python compares and subtracts two
    datetimes with the *same* tzinfo by wall clock, which is wrong across DST.
    """
    return datetime.combine(day, time(hour), tzinfo=ZoneInfo(tz)).astimezone(UTC)


def utc(dt: datetime | None) -> datetime | None:
    return None if dt is None else dt.astimezone(UTC)


def shift_day(now: datetime, tz: str, rollover_hour: int) -> date:
    local = now.astimezone(ZoneInfo(tz))
    day = local.date()
    return day - timedelta(days=1) if local < local_at(day, rollover_hour, tz) else day


def shift_bounds(day: date, tz: str, rollover_hour: int) -> tuple[datetime, datetime]:
    """[start, end) of shift day `day`. 23 or 25 hours long across a DST change."""
    return local_at(day, rollover_hour, tz), local_at(day + timedelta(days=1), rollover_hour, tz)


def week_start_date(day: date, week_start: int = 1) -> date:
    first = 7 if week_start in (0, 7) else week_start
    return day - timedelta(days=(day.isoweekday() - first) % 7)


def overlap(a0: datetime, a1: datetime, b0: datetime, b1: datetime) -> int:
    return max(0, int((min(a1, b1) - max(a0, b0)).total_seconds()))


# --------------------------------------------------------------------------
# Entries: counted time, long timers
# --------------------------------------------------------------------------


def counted_end(e: Entry, now: datetime) -> datetime:
    """Where an entry stops counting: its end (or now while running), never past now."""
    return now if e.end is None or e.end > now else e.end


def full_seconds(e: Entry, now: datetime) -> int:
    end = e.end if e.end is not None else now
    return max(0, int((end - e.start).total_seconds()))


def is_long(e: Entry, rules: Rules, now: datetime) -> bool:
    return full_seconds(e, now) > rules.long_timer_hours * 3600


def is_held_out(e: Entry, rules: Rules, now: datetime, acks: Mapping[str, str]) -> bool:
    """Rule 5: a stopped long entry is held out until acknowledged at its current version."""
    return not e.running and is_long(e, rules, now) and acks.get(e.id) != e.updated_at


def is_flagged(e: Entry, rules: Rules, now: datetime, acks: Mapping[str, str]) -> bool:
    return is_long(e, rules, now) and (e.running or acks.get(e.id) != e.updated_at)


def slice_earnings(e: Entry, seconds: int) -> int:
    """Rule 3: the server's earnings scaled by the counted fraction (round half up).

    A running entry's server values were measured against calm-server's real
    clock (rule 0), so it uses its rate instead when it has one.
    """
    if seconds <= 0 or not e.billable:
        return 0
    if e.running and e.rate_cents is not None:
        return (seconds * e.rate_cents + 1800) // 3600
    if e.earnings_cents is not None and e.duration_seconds:
        return (2 * e.earnings_cents * seconds + e.duration_seconds) // (2 * e.duration_seconds)
    if e.rate_cents is not None:
        return (seconds * e.rate_cents + 1800) // 3600
    return 0


@dataclass
class DayTotals:
    tracked: int = 0
    billable: int = 0
    earnings_cents: int = 0
    after_midnight: int = 0
    by_project: dict[str | None, list[int]] = field(default_factory=lambda: defaultdict(lambda: [0, 0, 0]))


def per_shift_day(entries: Iterable[Entry], tz: str, rules: Rules, now: datetime) -> dict[date, DayTotals]:
    """Counted entries (not held out) split over the shift days they touch."""
    R = rules.rollover_hour
    out: dict[date, DayTotals] = defaultdict(DayTotals)
    for e in entries:
        end = counted_end(e, now)
        if end <= e.start:
            continue
        day = shift_day(e.start, tz, R)
        while True:
            s0, s1 = shift_bounds(day, tz, R)
            if s0 >= end:
                break
            secs = overlap(e.start, end, s0, s1)
            if secs:
                acc = out[day]
                cents = slice_earnings(e, secs)
                acc.tracked += secs
                acc.billable += secs if e.billable else 0
                acc.earnings_cents += cents
                acc.after_midnight += overlap(e.start, end, local_at(day + timedelta(days=1), 0, tz), s1)
                row = acc.by_project[e.project_id]
                row[0] += secs
                row[1] += secs if e.billable else 0
                row[2] += cents
            day += timedelta(days=1)
    return out


# --------------------------------------------------------------------------
# Gaps
# --------------------------------------------------------------------------


def find_gaps(
    covering: Iterable[tuple[datetime, datetime]],
    window_start: datetime,
    window_end: datetime,
    min_seconds: int,
    events: Iterable[Event] = (),
) -> list[dict[str, Any]]:
    """Rule 4: uncovered stretches of the window at least `min_seconds` long, longest marked."""
    spans = sorted((max(a, window_start), min(b, window_end)) for a, b in covering if b > window_start and a < window_end)
    gaps: list[dict[str, Any]] = []
    cursor = window_start
    for a, b in spans + [(window_end, window_end)]:
        if a > cursor and int((a - cursor).total_seconds()) >= min_seconds:
            gaps.append({"start": cursor, "end": a, "seconds": int((a - cursor).total_seconds())})
        cursor = max(cursor, b)
    timed = [ev for ev in events if ev.timed]
    for gap in gaps:
        gap["longest"] = False
        gap["overlaps"] = [
            {"kind": "calendar", "label": ev.title, "seconds": secs}
            for ev in sorted(timed, key=lambda ev: (ev.start, ev.id))
            if (secs := overlap(gap["start"], gap["end"], ev.start, ev.end)) > 0
        ]
    if gaps:
        longest = max(gaps, key=lambda g: (g["seconds"], -g["start"].timestamp()))
        longest["longest"] = True
    return gaps


# --------------------------------------------------------------------------
# Estimates (rule 10)
# --------------------------------------------------------------------------


def estimates(projects: list[Mapping[str, Any]], tasks: list[Mapping[str, Any]],
              actuals: Mapping[tuple[str, str], int], held_out: Iterable[Entry] = (),
              now: datetime | None = None) -> list[dict[str, Any]]:
    """Projects with an estimate first, then tasks with one.

    actual = all-time tracked (calm-server's summary, which counts every entry)
    minus the held-out long timers (rule 5).
    """
    names = {p["id"]: p.get("name", "") for p in projects}
    minus: dict[tuple[str, str], int] = defaultdict(int)
    for e in held_out:
        secs = full_seconds(e, now) if now is not None else int(((e.end or e.start) - e.start).total_seconds())
        if e.project_id:
            minus[("project", e.project_id)] += secs
        if e.task_id:
            minus[("task", e.task_id)] += secs
    actuals = {k: max(0, int(actuals.get(k, 0)) - minus.get(k, 0)) for k in set(actuals) | set(minus)}
    out = []
    for p in projects:
        est = p.get("estimate_minutes")
        if est and est > 0:
            actual = int(actuals.get(("project", p["id"]), 0))
            out.append({"kind": "project", "label": p.get("name", ""), "project_id": p["id"],
                        "estimate": est * 60, "actual": actual, "ratio": round(actual / (est * 60), 3)})
    for t in tasks:
        est = t.get("estimate_minutes")
        if not est or est <= 0 or t.get("done"):
            continue
        actual = int(actuals.get(("task", t["id"]), 0))
        project_name = names.get(t.get("project_id"))
        label = f"{project_name} · {t.get('name', '')}" if project_name else t.get("name", "")
        out.append({"kind": "task", "label": label, "project_id": t.get("project_id"), "task_id": t["id"],
                    "estimate": est * 60, "actual": actual, "ratio": round(actual / (est * 60), 3)})
    return out


# --------------------------------------------------------------------------
# The whole computation
# --------------------------------------------------------------------------


def _matches(title: str, prefix: str | None) -> bool:
    p = (prefix or "").strip().lower()
    return bool(p) and title.strip().lower().startswith(p)


def compute(inp: ShiftInput) -> dict[str, Any]:
    """Every number of the snapshot. Instants in the result are UTC datetimes."""
    inp = replace(
        inp,
        now=utc(inp.now),
        entries=[replace(e, start=utc(e.start), end=utc(e.end)) for e in inp.entries],
        events=[replace(ev, start=utc(ev.start), end=utc(ev.end)) for ev in inp.events],
    )
    now, tz, rules, acks = inp.now, inp.tz, inp.rules, inp.acks
    R = rules.rollover_hour
    D = shift_day(now, tz, R)
    s_start, s_end = shift_bounds(D, tz, R)
    active_end = min(now, s_end)

    held = {e.id for e in inp.entries if is_held_out(e, rules, now, acks)}
    counted = [e for e in inp.entries if e.id not in held]
    days = per_shift_day(counted, tz, rules, now)

    # ---- the current shift: active window, entries, gaps ----
    starts = [max(e.start, s_start) for e in counted
              if e.start < active_end and counted_end(e, now) > s_start]
    starts += [max(ev.start, s_start) for ev in inp.events
               if ev.timed and ev.start < active_end and ev.end > s_start]
    active_start = min(starts) if starts else None

    in_shift = sorted((e for e in inp.entries if e.start < s_end and e.start <= now and counted_end(e, now) >= s_start
                       and (overlap(e.start, counted_end(e, now), s_start, s_end) > 0 or e.running)),
                      key=lambda e: (e.start, e.id))
    shift_entries = []
    for e in in_shift:
        secs = overlap(e.start, counted_end(e, now), s_start, s_end)
        shift_entries.append({
            "entry": e, "seconds": secs, "earnings_cents": 0 if e.id in held else slice_earnings(e, secs),
            "flag": "long_timer" if is_flagged(e, rules, now, acks) else None,
        })

    gaps: list[dict[str, Any]] = []
    if inp.track_gaps and active_start is not None and active_start < active_end:
        covering = [(e.start, counted_end(e, now)) for e in inp.entries]
        gaps = find_gaps(covering, active_start, active_end, rules.gap_min_minutes * 60, inp.events)

    running = [e for e in inp.entries if e.running and e.start <= now]
    timer = None
    if running:
        current = max(running, key=lambda e: (e.start, e.id))
        timer = {"entry": current, "elapsed": full_seconds(current, now)}

    # ---- the week ----
    first = week_start_date(D, rules.week_start)
    week_days = [first + timedelta(days=i) for i in range(7)]
    w_start, w_end = shift_bounds(week_days[0], tz, R)[0], shift_bounds(week_days[-1], tz, R)[1]
    daily_goal = rules.daily_goal_minutes * 60
    weekly_goal = rules.weekly_goal_minutes * 60

    def met(day: date) -> bool:
        return daily_goal > 0 and day in days and days[day].tracked >= daily_goal

    today = days.get(D, DayTotals())
    untracked = sum(g["seconds"] for g in gaps)
    week_rows = [{"day": d, "weekday": d.isoweekday(), "tracked": days[d].tracked if d in days else 0,
                  "goal_met": met(d), "is_today": d == D} for d in week_days]
    week_tracked = sum(r["tracked"] for r in week_rows)
    week_totals = [days[d] for d in week_days if d in days]

    flags = []
    for e in sorted(inp.entries, key=lambda e: (e.start, e.id)):
        touches_week = e.start < w_end and counted_end(e, now) > w_start
        touches_shift = any(x["entry"].id == e.id for x in shift_entries)
        if (touches_week or touches_shift) and is_flagged(e, rules, now, acks):
            flags.append({"kind": "long_timer", "entry": e, "seconds": full_seconds(e, now),
                          "held_out": e.id in held, "running": e.running})

    # ---- projects ----
    project_rows: dict[str | None, dict[str, Any]] = {}
    for d in week_days:
        if d not in days:
            continue
        for pid, (secs, bill, cents) in days[d].by_project.items():
            row = project_rows.setdefault(pid, {"project_id": pid, "today": 0, "week": 0,
                                                "billable_week": 0, "earnings_week_cents": 0})
            row["week"] += secs
            row["billable_week"] += bill
            row["earnings_week_cents"] += cents
            if d == D:
                row["today"] += secs
    projects = sorted((r for r in project_rows.values() if r["week"] > 0),
                      key=lambda r: (-r["today"], -r["week"], str(r["project_id"])))

    # ---- goals and streaks (rule 8) ----
    history_first = D - timedelta(days=HISTORY_DAYS)
    streak = 0
    day = D if met(D) else D - timedelta(days=1)
    while day >= history_first:
        if day.isoweekday() <= 5:
            if not met(day):
                break
            streak += 1
        day -= timedelta(days=1)
    best = run = 0
    day = history_first
    while day <= D:
        if day.isoweekday() <= 5:
            if met(day):
                run += 1
                best = max(best, run)
            elif day != D:
                run = 0
        day += timedelta(days=1)
    best = max(best, streak)

    # ---- commitments (rule 9) ----
    def project_seconds(day: date, pid: str) -> int:
        return days[day].by_project[pid][0] if day in days and pid in days[day].by_project else 0

    def tracked_during(pid: str, a: datetime, b: datetime) -> int:
        return sum(overlap(e.start, counted_end(e, now), a, b) for e in counted if e.project_id == pid)

    commitments_out = []
    for c in inp.commitments:
        if c.period == "week":
            p_start, p_end, p_days = w_start, w_end, week_days
        else:
            p_start, p_end, p_days = s_start, s_end, [D]
        tracked = sum(project_seconds(d, c.project_id) for d in p_days)
        streak_days = 0
        day = D if project_seconds(D, c.project_id) > 0 else D - timedelta(days=1)
        while day >= history_first and project_seconds(day, c.project_id) > 0:
            streak_days += 1
            day -= timedelta(days=1)
        last = next((d for d in (D - timedelta(days=i) for i in range(HISTORY_DAYS + 1))
                     if project_seconds(d, c.project_id) > 0), None)
        plans = sorted((ev for ev in inp.events if ev.timed and _matches(ev.title, c.plan_prefix)
                        and overlap(ev.start, ev.end, p_start, p_end) > 0), key=lambda ev: (ev.start, ev.id))
        commitments_out.append({
            "id": c.id, "name": c.name, "project_id": c.project_id, "period": c.period,
            "target": c.target_minutes * 60, "tracked": tracked,
            "planned": sum(overlap(ev.start, ev.end, p_start, p_end) for ev in plans),
            "streak_days": streak_days, "last_tracked_day": last,
            "missed_event_ids": [ev.id for ev in plans
                                 if ev.end <= now and tracked_during(c.project_id, ev.start, ev.end) == 0],
        })

    # ---- calendar ----
    def commitment_for(ev: Event) -> Commitment | None:
        return next((c for c in inp.commitments if _matches(ev.title, c.plan_prefix)), None)

    def on_day(ev: Event, day: date) -> bool:
        if ev.timed:
            a, b = shift_bounds(day, tz, R)
            return ev.start < b and ev.end > a
        if ev.all_day and ev.start_date is not None:
            end = ev.end_date or ev.start_date + timedelta(days=1)
            return ev.start_date <= day < max(end, ev.start_date + timedelta(days=1))
        return False

    def order(ev: Event) -> tuple:
        return (0, ev.start_date or date.min, ev.title) if not ev.timed else (1, ev.start, ev.title)

    upcoming = sorted((ev for ev in inp.events if ev.timed and ev.start > now), key=lambda ev: (ev.start, ev.id))
    next_event = upcoming[0] if upcoming else None

    def item(ev: Event, today_list: bool) -> dict[str, Any]:
        c = commitment_for(ev)
        if not today_list:
            status = "next" if ev is next_event else "later"
        elif not ev.timed:
            status = "now"
        elif ev.end <= now:
            status = "past"
        elif ev.start <= now:
            status = "now"
        else:
            status = "next" if ev is next_event else "later"
        missed = bool(c and ev.timed and ev.end <= now and tracked_during(c.project_id, ev.start, ev.end) == 0)
        return {"event": ev, "status": status, "commitment_id": c.id if c else None, "missed": missed}

    cal_today = [item(ev, True) for ev in sorted((ev for ev in inp.events if on_day(ev, D)), key=order)]
    cal_tomorrow = [item(ev, False) for ev in sorted((ev for ev in inp.events if on_day(ev, D + timedelta(days=1))),
                                                       key=order)]
    calendar = {"today": cal_today, "next": item(next_event, True) if next_event else None, "tomorrow": cal_tomorrow}

    # ---- week-by-hour grid (rule 11): calendar days, local clock hours ----
    hours = []
    for d in week_days:
        row = []
        for h in range(24):
            a = local_at(d, h, tz)
            b = local_at(d + timedelta(days=1), 0, tz) if h == 23 else local_at(d, h + 1, tz)
            secs = sum(overlap(e.start, counted_end(e, now), a, b) for e in counted) if b > a else 0
            row.append(min(60, (secs + 30) // 60))
        hours.append(row)

    return {
        "day": D, "start": s_start, "end": s_end, "rollover_hour": R,
        "active_start": active_start, "left": max(0, int((s_end - now).total_seconds())),
        "timer": timer,
        "entries": shift_entries,
        "gaps": gaps,
        "flags": flags,
        "today": {
            "tracked": today.tracked, "untracked": untracked, "billable": today.billable,
            "earnings_cents": today.earnings_cents, "after_midnight": today.after_midnight,
            "goal": daily_goal, "goal_left": max(0, daily_goal - today.tracked),
        },
        "week": {
            "start": week_days[0], "end": week_days[-1], "tracked": week_tracked, "goal": weekly_goal,
            "goal_left": max(0, weekly_goal - week_tracked),
            "billable": sum(t.billable for t in week_totals),
            "earnings_cents": sum(t.earnings_cents for t in week_totals),
            "after_midnight": sum(t.after_midnight for t in week_totals),
            "days": week_rows,
        },
        "projects": projects,
        "goals": {
            "daily": {"goal": daily_goal, "tracked": today.tracked, "met": met(D)},
            "weekly": {"goal": weekly_goal, "tracked": week_tracked,
                       "met": weekly_goal > 0 and week_tracked >= weekly_goal},
            "streak": {"current": streak, "best": best,
                       "met_days": [r["day"] for r in week_rows if r["goal_met"]]},
        },
        "commitments": commitments_out,
        "calendar": calendar,
        "hours": hours,
        "estimates": estimates(inp.projects, inp.tasks, inp.actuals,
                               held_out=[e for e in inp.entries if e.id in held], now=now),
    }
