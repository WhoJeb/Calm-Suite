"""The dashboard's settings row and commitments: reading, validating, writing (spec §7, §9).

Validation errors are `ApiError("invalid", ...)`, which the app answers as
`{"error": {"kind": "invalid", "message": ...}}` with status 400.
"""

from __future__ import annotations

import uuid
from typing import Any

from sqlalchemy.orm import Session

from .db import DEFAULT_SOURCES_ENABLED, SETTINGS_ID, SOURCES, Commitment, DashboardSettings, utcnow
from .shift import is_timezone

LINK_KEYS = ("time", "calendar", "notes")


class ApiError(Exception):
    STATUS = {"invalid": 400, "not_found": 404, "unavailable": 502, "server": 500}

    def __init__(self, kind: str, message: str):
        super().__init__(message)
        self.kind, self.message = kind, message

    @property
    def status(self) -> int:
        return self.STATUS.get(self.kind, 400)


# --------------------------------------------------------------------------
# Settings
# --------------------------------------------------------------------------


def ensure_settings(session: Session) -> DashboardSettings:
    row = session.get(DashboardSettings, SETTINGS_ID)
    if row is None:
        row = DashboardSettings(id=SETTINGS_ID, rollover_hour=6, gap_min_minutes=15, tz_override=None,
                                sources_enabled=dict(DEFAULT_SOURCES_ENABLED), links={}, notes_link_scheme=None)
        session.add(row)
        session.flush()
    return row


def settings_dict(row: DashboardSettings | None) -> dict[str, Any]:
    if row is None:
        return {"rollover_hour": 6, "gap_min_minutes": 15, "tz_override": None,
                "sources_enabled": dict(DEFAULT_SOURCES_ENABLED),
                "links": {k: None for k in LINK_KEYS}, "notes_link_scheme": None}
    links = row.links or {}
    return {
        "rollover_hour": row.rollover_hour,
        "gap_min_minutes": row.gap_min_minutes,
        "tz_override": row.tz_override,
        "sources_enabled": {**DEFAULT_SOURCES_ENABLED, **(row.sources_enabled or {})},
        "links": {k: links.get(k) for k in LINK_KEYS},
        "notes_link_scheme": row.notes_link_scheme,
    }


def load_settings(session: Session) -> dict[str, Any]:
    """Read-only: defaults when the row doesn't exist yet."""
    return settings_dict(session.get(DashboardSettings, SETTINGS_ID))


def _int_in(body: dict, key: str, lo: int, hi: int) -> int:
    value = body[key]
    if isinstance(value, bool) or not isinstance(value, int) or not lo <= value <= hi:
        raise ApiError("invalid", f"{key} must be a whole number from {lo} to {hi}")
    return value


def _optional_text(body: dict, key: str) -> str | None:
    value = body[key]
    if value is None:
        return None
    if not isinstance(value, str):
        raise ApiError("invalid", f"{key} must be text or null")
    return value.strip() or None


def update_settings(session: Session, body: Any) -> dict[str, Any]:
    """Partial update: only the keys given change."""
    if not isinstance(body, dict):
        raise ApiError("invalid", "body must be a JSON object")
    known = {"rollover_hour", "gap_min_minutes", "tz_override", "sources_enabled", "links", "notes_link_scheme"}
    unknown = sorted(set(body) - known)
    if unknown:
        raise ApiError("invalid", f"unknown setting: {', '.join(unknown)}")
    row = ensure_settings(session)
    if "rollover_hour" in body:
        row.rollover_hour = _int_in(body, "rollover_hour", 0, 12)
    if "gap_min_minutes" in body:
        row.gap_min_minutes = _int_in(body, "gap_min_minutes", 5, 120)
    if "tz_override" in body:
        tz = _optional_text(body, "tz_override")
        if tz is not None and not is_timezone(tz):
            raise ApiError("invalid", f"unknown time zone: {tz!r}")
        row.tz_override = tz
    if "sources_enabled" in body:
        value = body["sources_enabled"]
        if not isinstance(value, dict) or any(k not in SOURCES or not isinstance(v, bool) for k, v in value.items()):
            raise ApiError("invalid", f"sources_enabled must map {', '.join(SOURCES)} to true/false")
        row.sources_enabled = {**DEFAULT_SOURCES_ENABLED, **(row.sources_enabled or {}), **value}
    if "links" in body:
        value = body["links"]
        if not isinstance(value, dict) or any(
            k not in LINK_KEYS or not (v is None or isinstance(v, str)) for k, v in value.items()
        ):
            raise ApiError("invalid", "links must map time, calendar, notes to a URL or null")
        merged = {**(row.links or {}), **{k: (v.strip() or None) if isinstance(v, str) else None
                                          for k, v in value.items()}}
        row.links = {k: v for k, v in merged.items() if v}
    if "notes_link_scheme" in body:
        row.notes_link_scheme = _optional_text(body, "notes_link_scheme")
    session.flush()
    return settings_dict(row)


