"""The Calm Notes sync engine: the ONE place that writes Notes rows (spec §9, ADR 0001).

Everything that changes a page, block, placement, property, view, favourite or
asset comes through `apply_mutation`: a device's `POST /v1/notes/sync/push`, a
REST call from Ada, an MCP tool. So the rules hold everywhere, and every change
gets a `version` and a `change_seq` that devices can pull.

A *mutation* is one device's change to one row:

    {"mutation_id": "…", "table": "blocks", "row_id": "…", "op": "upsert",
     "base_version": 7, "fields": {"text": [...]}}

`base_version` is the row version the device last saw. It is how the server
spots conflicts: if another device changed a field after that version, both
devices edited the same thing while apart.

The conflict rules (numbered as in the spec):

1. Field-level detection. Each row remembers, per field, the version at which
   the field last changed and which device changed it. Different fields never
   conflict, and a device never conflicts with itself.
2. A conflicting field: incoming wins (last arrival), the losing value goes to
   `notes_history`, status `merged`. Except block text: rule 6.
3. Edit beats delete for pages, placements and blocks: editing a deleted row
   brings it back (status `restored`) along with what its delete took with it,
   its deleted parent blocks and its page. Properties, views, favourites and
   assets keep "delete wins" (`ignored_deleted`): they hold no writing.
4. Deletes cascade here on the server: a page takes its blocks, placements and
   favourites; a block its descendants; a database its rows, properties and
   views. All rows deleted together share one `deleted_at` value, which is how a
   restore knows what to bring back with it.
5. No cycles in the page tree: a move that would put a page inside itself keeps
   the old parent (status `merged`, error "cycle").
6. Block text conflicts run a three-way merge (merge.py); if the edits overlap,
   the incoming text wins and the server's text is kept in a *conflict copy*
   block right after it.
7. Exactly one home placement per page; the server fixes zero or two.

Every row the server changes besides the one the mutation named (cascades,
restores, conflict copies, home fixes) is returned in `extra_rows`, and gets a
`change_seq` like any other change, so other devices pull it too.

One more thing happens here because every write passes through: just before
the first change to a page after 10 quiet minutes, the whole page is copied
into `notes_page_snapshots` (snapshots.py), so it can be restored later.
"""

from __future__ import annotations

import threading
import uuid
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Any

from sqlalchemy import delete as sql_delete
from sqlalchemy import select, update
from sqlalchemy.orm import Session

from calm_server.db import Counter
from calm_server.notes import search, snapshots
from calm_server.notes.fields import Field, is_uuid
from calm_server.notes.merge import merge_text
from calm_server.notes.models import (
    EDIT_BEATS_DELETE,
    NOTES_COUNTER,
    PROP_PREFIX,
    TABLES,
    Block,
    Favourite,
    History,
    NotesRow,
    Page,
    Placement,
    Property,
    SeenMutation,
    View,
)
from calm_server.notes.positions import PositionError, key_between, sort_key
from calm_server.notes.tree import ancestors_of

APPLIED, MERGED, DUPLICATE, RESTORED, IGNORED_DELETED, REJECTED = (
    "applied", "merged", "duplicate", "restored", "ignored_deleted", "rejected")
MEMORY_DAYS = 30           # mutation ids and notes_history are kept this long
PULL_DEFAULT, PULL_MAX = 500, 1000
MAX_BATCH = 1000
SERVER_DEVICE = "server"   # field_devices value for changes the server makes on its own
METADATA = ("id", "version", "created_at", "updated_at", "deleted_at", "change_seq")
MUTATION_KEYS = {"mutation_id", "table", "row_id", "op", "base_version", "fields"}
PROP_FIELD = Field("json", nullable=True)

# One writer at a time. On Postgres the counter row lock does this too; on SQLite
# it avoids "database is locked" errors between threads of this one process.
write_lock = threading.Lock()


def now_iso() -> str:
    """UTC time as stored everywhere in Notes: 2026-12-11T09:30:00.123456Z."""
    return datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


