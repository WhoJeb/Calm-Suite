"""The sync engine: the ONE place that writes synced rows.

Every change to a synced table goes through `apply_changes()`, whether it came
from a device's `POST /v1/time/sync/push`, a REST call, or an Ada tool over MCP.
That is what keeps the bookkeeping honest everywhere:

- **version**: each row starts at 1 and goes up by one on every change.
- **change_seq**: a server-wide counter. Every change gets the next number, so
  "give me everything after 1234" (`pull`) is one simple query per table.
- **mutation ids**: a device names each change with a UUID. If it retries the
  same change (say the reply got lost on a flaky network), we recognise the id
  and answer `duplicate` without applying it twice. Ids are kept 30 days.
- **field-level merge**: an upsert of an existing row only touches the fields it
  sends, so two devices editing different fields both win.
- **row history**: if a device edited an older version than the one we have
  (`base_version` != current `version`), the values it overwrites are saved in
  `row_history` first, so the losing side of a conflict can be restored.
- **tombstones**: delete never removes a row; it sets `deleted_at`, so other
  devices learn about the deletion on their next pull.
- **after-batch hooks**: apps register rules that must hold after every batch
  (Calm Time's "only one timer runs"). Hooks write through the same `Batch`,
  so their changes get versions and change_seq like any other.

Apps describe their tables by subclassing `SyncRow` and calling `register`.
The engine never needs to know what an "entry" or a "project" is.
"""

from __future__ import annotations

import re
import threading
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import timedelta
from typing import Any, ClassVar

from sqlalchemy import JSON, Integer, String, delete, select
from sqlalchemy.orm import Mapped, Session, mapped_column

from calm_server.time.db import Base
from calm_server.time.timeutil import is_timezone, normalise_iso, now_iso, now_utc, to_iso

MUTATION_MEMORY_DAYS = 30
PULL_PAGE = 1000

# Fields the server owns. A client may send them, but they are ignored.
SERVER_FIELDS = ("id", "version", "created_at", "updated_at", "change_seq", "owner_id")
COLOUR_RE = re.compile(r"^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")


# --------------------------------------------------------------------------
# Describing tables
# --------------------------------------------------------------------------


@dataclass(frozen=True)
class Field:
    """What a synced field may hold.

    kind: text | int | bool | ids (list of id strings) | instant (ISO UTC) |
          timezone (IANA name) | colour (#hex) | choice (one of `choices`) |
          ref (an id string pointing at another row)
    """

    kind: str
    nullable: bool = False
    default: Any = None
    choices: tuple[str, ...] = ()

    def clean(self, name: str, value: Any) -> Any:
        """Check one incoming value; return it normalised or raise ValueError."""
        if value is None:
            if self.nullable:
                return None
            raise ValueError(f"{name} may not be null")
        k = self.kind
        if k in ("text", "ref"):
            if not isinstance(value, str):
                raise ValueError(f"{name} must be a string")
            if k == "ref" and not value:
                raise ValueError(f"{name} must be an id")
            return value
        if k == "int":
            if isinstance(value, bool) or not isinstance(value, int):
                raise ValueError(f"{name} must be an integer")
            return value
        if k == "bool":
            if not isinstance(value, bool):
                raise ValueError(f"{name} must be true or false")
            return value
        if k == "ids":
            if not isinstance(value, list) or not all(isinstance(v, str) and v for v in value):
                raise ValueError(f"{name} must be a list of ids")
            return list(value)
        if k == "instant":
            try:
                return normalise_iso(value)
            except ValueError as exc:
                raise ValueError(f"{name}: {exc}") from exc
        if k == "timezone":
            if not is_timezone(value):
                raise ValueError(f"{name} must be an IANA timezone like Australia/Sydney")
            return value
        if k == "colour":
            if not isinstance(value, str) or not COLOUR_RE.match(value):
                raise ValueError(f"{name} must be a hex colour like #7A8B6F")
            return value
        if k == "choice":
            if value not in self.choices:
                raise ValueError(f"{name} must be one of {', '.join(self.choices)}")
            return value
        raise ValueError(f"{name}: unknown field kind {k}")  # a bug in a table description


class SyncRow:
    """Mixin for synced tables: the metadata columns every row carries.

    A table class sets:
      __sync_fields__   {name: Field} for its own fields
      __sync_required__ names that must be present when a row is created
    and may override `sync_validate(row)` for rules spanning several fields.
    """

    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    version: Mapped[int] = mapped_column(Integer, default=1)
    created_at: Mapped[str] = mapped_column(String(32))
    updated_at: Mapped[str] = mapped_column(String(32))
    deleted_at: Mapped[str | None] = mapped_column(String(32), nullable=True)
    change_seq: Mapped[int] = mapped_column(Integer, index=True)
    owner_id: Mapped[str] = mapped_column(String(64), default="me")

    __sync_fields__: ClassVar[dict[str, Field]] = {}
    __sync_required__: ClassVar[tuple[str, ...]] = ()

    @classmethod
    def sync_validate(cls, row: dict[str, Any]) -> str | None:
        """Return an error message if the whole row is not acceptable."""
        return None


