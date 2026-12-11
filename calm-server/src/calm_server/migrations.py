"""Bring the database schema up to date, every time the server starts.

Why migrations at all: `create_all` (what the server used before) only creates
tables that are missing. It can never add a column, rename one or move data,
so the first schema change would have meant rebuilding Tower's database by hand.
Alembic keeps an ordered list of small scripts in `calm-server/alembic/versions/`
(0001, 0002, …), and one row in the table `alembic_version` saying which script
this database has reached. `upgrade head` runs every script after that one.

Three kinds of database arrive here:

1. Empty (a new install, every test): run all migrations from 0001.
2. Already migrated: run only the newer migrations, if any.
3. Built by the old `create_all`, so it has tables but no `alembic_version`
   (Tower's Postgres and the Mac's SQLite on the day migrations arrived).
   Migration 0001 creates each baseline table only if it's missing, so on
   such a database it creates nothing and Alembic just records "0001": the
   same as `alembic stamp 0001`. Its data is never touched. Later migrations
   then run as normal.

The migration scripts live outside the Python package, in `calm-server/alembic/`
(the Dockerfile copies that folder into the image next to `src/`).
"""

from __future__ import annotations

import logging

from alembic import command
from alembic.config import Config
from sqlalchemy import inspect
from sqlalchemy.engine import Engine

from .config import PROJECT_DIR

log = logging.getLogger("calm_server.migrations")

ALEMBIC_INI = PROJECT_DIR / "alembic.ini"
ALEMBIC_DIR = PROJECT_DIR / "alembic"
BASELINE = "0001"


def alembic_config() -> Config:
    """Alembic's settings, with absolute paths so the current directory doesn't matter."""
    cfg = Config(str(ALEMBIC_INI))
    cfg.set_main_option("script_location", str(ALEMBIC_DIR))
    return cfg


def upgrade_database(engine: Engine) -> None:
    """Run every migration this database hasn't had yet (`alembic upgrade head`)."""
    tables = set(inspect(engine).get_table_names())
    if tables and "alembic_version" not in tables:
        # Case 3 above. Worth a line in the log: it happens once per database.
        log.warning(
            "database has tables but no alembic_version (made before migrations): "
            "adopting it at baseline %s; existing tables are left as they are", BASELINE,
        )
    cfg = alembic_config()
    with engine.begin() as connection:
        # env.py sees this connection and uses it instead of opening its own.
        cfg.attributes["connection"] = connection
        command.upgrade(cfg, "head")