# --------------------------------------------------------------------------
# Rows as JSON, and reading/writing one field
# --------------------------------------------------------------------------


def row_json(obj: NotesRow) -> dict[str, Any]:
    """The full row as devices see it. Page props come out flattened as `prop:<id>` fields."""
    out: dict[str, Any] = {
        "id": obj.id, "version": obj.version, "created_at": obj.created_at,
        "updated_at": obj.updated_at, "deleted_at": obj.deleted_at, "change_seq": obj.change_seq,
    }
    for name in type(obj).__sync_fields__:
        value = getattr(obj, name)
        out[name] = list(value) if isinstance(value, list) else (dict(value) if isinstance(value, dict) else value)
    if isinstance(obj, Page):
        for prop_id, value in sorted((obj.props or {}).items()):
            out[PROP_PREFIX + prop_id] = value
    return out


def get_field(obj: NotesRow, name: str) -> Any:
    if name.startswith(PROP_PREFIX):
        return (obj.props or {}).get(name[len(PROP_PREFIX):])
    return getattr(obj, name)


def set_field(obj: NotesRow, name: str, value: Any) -> None:
    if name.startswith(PROP_PREFIX):
        props = dict(obj.props or {})  # a new dict, so SQLAlchemy notices the JSON column changed
        key = name[len(PROP_PREFIX):]
        if value is None:
            props.pop(key, None)        # null = no value; the key goes away
        else:
            props[key] = value
        obj.props = props
    else:
        setattr(obj, name, value)


def clean_fields(model: type[NotesRow], fields: Any) -> dict[str, Any]:
    """Check every incoming field; raise ValueError on the first bad one. Metadata is ignored."""
    if not isinstance(fields, dict):
        raise ValueError("fields must be an object")
    spec = model.__sync_fields__
    out: dict[str, Any] = {}
    for name, value in fields.items():
        if name in METADATA:
            continue  # the server owns these; a device sending a whole row is fine
        if model is Page and name.startswith(PROP_PREFIX):
            if not is_uuid(name[len(PROP_PREFIX):]):
                raise ValueError(f"{name}: a property field is prop:<property id (lowercase UUID)>")
            out[name] = PROP_FIELD.clean(name, value)
            continue
        if name not in spec:
            raise ValueError(f"unknown field for {model.SYNC_NAME}: {name}")
        out[name] = spec[name].clean(name, value)
    return out


# --------------------------------------------------------------------------
# The writer: bookkeeping for one transaction
# --------------------------------------------------------------------------


