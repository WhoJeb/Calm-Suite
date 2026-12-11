"""Push and pull: the heart of the sync protocol (docs/sync-protocol.md)."""

from __future__ import annotations

from datetime import timedelta
from typing import Any

from sqlalchemy import delete, select, update
from sqlalchemy.orm import Session, sessionmaker

from .db import (
    CHANGE_SEQ,
    AppliedMutation,
    Counter,
    History,
    Row,
    fmt_ts,
    utcnow,
)
from .schema import ENTITIES, FieldError, is_uuid, validate_fields

APPLIED = "applied"
MERGED = "merged"
DUPLICATE = "duplicate"
IGNORED_DELETED = "ignored_deleted"
REJECTED = "rejected"


class InvalidCursor(ValueError):
    pass


def row_to_json(row: Row) -> dict[str, Any]:
    """The full server row: metadata plus every field of the entity.

    Fields never set are returned as null so a client can always replace its
    local row with this one.
    """
    out: dict[str, Any] = {name: row.data.get(name) for name in ENTITIES[row.entity]}
    out.update(
        id=row.id,
        version=row.version,
        created_at=fmt_ts(row.created_at),
        updated_at=fmt_ts(row.updated_at),
        deleted_at=fmt_ts(row.deleted_at),
    )
    return out


def _lock_writes(s: Session) -> None:
    """Take the global write lock by touching the counter row (see db.Counter)."""
    s.execute(update(Counter).where(Counter.name == CHANGE_SEQ).values(value=Counter.value))


def _next_seq(s: Session) -> int:
    return s.execute(
        update(Counter)
        .where(Counter.name == CHANGE_SEQ)
        .values(value=Counter.value + 1)
        .returning(Counter.value)
    ).scalar_one()


def _check_mutation(m: Any) -> str | None:
    """Return an error message if the mutation is malformed, else None."""
    if not isinstance(m, dict):
        return "mutation must be an object"
    mid = m.get("mutation_id")
    if not isinstance(mid, str) or not mid or len(mid) > 64:
        return "mutation_id must be a non-empty string (a UUID)"
    entity = m.get("entity")
    if entity not in ENTITIES:
        return f"unknown entity {entity!r}"
    if not is_uuid(m.get("id")):
        return "id must be a lowercase hyphenated UUID"
    op = m.get("op")
    if op not in ("upsert", "delete"):
        return "op must be 'upsert' or 'delete'"
    bv = m.get("base_version", 0)
    if isinstance(bv, bool) or not isinstance(bv, int) or bv < 0:
        return "base_version must be an integer >= 0"
    unknown = set(m) - {"mutation_id", "entity", "id", "op", "base_version", "fields"}
    if unknown:
        return f"unknown mutation keys: {', '.join(sorted(unknown))}"
    if op == "upsert":
        try:
            validate_fields(entity, m.get("fields", {}))
        except FieldError as e:
            return str(e)
    elif m.get("fields"):
        return "a delete must not carry fields"
    return None


