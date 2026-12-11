"""Page snapshots: put a page back the way it was (issue #35).

Sync keeps every device up to date, which also means a mistake (half a page
deleted, a paste over the wrong block) reaches every device within seconds.
`notes_history` only remembers single field values for 30 days, which is enough
for the merge rules but not for "give me Tuesday's version of this page". So
the server keeps whole-page snapshots, as a safety net.

When a snapshot is taken
------------------------
Just BEFORE the first change to a page after it has been left alone for
`IDLE_MINUTES` (10). "A change to a page" is any write to its `pages` row or to
one of its blocks, from any path (sync push, REST, MCP), because they all go
through `sync.apply_mutation`, which calls `snapshot_if_idle` first.

"Left alone" means: the page row, its blocks (deleted ones too) and its newest
snapshot are all older than 10 minutes. Counting the newest snapshot is what
keeps it to one snapshot per quiet spell: a push that edits 40 blocks of the
page takes a snapshot on the first one, and the other 39 see a snapshot that
is seconds old. So a page someone types in all afternoon gets one snapshot
(from before they started), and a page edited in three separate sittings gets
three.

A brand-new page (empty title, no blocks) has nothing worth keeping, so it gets
no snapshot. Neither does a page that is in the Trash: the Trash already keeps
it, and an edit there is a restore.

Snapshots are kept `KEEP_DAYS` (90 days). Older ones are pruned whenever a new
snapshot is written and at the start of every sync push (`sync.prune`).

What a snapshot holds
---------------------
The page row and its live blocks, each exactly as a device would pull it
(`sync.row_json`), plus a copy of the title and the block count for listing.

Restoring
---------
`restore` writes the page back THROUGH the sync engine, as ordinary
mutations, so every device pulls the result like any other change:
- the page's title, icon, cover, cover position, width and property values go
  back to the snapshot's (properties added since are cleared);
- every block in the snapshot is written back with its saved fields (a block
  deleted since then is revived: "edit beats delete");
- every live block that is not in the snapshot (added since) is deleted.
Before any of that, the current state is snapshotted (reason
"before_restore"), so a restore can itself be undone by restoring that one.

What a restore does not touch: where the page sits in the tree (placements),
favourites, whether it is a database or a template, and for a database its
rows, properties and views. Those are not "the page's content".
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

from sqlalchemy import delete as sql_delete
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from calm_server.notes.errors import not_found
from calm_server.notes.fields import is_uuid
from calm_server.notes.models import PROP_PREFIX, Block, Page, PageSnapshot

IDLE_MINUTES = 10   # a page untouched this long gets a snapshot before its next change
KEEP_DAYS = 90      # snapshots older than this are deleted

STAMP = "%Y-%m-%dT%H:%M:%S.%fZ"  # the format of every Notes timestamp (sync.now_iso)

# The page fields a restore puts back. Not database_id / is_database / is_template /
# template_of / journal_date (what kind of page it is) or source / ada_unreviewed (who wrote it).
RESTORED_PAGE_FIELDS = ("title", "icon", "cover", "cover_position", "full_width")
# The block fields a restore puts back: all of a block's synced fields.
RESTORED_BLOCK_FIELDS = ("parent_block_id", "position", "type", "text", "attrs", "ada_unreviewed", "conflict_of")


def _shift(stamp: str, **delta: float) -> str:
    """`stamp` moved back by `delta` (e.g. minutes=10), in the same text format.

    Notes timestamps all have the same fixed format, so comparing them as text
    gives the same answer as comparing the times.
    """
    return (datetime.strptime(stamp, STAMP) - timedelta(**delta)).strftime(STAMP)


# --------------------------------------------------------------------------
# Taking snapshots
# --------------------------------------------------------------------------


def last_activity(session: Session, page_id: str) -> str | None:
    """The newest of: the page row's updated_at, its blocks' updated_at, its newest snapshot."""
    page = session.get(Page, page_id)
    stamps = [page.updated_at if page is not None else None]
    stamps.append(session.scalar(select(func.max(Block.updated_at)).where(Block.page_id == page_id)))
    stamps.append(session.scalar(select(func.max(PageSnapshot.created_at)).where(PageSnapshot.page_id == page_id)))
    found = [s for s in stamps if s]
    return max(found) if found else None


def take(session: Session, page: Page, now: str, reason: str) -> PageSnapshot | None:
    """Save the page as it is now. None (nothing saved) for an empty, untitled page."""
    from calm_server.notes.sync import row_json  # here, not at the top: sync imports this module

    blocks = session.scalars(select(Block).where(Block.page_id == page.id, Block.deleted_at.is_(None))
                             .order_by(Block.position, Block.id)).all()
    if not blocks and not (page.title or "").strip():
        return None
    snapshot = PageSnapshot(
        id=str(uuid.uuid4()), page_id=page.id, created_at=now, reason=reason, title=page.title or "",
        block_count=len(blocks), page=row_json(page), blocks=[row_json(b) for b in blocks],
    )
    session.add(snapshot)
    prune(session, now)
    session.flush()
    return snapshot


def snapshot_if_idle(session: Session, page_ids: set[str], now: str) -> None:
    """Called by sync.apply_mutation just before it changes these pages (or their blocks).

    Takes a snapshot of each page that has been quiet for IDLE_MINUTES.
    """
    quiet_since = _shift(now, minutes=IDLE_MINUTES)
    for page_id in sorted(page_ids):
        page = session.get(Page, page_id)
        if page is None or page.deleted_at is not None:
            continue  # a brand-new page, or one in the Trash (the Trash keeps it)
        last = last_activity(session, page_id)
        if last is not None and last <= quiet_since:
            take(session, page, now, "idle")


def pages_touched(table: str, obj: Any, fields: dict[str, Any]) -> set[str]:
    """The pages a mutation on `table` will change: the page itself, or a block's page.

    A block moved to another page changes both pages. A new row (obj None)
    changes nothing that already exists, except the page a new block lands on.
    """
    if table == "pages":
        return {obj.id} if obj is not None else set()
    if table == "blocks":
        found = {obj.page_id} if obj is not None else set()
        if isinstance(fields.get("page_id"), str):
            found.add(fields["page_id"])
        return found
    return set()


def prune(session: Session, now: str | None = None) -> None:
    """Delete snapshots older than KEEP_DAYS."""
    now = now or datetime.now(UTC).strftime(STAMP)
    session.execute(sql_delete(PageSnapshot).where(PageSnapshot.created_at < _shift(now, days=KEEP_DAYS)))


# --------------------------------------------------------------------------
# Reading them (REST and calm-admin)
# --------------------------------------------------------------------------


def summary(snapshot: PageSnapshot) -> dict[str, Any]:
    return {"id": snapshot.id, "page_id": snapshot.page_id, "created_at": snapshot.created_at,
            "reason": snapshot.reason, "title": snapshot.title, "block_count": snapshot.block_count}


def find_page(session: Session, ref: str) -> Page:
    """A page by id (even one in the Trash: its snapshots are still there), or by exact title."""
    from calm_server.notes.service import resolve_page

    if isinstance(ref, str) and is_uuid(ref.strip().lower()):
        page = session.get(Page, ref.strip().lower())
        if page is None:
            raise not_found(f"no page with id {ref}")
        return page
    return resolve_page(session, ref)


def list_for_page(session: Session, ref: str) -> dict[str, Any]:
    """A page's snapshots, newest first."""
    page = find_page(session, ref)
    rows = session.scalars(select(PageSnapshot).where(PageSnapshot.page_id == page.id)
                           .order_by(PageSnapshot.created_at.desc(), PageSnapshot.id)).all()
    return {"page_id": page.id, "title": page.title, "snapshots": [summary(r) for r in rows]}