@dataclass
class Writer:
    """Writes rows for one mutation, inside one database transaction.

    Every write bumps the row's version, takes the next change_seq, records per
    field which version and device changed it, keeps search/backlinks in step,
    and remembers the row so it can be returned (`extra_rows`).
    """

    session: Session
    device_id: str | None
    mutation_id: str | None = None
    now: str = field(default_factory=now_iso)
    saved: dict[tuple[str, str], NotesRow] = field(default_factory=dict)
    placement_pages: set[str] = field(default_factory=set)  # pages whose home placement must be checked
    last_seq: int | None = None

    def next_seq(self) -> int:
        seq = self.session.execute(
            update(Counter).where(Counter.name == NOTES_COUNTER)
            .values(value=Counter.value + 1).returning(Counter.value)
        ).scalar_one_or_none()
        if seq is None:  # first Notes write ever on a database the migration didn't seed
            self.session.add(Counter(name=NOTES_COUNTER, value=1))
            self.session.flush()
            seq = 1
        self.last_seq = seq
        return seq

    def _bookkeep(self, obj: NotesRow, new: bool = False) -> None:
        obj.updated_at = self.now
        with self.session.no_autoflush:  # don't write the row before it has its change_seq
            obj.change_seq = self.next_seq()
        if new:
            self.session.add(obj)
        self.saved[(obj.SYNC_NAME, obj.id)] = obj
        if isinstance(obj, Placement):
            self.placement_pages.add(obj.page_id)
        if isinstance(obj, Block):
            search.index_block(self.session, obj)
        elif isinstance(obj, Page):
            search.index_page(self.session, obj)
        self.session.flush()

    def create(self, obj: NotesRow, values: dict[str, Any], device: str | None = None) -> None:
        device = device or self.device_id or SERVER_DEVICE
        for name, value in values.items():
            set_field(obj, name, value)
        obj.version = 1
        obj.created_at = self.now
        obj.deleted_at = None
        obj.field_versions = {k: 1 for k in values}
        obj.field_devices = {k: device for k in values}
        if isinstance(obj, Block):
            self._remember_text(obj)
        self._bookkeep(obj, new=True)

    def change(self, obj: NotesRow, values: dict[str, Any], device: str | None = None) -> None:
        """Set already-checked values on a live row (only the ones that differ)."""
        values = {k: v for k, v in values.items() if get_field(obj, k) != v}
        if not values:
            return
        device = device or self.device_id or SERVER_DEVICE
        obj.version += 1
        versions, devices = dict(obj.field_versions or {}), dict(obj.field_devices or {})
        for name, value in values.items():
            set_field(obj, name, value)
            versions[name] = obj.version
            devices[name] = device
        obj.field_versions, obj.field_devices = versions, devices
        if isinstance(obj, Block) and "text" in values:
            self._remember_text(obj)
        self._bookkeep(obj)

    def tombstone(self, obj: NotesRow) -> None:
        obj.version += 1
        obj.deleted_at = self.now  # the same value for everything one delete takes with it
        self._bookkeep(obj)

    def undelete(self, obj: NotesRow) -> None:
        obj.version += 1
        obj.deleted_at = None
        self._bookkeep(obj)

    def _remember_text(self, block: Block) -> None:
        """Keep every version of a block's text for 30 days: the merge needs the text a device started from."""
        self.session.add(History(
            kind="version", table_name="blocks", row_id=block.id, field="text", value=list(block.text or []),
            version=block.version, device_id=self.device_id, mutation_id=self.mutation_id, created_at=self.now,
        ))

    def lost(self, obj: NotesRow, name: str, base_version: int) -> None:
        """Rule 2: the value being overwritten lost a conflict; keep it in notes_history."""
        self.session.add(History(
            kind="lost", table_name=obj.SYNC_NAME, row_id=obj.id, field=name, value=get_field(obj, name),
            version=(obj.field_versions or {}).get(name, 0), winning_version=obj.version + 1,
            device_id=(obj.field_devices or {}).get(name), winning_device_id=self.device_id,
            mutation_id=self.mutation_id, created_at=self.now,
        ))

    def extra_rows(self, main: NotesRow | None) -> list[dict[str, Any]]:
        return [{"table": table, "row": row_json(obj)} for (table, _), obj in self.saved.items() if obj is not main]


# --------------------------------------------------------------------------
# Queries the rules need
# --------------------------------------------------------------------------


def live_children(session: Session, block: Block) -> list[Block]:
    return list(session.scalars(select(Block).where(Block.parent_block_id == block.id, Block.deleted_at.is_(None))))


def siblings(session: Session, obj: NotesRow) -> list[NotesRow]:
    """Live rows ordered alongside `obj` (same parent), sorted by (position, id); `obj` excluded."""
    model = type(obj)
    if isinstance(obj, Block):
        where = [Block.page_id == obj.page_id, Block.parent_block_id.is_(None) if obj.parent_block_id is None
                 else Block.parent_block_id == obj.parent_block_id]
    elif isinstance(obj, Placement):
        where = [Placement.parent_page_id.is_(None) if obj.parent_page_id is None
                 else Placement.parent_page_id == obj.parent_page_id]
    elif isinstance(obj, (Property, View)):
        where = [model.database_id == obj.database_id]
    else:
        where = []
    rows = session.scalars(select(model).where(model.deleted_at.is_(None), model.id != obj.id, *where)).all()
    return sorted(rows, key=lambda r: sort_key({"position": r.position, "id": r.id}))


