"""How Alembic connects to the database and what it compares migrations with.

Alembic runs this file for every command. There are two ways in:

1. From the server (`calm_server.migrations.upgrade_database`), which already
   has an open connection and hands it over in `config.attributes["connection"]`.
   Then we use that connection and leave logging alone (the server owns it).
2. From the command line (`uv run alembic …`), where we read the database URL
   the same way the server does (CALM_DATABASE_URL, or calm-server/.env, or the
   default SQLite file) and set up logging from alembic.ini.

`target_metadata` is every table the Python code describes (Calendar's,
Time's and Notes'). `alembic revision --autogenerate` diffs it against the
real database to draft a migration; `alembic check` fails if they disagree.
"""

from __future__ import annotations

from logging.config import fileConfig

from alembic import context
from sqlalchemy import Connection

from calm_server.config import PROJECT_DIR, database_url_from_env
from calm_server.db import Base, make_engine
from calm_server.notes import models as _notes_models  # noqa: F401  (registers Notes' tables)
from calm_server.notes.db import Base as NotesBase
from calm_server.time import models as _time_models  # noqa: F401  (registers Time's tables)
from calm_server.time.db import Base as TimeBase

config = context.config
# A new app module adds its models import above and its Base.metadata here, or
# autogenerate won't see its tables (tests/test_migrations.py lists them too).
target_metadata = [Base.metadata, TimeBase.metadata, NotesBase.metadata]


def run_with(connection: Connection) -> None:
    context.configure(
        connection=connection,
        target_metadata=target_metadata,
        # SQLite can't ALTER most things in place. "Batch" mode makes Alembic
        # copy the table, change the copy and swap it in, so the same migration
        # works on the Mac's SQLite and on Tower's Postgres.
        render_as_batch=connection.dialect.name == "sqlite",
        compare_type=True,
    )
    with context.begin_transaction():
        context.run_migrations()


given = config.attributes.get("connection")
if given is not None:
    run_with(given)
else:
    if config.config_file_name is not None:
        fileConfig(config.config_file_name)
    from dotenv import load_dotenv

    load_dotenv(PROJECT_DIR / ".env", override=False)
    engine = make_engine(database_url_from_env())
    try:
        with engine.connect() as connection:
            run_with(connection)
    finally:
        engine.dispose()
