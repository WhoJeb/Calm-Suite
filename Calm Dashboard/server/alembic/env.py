"""How Alembic connects (from the server's open connection, or from the command line)."""

from __future__ import annotations

from logging.config import fileConfig

from alembic import context
from sqlalchemy import Connection

from calm_dashboard.config import PROJECT_DIR, database_url_from_env
from calm_dashboard.db import Base, make_engine

config = context.config
target_metadata = Base.metadata


def run_with(connection: Connection) -> None:
    context.configure(
        connection=connection,
        target_metadata=target_metadata,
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