def end_position(session: Session, obj: NotesRow) -> str:
    """A position after every live sibling (used when a row arrives without one)."""
    others = siblings(session, obj)
    return key_between(others[-1].position, None) if others else key_between(None, None)


def would_cycle(session: Session, page_id: str, new_parent: str | None) -> bool:
    """Rule 5: would putting `page_id` under `new_parent` make the page its own ancestor?"""
    return new_parent is not None and page_id in ancestors_of(session, new_parent)


def text_at(session: Session, block_id: str, version: int) -> list | None:
    """The block's text as it was at `version`, or None if notes_history no longer knows."""
    entry = session.scalars(
        select(History).where(History.kind == "version", History.table_name == "blocks",
                              History.row_id == block_id, History.version <= version)
        .order_by(History.version.desc()).limit(1)
    ).first()
    return None if entry is None else list(entry.value or [])


# --------------------------------------------------------------------------
# Rule 4: cascading deletes, and their undo (rule 3)
# --------------------------------------------------------------------------


def cascade_delete(w: Writer, obj: NotesRow) -> None:
    """Tombstone `obj` and everything that only makes sense with it (spec §9 rule 4)."""
    if obj.deleted_at is not None:
        return
    w.tombstone(obj)
    s = w.session
    if isinstance(obj, Block):
        for child in live_children(s, obj):
            cascade_delete(w, child)
    elif isinstance(obj, Page):
        for model in (Block, Placement, Favourite):
            for row in s.scalars(select(model).where(model.page_id == obj.id, model.deleted_at.is_(None))):
                w.tombstone(row)
        if obj.is_database:
            for row in s.scalars(select(Page).where(Page.database_id == obj.id, Page.deleted_at.is_(None))):
                cascade_delete(w, row)
            for model in (Property, View):
                for row in s.scalars(select(model).where(model.database_id == obj.id, model.deleted_at.is_(None))):
                    w.tombstone(row)


def restore_group(w: Writer, obj: NotesRow) -> None:
    """Undelete `obj` and what the same delete took with it (rows with the same `deleted_at`)."""
    stamp = obj.deleted_at
    if stamp is None:
        return
    w.undelete(obj)
    s = w.session
    if isinstance(obj, Block):
        for child in s.scalars(select(Block).where(Block.parent_block_id == obj.id, Block.deleted_at == stamp)):
            restore_group(w, child)
    elif isinstance(obj, Page):
        for model in (Block, Placement, Favourite):
            for row in s.scalars(select(model).where(model.page_id == obj.id, model.deleted_at == stamp)):
                w.undelete(row)
        if obj.is_database:
            for row in s.scalars(select(Page).where(Page.database_id == obj.id, Page.deleted_at == stamp)):
                restore_group(w, row)
            for model in (Property, View):
                for row in s.scalars(select(model).where(model.database_id == obj.id, model.deleted_at == stamp)):
                    w.undelete(row)


def revive_page(w: Writer, page: Page) -> None:
    """Make sure a page someone just edited is visible: alive, in its database, and in the tree."""
    s = w.session
    if page.deleted_at is not None:
        restore_group(w, page)
    if page.database_id:
        database = s.get(Page, page.database_id)
        if database is not None and database.deleted_at is not None:
            revive_page(w, database)  # a row's "ancestor" is its database
        return  # database rows live in their database, not in the sidebar tree
    has_placement = s.scalars(select(Placement.id).where(
        Placement.page_id == page.id, Placement.deleted_at.is_(None)).limit(1)).first()
    if has_placement:
        return
    latest = s.scalars(select(Placement).where(Placement.page_id == page.id, Placement.deleted_at.is_not(None))
                       .order_by(Placement.deleted_at.desc()).limit(1)).first()
    if latest is not None:
        w.undelete(latest)
    else:
        placement = Placement(id=str(uuid.uuid4()), page_id=page.id, parent_page_id=None)
        w.create(placement, {"page_id": page.id, "parent_page_id": None,
                             "position": end_position(s, placement), "is_home": True}, SERVER_DEVICE)


