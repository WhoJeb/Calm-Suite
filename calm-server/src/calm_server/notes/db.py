"""Calm Notes' tables share the server's database engine (like Calm Time's).

Notes' table classes inherit from this module's `Base`, so Alembic (env.py) and
the migration tests can list them separately from Calendar's and Time's.
`bind(engine)` is called once by `calm_server.main.create_app` with the same
engine everything else uses. The tables themselves come from the Alembic
migrations (`0002_notes`, `0003_notes_page_snapshots`), which `calm_server.db.init_db` runs first.
"""

from __future__ import annotations

from collections.abc import Iterator
from contextlib import contextmanager

from sqlalchemy import Engine
from sqlalchemy.orm import DeclarativeBase, Session, sessionmaker


class Base(DeclarativeBase):
    """Every Calm Notes table class inherits from this."""


_sessions: sessionmaker[Session] | None = None
_broker = None  # calm_server.events.Broker for /v1/notes/sync/stream


def bind(engine: Engine, broker=None) -> None:
    """Point Calm Notes at the server's engine (`init_db(engine)` must have run: it makes the tables).

    `broker` is the pub/sub behind `/v1/notes/sync/stream`: every write path
    (sync push, REST, MCP) announces new changes through it.
    """
    global _sessions, _broker
    _sessions = sessionmaker(bind=engine, expire_on_commit=False)
    _broker = broker


def announce(change_seq: int | None) -> None:
    """Tell open Notes streams there is something new to pull (no-op if nothing changed)."""
    if change_seq is not None and _broker is not None:
        _broker.publish(str(change_seq))


def session_factory() -> sessionmaker[Session]:
    if _sessions is None:
        raise RuntimeError("calm_server.notes.db.bind(engine) was not called")
    return _sessions


@contextmanager
def session_scope() -> Iterator[Session]:
    """`with session_scope() as s:` -> a session that is always closed (and rolled back on error)."""
    session = session_factory()()
    try:
        yield session
    except Exception:
        session.rollback()
        raise
    finally:
        session.close()


def get_session() -> Iterator[Session]:
    """FastAPI dependency: one session per request."""
    with session_scope() as session:
        yield session