# --------------------------------------------------------------------------
# Commitments
# --------------------------------------------------------------------------


def commitment_dict(c: Commitment) -> dict[str, Any]:
    return {
        "id": c.id, "name": c.name, "project_id": c.project_id, "period": c.period,
        "target_minutes": c.target_minutes, "plan_prefix": c.plan_prefix, "sort": c.sort, "active": c.active,
    }


def _commitment_fields(body: Any, *, partial: bool) -> dict[str, Any]:
    if not isinstance(body, dict):
        raise ApiError("invalid", "body must be a JSON object")
    allowed = {"name", "project_id", "period", "target_minutes", "plan_prefix", "sort", "active"}
    unknown = sorted(set(body) - allowed)
    if unknown:
        raise ApiError("invalid", f"unknown field: {', '.join(unknown)}")
    if not partial:
        missing = [k for k in ("name", "project_id", "period", "target_minutes") if k not in body]
        if missing:
            raise ApiError("invalid", f"missing: {', '.join(missing)}")
    out: dict[str, Any] = {}
    for key in ("name", "project_id"):
        if key in body:
            value = body[key]
            if not isinstance(value, str) or not value.strip():
                raise ApiError("invalid", f"{key} must be non-empty text")
            out[key] = value.strip()
    if "period" in body:
        if body["period"] not in ("day", "week"):
            raise ApiError("invalid", "period must be day or week")
        out["period"] = body["period"]
    if "target_minutes" in body:
        out["target_minutes"] = _int_in(body, "target_minutes", 1, 7 * 24 * 60)
    if "plan_prefix" in body:
        out["plan_prefix"] = _optional_text(body, "plan_prefix")
    if "sort" in body:
        value = body["sort"]
        if isinstance(value, bool) or not isinstance(value, int):
            raise ApiError("invalid", "sort must be a whole number")
        out["sort"] = value
    if "active" in body:
        if not isinstance(body["active"], bool):
            raise ApiError("invalid", "active must be true or false")
        out["active"] = body["active"]
    return out


def create_commitment(session: Session, body: Any) -> Commitment:
    fields = _commitment_fields(body, partial=False)
    fields.setdefault("plan_prefix", None)
    fields.setdefault("active", True)
    if "sort" not in fields:
        existing = [c.sort for c in session.query(Commitment).all()]
        fields["sort"] = max(existing, default=-1) + 1
    row = Commitment(id=str(uuid.uuid4()), created_at=utcnow(), **fields)
    session.add(row)
    session.flush()
    return row


def get_commitment(session: Session, commitment_id: str) -> Commitment:
    row = session.get(Commitment, commitment_id)
    if row is None:
        raise ApiError("not_found", f"no commitment with id {commitment_id}")
    return row


def update_commitment(session: Session, commitment_id: str, body: Any) -> Commitment:
    row = get_commitment(session, commitment_id)
    for key, value in _commitment_fields(body, partial=True).items():
        setattr(row, key, value)
    session.flush()
    return row
