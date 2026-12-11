"""Calm Time's tables share the server's database engine.

Calm Time's table classes inherit from this module's `Base`. `bind(engine)` is
called once by `calm_server.main.create_app` with the same engine the Calendar
uses, so both apps live in one database (SQLite on the Mac, Postgres on Tower).
The tables themselves are made by the Alembic migrations that
`calm_server.db.init_db` runs first (calm-server/alembic/); `bind` only
connects sessions to them.
"""

from __future__ import annotations

from collections.abc import Iterator
from contextlib import contextmanager

from sqlalchemy import Engine
from sqlalchemy.orm import DeclarativeBase, Session, sessionmaker


class Base(DeclarativeBase):
    """Every Calm Time table class inherits from this."""


_sessions: sessionmaker[Session] | None = None


def bind(engine: Engine) -> None:
    """Point Calm Time at the server's engine (call `init_db(engine)` first: it makes the tables)."""
    global _sessions
    _sessions = sessionmaker(bind=engine, expire_on_commit=False)


def new_session() -> Session:
    if _sessions is None:
        raise RuntimeError("calm_server.time.db.bind(engine) was not called")
    return _sessions()


@contextmanager
def session_scope() -> Iterator[Session]:
    """`with session_scope() as s:` -> a session that is always closed."""
    session = new_session()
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
