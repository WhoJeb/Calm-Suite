"""Copy a whole calm-server database to another one (e.g. the Mac's SQLite to Tower's Postgres).

`export_db` reads every known table (Calendar and Calm Time) inside one read
transaction, so the copy is a consistent snapshot even while the server runs.
`import_db` writes it in one transaction. Everything is copied as-is (device
token hashes, change counters, mutation ids), so devices keep their tokens and
sync cursors and only need the new server address.
"""

from __future__ import annotations

from datetime import datetime
from typing import Any

from sqlalchemy import DateTime, Integer, MetaData, delete, func, inspect, insert, select, text
from sqlalchemy.engine import Engine

from .db import Base
from .time.db import Base as TimeBase

FORMAT = 1
# Tables whose rows mean "this server is already in use".
IN_USE_TABLES = ("devices", "sync_rows", "entries")


def _tables():
    md = MetaData()
    for t in (*Base.metadata.sorted_tables, *TimeBase.metadata.sorted_tables):
        t.to_metadata(md)
    return md.sorted_tables


def export_db(engine: Engine) -> dict[str, Any]:
    present = set(inspect(engine).get_table_names())
    out: dict[str, list[dict]] = {}
    with engine.connect() as conn, conn.begin():
        for table in _tables():
            if table.name not in present:
                continue
            rows = conn.execute(select(table)).mappings().all()
            out[table.name] = [
                {k: (v.isoformat() if isinstance(v, datetime) else v) for k, v in row.items()}
                for row in rows
            ]
    return {"format": FORMAT, "tables": out}


class ImportRefused(RuntimeError):
    pass


def import_db(engine: Engine, data: dict[str, Any], replace: bool = False) -> dict[str, int]:
    """Write an export into `engine` (tables must exist). Returns rows per table.

    Refuses to touch a database that is already in use unless `replace` is set;
    then every table present in the export is emptied first. Tables missing
    from the export (e.g. Calm Time's, from an older server) are left alone.
    """
    if data.get("format") != FORMAT:
        raise ImportRefused(f"unknown export format {data.get('format')!r}")
    tables = {t.name: t for t in _tables()}
    incoming: dict[str, list[dict]] = data["tables"]
    unknown = set(incoming) - set(tables)
    if unknown:
        raise ImportRefused(f"export has unknown tables: {', '.join(sorted(unknown))}")

    counts: dict[str, int] = {}
    with engine.begin() as conn:
        if not replace:
            busy = [n for n in IN_USE_TABLES
                    if conn.execute(select(func.count()).select_from(tables[n])).scalar_one()]
            if busy:
                raise ImportRefused(
                    f"target already has data in {', '.join(busy)}; use --replace to overwrite it")
        for name in reversed([t.name for t in _tables()]):
            if name in incoming:
                conn.execute(delete(tables[name]))
        for table in _tables():
            rows = incoming.get(table.name)
            if rows is None:
                continue
            dt_cols = [c.name for c in table.columns if isinstance(c.type, DateTime)]
            fixed = [
                {**r, **{c: datetime.fromisoformat(r[c]) for c in dt_cols if r.get(c) is not None}}
                for r in rows
            ]
            if fixed:
                conn.execute(insert(table), fixed)
            counts[table.name] = len(fixed)
        if engine.dialect.name == "postgresql":
            # Explicit ids were inserted: move serial sequences past them.
            for table in _tables():
                pk = list(table.primary_key.columns)
                if table.name in incoming and len(pk) == 1 and isinstance(pk[0].type, Integer):
                    conn.execute(text(
                        f"SELECT setval(pg_get_serial_sequence('{table.name}', '{pk[0].name}'), "
                        f"COALESCE(MAX({pk[0].name}), 1), MAX({pk[0].name}) IS NOT NULL) FROM {table.name}"
                    ))
    return counts
