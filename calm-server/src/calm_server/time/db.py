"""Calm Time's tables share the server's database engine.

Calm Time's table classes inherit from this module's `Base`. `bind(engine)` is
called once by `calm_server.main.create_app` with the same engine the Calendar
uses, so both apps live in one database (SQLite on the Mac, Postgres on Tower).
`create_all` only creates missing tables; it never alters existing ones.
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
    """Point Calm Time at the server's engine and create any missing tables."""
    global _sessions
    Base.metadata.create_all(engine)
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
