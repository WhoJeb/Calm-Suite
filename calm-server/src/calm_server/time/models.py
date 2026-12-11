"""Calm Time's tables.

Each class is one table. The `Mapped[...]` lines are the columns SQLAlchemy
creates; `__sync_fields__` tells the sync engine what each field may hold, so
it can reject bad data from any client before it reaches the database.

Field names match the spec exactly (spec section 2), because the same names
are used in the sync JSON, the Mac app's SQLite and its Rust/TypeScript code.

Money is integer cents. Durations are never stored: they are always computed
from `start_at`/`stop_at`, so they can never disagree with the timestamps.
"""

from __future__ import annotations

from typing import Any

from sqlalchemy import JSON, Boolean, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from calm_server.time.db import Base
from calm_server.time.sync import Field, SyncRow, register
from calm_server.time.timeutil import parse_iso

GLYPHS = ("●", "■", "▲", "◆", "○", "□")
SOURCES = ("mac_timer", "android_timer", "manual", "ada", "split", "api")
STOPPED_BY = ("user", "conflict", "idle")
SETTINGS_ID = "settings"


@register
class Client(SyncRow, Base):
    __tablename__ = "clients"
    name: Mapped[str] = mapped_column(Text, default="")
    rate_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    archived: Mapped[bool] = mapped_column(Boolean, default=False)

    __sync_fields__ = {
        "name": Field("text", default=""),
        "rate_cents": Field("int", nullable=True),
        "archived": Field("bool", default=False),
    }
    __sync_required__ = ("name",)


@register
class Project(SyncRow, Base):
    __tablename__ = "projects"
    name: Mapped[str] = mapped_column(Text, default="")
    glyph: Mapped[str] = mapped_column(String(8), default="●")
    colour: Mapped[str] = mapped_column(String(16), default="#7A8B6F")
    client_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    billable_default: Mapped[bool] = mapped_column(Boolean, default=False)
    fee_type: Mapped[str] = mapped_column(String(16), default="hourly")
    rate_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    fixed_fee_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    estimate_minutes: Mapped[int | None] = mapped_column(Integer, nullable=True)
    active: Mapped[bool] = mapped_column(Boolean, default=True)

    __sync_fields__ = {
        "name": Field("text", default=""),
        "glyph": Field("choice", default="●", choices=GLYPHS),
        "colour": Field("colour", default="#7A8B6F"),
        "client_id": Field("ref", nullable=True),
        "billable_default": Field("bool", default=False),
        "fee_type": Field("choice", default="hourly", choices=("hourly", "fixed")),
        "rate_cents": Field("int", nullable=True),
        "fixed_fee_cents": Field("int", nullable=True),
        "estimate_minutes": Field("int", nullable=True),
        "active": Field("bool", default=True),
    }
    __sync_required__ = ("name",)


@register
class Task(SyncRow, Base):
    __tablename__ = "tasks"
    project_id: Mapped[str] = mapped_column(String(64), index=True)
    name: Mapped[str] = mapped_column(Text, default="")
    rate_cents: Mapped[int | None] = mapped_column(Integer, nullable=True)
    estimate_minutes: Mapped[int | None] = mapped_column(Integer, nullable=True)
    done: Mapped[bool] = mapped_column(Boolean, default=False)

    __sync_fields__ = {
        "project_id": Field("ref"),
        "name": Field("text", default=""),
        "rate_cents": Field("int", nullable=True),
        "estimate_minutes": Field("int", nullable=True),
        "done": Field("bool", default=False),
    }
    __sync_required__ = ("project_id", "name")


@register
class Tag(SyncRow, Base):
    __tablename__ = "tags"
    name: Mapped[str] = mapped_column(Text, default="")
    colour: Mapped[str | None] = mapped_column(String(16), nullable=True)

    __sync_fields__ = {
        "name": Field("text", default=""),
        "colour": Field("colour", nullable=True),
    }
    __sync_required__ = ("name",)


