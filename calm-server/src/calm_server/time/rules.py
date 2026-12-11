"""Calm Time's rules (spec section 3), as plain functions.

This is the single source of truth on the server: sync, REST and MCP all
call these functions, and the tests run them against the shared test
vectors (`Calm Time/shared/test-vectors/timer.json`). The Mac app has the
same rules in Rust (`rules.rs`) and runs the same vectors, which is how we
know both sides agree.

"Pure" means: no database, no clock, no globals. Everything a rule needs
comes in as arguments, and the answer comes back as a return value. That
makes each rule trivial to test and impossible to break by accident from
somewhere else.

Inputs are plain dicts/mappings (or anything with the same attribute
names), so the same function works for database rows and test cases.
"""

from __future__ import annotations

from collections.abc import Iterable, Mapping
from datetime import date, datetime, timedelta
from typing import Any

from calm_server.time.timeutil import parse_iso, to_iso, zone


def _get(obj: Any, key: str, default: Any = None) -> Any:
    """Read `key` from a dict or an object, so rules accept either."""
    if obj is None:
        return default
    if isinstance(obj, Mapping):
        return obj.get(key, default)
    return getattr(obj, key, default)


# --------------------------------------------------------------------------
# R1 One running timer
# --------------------------------------------------------------------------


def resolve_running_conflicts(entries: Iterable[Any]) -> list[dict[str, str]]:
    """Which entries must be (re)stopped so only one timer keeps running.

    The "chain" is every live (not deleted) entry that is running, plus every
    entry an earlier R1 run stopped (`stopped_by == "conflict"`): a conflict
    stop is provisional, because a timer that started in between may still
    arrive from an offline device. The chain is sorted by (`start_at`, `id`)
    and cut after its last running entry. Every member except the last gets
    `stop_at` = the next member's `start_at`, `stopped_by = "conflict"`,
    except that an already conflict-stopped entry is only ever moved
    *earlier* (so an old entry is never stretched to a much later timer).

    Result: exactly one running entry (the latest-started), no time lost,
    and the same end state whatever order the entries arrived in (the shared
    vector "Three running timers arriving out of order" needs the
    conflict-stopped entries in the chain; a plain "running only" rule
    would leave 09:00-10:00 instead of 09:00-09:30).

    Entries stopped by the user or idle detection are never touched.
    Returns `[{"id", "stop_at", "stopped_by"}]` only for entries that change.
    """
    chain = [
        e for e in entries
        if _get(e, "deleted_at") is None
        and (_get(e, "stop_at") is None or _get(e, "stopped_by") == "conflict")
    ]
    chain.sort(key=lambda e: (parse_iso(_get(e, "start_at")), _get(e, "id")))
    running_at = [i for i, e in enumerate(chain) if _get(e, "stop_at") is None]
    if not running_at:
        return []
    chain = chain[: running_at[-1] + 1]
    changes = []
    for current, following in zip(chain, chain[1:]):
        stop_at = to_iso(parse_iso(_get(following, "start_at")))
        old = _get(current, "stop_at")
        if old is not None and parse_iso(stop_at) >= parse_iso(old):
            continue  # a conflict stop only ever moves earlier, never later
        changes.append({"id": _get(current, "id"), "stop_at": stop_at, "stopped_by": "conflict"})
    return changes


# --------------------------------------------------------------------------
# R2 Stop time comes from the device (and can't be before the start)
# --------------------------------------------------------------------------


def stop_is_valid(start_at: str | datetime, stop_at: str | datetime | None) -> bool:
    return stop_at is None or parse_iso(stop_at) >= parse_iso(start_at)


# --------------------------------------------------------------------------
# R3 Rate
# --------------------------------------------------------------------------


def effective_rate_cents(
    default_rate_cents: int | None,
    client: Any = None,
    project: Any = None,
    task: Any = None,
) -> int | None:
    """Hourly rate for an entry: task -> project (hourly only) -> client -> default.

    Fixed-fee projects have no per-entry rate (None): their money comes from
    the project's fee, not from the hours.
    """
    if project is not None and _get(project, "fee_type") == "fixed":
        return None
    candidates = [
        _get(task, "rate_cents"),
        _get(project, "rate_cents"),
        _get(client, "rate_cents"),
        default_rate_cents,
    ]
    for rate in candidates:
        if rate is not None:
            return rate
    return None


