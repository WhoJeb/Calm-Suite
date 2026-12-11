"""Reading Calm Calendar on the server: `GET /v1/calendar/events` and Ada's `calendar_list_events`.

Calendar rows live in the generic `sync_rows` table (docs/sync-protocol.md); the
server stores them without interpreting them. This module is the one place that
*reads* them as a calendar: it expands repeating events into occurrences inside
a window, with the same rules as Calm Calendar's Mac app
(`Calm Calendar/mac/src-tauri/src/recurrence.rs`, `event_time.rs`) and the shared
vectors in `Calm Calendar/shared/test-vectors/recurrence.json`:

- **Expansion is in wall-clock time.** The rule runs on the series' nominal local
  start (a naive datetime), so a weekly 09:00 stays 09:00 across a DST change.
  Each generated wall-clock start is then pinned to a real instant in the
  series' zone. All-day events float: dates only, no zone.
- **DST**: a wall-clock time inside a spring-forward gap takes the offset in force
  before the gap (01:30 shows as 02:30), and the occurrence keeps its length; a
  time inside a fall-back overlap takes the earlier instant. That is exactly
  Python's `fold=0`.
- **Recurrence id** = an occurrence's nominal start, formatted like the series'
  `start` (date for all-day, `YYYY-MM-DDTHH:MM:SS` for timed). Exdates and
  overrides are matched by it.
- **Durations are wall-clock**: occurrence end = start + (series end - series start).
- **Overrides**: `cancelled` removes the occurrence; non-null fields replace the
  series' values (a new start/end moves it; end defaults to start + duration).
  An override whose recurrence id the rule no longer generates is an orphan and
  is not shown. Deleted overrides are ignored.
- **Excluded**: tombstoned events, and occurrences whose (effective) calendar is
  deleted.
- At most `MAX_OCCURRENCES` generated starts per series per request.

Output instants are ISO 8601 with the offset of the requested `tz`
(`2026-12-12T09:00:00+11:00`); all-day `start`/`end` are dates, `end` exclusive.
"""

from __future__ import annotations

import json
import logging
import re
from dataclasses import dataclass
from datetime import UTC, date, datetime, timedelta
from typing import Annotated, Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from dateutil.rrule import rrule, rrulestr
from fastapi import APIRouter, Depends, Query, Request
from mcp.server.mcpserver import MCPServer
from mcp.server.mcpserver.exceptions import ToolError
from pydantic import Field
from sqlalchemy import select
from sqlalchemy.orm import Session, sessionmaker

from calm_server.db import Row
from calm_server.time.auth import Device, require_device
from calm_server.time.errors import CalmError, invalid

log = logging.getLogger("calm_server.calendar")

MAX_OCCURRENCES = 1000
DAY = timedelta(days=1)
_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
_WALL = "%Y-%m-%dT%H:%M:%S"


# --------------------------------------------------------------------------
# The window
# --------------------------------------------------------------------------


@dataclass(frozen=True)
class Window:
    """`[start, end)` as UTC instants, plus the viewer's zone (for dates and output)."""

    start: datetime
    end: datetime
    tz: ZoneInfo

    def local(self, at: datetime) -> datetime:
        return at.astimezone(self.tz).replace(tzinfo=None)

    @property
    def dates(self) -> tuple[date, date]:
        """The window as whole local dates `[from, to)`, for all-day events."""
        lo, hi = self.local(self.start), self.local(self.end)
        return lo.date(), (hi.date() if hi.time() == datetime.min.time() else hi.date() + DAY)


def _zone(name: str) -> ZoneInfo:
    try:
        return ZoneInfo(name)
    except (ZoneInfoNotFoundError, ValueError, TypeError):
        raise invalid(f"tz: unknown time zone {name!r}") from None


def _bound(value: str, tz: ZoneInfo, what: str) -> datetime:
    """A date (midnight in tz), a local date-time (in tz) or an instant with Z/offset -> UTC."""
    text = (value or "").strip()
    try:
        if _DATE_RE.match(text):
            dt = datetime.combine(date.fromisoformat(text), datetime.min.time())
        else:
            dt = datetime.fromisoformat(text[:-1] + "+00:00" if text[-1:] in "zZ" and text else text)
    except ValueError:
        raise invalid(f"{what}: expected YYYY-MM-DD or an ISO 8601 date-time, got {value!r}") from None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=tz, fold=0)
    return dt.astimezone(UTC)


