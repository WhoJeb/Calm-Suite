"""Bring the dashboard's database up to date every time it starts (`alembic upgrade head`).

Same pattern as calm-server: the migration scripts live in `server/alembic/`
(outside the package; the Dockerfile copies that folder next to `src/`), and
the table `alembic_version` records which one this database has reached.
"""

from __future__ import annotations

from alembic import command
from alembic.config import Config
from sqlalchemy.engine import Engine

from .config import PROJECT_DIR

ALEMBIC_INI = PROJECT_DIR / "alembic.ini"
ALEMBIC_DIR = PROJECT_DIR / "alembic"


def alembic_config() -> Config:
    cfg = Config(str(ALEMBIC_INI))
    cfg.set_main_option("script_location", str(ALEMBIC_DIR))
    return cfg


def upgrade_database(engine: Engine) -> None:
    cfg = alembic_config()
    with engine.begin() as connection:
        cfg.attributes["connection"] = connection
        command.upgrade(cfg, "head")