def revive_block_ancestors(w: Writer, block: Block) -> None:
    """Rule 3: a block that is being written must not sit under a deleted parent or on a deleted page."""
    s = w.session
    seen = {block.id}
    parent_id = block.parent_block_id
    while parent_id and parent_id not in seen:
        seen.add(parent_id)
        parent = s.get(Block, parent_id)
        if parent is None:
            break
        if parent.deleted_at is not None:
            restore_group(w, parent)
        parent_id = parent.parent_block_id
    page = s.get(Page, block.page_id)
    if page is None:
        return
    database = s.get(Page, page.database_id) if page.database_id else None
    if page.deleted_at is not None or (database is not None and database.deleted_at is not None):
        revive_page(w, page)


# --------------------------------------------------------------------------
# Rule 7: exactly one home placement
# --------------------------------------------------------------------------


def fix_home_placements(w: Writer, main: NotesRow | None) -> None:
    """Make every touched page have exactly one live home placement.

    Zero homes: the oldest live placement becomes home. Two or more: if the
    placement this mutation wrote is one of them it keeps home (a device just
    chose it), otherwise the oldest does.
    """
    s = w.session
    for page_id in sorted(w.placement_pages):
        live = sorted(s.scalars(select(Placement).where(Placement.page_id == page_id,
                                                        Placement.deleted_at.is_(None))).all(),
                      key=lambda p: (p.created_at, p.id))
        homes = [p for p in live if p.is_home]
        if not live or len(homes) == 1:
            continue
        winner = main if (isinstance(main, Placement) and main in homes) else live[0]
        for p in live:
            if p.is_home != (p is winner):
                w.change(p, {"is_home": p is winner}, SERVER_DEVICE)


# --------------------------------------------------------------------------
# Applying one mutation
# --------------------------------------------------------------------------


@dataclass
class Outcome:
    status: str
    row: NotesRow | None = None
    error: str | None = None


def check_mutation(m: Any) -> str | None:
    """An error message if the mutation is malformed (rejected before anything is read)."""
    if not isinstance(m, dict):
        return "mutation must be an object"
    mid = m.get("mutation_id")
    if not isinstance(mid, str) or not mid or len(mid) > 64:
        return "mutation_id must be a non-empty string (a UUID)"
    unknown = set(m) - MUTATION_KEYS
    if unknown:
        return f"unknown mutation keys: {', '.join(sorted(unknown))}"
    if m.get("table") not in TABLES:
        return f"unknown table {m.get('table')!r}; one of {', '.join(TABLES)}"
    if not is_uuid(m.get("row_id")):
        return "row_id must be a lowercase hyphenated UUID"
    if m.get("op") not in ("upsert", "delete"):
        return "op must be 'upsert' or 'delete'"
    bv = m.get("base_version", 0)
    if isinstance(bv, bool) or not isinstance(bv, int) or bv < 0:
        return "base_version must be a whole number >= 0"
    if m["op"] == "delete" and m.get("fields"):
        return "a delete must not carry fields"
    if not isinstance(m.get("fields", {}), dict):
        return "fields must be an object"
    return None


def _create(w: Writer, model: type[NotesRow], row_id: str, clean: dict[str, Any]) -> Outcome:
    missing = [n for n in model.__sync_required__ if clean.get(n) is None]
    if missing:
        return Outcome(REJECTED, error=f"a new {model.SYNC_NAME} row needs: {', '.join(missing)}")
    values = {n: f.fresh_default() for n, f in model.__sync_fields__.items()}
    values.update(clean)
    obj = model(id=row_id)
    for name, value in values.items():
        set_field(obj, name, value)
    status, error = APPLIED, None
    if isinstance(obj, Placement) and would_cycle(w.session, obj.page_id, obj.parent_page_id):
        values["parent_page_id"] = None
        status, error = MERGED, "cycle"
    if "position" in model.__sync_fields__ and "position" not in clean:
        values["position"] = end_position(w.session, obj)
    w.create(obj, values)
    return Outcome(status, obj, error)