def parse_window(from_: str, to: str, tz: str | None) -> Window:
    zone = _zone(tz or "UTC")
    start, end = _bound(from_, zone, "from"), _bound(to, zone, "to")
    if end <= start:
        raise invalid("to must be after from")
    return Window(start, end, zone)


# --------------------------------------------------------------------------
# Event time (mirrors Calm Calendar's event_time.rs)
# --------------------------------------------------------------------------


def parse_local(value: str) -> datetime:
    """'YYYY-MM-DD' (midnight), 'YYYY-MM-DDTHH:MM' or 'YYYY-MM-DDTHH:MM:SS' -> naive datetime."""
    text = value.strip()
    if _DATE_RE.match(text):
        return datetime.combine(date.fromisoformat(text), datetime.min.time())
    dt = datetime.fromisoformat(text)
    if dt.tzinfo is not None:
        raise ValueError(f"wall-clock value must not carry an offset: {value!r}")
    return dt


def canonical(value: str, all_day: bool) -> str:
    n = parse_local(value)
    return n.date().isoformat() if all_day else n.strftime(_WALL)


def _resolve(tz: ZoneInfo, wall: datetime) -> datetime:
    """Wall-clock -> UTC instant: fold=0 is the offset before a gap and the earlier of an overlap."""
    return wall.replace(tzinfo=tz, fold=0).astimezone(UTC)


@dataclass
class Span:
    """One occurrence's start and end: dates (all-day, end exclusive) or UTC instants."""

    start: date | datetime
    end: date | datetime
    all_day: bool


def span(start: datetime, end: datetime, all_day: bool, tz: ZoneInfo) -> Span:
    if all_day:
        return Span(start.date(), max(end.date(), start.date() + DAY), True)
    s = _resolve(tz, start)
    if s.astimezone(tz).replace(tzinfo=None) != start:
        e = s + max(end - start, timedelta(0))  # start was shifted by a gap: keep the length
    else:
        e = max(_resolve(tz, end), s)
    return Span(s, e, False)


def overlaps(sp: Span, win: Window) -> bool:
    """Does `[start, end)` touch the window? A zero-length event counts if it starts inside."""
    if sp.all_day:
        lo, hi = win.dates
        return sp.start < hi and sp.end > lo
    return sp.start < win.end and (sp.end > win.start or (sp.start >= win.start and sp.start == sp.end))


# --------------------------------------------------------------------------
# Rules
# --------------------------------------------------------------------------


def _until_wall(u: str, tz: ZoneInfo) -> datetime:
    """UNTIL as wall-clock in the event's zone: UTC (…Z) converted, floating as is, a date = that whole day."""
    if u.upper().endswith("Z"):
        at = datetime.strptime(u[:-1], "%Y%m%dT%H%M%S").replace(tzinfo=UTC)
        return at.astimezone(tz).replace(tzinfo=None)
    if len(u) == 8:
        return datetime.strptime(u, "%Y%m%d").replace(hour=23, minute=59, second=59)
    return datetime.strptime(u, "%Y%m%dT%H%M%S")


def build_rule(text: str, start: datetime, tz: ZoneInfo) -> rrule:
    """An RRULE body (with or without 'RRULE:') -> a dateutil rule generating naive wall-clock starts."""
    body = text.strip()
    if body.upper().startswith("RRULE:"):
        body = body[6:]
    parts, until = [], None
    for part in body.split(";"):
        key, _, value = part.partition("=")
        if key.strip().upper() == "UNTIL":
            until = value.strip()
        elif part.strip():
            parts.append(part.strip())
    rule = rrulestr(";".join(parts), dtstart=start)
    if not isinstance(rule, rrule):  # pragma: no cover - a bare RRULE body always parses to one rule
        raise ValueError("expected a single RRULE")
    if until is not None:
        rule = rule.replace(until=_until_wall(until, tz))
    return rule


# --------------------------------------------------------------------------
# Expansion
# --------------------------------------------------------------------------


@dataclass
class Occurrence:
    recurrence_id: str | None
    span: Span
    override: dict[str, Any] | None = None


