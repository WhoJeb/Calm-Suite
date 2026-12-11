"""Alembic migrations: what startup does to empty, current and pre-migration databases.

These run on SQLite by default, and on Postgres when CALM_TEST_DATABASE_URL
points at a throwaway one (see conftest.py), like every other test.
"""

from __future__ import annotations

from alembic import command
from alembic.autogenerate import compare_metadata
from alembic.runtime.migration import MigrationContext
from alembic.script import ScriptDirectory
from sqlalchemy import MetaData, inspect, select, text

from calm_server.db import Base, Counter, Device, init_db, make_engine, utcnow
from calm_server.migrations import BASELINE, alembic_config, upgrade_database
from calm_server.notes import models as _notes_models  # noqa: F401  (registers Notes' tables)
from calm_server.notes.db import Base as NotesBase
from calm_server.time import models as _time_models  # noqa: F401  (registers Time's tables)
from calm_server.time.db import Base as TimeBase
from tests.conftest import database_url_for_test

BASELINE_TABLES = {
    "applied_mutations", "counters", "devices", "history", "sync_rows",
    "clients", "entries", "favourites", "projects", "row_history", "settings",
    "sync_counter", "sync_mutations", "tags", "tasks",
}
# Added by 0002 (Calm Notes). Every one is prefixed `notes_` (spec decision "server table names").
NOTES_TABLES = {
    "notes_pages", "notes_placements", "notes_blocks", "notes_properties", "notes_views",
    "notes_favourites", "notes_assets", "notes_mutations", "notes_history", "notes_links",
    "notes_idempotency",
}
# Added by 0003 (page snapshots, issue #35).
NOTES_SNAPSHOT_TABLES = {"notes_page_snapshots"}


def schema_of(engine) -> dict:
    """Everything about the tables that matters: columns, keys and indexes."""
    insp = inspect(engine)
    out = {}
    for table in sorted(set(insp.get_table_names()) - {"alembic_version"}):
        out[table] = {
            "columns": [(c["name"], str(c["type"]), c["nullable"]) for c in insp.get_columns(table)],
            "pk": insp.get_pk_constraint(table)["constrained_columns"],
            "indexes": sorted((i["name"], tuple(i["column_names"]), bool(i["unique"]))
                              for i in insp.get_indexes(table)),
            "unique": sorted(tuple(u["column_names"]) for u in insp.get_unique_constraints(table)),
        }
    return out


def drop_everything(engine) -> None:
    md = MetaData()
    md.reflect(engine)
    md.drop_all(engine)


def version_of(engine) -> str | None:
    with engine.connect() as conn:
        return MigrationContext.configure(conn).get_current_revision()


def upgrade_to(engine, target: str) -> None:
    """`alembic upgrade <target>` on this engine."""
    cfg = alembic_config()
    with engine.begin() as conn:
        cfg.attributes["connection"] = conn
        command.upgrade(cfg, target)


def all_models_metadata() -> MetaData:
    """Calendar's, Time's and Notes' model tables in one MetaData, as env.py compares them."""
    md = MetaData()
    for t in (*Base.metadata.sorted_tables, *TimeBase.metadata.sorted_tables, *NotesBase.metadata.sorted_tables):
        t.to_metadata(md)
    return md


def head() -> str:
    return ScriptDirectory.from_config(alembic_config()).get_current_head()


def test_baseline_builds_exactly_what_create_all_built(tmp_path):
    """The issue's main promise: migration 0001 == the tables the old startup made."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        # What the server used to do on startup.
        Base.metadata.create_all(engine)
        TimeBase.metadata.create_all(engine)
        before = schema_of(engine)
        assert set(before) == BASELINE_TABLES
        drop_everything(engine)

        upgrade_to(engine, BASELINE)
        assert schema_of(engine) == before
        assert version_of(engine) == BASELINE
    finally:
        engine.dispose()


def test_startup_migrates_an_empty_database_to_head(tmp_path):
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        init_db(engine)
        assert version_of(engine) == head()
        assert BASELINE_TABLES | NOTES_TABLES | NOTES_SNAPSHOT_TABLES <= set(inspect(engine).get_table_names())
        # Running it again (every restart) changes nothing.
        init_db(engine)
        assert version_of(engine) == head()
    finally:
        engine.dispose()


def test_models_and_migrations_agree(tmp_path):
    """Like `alembic check`: fails if someone changes a model but forgets the migration."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        upgrade_database(engine)
        with engine.connect() as conn:
            ctx = MigrationContext.configure(conn, opts={"compare_type": True})
            diff = compare_metadata(ctx, all_models_metadata())
        assert diff == []
    finally:
        engine.dispose()