def apply_mutation(Session_: sessionmaker, device_id: str, m: Any) -> tuple[dict, int | None]:
    """Apply one mutation in its own transaction.

    Returns (result, new_change_seq or None if nothing changed).
    """
    error = _check_mutation(m)
    if error:
        mid = m.get("mutation_id") if isinstance(m, dict) else None
        return {"mutation_id": mid, "status": REJECTED, "row": None, "error": error}, None

    mid: str = m["mutation_id"]
    entity: str = m["entity"]
    row_id: str = m["id"]
    base_version: int = m.get("base_version", 0)

    with Session_.begin() as s:
        _lock_writes(s)

        seen = s.get(AppliedMutation, mid)
        if seen is not None:
            row = s.get(Row, (seen.entity, seen.row_id))
            return (
                {"mutation_id": mid, "status": DUPLICATE, "row": row_to_json(row) if row else None},
                None,
            )

        row = s.get(Row, (entity, row_id))
        now = utcnow()
        seq: int | None = None

        if m["op"] == "delete":
            if row is not None and row.deleted_at is not None:
                status = IGNORED_DELETED
            else:
                seq = _next_seq(s)
                status = APPLIED
                if row is None:
                    # Deleting a row the server never saw: store a tombstone so a
                    # later upsert of the same id is still ignored (delete wins).
                    row = Row(
                        entity=entity, id=row_id, data={}, version=1,
                        field_versions={}, field_devices={},
                        created_at=now, updated_at=now, deleted_at=now, change_seq=seq,
                    )
                    s.add(row)
                else:
                    row.version += 1
                    row.deleted_at = now
                    row.updated_at = now
                    row.change_seq = seq
        else:
            fields: dict = m.get("fields", {})
            if row is None:
                seq = _next_seq(s)
                row = Row(
                    entity=entity, id=row_id, data=dict(fields), version=1,
                    field_versions={k: 1 for k in fields},
                    field_devices={k: device_id for k in fields},
                    created_at=now, updated_at=now, deleted_at=None, change_seq=seq,
                )
                s.add(row)
                status = APPLIED
            elif row.deleted_at is not None:
                status = IGNORED_DELETED
            else:
                changed = {k: v for k, v in fields.items()
                           if k not in row.data or row.data[k] != v}
                status = APPLIED
                if changed:
                    seq = _next_seq(s)
                    new_version = row.version + 1
                    data = dict(row.data)
                    fv = dict(row.field_versions)
                    fd = dict(row.field_devices or {})
                    for k, v in changed.items():
                        last = fv.get(k, 0)
                        # Conflict: another device changed this field after the
                        # version this mutation was based on.
                        if last > base_version and fd.get(k) != device_id:
                            status = MERGED
                            s.add(History(
                                entity=entity, row_id=row_id, field=k,
                                losing_value=data[k], losing_version=last,
                                winning_version=new_version, device_id=device_id,
                                losing_device_id=fd.get(k),
                                mutation_id=mid, at=now,
                            ))
                        data[k] = v
                        fv[k] = new_version
                        fd[k] = device_id
                    # Assign new dicts so SQLAlchemy sees the JSON columns changed.
                    row.data = data
                    row.field_versions = fv
                    row.field_devices = fd
                    row.version = new_version
                    row.updated_at = now
                    row.change_seq = seq

        s.add(AppliedMutation(
            mutation_id=mid, device_id=device_id, applied_at=now,
            status=status, entity=entity, row_id=row_id,
        ))
        s.flush()
        return {"mutation_id": mid, "status": status, "row": row_to_json(row)}, seq


def push(Session_: sessionmaker, device_id: str, mutations: list) -> tuple[list[dict], int | None]:
    results = []
    last_seq = None
    for m in mutations:
        result, seq = apply_mutation(Session_, device_id, m)
        results.append(result)
        if seq is not None:
            last_seq = seq
    return results, last_seq


def parse_cursor(since: str | None) -> int:
    if since is None or since == "":
        return 0
    try:
        n = int(since)
    except ValueError:
        raise InvalidCursor("cursor must be a value previously returned by pull, or 0") from None
    if n < 0:
        raise InvalidCursor("cursor must not be negative")
    return n


def pull(Session_: sessionmaker, since: int, limit: int) -> dict:
    with Session_() as s:
        rows = s.execute(
            select(Row).where(Row.change_seq > since).order_by(Row.change_seq).limit(limit + 1)
        ).scalars().all()
    has_more = len(rows) > limit
    rows = rows[:limit]
    cursor = rows[-1].change_seq if rows else since
    return {
        "changes": [{"entity": r.entity, "row": row_to_json(r)} for r in rows],
        "cursor": str(cursor),
        "has_more": has_more,
    }


def prune_applied_mutations(Session_: sessionmaker, days: int = 30) -> int:
    cutoff = utcnow() - timedelta(days=days)
    with Session_.begin() as s:
        res = s.execute(delete(AppliedMutation).where(AppliedMutation.applied_at < cutoff))
        return res.rowcount or 0