def expand(event: dict[str, Any], overrides: list[dict[str, Any]], win: Window,
           cap: int = MAX_OCCURRENCES) -> list[Occurrence]:
    """The occurrences of one series (event row data) overlapping the window.

    `overrides` are the live overrides' data for this event; a later one in the
    list wins when two share a recurrence id.
    """
    all_day = bool(event.get("all_day"))
    tz = UTC if all_day else ZoneInfo(event.get("timezone") or "UTC")
    start_n = parse_local(event["start"])
    end_n = parse_local(event.get("end") or event["start"])
    duration = max(end_n - start_n, timedelta(0))
    if all_day:
        duration = max(duration, DAY)

    rule_text = (event.get("rrule") or "").strip()
    rule = None
    if rule_text:
        try:
            rule = build_rule(rule_text, start_n, tz)
        except (ValueError, TypeError) as err:
            log.warning("event %s: unusable rrule %r (%s); showing it once", event.get("id"), rule_text, err)
    if rule is None:
        sp = span(start_n, start_n + duration, all_day, tz)
        return [Occurrence(None, sp)] if overlaps(sp, win) else []

    def norm(n: datetime) -> datetime:
        return datetime.combine(n.date(), datetime.min.time()) if all_day else n

    def fmt(n: datetime) -> str:
        return n.date().isoformat() if all_day else n.strftime(_WALL)

    exdates: set[str] = set()
    for x in event.get("exdates") or []:
        try:
            exdates.add(canonical(x, all_day))
        except (ValueError, AttributeError):
            continue
    by_id: dict[str, dict[str, Any]] = {}
    for o in overrides:
        try:
            by_id[canonical(o["recurrence_id"], all_day)] = o
        except (ValueError, KeyError, AttributeError):
            continue

    # The window in the series' wall-clock, widened back by the duration (an earlier
    # occurrence may still be running) and a day each side for zone offsets.
    if all_day:
        lo, hi = win.local(win.start), win.local(win.end)
    else:
        lo = win.start.astimezone(tz).replace(tzinfo=None)
        hi = win.end.astimezone(tz).replace(tzinfo=None)
    win_from, win_to = lo - duration - DAY, hi + DAY

    starts: list[datetime] = []
    for n in rule.xafter(win_from, inc=True):
        if n > win_to:
            break
        starts.append(norm(n))
        if len(starts) >= cap:
            log.info("event %s: capped at %d occurrences", event.get("id"), cap)
            break
    generated = {fmt(n) for n in starts}

    out: list[Occurrence] = []
    for n in starts:
        rid = fmt(n)
        if rid in exdates or rid in by_id:
            continue
        sp = span(n, n + duration, all_day, tz)
        if overlaps(sp, win):
            out.append(Occurrence(rid, sp))

    for rid, o in by_id.items():
        if o.get("cancelled") or rid in exdates:
            continue
        id_n = parse_local(rid)
        if win_from <= id_n <= win_to:
            belongs = rid in generated
        else:
            belongs = any(norm(x) == id_n for x in rule.between(id_n, id_n, inc=True))
        if not belongs:
            continue  # orphan: the rule no longer produces this occurrence
        o_all_day = o["all_day"] if o.get("all_day") is not None else all_day
        if o_all_day:
            o_tz = UTC
        else:
            o_tz = ZoneInfo(o.get("timezone") or event.get("timezone") or "UTC")
        try:
            s_n = parse_local(o["start"]) if o.get("start") else id_n
            e_n = parse_local(o["end"]) if o.get("end") else s_n + duration
        except ValueError:
            continue
        sp = span(s_n, e_n, o_all_day, o_tz)
        if overlaps(sp, win):
            out.append(Occurrence(rid, sp, o))
    return out


# --------------------------------------------------------------------------
# Reading the rows
# --------------------------------------------------------------------------


def _instant(value: date | datetime, all_day: bool, win: Window) -> str:
    if all_day:
        return value.isoformat()  # type: ignore[union-attr]
    return value.astimezone(win.tz).isoformat(timespec="seconds")  # type: ignore[union-attr]


def _sort_key(sp: Span, win: Window) -> datetime:
    if sp.all_day:
        return datetime.combine(sp.start, datetime.min.time(), tzinfo=win.tz).astimezone(UTC)  # type: ignore[arg-type]
    return sp.start  # type: ignore[return-value]