@register
class Entry(SyncRow, Base):
    __tablename__ = "entries"
    start_at: Mapped[str] = mapped_column(String(32), index=True)
    stop_at: Mapped[str | None] = mapped_column(String(32), nullable=True, index=True)
    timezone: Mapped[str] = mapped_column(String(64), default="UTC")
    description: Mapped[str] = mapped_column(Text, default="")
    project_id: Mapped[str | None] = mapped_column(String(64), nullable=True, index=True)
    task_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    tag_ids: Mapped[list] = mapped_column(JSON, default=list)
    billable: Mapped[bool] = mapped_column(Boolean, default=False)
    rate_cents_snapshot: Mapped[int | None] = mapped_column(Integer, nullable=True)
    source: Mapped[str] = mapped_column(String(16), default="api")
    device_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    stopped_by: Mapped[str | None] = mapped_column(String(16), nullable=True)

    __sync_fields__ = {
        "start_at": Field("instant"),
        "stop_at": Field("instant", nullable=True),
        "timezone": Field("timezone", default="UTC"),
        "description": Field("text", default=""),
        "project_id": Field("ref", nullable=True),
        "task_id": Field("ref", nullable=True),
        "tag_ids": Field("ids", default=[]),
        "billable": Field("bool", default=False),
        "rate_cents_snapshot": Field("int", nullable=True),
        "source": Field("choice", default="api", choices=SOURCES),
        "device_id": Field("text", nullable=True),
        "stopped_by": Field("choice", nullable=True, choices=STOPPED_BY),
    }
    __sync_required__ = ("start_at",)

    @classmethod
    def sync_validate(cls, row: dict[str, Any]) -> str | None:
        # R2: the stop time is the device's, but it can't be before the start.
        if row.get("stop_at") and parse_iso(row["stop_at"]) < parse_iso(row["start_at"]):
            return "stop_at is before start_at"
        return None


@register
class Favourite(SyncRow, Base):
    __tablename__ = "favourites"
    description: Mapped[str] = mapped_column(Text, default="")
    project_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    task_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    tag_ids: Mapped[list] = mapped_column(JSON, default=list)
    billable: Mapped[bool] = mapped_column(Boolean, default=False)
    sort_order: Mapped[int] = mapped_column(Integer, default=0)

    __sync_fields__ = {
        "description": Field("text", default=""),
        "project_id": Field("ref", nullable=True),
        "task_id": Field("ref", nullable=True),
        "tag_ids": Field("ids", default=[]),
        "billable": Field("bool", default=False),
        "sort_order": Field("int", default=0),
    }


@register
class Settings(SyncRow, Base):
    """A single row with id "settings". It syncs like any other row."""

    __tablename__ = "settings"
    currency: Mapped[str] = mapped_column(String(8), default="AUD")
    default_rate_cents: Mapped[int] = mapped_column(Integer, default=10000)
    week_start: Mapped[int] = mapped_column(Integer, default=1)
    home_timezone: Mapped[str] = mapped_column(String(64), default="Australia/Sydney")
    idle_minutes: Mapped[int] = mapped_column(Integer, default=5)
    rounding_minutes: Mapped[int] = mapped_column(Integer, default=0)
    long_timer_hours: Mapped[int] = mapped_column(Integer, default=3)
    daily_goal_minutes: Mapped[int] = mapped_column(Integer, default=480)
    weekly_goal_minutes: Mapped[int] = mapped_column(Integer, default=2400)

    __sync_fields__ = {
        "currency": Field("text", default="AUD"),
        "default_rate_cents": Field("int", default=10000),
        "week_start": Field("int", default=1),
        "home_timezone": Field("timezone", default="Australia/Sydney"),
        "idle_minutes": Field("int", default=5),
        "rounding_minutes": Field("int", default=0),
        "long_timer_hours": Field("int", default=3),
        "daily_goal_minutes": Field("int", default=480),
        "weekly_goal_minutes": Field("int", default=2400),
    }

    @classmethod
    def sync_validate(cls, row: dict[str, Any]) -> str | None:
        if row.get("id") != SETTINGS_ID:
            return 'the settings row must have id "settings"'
        if not 0 <= row.get("week_start", 1) <= 7:
            return "week_start must be 1 (Monday) to 7 (Sunday)"
        if row.get("rounding_minutes", 0) < 0:
            return "rounding_minutes must be 0 or more"
        return None