TABLES: dict[str, type] = {}
AfterBatchHook = Callable[["Batch"], None]
HOOKS: list[AfterBatchHook] = []


def register(model: type) -> type:
    """Class decorator: make a table syncable under its `__tablename__`."""
    TABLES[model.__tablename__] = model
    return model


def after_batch(hook: AfterBatchHook) -> AfterBatchHook:
    """Decorator: run `hook(batch)` after every batch, before commit."""
    HOOKS.append(hook)
    return hook


def row_to_dict(obj: Any) -> dict[str, Any]:
    """The full row as clients see it: metadata plus every field."""
    out = {
        "id": obj.id,
        "version": obj.version,
        "created_at": obj.created_at,
        "updated_at": obj.updated_at,
        "deleted_at": obj.deleted_at,
        "change_seq": obj.change_seq,
        "owner_id": obj.owner_id,
    }
    for name in type(obj).__sync_fields__:
        value = getattr(obj, name)
        out[name] = list(value) if isinstance(value, list) else value
    return out


# --------------------------------------------------------------------------
# Bookkeeping tables
# --------------------------------------------------------------------------


class ChangeCounter(Base):
    """A single row holding the last change_seq handed out."""

    __tablename__ = "sync_counter"
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    value: Mapped[int] = mapped_column(Integer, default=0)


class SeenMutation(Base):
    """Mutation ids already applied, so retries are recognised."""

    __tablename__ = "sync_mutations"
    mutation_id: Mapped[str] = mapped_column(String(64), primary_key=True)
    device_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    table_name: Mapped[str] = mapped_column(String(64))
    row_id: Mapped[str] = mapped_column(String(64))
    created_at: Mapped[str] = mapped_column(String(32), index=True)


class RowHistory(Base):
    """Field values that lost a conflict, kept so they can be restored."""

    __tablename__ = "row_history"
    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    table_name: Mapped[str] = mapped_column(String(64), index=True)
    row_id: Mapped[str] = mapped_column(String(64), index=True)
    row_version: Mapped[int] = mapped_column(Integer)  # version that got overwritten
    base_version: Mapped[int] = mapped_column(Integer)  # version the writer had seen
    fields: Mapped[dict] = mapped_column(JSON)  # the old (overwritten) values
    incoming: Mapped[dict] = mapped_column(JSON)  # the values that replaced them
    device_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    mutation_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    created_at: Mapped[str] = mapped_column(String(32))


# --------------------------------------------------------------------------
# Applying changes
# --------------------------------------------------------------------------


@dataclass
class Change:
    """One requested change, from any source."""

    table: str
    row_id: str
    op: str = "upsert"  # or "delete"
    fields: dict[str, Any] = field(default_factory=dict)
    base_version: int | None = None  # None = server-side edit, no conflict check
    mutation_id: str | None = None


@dataclass
class Result:
    mutation_id: str | None
    status: str  # applied | duplicate | rejected
    error: str | None = None
    row: dict[str, Any] | None = None
    obj: Any = None  # the ORM object, for server code that wants it

    def public(self) -> dict[str, Any]:
        return {"mutation_id": self.mutation_id, "status": self.status, "error": self.error, "row": self.row}


class Batch:
    """One transaction's worth of changes. Hooks use `write` too."""

    def __init__(self, session: Session, device_id: str | None):
        self.session = session
        self.device_id = device_id
        self.touched: dict[tuple[str, str], Any] = {}
        counter = session.scalar(select(ChangeCounter).where(ChangeCounter.id == 1).with_for_update())
        if counter is None:
            counter = ChangeCounter(id=1, value=0)
            session.add(counter)
            session.flush()
        self._counter = counter

    def next_seq(self) -> int:
        self._counter.value += 1
        return self._counter.value

    def write(self, obj: Any, values: dict[str, Any]) -> None:
        """Set already-validated values on a row and do the bookkeeping."""
        now = now_iso()
        is_new = obj.version is None
        for key, value in values.items():
            setattr(obj, key, value)
        if is_new:
            obj.version = 1
            obj.created_at = now
            obj.owner_id = "me"
            self.session.add(obj)
        else:
            obj.version += 1
        obj.updated_at = now
        obj.change_seq = self.next_seq()
        self.touched[(type(obj).__tablename__, obj.id)] = obj
        self.session.flush()


_write_lock = threading.Lock()


