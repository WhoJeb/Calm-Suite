"""Reports: summary (grouped totals, CSV), the weekly grid, and goals.

Reports only read. They pick entries with the same filter as the entries
list (`service.select_entries`), so "this week" means the same thing
everywhere. Two report-only twists from the rules:

- R6 rounding: when `settings.rounding_minutes` > 0, each entry's duration
  is rounded before adding up, and earnings use the rounded duration.
- Tag groups: an entry with two tags counts under both, so tag groups can
  add up to more than the total. The total line is always the true total.
"""

from __future__ import annotations

import csv
import io
from collections import defaultdict
from datetime import timedelta
from typing import Any

from sqlalchemy.orm import Session

from calm_server.time.errors import invalid
from calm_server.time.timeutil import now_utc, parse_day, today_in
from calm_server.time import rules
from calm_server.time.service import Catalog, EntryFilter, brief, select_entries, zone_or_home

GROUPS = ("project", "task", "tag", "client", "day")


def _group_keys(entry: Any, level: str, cat: Catalog) -> list[tuple[str | None, str]]:
    """(id, label) pairs this entry belongs to at one grouping level."""
    if level == "project":
        p = cat.projects.get(entry.project_id)
        return [(p.id, p.name) if p else (None, "(no project)")]
    if level == "task":
        t = cat.tasks.get(entry.task_id)
        return [(t.id, t.name) if t else (None, "(no task)")]
    if level == "tag":
        tags = [cat.tags[t] for t in entry.tag_ids or [] if t in cat.tags]
        return [(t.id, t.name) for t in tags] or [(None, "(no tag)")]
    if level == "client":
        p = cat.projects.get(entry.project_id)
        c = cat.clients.get(p.client_id) if p and p.client_id else None
        return [(c.id, c.name) if c else (None, "(no client)")]
    day = rules.entry_day(entry.start_at, entry.timezone).isoformat()
    return [(day, day)]


def _measure(entries: list[Any], cat: Catalog) -> dict[str, tuple[int, int, int]]:
    """entry id -> (seconds after rounding, billable seconds, earnings cents)."""
    now = now_utc()
    step = cat.settings.rounding_minutes
    out = {}
    for e in entries:
        seconds = rules.round_duration(rules.duration_seconds(e.start_at, e.stop_at, now), step)
        out[e.id] = (seconds, seconds if e.billable else 0, rules.earnings_cents(seconds, e.billable, cat.entry_rate(e)))
    return out


def _totals(seconds: int, billable: int, cents: int, cat: Catalog) -> dict[str, Any]:
    return {
        "total_seconds": seconds,
        "total": rules.format_duration(seconds),
        "billable_seconds": billable,
        "billable": rules.format_duration(billable),
        "earnings_cents": cents,
        "earnings": cat.money(cents),
    }


def summary(session: Session, flt: EntryFilter, group_by: str = "project") -> dict[str, Any]:
    levels = [g.strip() for g in (group_by or "project").split(",") if g.strip()]
    if not 1 <= len(levels) <= 2 or any(g not in GROUPS for g in levels):
        raise invalid(f"group_by must be one or two of: {', '.join(GROUPS)} (comma separated)")
    cat = Catalog(session)
    entries = select_entries(session, cat, flt)
    measured = _measure(entries, cat)

    def build(items: list[Any], depth: int) -> list[dict[str, Any]]:
        level = levels[depth]
        buckets: dict[str | None, dict[str, Any]] = {}
        for e in items:
            for key, label in _group_keys(e, level, cat):
                bucket = buckets.setdefault(key, {"name": label, "entries": []})
                bucket["entries"].append(e)
        groups = []
        for key, bucket in buckets.items():
            sums = [measured[e.id] for e in bucket["entries"]]
            group = {"key": level, "id": key, "name": bucket["name"]}
            group.update(_totals(sum(s[0] for s in sums), sum(s[1] for s in sums), sum(s[2] for s in sums), cat))
            if level == "project" and key in cat.projects:
                project = cat.projects[key]
                group["glyph"] = project.glyph
                if project.fee_type == "fixed":
                    group["fixed_fee_cents"] = project.fixed_fee_cents
            if depth + 1 < len(levels):
                group["groups"] = build(bucket["entries"], depth + 1)
            groups.append(group)
        if level == "day":
            groups.sort(key=lambda g: g["id"])
        else:
            groups.sort(key=lambda g: (-g["total_seconds"], g["name"].lower()))
        return groups

    totals = [measured[e.id] for e in entries]
    result = {
        "from": flt.start.isoformat(),
        "to": flt.end.isoformat(),
        "tz": flt.tz,
        "group_by": levels,
        "rounding_minutes": cat.settings.rounding_minutes,
        "currency": cat.settings.currency,
        "entry_count": len(entries),
    }
    result.update(_totals(sum(t[0] for t in totals), sum(t[1] for t in totals), sum(t[2] for t in totals), cat))
    result["groups"] = build(entries, 0) if entries else []
    return result