def _update(w: Writer, obj: NotesRow, clean: dict[str, Any], base_version: int) -> Outcome:
    """Rules 1, 2, 5 and 6 for an existing live row."""
    s = w.session
    changed = {k: v for k, v in clean.items() if get_field(obj, k) != v}
    status, error = APPLIED, None
    apply: dict[str, Any] = {}
    copy_text: list | None = None
    versions, devices = obj.field_versions or {}, obj.field_devices or {}
    for name, value in changed.items():
        conflict = versions.get(name, 0) > base_version and devices.get(name) != w.device_id
        if isinstance(obj, Placement) and name == "parent_page_id" and would_cycle(s, obj.page_id, value):
            status, error = MERGED, "cycle"  # rule 5: keep the old parent, apply the rest
            continue
        if isinstance(obj, Block) and name == "text" and conflict:
            result = merge_text(text_at(s, obj.id, base_version), obj.text or [], value)
            value = result.text
            copy_text = result.conflict_copy
            status = MERGED
        elif conflict:
            w.lost(obj, name, base_version)
            status = MERGED
        apply[name] = value
    w.change(obj, apply)
    if copy_text is not None:
        make_conflict_copy(w, obj, copy_text)
    return Outcome(status, obj, error)


def make_conflict_copy(w: Writer, block: Block, text: list) -> Block:
    """Rule 6: the server's text, kept as a new block right after the merged one."""
    s = w.session
    after = [b for b in siblings(s, block) if (b.position, b.id) > (block.position, block.id)]
    upper = next((b.position for b in after if b.position > block.position), None)
    copy = Block(id=str(uuid.uuid4()))
    w.create(copy, {
        "page_id": block.page_id, "parent_block_id": block.parent_block_id,
        "position": key_between(block.position, upper), "type": block.type, "text": text,
        "attrs": dict(block.attrs or {}), "ada_unreviewed": False, "conflict_of": block.id,
    }, SERVER_DEVICE)
    return copy


