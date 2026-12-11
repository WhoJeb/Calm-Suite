"""The entity/field table from docs/sync-protocol.md, plus value validation.

The server stores rows generically; this module is the only place that knows
which entities and fields exist and what shape their values must have.
"""

from __future__ import annotations

import re
from functools import lru_cache
from typing import Any, Callable
from zoneinfo import available_timezones

UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
DATETIME_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$")
HEX_COLOUR_RE = re.compile(r"^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
HHMM_RE = re.compile(r"^(?:[01]\d|2[0-3]):[0-5]\d$")
GLYPHS = {"●", "■", "▲", "◆", "○", "□"}


class FieldError(ValueError):
    pass


Validator = Callable[[Any], None]


def is_uuid(v: Any) -> bool:
    return isinstance(v, str) and bool(UUID_RE.match(v))


@lru_cache(maxsize=1)
def _timezones() -> frozenset[str]:
    return frozenset(available_timezones()) | {"UTC"}


# --- primitive validators -------------------------------------------------

def _str(v):
    if not isinstance(v, str):
        raise FieldError("must be a string")


def _bool(v):
    if not isinstance(v, bool):
        raise FieldError("must be a boolean")


def _int(v):
    if isinstance(v, bool) or not isinstance(v, int):
        raise FieldError("must be an integer")


def _uuid(v):
    if not is_uuid(v):
        raise FieldError("must be a lowercase hyphenated UUID")


def _colour(v):
    if not isinstance(v, str) or not HEX_COLOUR_RE.match(v):
        raise FieldError("must be a hex colour like #4a7bd0")


def _glyph(v):
    if v not in GLYPHS:
        raise FieldError(f"must be one of {' '.join(sorted(GLYPHS))}")


def _when(v):
    """A timed wall-clock value or an all-day date."""
    if not isinstance(v, str) or not (DATETIME_RE.match(v) or DATE_RE.match(v)):
        raise FieldError("must be YYYY-MM-DDTHH:MM:SS (timed) or YYYY-MM-DD (all-day)")


def _timezone(v):
    if not isinstance(v, str) or v not in _timezones():
        raise FieldError("must be an IANA timezone name")


def _reminder(v):
    if not isinstance(v, dict):
        raise FieldError("reminder must be an object")
    keys = set(v)
    if keys == {"minutes_before"}:
        _nonneg_int(v["minutes_before"])
    elif keys == {"days_before", "at"}:
        _nonneg_int(v["days_before"])
        if not isinstance(v["at"], str) or not HHMM_RE.match(v["at"]):
            raise FieldError("reminder 'at' must be HH:MM")
    else:
        raise FieldError(
            'reminder must be {"minutes_before": n} or {"days_before": n, "at": "HH:MM"}'
        )


def _nonneg_int(v):
    _int(v)
    if v < 0:
        raise FieldError("must be >= 0")


def _attendee(v):
    if not isinstance(v, dict) or not set(v) <= {"name", "email"} or not v:
        raise FieldError('attendee must be {"name", "email"}')
    for k, x in v.items():
        if x is not None and not isinstance(x, str):
            raise FieldError(f"attendee {k} must be a string or null")


def _list_of(item: Validator) -> Validator:
    def check(v):
        if not isinstance(v, list):
            raise FieldError("must be a list")
        for i, x in enumerate(v):
            try:
                item(x)
            except FieldError as e:
                raise FieldError(f"item {i}: {e}") from None

    return check


def _nullable(inner: Validator) -> Validator:
    def check(v):
        if v is not None:
            inner(v)

    return check


_reminders = _list_of(_reminder)

# --- the table ------------------------------------------------------------

ENTITIES: dict[str, dict[str, Validator]] = {
    "calendar": {
        "name": _str,
        "colour": _colour,
        "glyph": _glyph,
        "sort_order": _int,
        "default_reminders": _reminders,
    },
    "label": {
        "name": _str,
        "colour": _colour,
    },
    "event": {
        "calendar_id": _uuid,
        "title": _str,
        "description": _nullable(_str),
        "location": _nullable(_str),
        "all_day": _bool,
        "start": _when,
        "end": _when,
        "timezone": _nullable(_timezone),
        "rrule": _nullable(_str),
        "exdates": _list_of(_when),
        "label_ids": _list_of(_uuid),
        "attendees": _list_of(_attendee),
        "reminders": _reminders,
    },
    "override": {
        "event_id": _uuid,
        "recurrence_id": _when,
        "cancelled": _bool,
        # null means "inherit from the series"
        "title": _nullable(_str),
        "description": _nullable(_str),
        "location": _nullable(_str),
        "all_day": _nullable(_bool),
        "start": _nullable(_when),
        "end": _nullable(_when),
        "timezone": _nullable(_timezone),
        "calendar_id": _nullable(_uuid),
        "label_ids": _nullable(_list_of(_uuid)),
        "attendees": _nullable(_list_of(_attendee)),
        "reminders": _nullable(_reminders),
    },
}


def validate_fields(entity: str, fields: Any) -> None:
    """Raise FieldError describing the first problem, if any."""
    spec = ENTITIES[entity]
    if not isinstance(fields, dict):
        raise FieldError("'fields' must be an object")
    for name, value in fields.items():
        if name not in spec:
            raise FieldError(f"unknown field '{name}' for entity '{entity}'")
        try:
            spec[name](value)
        except FieldError as e:
            raise FieldError(f"field '{name}': {e}") from None