# --------------------------------------------------------------------------
# R4 Earnings
# --------------------------------------------------------------------------


def duration_seconds(start_at: str | datetime, stop_at: str | datetime | None, now: datetime) -> int:
    """Seconds between start and stop; a running entry runs until `now`."""
    end = parse_iso(stop_at) if stop_at is not None else now
    return max(0, int((end - parse_iso(start_at)).total_seconds()))


def earnings_cents(duration_seconds: int, billable: bool, rate_cents: int | None) -> int:
    """billable ? round(seconds * rate / 3600) : 0, halves rounding up.

    Integer maths only (no floats), so the cents are exact: adding 1800
    (half of 3600) before dividing is "round half up".
    """
    if not billable or rate_cents is None:
        return 0
    return (duration_seconds * rate_cents + 1800) // 3600


# --------------------------------------------------------------------------
# R5 Day of an entry, and weeks
# --------------------------------------------------------------------------


def entry_day(start_at: str | datetime, timezone: str) -> date:
    """The local calendar date of `start_at` where the entry was tracked."""
    return parse_iso(start_at).astimezone(zone(timezone)).date()


def week_start_date(day: date, week_start: int = 1) -> date:
    """First day of the week containing `day`.

    `week_start` uses ISO numbering: 1 = Monday ... 7 = Sunday (0 also
    means Sunday).
    """
    first = 7 if week_start == 0 else week_start
    return day - timedelta(days=(day.isoweekday() - first) % 7)


# --------------------------------------------------------------------------
# R6 Rounding (reports only)
# --------------------------------------------------------------------------


def round_duration(seconds: int, rounding_minutes: int) -> int:
    """Round to the nearest multiple of `rounding_minutes`, halves up."""
    if rounding_minutes <= 0:
        return seconds
    step = rounding_minutes * 60
    return (seconds * 2 + step) // (2 * step) * step


def rounded_total(durations_seconds: Iterable[int], rounding_minutes: int) -> int:
    """Round each duration first, then add them up."""
    return sum(round_duration(s, rounding_minutes) for s in durations_seconds)


# --------------------------------------------------------------------------
# R7 Overlaps (reported, never fixed)
# --------------------------------------------------------------------------


def find_overlaps(entries: Iterable[Any], now: datetime) -> dict[str, list[str]]:
    """For each entry id, the ids of other entries whose time overlaps it.

    Touching end-to-start (10:00-11:00 and 11:00-12:00) is not an overlap.
    """
    spans = []
    for e in entries:
        if _get(e, "deleted_at") is not None:
            continue
        start = parse_iso(_get(e, "start_at"))
        stop = parse_iso(_get(e, "stop_at")) if _get(e, "stop_at") else max(now, start)
        spans.append((start, stop, _get(e, "id")))
    spans.sort()
    result: dict[str, list[str]] = {span[2]: [] for span in spans}
    for i, (start, stop, ident) in enumerate(spans):
        for other_start, other_stop, other in spans[i + 1:]:
            if other_start >= stop:
                break  # sorted by start: nothing later can overlap this one
            if other_stop > start and other_start < stop:
                result[ident].append(other)
                result[other].append(ident)
    return result


# --------------------------------------------------------------------------
# Display (shared conventions: "2:15", "A$225.00")
# --------------------------------------------------------------------------

CURRENCY_SYMBOLS = {"AUD": "A$", "USD": "US$", "NZD": "NZ$", "EUR": "€", "GBP": "£", "JPY": "¥"}


def format_duration(seconds: int) -> str:
    """Seconds -> "h:mm" (whole minutes, rounded down)."""
    minutes = max(0, seconds) // 60
    return f"{minutes // 60}:{minutes % 60:02d}"


def format_money(cents: int, currency: str = "AUD") -> str:
    """Cents -> "A$2,408.00"."""
    symbol = CURRENCY_SYMBOLS.get(currency, currency + " ")
    sign = "-" if cents < 0 else ""
    cents = abs(cents)
    return f"{sign}{symbol}{cents // 100:,}.{cents % 100:02d}"