def summary_csv(report: dict[str, Any]) -> str:
    """One row per leaf group: the shape spreadsheets and accountants want."""
    levels = report["group_by"]
    buf = io.StringIO()
    writer = csv.writer(buf)
    writer.writerow([*levels, "duration", "hours", "billable_hours", f"earnings_{report['currency'].lower()}"])

    def row(names: list[str], g: dict[str, Any]) -> None:
        writer.writerow([
            *names,
            g["total"],
            f"{g['total_seconds'] / 3600:.2f}",
            f"{g['billable_seconds'] / 3600:.2f}",
            f"{g['earnings_cents'] / 100:.2f}",
        ])

    for g in report["groups"]:
        if "groups" in g:
            for sub in g["groups"]:
                row([g["name"], sub["name"]], sub)
        else:
            row([g["name"]], g)
    row(["TOTAL"] + [""] * (len(levels) - 1), report)
    return buf.getvalue()


def weekly(session: Session, week: str | None = None, tz: str | None = None) -> dict[str, Any]:
    """Hours per day x project (with task rows inside each project)."""
    tz = zone_or_home(session, tz)
    try:
        any_day = parse_day(week or "today", tz)
    except ValueError as exc:
        raise invalid(str(exc)) from exc
    cat = Catalog(session)
    start = rules.week_start_date(any_day, cat.settings.week_start)
    days = [start + timedelta(days=i) for i in range(7)]
    entries = select_entries(session, cat, EntryFilter(days[0], days[-1], tz))
    measured = _measure(entries, cat)

    projects: dict[str | None, dict[str, Any]] = {}
    day_totals = [0] * 7
    for e in entries:
        col = (rules.entry_day(e.start_at, e.timezone) - start).days
        seconds = measured[e.id][0]
        day_totals[col] += seconds
        row = projects.setdefault(e.project_id if e.project_id in cat.projects else None,
                                  {"seconds": [0] * 7, "tasks": {}})
        row["seconds"][col] += seconds
        task_key = e.task_id if e.task_id in cat.tasks else None
        task_row = row["tasks"].setdefault(task_key, [0] * 7)
        task_row[col] += seconds

    def cells(seconds: list[int]) -> dict[str, Any]:
        return {
            "seconds": seconds,
            "durations": [rules.format_duration(s) for s in seconds],
            "total_seconds": sum(seconds),
            "total": rules.format_duration(sum(seconds)),
        }

    rows = []
    for project_id, data in projects.items():
        project = cat.projects.get(project_id)
        row = {"project": brief(project) if project else None, **cells(data["seconds"])}
        row["tasks"] = [
            {"task": brief(cat.tasks[t]) if t else None, **cells(s)}
            for t, s in sorted(data["tasks"].items(), key=lambda kv: -sum(kv[1]))
        ]
        rows.append(row)
    rows.sort(key=lambda r: -r["total_seconds"])
    return {
        "week_start": start.isoformat(),
        "days": [d.isoformat() for d in days],
        "tz": tz,
        "rounding_minutes": cat.settings.rounding_minutes,
        "rows": rows,
        "day_totals": cells(day_totals),
        "total_seconds": sum(day_totals),
        "total": rules.format_duration(sum(day_totals)),
    }


STREAK_LOOKBACK_DAYS = 366


def goals(session: Session, tz: str | None = None) -> dict[str, Any]:
    """Today's and this week's progress, plus the current weekday streak.

    The streak counts consecutive Monday-Friday days that met the daily goal,
    walking back from today. Weekends neither count nor break it. Today only
    counts once it is met, so an unfinished today doesn't break the streak.
    """
    tz = zone_or_home(session, tz)
    cat = Catalog(session)
    settings = cat.settings
    today = today_in(tz)
    first = today - timedelta(days=STREAK_LOOKBACK_DAYS)
    entries = select_entries(session, cat, EntryFilter(first, today, tz))
    now = now_utc()
    per_day: dict = defaultdict(int)
    for e in entries:
        per_day[rules.entry_day(e.start_at, e.timezone)] += rules.duration_seconds(e.start_at, e.stop_at, now)

    daily_goal = settings.daily_goal_minutes * 60
    weekly_goal = settings.weekly_goal_minutes * 60
    week_start = rules.week_start_date(today, settings.week_start)
    week_seconds = sum(s for d, s in per_day.items() if week_start <= d <= today)

    streak = 0
    day = today
    if per_day[today] < daily_goal:
        day = today - timedelta(days=1)
    while day >= first:
        if day.isoweekday() <= 5:
            if daily_goal <= 0 or per_day[day] < daily_goal:
                break
            streak += 1
        day -= timedelta(days=1)

    def progress(seconds: int, goal: int) -> dict[str, Any]:
        return {
            "seconds": seconds,
            "tracked": rules.format_duration(seconds),
            "goal_minutes": goal // 60,
            "goal": rules.format_duration(goal),
            "progress": round(seconds / goal, 4) if goal else None,
            "met": goal > 0 and seconds >= goal,
        }

    return {
        "date": today.isoformat(),
        "tz": tz,
        "today": progress(per_day[today], daily_goal),
        "week": {"week_start": week_start.isoformat(), **progress(week_seconds, weekly_goal)},
        "streak_days": streak,
    }