def apply_changes(
    session: Session,
    changes: list[Change],
    device_id: str | None = None,
    *,
    atomic: bool = False,
) -> list[Result]:
    """Apply changes in order, run the hooks, commit. Returns one Result each.

    For device pushes a rejected change does not stop the others. Server code
    that needs "all or nothing" (e.g. stop one timer AND start another) passes
    `atomic=True`: if any change is rejected, nothing is saved. Each change is fully checked
    before anything is written, so a rejection never leaves half a change.
    The lock (plus the counter row lock on Postgres) makes batches run one
    at a time, which keeps change_seq and the hooks' view consistent.
    """
    with _write_lock:
        try:
            batch = Batch(session, device_id)
            cutoff = to_iso(now_utc() - timedelta(days=MUTATION_MEMORY_DAYS))
            session.execute(delete(SeenMutation).where(SeenMutation.created_at < cutoff))
            results = [_apply_one(batch, change) for change in changes]
            if atomic and any(r.status == "rejected" for r in results):
                session.rollback()
                for result in results:
                    result.obj = None
                return results
            for hook in HOOKS:
                hook(batch)
            for result in results:
                if result.obj is not None:
                    result.row = row_to_dict(result.obj)
            session.commit()
        except Exception:
            session.rollback()
            raise
    return results


def clean_fields(model: type, fields: dict[str, Any]) -> dict[str, Any]:
    """Validate incoming fields for `model`; raise ValueError on the first problem."""
    if not isinstance(fields, dict):
        raise ValueError("fields must be an object")
    spec = model.__sync_fields__
    out: dict[str, Any] = {}
    for name, value in fields.items():
        if name in SERVER_FIELDS:
            continue
        if name == "deleted_at":
            out[name] = Field("instant", nullable=True).clean(name, value)
            continue
        if name not in spec:
            raise ValueError(f"unknown field for {model.__tablename__}: {name}")
        out[name] = spec[name].clean(name, value)
    return out


def _apply_one(batch: Batch, change: Change) -> Result:
    session = batch.session
    mid = change.mutation_id
    model = TABLES.get(change.table)

    if mid:
        seen = session.get(SeenMutation, mid)
        if seen is not None:
            obj = session.get(TABLES[seen.table_name], seen.row_id) if seen.table_name in TABLES else None
            return Result(mid, "duplicate", None, obj=obj)

    def reject(message: str) -> Result:
        return Result(mid, "rejected", message)

    if model is None:
        return reject(f"unknown table: {change.table}")
    if not isinstance(change.row_id, str) or not change.row_id or len(change.row_id) > 64:
        return reject("row_id must be a non-empty string")

    obj = session.get(model, change.row_id)

    if change.op == "delete":
        if obj is None:
            return reject("no such row")
        if obj.deleted_at is None:
            batch.write(obj, {"deleted_at": now_iso()})
    elif change.op == "upsert":
        try:
            clean = clean_fields(model, change.fields)
        except ValueError as exc:
            return reject(str(exc))
        if obj is None:
            missing = [n for n in model.__sync_required__ if clean.get(n) is None]
            if missing:
                return reject(f"new {change.table} row needs: {', '.join(missing)}")
            data = {n: (list(f.default) if isinstance(f.default, list) else f.default)
                    for n, f in model.__sync_fields__.items()}
            data["deleted_at"] = None
            data.update(clean)
            error = model.sync_validate({"id": change.row_id, **data})
            if error:
                return reject(error)
            obj = model(id=change.row_id)
            batch.write(obj, data)
        else:
            current = row_to_dict(obj)
            changed = {k: v for k, v in clean.items() if current.get(k) != v}
            error = model.sync_validate({**current, **changed})
            if error:
                return reject(error)
            if changed:
                if change.base_version is not None and change.base_version != obj.version:
                    session.add(
                        RowHistory(
                            table_name=change.table,
                            row_id=obj.id,
                            row_version=obj.version,
                            base_version=change.base_version,
                            fields={k: current.get(k) for k in changed},
                            incoming=changed,
                            device_id=batch.device_id,
                            mutation_id=mid,
                            created_at=now_iso(),
                        )
                    )
                batch.write(obj, changed)
    else:
        return reject(f"unknown op: {change.op}")

    if mid:
        session.add(
            SeenMutation(
                mutation_id=mid,
                device_id=batch.device_id,
                table_name=change.table,
                row_id=change.row_id,
                created_at=now_iso(),
            )
        )
    return Result(mid, "applied", None, obj=obj)


# --------------------------------------------------------------------------
# Pulling changes
# --------------------------------------------------------------------------


def pull(session: Session, since: int, limit: int = PULL_PAGE) -> dict[str, Any]:
    """Every row changed after `since`, oldest change first, tombstones included."""
    found: list[tuple[int, str, Any]] = []
    for name, model in TABLES.items():
        query = select(model).where(model.change_seq > since).order_by(model.change_seq).limit(limit + 1)
        found.extend((obj.change_seq, name, obj) for obj in session.scalars(query))
    found.sort(key=lambda item: item[0])
    more = len(found) > limit
    found = found[:limit]
    cursor = found[-1][0] if found else since
    return {
        "cursor": cursor,
        "changes": [{"table": name, "row": row_to_dict(obj)} for _, name, obj in found],
        "more": more,
    }
