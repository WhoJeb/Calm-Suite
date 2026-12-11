"""Database tables (SQLAlchemy 2.x). Portable between SQLite and Postgres."""

from __future__ import annotations

from datetime import datetime, timezone

from sqlalchemy import (
    JSON,
    BigInteger,
    DateTime,
    Integer,
    String,
    create_engine,
    event,
    select,
)
from sqlalchemy.engine import Engine
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, sessionmaker


def utcnow() -> datetime:
    """Current UTC time as a naive datetime (all stored times are UTC)."""
    return datetime.now(timezone.utc).replace(tzinfo=None)


def fmt_ts(dt: datetime | None) -> str | None:
    """Metadata timestamp format from the protocol: YYYY-MM-DDTHH:MM:SS.ffffffZ."""
    if dt is None:
        return None
    return dt.strftime("%Y-%m-%dT%H:%M:%S.%fZ")


class Base(DeclarativeBase):
    pass


class Row(Base):
    """One synced row of any entity. Field data lives in `data` as JSON."""

    __tablename__ = "sync_rows"

    entity: Mapped[str] = mapped_column(String(32), primary_key=True)
    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    data: Mapped[dict] = mapped_column(JSON, nullable=False, default=dict)
    version: Mapped[int] = mapped_column(Integer, nullable=False)
    field_versions: Mapped[dict] = mapped_column(JSON, nullable=False, default=dict)
    # field -> device_id that last changed it (so a device never conflicts with itself)
    field_devices: Mapped[dict] = mapped_column(JSON, nullable=False, default=dict)
    created_at: Mapped[datetime] = mapped_column(DateTime, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime, nullable=False)
    deleted_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    change_seq: Mapped[int] = mapped_column(BigInteger, nullable=False, unique=True, index=True)


class Counter(Base):
    """Named counters. 'change_seq' is bumped inside every write transaction.

    Updating this single row takes a row lock (Postgres) / the write lock (SQLite),
    so writers are serialised and change_seq commit order == numeric order. That is
    what makes `pull?since=N` safe: no row can later appear with a smaller seq.
    """

    __tablename__ = "counters"

    name: Mapped[str] = mapped_column(String(32), primary_key=True)
    value: Mapped[int] = mapped_column(BigInteger, nullable=False, default=0)


class Device(Base):
    __tablename__ = "devices"

    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    name: Mapped[str] = mapped_column(String(200), nullable=False)
    platform: Mapped[str] = mapped_column(String(16), nullable=False)
    token_hash: Mapped[str] = mapped_column(String(64), nullable=False, unique=True, index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, nullable=False)
    last_seen_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)


class AppliedMutation(Base):
    __tablename__ = "applied_mutations"

    mutation_id: Mapped[str] = mapped_column(String(64), primary_key=True)
    device_id: Mapped[str] = mapped_column(String(36), nullable=False)
    applied_at: Mapped[datetime] = mapped_column(DateTime, nullable=False, index=True)
    status: Mapped[str] = mapped_column(String(20), nullable=False)
    entity: Mapped[str] = mapped_column(String(32), nullable=False)
    row_id: Mapped[str] = mapped_column(String(36), nullable=False)


class History(Base):
    """A field value that lost a conflict (another device changed it since base_version)."""

    __tablename__ = "history"

    pk: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    entity: Mapped[str] = mapped_column(String(32), nullable=False, index=True)
    row_id: Mapped[str] = mapped_column(String(36), nullable=False, index=True)
    field: Mapped[str] = mapped_column(String(64), nullable=False)
    losing_value: Mapped[object] = mapped_column(JSON, nullable=True)
    losing_version: Mapped[int] = mapped_column(Integer, nullable=False)
    winning_version: Mapped[int] = mapped_column(Integer, nullable=False)
    device_id: Mapped[str] = mapped_column(String(36), nullable=False)  # winner (pushing device)
    losing_device_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    mutation_id: Mapped[str] = mapped_column(String(64), nullable=False)
    at: Mapped[datetime] = mapped_column(DateTime, nullable=False)


CHANGE_SEQ = "change_seq"


def make_engine(url: str) -> Engine:
    kwargs: dict = {"future": True}
    if url.startswith("sqlite"):
        kwargs["connect_args"] = {"check_same_thread": False, "timeout": 30}
    engine = create_engine(url, **kwargs)
    if url.startswith("sqlite"):

        @event.listens_for(engine, "connect")
        def _sqlite_pragmas(dbapi_conn, _record):  # pragma: no cover - trivial
            cur = dbapi_conn.cursor()
            cur.execute("PRAGMA journal_mode=WAL")
            cur.execute("PRAGMA foreign_keys=ON")
            cur.close()

    return engine


def init_db(engine: Engine) -> sessionmaker:
    """Migrate the schema to the newest version and make sure the change counter row exists.

    The schema now comes from Alembic migrations (calm-server/alembic/), not from
    `create_all`, so every table of every app (Calendar, Time, later Notes) is
    created or changed here, in one place. See `calm_server.migrations`.
    """
    from .migrations import upgrade_database  # imported here: keeps `import db` light

    upgrade_database(engine)
    Session = sessionmaker(engine, expire_on_commit=False)
    with Session.begin() as s:
        if s.get(Counter, CHANGE_SEQ) is None:
            s.add(Counter(name=CHANGE_SEQ, value=0))
    return Session


def current_seq(session) -> int:
    return session.execute(select(Counter.value).where(Counter.name == CHANGE_SEQ)).scalar_one()