def get_snapshot(session: Session, snapshot_id: str) -> PageSnapshot:
    snapshot = session.get(PageSnapshot, snapshot_id.strip().lower()) if isinstance(snapshot_id, str) else None
    if snapshot is None:
        raise not_found(f"no snapshot with id {snapshot_id}")
    return snapshot


def _blocks_from_json(rows: list[dict[str, Any]]) -> list[Block]:
    """Saved block rows -> Block objects (never added to the session) so service.block_tree can nest them."""
    return [Block(id=r["id"], page_id=r.get("page_id"), parent_block_id=r.get("parent_block_id"),
                  position=r.get("position") or "a0", type=r.get("type") or "paragraph",
                  text=list(r.get("text") or []), attrs=dict(r.get("attrs") or {}),
                  ada_unreviewed=bool(r.get("ada_unreviewed")), conflict_of=r.get("conflict_of"))
            for r in rows]


def read(session: Session, snapshot_id: str, fmt: str = "markdown") -> dict[str, Any]:
    """One snapshot: the saved page row, and its content as Markdown (or as a block tree with ids)."""
    from calm_server.notes.errors import invalid
    from calm_server.notes.service import block_tree, tree_markdown

    if fmt not in ("markdown", "blocks"):
        raise invalid("format must be markdown or blocks")
    snapshot = get_snapshot(session, snapshot_id)
    tree = block_tree(_blocks_from_json(snapshot.blocks or []))
    out: dict[str, Any] = {"snapshot": summary(snapshot), "page": dict(snapshot.page or {})}
    if fmt == "markdown":
        out["markdown"] = tree_markdown(session, tree)
    else:
        out["blocks"] = tree
    return out


