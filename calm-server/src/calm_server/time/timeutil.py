"""One way to write and read instants (points in time).

Every timestamp the server stores or sends is a UTC string like
`2026-12-11T09:30:00Z`: whole seconds, always ending in `Z`.

Why strings and not database datetimes: SQLite has no real datetime type and
Postgres has a different one, so strings behave the same on both. Because every
string has exactly the same shape, sorting them as text also sorts them in
time, which lets the database compare them directly.

Why whole seconds: the timer shows minutes, so milliseconds add nothing, and a
single format avoids "09:00:00Z" vs "09:00:00.000Z" mismatches between clients.
Incoming values may have milliseconds or an offset; they are normalised here.
"""

from __future__ import annotations

from datetime import UTC, date, datetime, time, timedelta
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError


def now_utc() -> datetime:
    """The current instant, timezone-aware, without microseconds."""
    return datetime.now(UTC).replace(microsecond=0)


def to_iso(dt: datetime) -> str:
    """Aware datetime -> `YYYY-MM-DDTHH:MM:SSZ`."""
    if dt.tzinfo is None:
        raise ValueError("naive datetime")
    return dt.astimezone(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def now_iso() -> str:
    return to_iso(now_utc())


def parse_iso(value: str | datetime) -> datetime:
    """ISO string (with `Z` or an offset) -> aware UTC datetime, whole seconds.

    A string without any zone is refused: an instant must say which clock it
    was read from. (User-facing inputs that allow local times go through
    `parse_local` instead.)
    """
    if isinstance(value, datetime):
        dt = value
    else:
        if not isinstance(value, str):
            raise ValueError("must be an ISO 8601 string")
        text = value.strip()
        if text.endswith("z") or text.endswith("Z"):
            text = text[:-1] + "+00:00"
        try:
            dt = datetime.fromisoformat(text)
        except ValueError as exc:
            raise ValueError(f"not an ISO 8601 time: {value!r}") from exc
    if dt.tzinfo is None:
        raise ValueError(f"time needs a zone (Z or +hh:mm): {value!r}")
    return dt.astimezone(UTC).replace(microsecond=0)


def normalise_iso(value: str | datetime) -> str:
    return to_iso(parse_iso(value))


def zone(name: str) -> ZoneInfo:
    """IANA name -> ZoneInfo, with a clear error for typos."""
    try:
        return ZoneInfo(name)
    except (ZoneInfoNotFoundError, ValueError, TypeError) as exc:
        raise ValueError(f"unknown timezone: {name!r}") from exc


def is_timezone(name: object) -> bool:
    if not isinstance(name, str) or not name:
        return False
    try:
        zone(name)
        return True
    except ValueError:
        return False


def local_midnight(day: date, tz: str) -> datetime:
    """The UTC instant at which `day` begins in `tz`."""
    return datetime.combine(day, time(0, 0), tzinfo=zone(tz)).astimezone(UTC)


def today_in(tz: str) -> date:
    return now_utc().astimezone(zone(tz)).date()


def parse_day(value: str, tz: str) -> date:
    """`today` / `yesterday` / `tomorrow` / `YYYY-MM-DD` -> a date in `tz`."""
    text = value.strip().lower()
    today = today_in(tz)
    if text == "today":
        return today
    if text == "yesterday":
        return today - timedelta(days=1)
    if text == "tomorrow":
        return today + timedelta(days=1)
    try:
        return date.fromisoformat(text)
    except ValueError as exc:
        raise ValueError(f"not a date (use today, yesterday or YYYY-MM-DD): {value!r}") from exc
