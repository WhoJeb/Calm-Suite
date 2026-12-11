"""The dashboard's own tables (spec §7). SQLAlchemy 2, portable between SQLite and Postgres.

The dashboard never opens calm-server's database; these tables only hold what
the dashboard itself owns: the last good upstream responses, its settings,
the commitments and the long-timer acknowledgements.
"""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Any

from sqlalchemy import JSON, Boolean, DateTime, Integer, String, Text, create_engine, event
from sqlalchemy.engine import Engine
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, sessionmaker

SETTINGS_ID = "settings"
SOURCES = ("time", "calendar", "notes", "screen")
DEFAULT_SOURCES_ENABLED = {"time": True, "calendar": True, "notes": True, "screen": False}


def utcnow() -> datetime:
    return datetime.now(UTC)


def as_utc(dt: datetime | None) -> datetime | None:
    """SQLite hands timestamps back without a zone; every stored time is UTC."""
    if dt is None:
        return None
    return dt.replace(tzinfo=UTC) if dt.tzinfo is None else dt.astimezone(UTC)


class Base(DeclarativeBase):
    pass


class PanelCache(Base):
    """The last good raw upstream payload per source (spec §4)."""

    __tablename__ = "panel_cache"

    source: Mapped[str] = mapped_column(String(32), primary_key=True)
    payload: Mapped[Any] = mapped_column(JSON, nullable=False)
    fetched_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)


class DashboardSettings(Base):
    """A single row with id "settings"."""

    __tablename__ = "settings"

    id: Mapped[str] = mapped_column(String(16), primary_key=True, default=SETTINGS_ID)
    rollover_hour: Mapped[int] = mapped_column(Integer, nullable=False, default=6)
    gap_min_minutes: Mapped[int] = mapped_column(Integer, nullable=False, default=15)
    tz_override: Mapped[str | None] = mapped_column(Text, nullable=True)
    sources_enabled: Mapped[dict] = mapped_column(JSON, nullable=False, default=lambda: dict(DEFAULT_SOURCES_ENABLED))
    links: Mapped[dict] = mapped_column(JSON, nullable=False, default=dict)
    notes_link_scheme: Mapped[str | None] = mapped_column(Text, nullable=True)


class Commitment(Base):
    __tablename__ = "commitments"

    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    name: Mapped[str] = mapped_column(Text, nullable=False)
    project_id: Mapped[str] = mapped_column(Text, nullable=False)
    period: Mapped[str] = mapped_column(String(8), nullable=False)  # day | week
    target_minutes: Mapped[int] = mapped_column(Integer, nullable=False)
    plan_prefix: Mapped[str | None] = mapped_column(Text, nullable=True)
    sort: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    active: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)


class FlagAck(Base):
    """A long timer the user has looked at. Valid only while the entry's updated_at is unchanged."""

    __tablename__ = "flag_acks"

    entry_id: Mapped[str] = mapped_column(String(64), primary_key=True)
    entry_updated_at: Mapped[str] = mapped_column(Text, nullable=False)
    acked_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)


def make_engine(url: str) -> Engine:
    kwargs: dict = {}
    if url.startswith("sqlite"):
        kwargs["connect_args"] = {"check_same_thread": False, "timeout": 30}
    engine = create_engine(url, **kwargs)
    if url.startswith("sqlite"):

        @event.listens_for(engine, "connect")
        def _sqlite_pragmas(dbapi_conn, _record):  # pragma: no cover - trivial
            cur = dbapi_conn.cursor()
            cur.execute("PRAGMA journal_mode=WAL")
            cur.close()

    return engine


def init_db(engine: Engine) -> sessionmaker:
    """Migrate to the newest schema (Alembic, on every start) and return a session factory."""
    from .migrations import upgrade_database

    upgrade_database(engine)
    return sessionmaker(engine, expire_on_commit=False)