# --------------------------------------------------------------------------
# Restoring one
# --------------------------------------------------------------------------


def _parents_first(rows: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Saved blocks ordered so a parent is written before its children (by depth, then position)."""
    by_id = {r["id"]: r for r in rows}

    def depth(row: dict[str, Any]) -> int:
        seen, d, parent = {row["id"]}, 0, row.get("parent_block_id")
        while parent in by_id and parent not in seen:
            seen.add(parent)
            d += 1
            parent = by_id[parent].get("parent_block_id")
        return d

    return sorted(rows, key=lambda r: (depth(r), r.get("position") or "", r["id"]))


def restore(ops, snapshot_id: str) -> dict[str, Any]:
    """Put the snapshot's page back, through the sync engine (`ops` is a service.Ops write handle)."""
    from calm_server.notes.sync import now_iso

    s = ops.session
    snapshot = get_snapshot(s, snapshot_id)
    page = s.get(Page, snapshot.page_id)
    if page is None:
        raise not_found("the page this snapshot belongs to no longer exists")

    # 1. Keep the current state, so this restore can be undone.
    undo = take(s, page, now_iso(), "before_restore")

    # 2. The page row: content fields, and property values (ones set since are cleared).
    saved_page = snapshot.page or {}
    fields = {name: saved_page[name] for name in RESTORED_PAGE_FIELDS if name in saved_page}
    fields.update({k: v for k, v in saved_page.items() if k.startswith(PROP_PREFIX)})
    for prop_id in (page.props or {}):
        fields.setdefault(PROP_PREFIX + prop_id, None)
    ops.write("pages", page.id, fields)  # also brings the page back if it is in the Trash

    # 3. Every saved block, parents first (a deleted one comes back: edit beats delete).
    wanted = {row["id"] for row in snapshot.blocks or []}
    for row in _parents_first(snapshot.blocks or []):
        block_fields = {name: row[name] for name in RESTORED_BLOCK_FIELDS if name in row}
        block_fields["page_id"] = page.id
        ops.write("blocks", row["id"], block_fields)

    # 4. Blocks added since the snapshot go (deleting a block takes its children with it).
    live = s.scalars(select(Block).where(Block.page_id == page.id, Block.deleted_at.is_(None))
                     .order_by(Block.position, Block.id)).all()
    extra = [b for b in live if b.id not in wanted]
    for block in extra:
        if block.deleted_at is None:  # not already taken by its parent's delete
            ops.write("blocks", block.id, op="delete")

    return {"page_id": page.id, "title": s.get(Page, page.id).title, "snapshot_id": snapshot.id,
            "restored_blocks": len(wanted), "removed_blocks": len(extra),
            "undo_snapshot_id": undo.id if undo is not None else None}