def test_pre_migration_database_is_adopted_not_rebuilt(tmp_path, caplog):
    """Tower's case: tables made by the old create_all, real data, no alembic_version."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        Base.metadata.create_all(engine)
        TimeBase.metadata.create_all(engine)
        with engine.begin() as conn:
            conn.execute(Device.__table__.insert().values(
                id="d1", name="Mac", platform="mac", token_hash="h" * 64, created_at=utcnow()))
            conn.execute(Counter.__table__.insert().values(name="change_seq", value=41))
        before = schema_of(engine)

        with caplog.at_level("WARNING", logger="calm_server.migrations"):
            init_db(engine)
        assert "no alembic_version" in caplog.text

        assert version_of(engine) == head()
        # Nothing rebuilt or altered; later migrations (0002 Notes, 0003 snapshots) only add their own tables.
        after = schema_of(engine)
        assert {t: after[t] for t in before} == before
        assert set(after) - set(before) == NOTES_TABLES | NOTES_SNAPSHOT_TABLES
        with engine.connect() as conn:
            assert conn.execute(select(Device.name)).scalars().all() == ["Mac"]
            assert conn.execute(select(Counter.value).where(Counter.name == "change_seq")).scalar_one() == 41
    finally:
        engine.dispose()


def test_pre_migration_database_from_before_calm_time_gets_its_time_tables(tmp_path):
    """A database made by an older server that only had Calendar tables."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        Base.metadata.create_all(engine)
        init_db(engine)
        assert BASELINE_TABLES <= set(inspect(engine).get_table_names())
        assert version_of(engine) == head()
    finally:
        engine.dispose()


def test_downgrade_to_nothing_and_back(tmp_path):
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        upgrade_database(engine)
        cfg = alembic_config()
        with engine.begin() as conn:
            cfg.attributes["connection"] = conn
            command.downgrade(cfg, "base")
        assert set(inspect(engine).get_table_names()) <= {"alembic_version"}
        upgrade_database(engine)
        with engine.connect() as conn:
            assert conn.execute(text("SELECT count(*) FROM devices")).scalar_one() == 0
    finally:
        engine.dispose()


def test_notes_migration_adds_its_tables_and_counter(tmp_path):
    """0002: the Notes tables exist, and so does the counter that numbers Notes changes."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        upgrade_to(engine, BASELINE)
        assert not NOTES_TABLES & set(inspect(engine).get_table_names())
        upgrade_to(engine, "0002")
        assert NOTES_TABLES <= set(inspect(engine).get_table_names())
        with engine.connect() as conn:
            value = conn.execute(select(Counter.value).where(Counter.name == "notes_change_seq")).scalar_one()
        assert value == 0
        # And back down: only the Notes tables and its counter go.
        cfg = alembic_config()
        with engine.begin() as conn:
            cfg.attributes["connection"] = conn
            command.downgrade(cfg, BASELINE)
        assert not NOTES_TABLES & set(inspect(engine).get_table_names())
        assert BASELINE_TABLES <= set(inspect(engine).get_table_names())
    finally:
        engine.dispose()


def test_snapshot_migration_adds_and_removes_only_its_table(tmp_path):
    """0003: `notes_page_snapshots` (with its page_id and created_at indexes) comes and goes on its own."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        upgrade_to(engine, "0002")
        assert not NOTES_SNAPSHOT_TABLES & set(inspect(engine).get_table_names())
        upgrade_to(engine, "0003")
        assert NOTES_SNAPSHOT_TABLES <= set(inspect(engine).get_table_names())
        indexed = {tuple(i["column_names"]) for i in inspect(engine).get_indexes("notes_page_snapshots")}
        assert {("page_id",), ("created_at",)} <= indexed
        cfg = alembic_config()
        with engine.begin() as conn:
            cfg.attributes["connection"] = conn
            command.downgrade(cfg, "0002")
        tables = set(inspect(engine).get_table_names())
        assert not NOTES_SNAPSHOT_TABLES & tables
        assert NOTES_TABLES <= tables
        assert version_of(engine) == "0002"
    finally:
        engine.dispose()


def test_notes_positions_sort_by_code_point_in_sql(tmp_path):
    """Spec decision: positions compare by code point ('Z' < 'a'), also in SQL on Postgres (COLLATE "C")."""
    engine = make_engine(database_url_for_test(tmp_path))
    try:
        upgrade_database(engine)
        with engine.begin() as conn:
            for i, key in enumerate(["a0", "Zz", "aA", "a9", "A00000000000000000000000001"]):
                conn.execute(text(
                    "INSERT INTO notes_favourites (id, page_id, position, version, created_at, updated_at, "
                    "change_seq, field_versions, field_devices) VALUES (:id, :page, :pos, 1, 'x', 'x', :seq, "
                    "'{}', '{}')"), {"id": f"00000000-0000-0000-0000-00000000000{i}", "page": "p", "pos": key,
                                    "seq": i + 1})
            ordered = conn.execute(text("SELECT position FROM notes_favourites ORDER BY position")).scalars().all()
        assert ordered == sorted(ordered) == ["A00000000000000000000000001", "Zz", "a0", "a9", "aA"]
    finally:
        engine.dispose()