def list_events(session: Session, win: Window) -> list[dict[str, Any]]:
    """Every occurrence overlapping the window, sorted by start (all-day first on the same instant)."""
    rows = session.execute(
        select(Row).where(Row.entity.in_(("calendar", "event", "override")))
    ).scalars().all()
    calendars = {r.id: r for r in rows if r.entity == "calendar"}
    events = [r for r in rows if r.entity == "event" and r.deleted_at is None]
    overrides: dict[str, list[Row]] = {}
    for r in sorted((r for r in rows if r.entity == "override" and r.deleted_at is None),
                    key=lambda r: (r.updated_at, r.version)):
        overrides.setdefault((r.data or {}).get("event_id"), []).append(r)

    out: list[tuple[tuple, dict[str, Any]]] = []
    for ev in events:
        data = dict(ev.data or {}, id=ev.id)
        if not data.get("start"):
            continue  # an incomplete row (partial upserts are allowed); nothing to show
        try:
            occurrences = expand(data, [dict(o.data or {}) for o in overrides.get(ev.id, [])], win)
        except (ValueError, KeyError, ZoneInfoNotFoundError) as err:
            log.warning("event %s: can't expand (%s); skipped", ev.id, err)
            continue
        for occ in occurrences:
            o = occ.override or {}
            calendar_id = o.get("calendar_id") or data.get("calendar_id")
            cal = calendars.get(calendar_id or "")
            if cal is not None and cal.deleted_at is not None:
                continue
            cal_data = cal.data if cal is not None else {}
            title = o["title"] if o.get("title") is not None else data.get("title")
            location = o["location"] if o.get("location") is not None else data.get("location")
            tz_name = None if occ.span.all_day else (o.get("timezone") or data.get("timezone") or "UTC")
            item = {
                "id": ev.id,
                "occurrence_id": f"{ev.id}/{occ.recurrence_id}" if occ.recurrence_id else ev.id,
                "title": title or "",
                "start": _instant(occ.span.start, occ.span.all_day, win),
                "end": _instant(occ.span.end, occ.span.all_day, win),
                "all_day": occ.span.all_day,
                "timezone": tz_name,
                "location": location,
                "recurring": bool((data.get("rrule") or "").strip()),
                "calendar": {"id": calendar_id, "name": cal_data.get("name"),
                             "colour": cal_data.get("colour"), "glyph": cal_data.get("glyph")},
            }
            key = (_sort_key(occ.span, win), not occ.span.all_day, item["title"], item["occurrence_id"])
            out.append((key, item))
    out.sort(key=lambda pair: pair[0])
    return [item for _, item in out]


def read_events(session_factory: sessionmaker, from_: str, to: str, tz: str | None) -> dict[str, Any]:
    win = parse_window(from_, to, tz)
    with session_factory() as session:
        return {"events": list_events(session, win)}


# --------------------------------------------------------------------------
# REST
# --------------------------------------------------------------------------

router = APIRouter(prefix="/v1/calendar", tags=["calendar"])


@router.get("/events", summary="Calendar events in a window, with repeating events expanded")
def events(
    request: Request,
    from_: str = Query(alias="from", description="Window start: YYYY-MM-DD, a local date-time, or an instant "
                                                 "with Z/offset."),
    to: str = Query(description="Window end (exclusive), same formats."),
    tz: str = Query("UTC", description="IANA zone for dates, local date-times, all-day events and output offsets."),
    _device: Device = Depends(require_device),
) -> dict[str, Any]:
    """`{"events": [...]}` sorted by start; each occurrence overlapping [from, to) once."""
    return read_events(request.app.state.session_factory, from_, to, tz)


# --------------------------------------------------------------------------
# MCP
# --------------------------------------------------------------------------


def register_tools(mcp: MCPServer, session_factory: sessionmaker) -> MCPServer:
    """Add `calendar_list_events` to the shared `/mcp` server."""

    @mcp.tool()
    def calendar_list_events(
        from_: Annotated[str, Field(validation_alias="from", description=(
            "Window start: YYYY-MM-DD (midnight in tz), a local date-time like 2026-12-14T09:00, "
            "or an ISO instant with Z/offset."))],
        to: Annotated[str, Field(description="Window end (exclusive), same formats as from.")],
        tz: Annotated[str | None, Field(description="The user's IANA time zone, e.g. Australia/Sydney. "
                                                    "Pass it whenever you can. Default: UTC.")] = None,
    ) -> dict[str, Any]:
        """The user's calendar events (Calm Calendar) overlapping a window, with repeating events expanded
        into single occurrences, cancelled ones removed and moved ones at their new time. Use it for
        'what's on today/this week' or to find free time. Each event has title, start and end (ISO with
        the tz offset; plain dates for all-day events, end exclusive), all_day, location, recurring,
        occurrence_id and calendar {id, name, colour, glyph}. Reading only."""
        try:
            return read_events(session_factory, from_, to, tz)
        except CalmError as err:
            raise ToolError(json.dumps(err.to_dict()["error"])) from err

    return mcp