def apply_mutation(session: Session, device_id: str | None, m: Any, *, ada: bool = False) -> dict[str, Any]:
    """Apply one mutation inside the caller's transaction. Returns the result for the device.

    `ada=True` (REST/MCP calls made by Ada) marks pages and blocks `ada_unreviewed`.
    The caller commits, or rolls back if the status is `rejected`.
    """
    mid = m.get("mutation_id") if isinstance(m, dict) else None
    error = check_mutation(m)
    if error:
        return {"mutation_id": mid, "status": REJECTED, "row": None, "error": error, "extra_rows": []}

    seen = session.get(SeenMutation, mid)
    if seen is not None:
        obj = session.get(TABLES[seen.table_name], seen.row_id) if seen.table_name in TABLES else None
        return {"mutation_id": mid, "status": DUPLICATE, "row": row_json(obj) if obj else None,
                "error": None, "extra_rows": []}

    table, row_id = m["table"], m["row_id"]
    model = TABLES[table]
    base_version = m.get("base_version", 0)
    w = Writer(session, device_id, mid)
    obj = session.get(model, row_id)

    if m["op"] == "delete":
        if obj is not None and obj.deleted_at is None:
            snapshots.snapshot_if_idle(session, snapshots.pages_touched(table, obj, {}), w.now)
            cascade_delete(w, obj)
        outcome = Outcome(APPLIED, obj)
    else:
        try:
            clean = clean_fields(model, m.get("fields", {}))
        except (ValueError, PositionError) as exc:
            return {"mutation_id": mid, "status": REJECTED, "row": None, "error": str(exc), "extra_rows": []}
        # Before the first change to a page after 10 quiet minutes, keep a copy of it (issue #35).
        snapshots.snapshot_if_idle(session, snapshots.pages_touched(table, obj, clean), w.now)
        if ada and model in (Page, Block):
            clean["ada_unreviewed"] = True
        if obj is None:
            outcome = _create(w, model, row_id, clean)
        elif obj.deleted_at is not None and table not in EDIT_BEATS_DELETE:
            outcome = Outcome(IGNORED_DELETED, obj)  # delete wins for rows that hold no writing
        elif obj.deleted_at is not None:
            if isinstance(obj, Page):
                revive_page(w, obj)
            else:
                restore_group(w, obj)
            outcome = _update(w, obj, clean, base_version)
            outcome.status = RESTORED
        else:
            outcome = _update(w, obj, clean, base_version)
        if outcome.status == REJECTED:
            return {"mutation_id": mid, "status": REJECTED, "row": None, "error": outcome.error, "extra_rows": []}
        row = outcome.row
        # Whatever was written must be visible: no live block under a deleted parent or page.
        if isinstance(row, Block) and row.deleted_at is None:
            revive_block_ancestors(w, row)
        if isinstance(row, Placement) and row.deleted_at is None:
            page = session.get(Page, row.page_id)
            if page is not None and page.deleted_at is not None:
                revive_page(w, page)

    fix_home_placements(w, outcome.row)
    session.add(SeenMutation(mutation_id=mid, device_id=device_id, table_name=table, row_id=row_id,
                             status=outcome.status, created_at=w.now))
    session.flush()
    return {
        "mutation_id": mid, "status": outcome.status,
        "row": row_json(outcome.row) if outcome.row is not None else None,
        "error": outcome.error, "extra_rows": w.extra_rows(outcome.row),
        "_seq": w.last_seq,  # popped by `push`; internal
    }


def prune(session: Session) -> None:
    """Forget mutation ids and history older than 30 days (spec: dedupe window, notes_history),
    and page snapshots older than 90 days."""
    cutoff = (datetime.now(UTC) - timedelta(days=MEMORY_DAYS)).strftime("%Y-%m-%dT%H:%M:%S.%fZ")
    session.execute(sql_delete(SeenMutation).where(SeenMutation.created_at < cutoff))
    session.execute(sql_delete(History).where(History.created_at < cutoff))
    snapshots.prune(session)  # page snapshots are kept longer (90 days)


def push(session_factory, device_id: str | None, mutations: list[Any], *,
         ada: bool = False) -> tuple[list[dict[str, Any]], int | None]:
    """Apply each mutation in its own transaction, in order. Returns (results, newest change_seq or None)."""
    results: list[dict[str, Any]] = []
    last_seq: int | None = None
    with write_lock, session_factory() as session:
        prune(session)
        session.commit()
    for m in mutations:
        with write_lock:
            session = session_factory()
            try:
                result = apply_mutation(session, device_id, m, ada=ada)
                if result["status"] == REJECTED:
                    session.rollback()
                else:
                    session.commit()
            except Exception:
                session.rollback()
                raise
            finally:
                session.close()
        seq = result.pop("_seq", None)
        if seq is not None:
            last_seq = seq
        results.append(result)
    return results, last_seq


# --------------------------------------------------------------------------
# Pull
# --------------------------------------------------------------------------


def pull(session: Session, since: int, limit: int = PULL_DEFAULT) -> dict[str, Any]:
    """Every Notes row changed after `since`, oldest change first, tombstones included."""
    found: list[tuple[int, str, NotesRow]] = []
    for name, model in TABLES.items():
        query = select(model).where(model.change_seq > since).order_by(model.change_seq).limit(limit + 1)
        found.extend((obj.change_seq, name, obj) for obj in session.scalars(query))
    found.sort(key=lambda item: item[0])
    has_more = len(found) > limit
    found = found[:limit]
    return {
        "changes": [{"table": name, "row": row_json(obj)} for _, name, obj in found],
        "cursor": found[-1][0] if found else since,
        "has_more": has_more,
    }

