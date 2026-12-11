"""What Ada's REST API and MCP tools actually do (spec §10, §11). One implementation for both.

`routes.py` (HTTP) and `mcp.py` (Ada's tools) are thin wrappers around these
functions, so a page made over REST and one made by an MCP tool are the same.

Two rules shape everything here:

1. **Every write goes through the sync engine** (`sync.apply_mutation`), as if
   Ada were one more device. So her changes get versions and change_seqs, the
   Mac and the phone pull them like any other change, and all the conflict
   rules (cascades, restores, home placements) apply unchanged. Writes made for
   Ada's own token are marked `ada_unreviewed`, which the apps show as the
   little `a` badge until a person edits the block.
2. **Names or ids, never guesses.** Ada says "the Reading list database" or
   "Status: Doing". A name is matched case-insensitively and exactly; no match
   is `not_found` with the closest names, two matches are `ambiguous` with
   `candidates`, so Ada can ask which one was meant. Nothing is ever created
   from a misspelt name.

A write call runs in ONE database transaction (`writing()`): if anything fails
halfway (a bad property value on the third row), nothing is saved.
"""

from __future__ import annotations

import difflib
import os
import re
import uuid
from contextlib import contextmanager
from datetime import UTC, date, datetime, timedelta
from typing import Any, Iterator
from zoneinfo import ZoneInfo

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from calm_server.notes import db, query, search
from calm_server.notes import formula as fx
from calm_server.notes.errors import ambiguous, invalid, not_found
from calm_server.notes.fields import is_uuid
from calm_server.notes.markdown import blocks_to_markdown, markdown_to_blocks
from calm_server.notes.models import (
    PROP_PREFIX,
    TABLES,
    Asset,
    Block,
    Favourite,
    IdempotentResponse,
    Page,
    Placement,
    Property,
    View,
)
from calm_server.notes.positions import key_between
from calm_server.notes.richtext import normalise, plain
from calm_server.notes.sync import MEMORY_DAYS, REJECTED, apply_mutation, now_iso, write_lock
from calm_server.notes.tree import path_of

DEFAULT_TIMEZONE = "Australia/Sydney"
JOURNAL_TITLE = "Journal"
TRASH_DAYS = 30
COLOURS = ("grey", "blue", "green", "yellow", "orange", "red", "purple", "pink")
GLYPHS = ("●", "■", "▲", "◆", "○", "□")
COMPUTED_TYPES = ("formula", "rollup", "created_time", "last_edited_time")


def zone() -> ZoneInfo:
    """The server's home timezone (CALM_TIMEZONE), for 'today' and relative dates."""
    try:
        return ZoneInfo(os.environ.get("CALM_TIMEZONE") or DEFAULT_TIMEZONE)
    except Exception:  # noqa: BLE001 - a typo in .env must not break Notes
        return ZoneInfo(DEFAULT_TIMEZONE)


def local_now() -> datetime:
    return datetime.now(zone()).replace(tzinfo=None)


def is_ada(device: Any) -> bool:
    """Ada's token is the device named "ada" (made with `calm-admin add-device --name ada`)."""
    return (getattr(device, "name", "") or "").strip().lower() == "ada"


# ==========================================================================
# Writing: one transaction, every change through the sync engine
# ==========================================================================


class Ops:
    """The write handle a service function gets: a session plus `write()`."""

    def __init__(self, session: Session, device_id: str | None, ada: bool):
        self.session = session
        self.device_id = device_id
        self.ada = ada
        self.last_seq: int | None = None

    @property
    def source(self) -> str:
        return "ada" if self.ada else "api"

    def write(self, table: str, row_id: str, fields: dict[str, Any] | None = None, *, op: str = "upsert",
              allow_cycle_error: bool = False) -> dict[str, Any]:
        """Apply one mutation now. Based on the row's current version: the server's own edit never conflicts."""
        current = self.session.get(TABLES[table], row_id)
        mutation = {"mutation_id": str(uuid.uuid4()), "table": table, "row_id": row_id, "op": op,
                    "base_version": current.version if current is not None else 0}
        if op == "upsert":
            mutation["fields"] = fields or {}
        result = apply_mutation(self.session, self.device_id, mutation, ada=self.ada)
        if result["status"] == REJECTED:
            raise invalid(result["error"])
        if result.get("error") == "cycle" and not allow_cycle_error:
            raise invalid("that move would put the page inside itself (or one of its own sub-pages)")
        seq = result.pop("_seq", None)
        if seq is not None:
            self.last_seq = seq
        return result


@contextmanager
def writing(device_id: str | None, ada: bool) -> Iterator[Ops]:
    """`with writing(device.id, ada) as ops:` -> all writes commit together, then streams are nudged."""
    with write_lock:
        session = db.session_factory()()
        ops = Ops(session, device_id, ada)
        try:
            yield ops
            session.commit()
        except Exception:
            session.rollback()
            raise
        finally:
            session.close()
    db.announce(ops.last_seq)


def run_write(device: Any, idempotency_key: str | None, scope: str, fn) -> Any:
    """Run `fn(ops)` as one write. With an Idempotency-Key, a retry gets the first answer back.

    The key is remembered per device and per endpoint (`scope`) for 30 days,
    in the same transaction as the write itself, so "applied but the answer got
    lost" is impossible: either both are saved or neither.
    """
    device_id = getattr(device, "id", None)
    key = f"{device_id}:{scope}:{idempotency_key}"[:300] if idempotency_key else None
    with writing(device_id, is_ada(device)) as ops:
        if key:
            cutoff = (datetime.now(UTC) - timedelta(days=MEMORY_DAYS)).strftime("%Y-%m-%dT%H:%M:%S.%fZ")
            seen = ops.session.get(IdempotentResponse, key)
            if seen is not None and seen.created_at >= cutoff:
                return seen.body
            if seen is not None:
                ops.session.delete(seen)
                ops.session.flush()
        body = fn(ops)
        if key:
            ops.session.add(IdempotentResponse(key=key, status_code=200, body=body, created_at=now_iso()))
        return body


# ==========================================================================
# Finding things by name or id
# ==========================================================================


def _brief(page: Page, session: Session) -> dict[str, Any]:
    return {"id": page.id, "title": page.title, "path": path_of(session, page.id),
            "database": page.database_id is not None}


def _live_pages(session: Session, *where) -> list[Page]:
    return list(session.scalars(select(Page).where(Page.deleted_at.is_(None), *where)))


def resolve_page(session: Session, ref: Any, *, what: str = "page", database_id: str | None = None,
                 databases_only: bool = False) -> Page:
    """An id, a title, or a title path like "Projects/Calm" -> exactly one live page, or a helpful error."""
    if not isinstance(ref, str) or not ref.strip():
        raise invalid(f"{what} must be a title or an id")
    ref = ref.strip()
    if is_uuid(ref.lower()):
        page = session.get(Page, ref.lower())
        if page is not None and page.deleted_at is None and (not databases_only or page.is_database):
            return page
        raise not_found(f"no live {what} with id {ref}")
    where = []
    if database_id:
        where.append(Page.database_id == database_id)
    if databases_only:
        where.append(Page.is_database.is_(True))
    pages = _live_pages(session, *where)
    wanted = ref.lower()
    matches = [p for p in pages if (p.title or "").strip().lower() == wanted]
    if not matches and "/" in ref:
        return _resolve_path(session, ref, what)
    if len(matches) == 1:
        return matches[0]
    if len(matches) > 1:
        raise ambiguous(f"{len(matches)} {what}s are called {ref!r}; say which one (by id)",
                        [_brief(p, session) for p in matches])
    titles = {(p.title or "").strip().lower(): p for p in pages}
    close = difflib.get_close_matches(wanted, list(titles), n=5, cutoff=0.5)
    raise not_found(f"no {what} called {ref!r}", [_brief(titles[t], session) for t in close])


def _resolve_path(session: Session, ref: str, what: str) -> Page:
    """"Projects/Calm Notes": follow placements from the root, one title at a time."""
    parent: str | None = None
    page: Page | None = None
    for part in [p.strip().lower() for p in ref.split("/") if p.strip()]:
        children = session.scalars(select(Page).join(Placement, Placement.page_id == Page.id).where(
            Placement.deleted_at.is_(None), Page.deleted_at.is_(None),
            Placement.parent_page_id.is_(None) if parent is None else Placement.parent_page_id == parent)).all()
        matches = {p.id: p for p in children if (p.title or "").strip().lower() == part}
        if len(matches) != 1:
            if matches:
                raise ambiguous(f"{what} path {ref!r} is ambiguous at {part!r}",
                                [_brief(p, session) for p in matches.values()])
            raise not_found(f"no {what} at path {ref!r} (stopped at {part!r})")
        page = next(iter(matches.values()))
        parent = page.id
    if page is None:
        raise invalid(f"{what} path is empty")
    return page


def resolve_database(session: Session, ref: Any) -> Page:
    return resolve_page(session, ref, what="database", databases_only=True)


def live_properties(session: Session, database_id: str) -> list[Property]:
    rows = session.scalars(select(Property).where(Property.database_id == database_id,
                                                  Property.deleted_at.is_(None))).all()
    return sorted(rows, key=lambda p: (p.position, p.id))


def _prop_dict(p: Property) -> dict[str, Any]:
    return {"id": p.id, "name": p.name, "type": p.type, "config": dict(p.config or {})}


def resolve_property(props: list[dict[str, Any]], ref: str) -> dict[str, Any]:
    """A property of this database by id or (case-insensitive) name."""
    if ref in ("title", "created_time", "last_edited_time"):
        return {"id": ref, "name": ref, "type": ref, "config": {}}
    for p in props:
        if p["id"] == ref:
            return p
    matches = [p for p in props if p["name"].strip().lower() == str(ref).strip().lower()]
    if len(matches) == 1:
        return matches[0]
    candidates = [{"id": p["id"], "name": p["name"], "type": p["type"]} for p in (matches or props)]
    if matches:
        raise ambiguous(f"{len(matches)} properties are called {ref!r}", candidates)
    raise not_found(f"no property called {ref!r} in this database", candidates)


def resolve_option(prop: dict[str, Any], ref: Any) -> str:
    """A select/status/multi-select option by id or name -> its id."""
    options = (prop.get("config") or {}).get("options") or []
    for o in options:
        if o.get("id") == ref:
            return o["id"]
    matches = [o for o in options if str(o.get("name", "")).strip().lower() == str(ref).strip().lower()]
    if len(matches) == 1:
        return matches[0]["id"]
    raise (ambiguous if matches else not_found)(
        f"{prop['name']!r} has {'several options' if matches else 'no option'} called {ref!r}",
        [{"id": o.get("id"), "name": o.get("name")} for o in (matches or options)])


# ==========================================================================
# Reading pages
# ==========================================================================


def page_blocks(session: Session, page_id: str) -> list[Block]:
    return list(session.scalars(select(Block).where(Block.page_id == page_id, Block.deleted_at.is_(None))))


def block_tree(blocks: list[Block]) -> list[dict[str, Any]]:
    """Live block rows -> the nested tree markdown.py works on (siblings in (position, id) order)."""
    by_parent: dict[str | None, list[Block]] = {}
    ids = {b.id for b in blocks}
    for b in blocks:
        parent = b.parent_block_id if b.parent_block_id in ids else None  # orphans surface at the top
        by_parent.setdefault(parent, []).append(b)

    def build(parent: str | None, seen: frozenset) -> list[dict[str, Any]]:
        out = []
        for b in sorted(by_parent.get(parent, []), key=lambda x: (x.position, x.id)):
            if b.id in seen:
                continue
            out.append({"id": b.id, "type": b.type, "text": list(b.text or []), "attrs": dict(b.attrs or {}),
                        "ada_unreviewed": b.ada_unreviewed, "conflict_of": b.conflict_of,
                        "children": build(b.id, seen | {b.id})})
        return out

    return build(None, frozenset())


def _tree_page_ids(tree: list[dict[str, Any]]) -> set[str]:
    found: set[str] = set()
    for b in tree:
        found.update(r["mention"]["page_id"] for r in b.get("text") or [] if "mention" in r)
        if b["type"] == "page_link" and (b.get("attrs") or {}).get("page_id"):
            found.add(b["attrs"]["page_id"])
        found |= _tree_page_ids(b.get("children") or [])
    return found


def tree_markdown(session: Session, tree: list[dict[str, Any]]) -> str:
    ids = sorted(_tree_page_ids(tree))
    titles = {pid: t for pid, t in session.execute(
        select(Page.id, Page.title).where(Page.id.in_(ids), Page.deleted_at.is_(None))).all()} if ids else {}
    files = {sha: name for sha, name in session.execute(
        select(Asset.sha256, Asset.filename).where(Asset.deleted_at.is_(None))).all() if name}
    return blocks_to_markdown(tree, titles, files)


def read_page(session: Session, ref: str, fmt: str = "markdown") -> dict[str, Any]:
    """A page with its properties (by name) and its content as Markdown or as blocks."""
    if fmt not in ("markdown", "blocks"):
        raise invalid("format must be markdown or blocks")
    page = resolve_page(session, ref)
    tree = block_tree(page_blocks(session, page.id))
    out: dict[str, Any] = {"page": page_summary(session, page)}
    if page.database_id:
        ctx = query_context(session, session.get(Page, page.database_id))
        row = _row_dict(page)
        out["properties"] = {p["name"]: display_value(row, p, ctx) for p in ctx.properties if p["type"] != "title"}
    if page.is_database:
        out["database"] = describe_database(session, page.id)
    if fmt == "markdown":
        out["markdown"] = tree_markdown(session, tree)
    else:
        out["blocks"] = tree
    return out


def page_summary(session: Session, page: Page) -> dict[str, Any]:
    database = session.get(Page, page.database_id) if page.database_id else None
    return {
        "id": page.id, "title": page.title, "icon": page.icon, "path": path_of(session, page.id),
        "database": database.title if database else None, "database_id": page.database_id,
        "is_database": page.is_database, "is_template": page.is_template, "journal_date": page.journal_date,
        "ada_unreviewed": page.ada_unreviewed, "created_at": page.created_at, "updated_at": page.updated_at,
    }


def backlinks(session: Session, ref: str) -> dict[str, Any]:
    page = resolve_page(session, ref)
    return {"page_id": page.id, "title": page.title, "backlinks": search.backlinks(session, page.id)}


def search_pages(session: Session, q: str, database: str | None = None, under: str | None = None,
                 updated_after: str | None = None, limit: int = 20) -> list[dict[str, Any]]:
    database_id = resolve_database(session, database).id if database else None
    under_id = resolve_page(session, under).id if under else None
    if updated_after and not re.match(r"^\d{4}-\d{2}-\d{2}", updated_after):
        raise invalid("updated_after must be a date like 2026-12-01 (or a full UTC timestamp)")
    return search.search(session, q, database_id=database_id, under=under_id, updated_after=updated_after,
                         limit=max(1, min(int(limit or 20), 100)))


# ==========================================================================
# Writing pages and blocks
# ==========================================================================


def _all_pages_for_links(session: Session) -> list[dict[str, Any]]:
    return [{"id": pid, "title": t} for pid, t in session.execute(
        select(Page.id, Page.title).where(Page.deleted_at.is_(None))).all()]


def insert_tree(ops: Ops, page_id: str, tree: list[dict[str, Any]], parent_block_id: str | None = None,
                after: str | None = None, before: str | None = None) -> list[str]:
    """Create block rows for a tree, in order, between positions `after` and `before`. Returns new ids."""
    created: list[str] = []
    previous = after
    for node in tree:
        block_id = str(uuid.uuid4())
        position = key_between(previous, before)
        ops.write("blocks", block_id, {
            "page_id": page_id, "parent_block_id": parent_block_id, "position": position,
            "type": node["type"], "text": node.get("text") or [], "attrs": node.get("attrs") or {},
        })
        created.append(block_id)
        created += insert_tree(ops, page_id, node.get("children") or [], block_id)
        previous = position
    return created


def _last_top_position(session: Session, page_id: str) -> str | None:
    tops = [b for b in page_blocks(session, page_id) if b.parent_block_id is None]
    return max((b.position for b in tops), default=None)


def _end_of_tree(session: Session, parent_page_id: str | None) -> str:
    rows = session.scalars(select(Placement.position).where(
        Placement.deleted_at.is_(None),
        Placement.parent_page_id.is_(None) if parent_page_id is None
        else Placement.parent_page_id == parent_page_id)).all()
    return key_between(max(rows), None) if rows else key_between(None, None)


def _parent_ref(session: Session, parent: Any) -> Page | None:
    """None / "" / "/" = the root of the tree."""
    if parent is None or (isinstance(parent, str) and parent.strip() in ("", "/")):
        return None
    return resolve_page(session, parent, what="parent page")


def create_page(ops: Ops, title: str, parent: Any = None, icon: str | None = None, markdown: str | None = None,
                template: Any = None, properties: list[dict[str, Any]] | None = None) -> dict[str, Any]:
    """A new page in the tree (or a new row, if `parent` is a database). With `properties` it is a database."""
    s = ops.session
    if not isinstance(title, str) or not title.strip():
        raise invalid("title is required")
    parent_page = _parent_ref(s, parent)
    template_page = resolve_page(s, template, what="template") if template else None
    if parent_page is not None and parent_page.is_database:
        if properties:
            raise invalid("a database row can't itself be a database here; create it at a normal page")
        return add_row(ops, parent_page.id, {}, markdown=markdown, title=title, icon=icon, template=template)

    page_id = str(uuid.uuid4())
    fields: dict[str, Any] = {"title": title.strip(), "source": ops.source}
    if icon is not None:
        fields["icon"] = icon
    elif template_page is not None and template_page.icon:
        fields["icon"] = template_page.icon
    if properties is not None:
        fields["is_database"] = True
    ops.write("pages", page_id, fields)
    parent_id = parent_page.id if parent_page else None
    ops.write("placements", str(uuid.uuid4()), {"page_id": page_id, "parent_page_id": parent_id,
                                                 "position": _end_of_tree(s, parent_id), "is_home": True})
    if properties is not None:
        _create_schema(ops, page_id, properties)
    block_ids = _fill_content(ops, page_id, markdown, template_page)
    return {"page_id": page_id, "title": fields["title"], "path": path_of(s, page_id), "block_ids": block_ids,
            "is_database": properties is not None}


def _fill_content(ops: Ops, page_id: str, markdown: str | None, template_page: Page | None) -> list[str]:
    s = ops.session
    ids: list[str] = []
    if template_page is not None:
        ids += insert_tree(ops, page_id, block_tree(page_blocks(s, template_page.id)))
    if markdown:
        tree = markdown_to_blocks(markdown, _all_pages_for_links(s))
        ids += insert_tree(ops, page_id, tree, after=_last_top_position(s, page_id))
    return ids


def update_page(ops: Ops, ref: str, title: str | None = None, icon: str | None = None,
                parent: Any = "__unchanged__") -> dict[str, Any]:
    """Rename, change the icon, or move a page (its home placement) under another parent."""
    s = ops.session
    page = resolve_page(s, ref)
    fields: dict[str, Any] = {}
    if title is not None:
        if not title.strip():
            raise invalid("title can't be empty")
        fields["title"] = title.strip()
    if icon is not None:
        fields["icon"] = icon or None
    if fields:
        ops.write("pages", page.id, fields)
    if parent != "__unchanged__":
        if page.database_id:
            raise invalid("a database row lives in its database and can't be moved in the tree")
        new_parent = _parent_ref(s, parent)
        new_parent_id = new_parent.id if new_parent else None
        home = s.scalars(select(Placement).where(Placement.page_id == page.id, Placement.deleted_at.is_(None))
                         .order_by(Placement.is_home.desc(), Placement.created_at)).first()
        position = _end_of_tree(s, new_parent_id)
        if home is None:
            ops.write("placements", str(uuid.uuid4()), {"page_id": page.id, "parent_page_id": new_parent_id,
                                                         "position": position, "is_home": True})
        elif home.parent_page_id != new_parent_id:
            ops.write("placements", home.id, {"parent_page_id": new_parent_id, "position": position})
    return {"page": page_summary(s, s.get(Page, page.id))}


def append_to_page(ops: Ops, ref: str, markdown: str, after_block_id: str | None = None) -> dict[str, Any]:
    """Add Markdown as new blocks at the end of the page, or right after one of its top-level blocks."""
    s = ops.session
    page = resolve_page(s, ref)
    if not isinstance(markdown, str) or not markdown.strip():
        raise invalid("markdown is required")
    tree = markdown_to_blocks(markdown, _all_pages_for_links(s))
    parent_block_id, after, before = None, _last_top_position(s, page.id), None
    if after_block_id:
        anchor = s.get(Block, after_block_id)
        if anchor is None or anchor.deleted_at is not None or anchor.page_id != page.id:
            raise not_found("after_block_id is not a live block of this page")
        parent_block_id, after = anchor.parent_block_id, anchor.position
        later = sorted((b.position for b in page_blocks(s, page.id)
                        if b.parent_block_id == anchor.parent_block_id and b.position > anchor.position))
        before = later[0] if later else None
    ids = insert_tree(ops, page.id, tree, parent_block_id, after, before)
    return {"page_id": page.id, "block_ids": ids}


def trash_page(ops: Ops, ref: str) -> dict[str, Any]:
    """Delete = move to Trash: a tombstone (with its blocks etc.), restorable for 30 days."""
    page = resolve_page(ops.session, ref)
    result = ops.write("pages", page.id, op="delete")
    deleted_at = result["row"]["deleted_at"]
    return {"page_id": page.id, "title": page.title, "deleted_at": deleted_at,
            "restorable_until": _plus_days(deleted_at, TRASH_DAYS)}


def _plus_days(stamp: str, days: int) -> str:
    at = datetime.strptime(stamp, "%Y-%m-%dT%H:%M:%S.%fZ") + timedelta(days=days)
    return at.strftime("%Y-%m-%dT%H:%M:%S.%fZ")


def list_trash(session: Session) -> list[dict[str, Any]]:
    """Pages deleted in the last 30 days. Rows deleted together with their database are listed under it."""
    cutoff = (datetime.now(UTC) - timedelta(days=TRASH_DAYS)).strftime("%Y-%m-%dT%H:%M:%S.%fZ")
    pages = session.scalars(select(Page).where(Page.deleted_at.is_not(None), Page.deleted_at >= cutoff)).all()
    by_id = {p.id: p for p in pages}
    out = []
    for p in pages:
        database = by_id.get(p.database_id or "")
        if database is not None and database.deleted_at == p.deleted_at:
            continue  # it went with its database; restoring the database brings it back
        out.append({"page_id": p.id, "title": p.title, "deleted_at": p.deleted_at,
                    "restorable_until": _plus_days(p.deleted_at, TRASH_DAYS), "is_database": p.is_database,
                    "database_id": p.database_id})
    out.sort(key=lambda r: r["deleted_at"], reverse=True)
    return out


def restore_page(ops: Ops, page_id: str) -> dict[str, Any]:
    """Undo a delete: the page, and everything its delete took with it, come back."""
    page = ops.session.get(Page, page_id)
    if page is None:
        raise not_found("no page with that id")
    if page.deleted_at is None:
        return {"page": page_summary(ops.session, page), "restored": False}
    ops.write("pages", page.id, {})  # an edit to a deleted page restores it (rule 3)
    return {"page": page_summary(ops.session, ops.session.get(Page, page.id)), "restored": True}


# ==========================================================================
# Home (Calm Dashboard's Notes panel)
# ==========================================================================


def home(session: Session, limit: int = 5) -> dict[str, Any]:
    """Pinned pages (the favourites, in their order) and the `limit` most recently edited live pages.

    A page's `edited_at` is the later of its own `updated_at` and the newest `updated_at` of any of its
    blocks (deleted blocks too: removing text is an edit), because typing in a page changes only its
    blocks. `recent` leaves out pages in the Trash, database rows, templates and anything already pinned.
    """
    block_edits = dict(session.execute(
        select(Block.page_id, func.max(Block.updated_at)).group_by(Block.page_id)).all())

    def item(page: Page) -> dict[str, Any]:
        edited = max(page.updated_at, block_edits.get(page.id) or "")
        return {"id": page.id, "title": page.title, "icon": page.icon, "edited_at": edited}

    favourites = session.scalars(select(Favourite).where(Favourite.deleted_at.is_(None))).all()
    pinned: list[dict[str, Any]] = []
    seen: set[str] = set()
    for fav in sorted(favourites, key=lambda f: (f.position, f.id)):
        page = session.get(Page, fav.page_id)
        if page is None or page.deleted_at is not None or page.id in seen:
            continue
        seen.add(page.id)
        pinned.append(item(page))

    candidates = [item(p) for p in _live_pages(session, Page.database_id.is_(None), Page.is_template.is_(False))
                  if p.id not in seen]
    candidates.sort(key=lambda r: (r["edited_at"], r["id"]), reverse=True)
    return {"pinned": pinned, "recent": candidates[:limit]}


# ==========================================================================
# Databases
# ==========================================================================


def _option_list(names: list[Any]) -> list[dict[str, Any]]:
    out = []
    for i, name in enumerate(names):
        if isinstance(name, dict):
            out.append({"id": name.get("id") or f"opt-{uuid.uuid4().hex[:8]}", "name": str(name.get("name", "")),
                        "colour": name.get("colour") or COLOURS[i % len(COLOURS)],
                        "glyph": name.get("glyph") or GLYPHS[i % len(GLYPHS)]})
        else:
            out.append({"id": f"opt-{uuid.uuid4().hex[:8]}", "name": str(name),
                        "colour": COLOURS[i % len(COLOURS)], "glyph": GLYPHS[i % len(GLYPHS)]})
    return out


def _property_config(session: Session, spec: dict[str, Any], own_props: list[dict[str, Any]]) -> dict[str, Any]:
    """Turn Ada's friendly property description into the stored config (spec §4)."""
    t = spec.get("type")
    if t in ("select", "multi_select"):
        return {"options": _option_list(spec.get("options") or [])}
    if t == "status":
        options = _option_list(spec.get("options") or ["Not started", "In progress", "Done"])
        ids = [o["id"] for o in options]
        groups = {"todo": ids[:1], "doing": ids[1:-1], "done": ids[-1:] if len(ids) > 1 else []}
        return {"options": options, "groups": groups}
    if t == "number":
        fmt = spec.get("format") or "plain"
        if fmt not in ("plain", "integer", "percent", "aud", "usd"):
            raise invalid("number format must be plain, integer, percent, aud or usd")
        return {"format": fmt}
    if t == "relation":
        target = resolve_database(session, spec.get("database"))
        return {"database_id": target.id, "reverse_name": spec.get("reverse_name")}
    if t == "formula":
        expression = spec.get("expression")
        if not isinstance(expression, str) or not expression.strip():
            raise invalid("a formula property needs an expression")
        try:
            fx.parse(expression)
        except fx.FormulaError as exc:
            raise invalid(f"formula: {exc}") from exc
        return {"expression": expression}
    if t == "rollup":
        relation = resolve_property(own_props, spec.get("relation") or "")
        if relation["type"] != "relation":
            raise invalid("a rollup's relation must be a relation property")
        target_props = [_prop_dict(p) for p in live_properties(session, relation["config"]["database_id"])]
        target = resolve_property(target_props, spec.get("property") or "")
        return {"relation_property_id": relation["id"], "target_property_id": target["id"],
                "function": spec.get("function") or "count"}
    return {}


def _create_schema(ops: Ops, database_id: str, properties: list[dict[str, Any]]) -> None:
    """A new database's properties: the title column ("Name") first, then Ada's, then a table view."""
    s = ops.session
    if not isinstance(properties, list):
        raise invalid("properties must be a list of {name, type, …}")
    created: list[dict[str, Any]] = []
    position: str | None = None

    def add(name: str, type_: str, config: dict[str, Any]) -> None:
        nonlocal position
        position = key_between(position, None)
        prop_id = str(uuid.uuid4())
        ops.write("properties", prop_id, {"database_id": database_id, "name": name, "type": type_,
                                          "config": config, "position": position})
        created.append({"id": prop_id, "name": name, "type": type_, "config": config})

    title_spec = next((p for p in properties if isinstance(p, dict) and p.get("type") == "title"), None)
    add((title_spec or {}).get("name") or "Name", "title", {})
    for spec in properties:
        if not isinstance(spec, dict) or not isinstance(spec.get("name"), str) or not spec["name"].strip():
            raise invalid("each property needs a name and a type")
        if spec.get("type") == "title":
            continue
        if spec.get("type") not in TABLES["properties"].__sync_fields__["type"].choices:
            raise invalid(f"unknown property type {spec.get('type')!r}")
        if spec["name"].strip().lower() in {c["name"].lower() for c in created}:
            raise invalid(f"two properties are called {spec['name']!r}")
        add(spec["name"].strip(), spec["type"], _property_config(s, spec, created))
    ops.write("views", str(uuid.uuid4()), {"database_id": database_id, "name": "Table", "type": "table",
                                           "config": {"filter": None, "sorts": [], "group_by": None,
                                                      "visible": [c["id"] for c in created]},
                                           "position": key_between(None, None)})


def list_databases(session: Session) -> list[dict[str, Any]]:
    out = []
    for page in _live_pages(session, Page.is_database.is_(True), Page.is_template.is_(False)):
        rows = session.scalars(select(Page.id).where(Page.database_id == page.id, Page.deleted_at.is_(None))).all()
        out.append({"id": page.id, "title": page.title, "icon": page.icon, "path": path_of(session, page.id),
                    "rows": len(rows)})
    out.sort(key=lambda d: (d["title"].lower(), d["id"]))
    return out


def _reverse_properties(session: Session, database_id: str) -> list[dict[str, Any]]:
    """Relations other databases point at this one, seen from this side (computed, never stored)."""
    out = []
    for prop in session.scalars(select(Property).where(Property.deleted_at.is_(None),
                                                       Property.type == "relation")):
        if (prop.config or {}).get("database_id") != database_id:
            continue
        source = session.get(Page, prop.database_id)
        if source is None or source.deleted_at is not None:
            continue
        name = (prop.config or {}).get("reverse_name") or f"{source.title} ({prop.name})"
        out.append({"id": f"reverse:{prop.id}", "name": name, "type": "relation",
                    "config": {"database_id": prop.database_id, "reverse_of": prop.id}})
    return out


def describe_database(session: Session, ref: str) -> dict[str, Any]:
    """The schema: properties (with option names), computed reverse relations, and saved views."""
    database = resolve_database(session, ref)
    props = [_prop_dict(p) for p in live_properties(session, database.id)]
    described = []
    for p in props + _reverse_properties(session, database.id):
        item: dict[str, Any] = {"id": p["id"], "name": p["name"], "type": p["type"]}
        config = p["config"]
        if p["type"] in ("select", "multi_select", "status"):
            item["options"] = [o.get("name") for o in config.get("options") or []]
        if p["type"] == "status":
            names = {o.get("id"): o.get("name") for o in config.get("options") or []}
            item["groups"] = {g: [names.get(i) for i in ids] for g, ids in (config.get("groups") or {}).items()}
        if p["type"] == "relation":
            target = session.get(Page, config.get("database_id") or "")
            item["database"] = target.title if target else None
            item["database_id"] = config.get("database_id")
            if p["id"].startswith("reverse:"):
                item["computed"] = True
        if p["type"] == "formula":
            item["expression"] = config.get("expression")
        if p["type"] == "rollup":
            item["config"] = config
        if p["type"] == "number":
            item["format"] = config.get("format", "plain")
        described.append(item)
    views = sorted(session.scalars(select(View).where(View.database_id == database.id,
                                                      View.deleted_at.is_(None))).all(),
                   key=lambda v: (v.position, v.id))
    rows = session.scalars(select(Page.id).where(Page.database_id == database.id, Page.deleted_at.is_(None))).all()
    return {"id": database.id, "title": database.title, "path": path_of(session, database.id),
            "rows": len(rows), "properties": described,
            "views": [{"id": v.id, "name": v.name, "type": v.type, "config": v.config} for v in views]}


# --- query ------------------------------------------------------------------


def _row_dict(page: Any) -> dict[str, Any]:
    return {"id": page.id, "title": page.title, "created_at": page.created_at, "updated_at": page.updated_at,
            "props": page.props or {}, "database_id": page.database_id}


def query_context(session: Session, database: Page) -> query.Context:
    """Everything a view query needs: this database's properties (+ reverse relations), related pages."""
    props = [_prop_dict(p) for p in live_properties(session, database.id)]
    reverse_props = _reverse_properties(session, database.id)
    reverse: dict[str, dict[str, list[str]]] = {}
    for rp in reverse_props:
        source_prop = rp["config"]["reverse_of"]
        mapping: dict[str, list[str]] = {}
        for row_id, props_value in session.execute(select(Page.id, Page.props).where(
                Page.database_id == rp["config"]["database_id"], Page.deleted_at.is_(None))):
            for target in (props_value or {}).get(source_prop) or []:
                mapping.setdefault(target, []).append(row_id)
        reverse[rp["id"]] = mapping
    all_props = props + reverse_props
    # Related pages (titles for relations; their props for rollups) and their databases' schemas.
    related_dbs = {p["config"].get("database_id") for p in all_props if p["type"] == "relation"}
    related_dbs.discard(None)
    pages: dict[str, dict[str, Any]] = {}
    properties_by_db: dict[str, list[dict[str, Any]]] = {database.id: all_props}
    for db_id in related_dbs:
        properties_by_db.setdefault(db_id, [_prop_dict(p) for p in live_properties(session, db_id)])
        for row in session.execute(select(Page.id, Page.title, Page.created_at, Page.updated_at, Page.props,
                                          Page.database_id).where(Page.database_id == db_id,
                                                                  Page.deleted_at.is_(None))):
            pages[row.id] = {"id": row.id, "title": row.title, "created_at": row.created_at,
                             "updated_at": row.updated_at, "props": row.props or {}, "database_id": row.database_id}
    now = local_now()
    return query.Context(properties=all_props, today=now.date(), now=now, zone=zone(), pages=pages,
                         properties_by_db=properties_by_db, reverse=reverse)


def load_rows(session: Session, database_id: str) -> list[dict[str, Any]]:
    """All live rows of a database as plain dicts (one query, no ORM objects: fast for 5,000 rows)."""
    return [{"id": r.id, "title": r.title, "created_at": r.created_at, "updated_at": r.updated_at,
             "props": r.props or {}, "database_id": r.database_id}
            for r in session.execute(select(Page.id, Page.title, Page.created_at, Page.updated_at, Page.props,
                                            Page.database_id).where(Page.database_id == database_id,
                                                                    Page.deleted_at.is_(None),
                                                                    Page.is_template.is_(False)))]


def display_value(row: dict[str, Any], prop: dict[str, Any], ctx: query.Context) -> Any:
    """A property value as Ada reads it: option names, related titles, computed results."""
    t = prop["type"]
    if t == "title":
        return row.get("title") or ""
    if t in ("select", "status"):
        v = query.raw_value(row, prop, ctx)
        names = {o.get("id"): o.get("name") for o in prop["config"].get("options") or []}
        return names.get(v) if v else None
    if t == "multi_select":
        names = {o.get("id"): o.get("name") for o in prop["config"].get("options") or []}
        return [names[v] for v in query.raw_value(row, prop, ctx)]
    if t == "relation":
        return [{"id": pid, "title": (ctx.pages.get(pid) or {}).get("title") or "Untitled"}
                for pid in query.raw_value(row, prop, ctx)]
    if t == "date":
        v = query.raw_value(row, prop, ctx)
        return v if isinstance(v, dict) and v.get("start") else None
    if t == "formula":
        return fx.to_json(query.formula_value(row, prop, ctx))
    if t == "rollup":
        kind, v = query.rollup_cell(row, prop, ctx)
        return None if v is None else (int(v) if kind == "number" and float(v).is_integer() else v)
    if t == "number":
        v = query.raw_value(row, prop, ctx)
        return int(v) if isinstance(v, float) and v.is_integer() else v
    return query.raw_value(row, prop, ctx)


# Which filter ops each property type understands (spec §7). The query engine quietly ignores an op it
# doesn't know (a half-built filter in the app must not hide every row), which is right for the UI but
# wrong for Ada: an AI that invents "is_within" would get every row back and believe it was filtered.
# So the Ada-facing path checks ops up front and answers with the valid ones.
_EMPTY_OPS = ("is_empty", "is_not_empty")
_TEXT_OPS = ("is", "is_not", "contains", "does_not_contain", "starts_with", "ends_with")
_NUMBER_OPS = ("=", "!=", ">", ">=", "<", "<=")
_DATE_OPS = ("is", "before", "after", "on_or_before", "on_or_after")
_OPS_BY_TYPE: dict[str, tuple[str, ...]] = {
    **{t: _TEXT_OPS for t in query.TEXT_TYPES},
    "number": _NUMBER_OPS,
    "select": ("is", "is_not"),
    "status": ("is", "is_not", "in_group"),
    "multi_select": ("contains", "does_not_contain"),
    "relation": ("contains", "does_not_contain"),
    "checkbox": ("is",),
    "date": _DATE_OPS,
    "created_time": _DATE_OPS,
    "last_edited_time": _DATE_OPS,
    # A formula or rollup's kind depends on its result, so any op of any kind may make sense.
    "formula": tuple(dict.fromkeys(_TEXT_OPS + _NUMBER_OPS + _DATE_OPS)),
    "rollup": tuple(dict.fromkeys(_TEXT_OPS + _NUMBER_OPS + _DATE_OPS)),
}
_RELATIVE_DATES = ("today", "tomorrow", "yesterday", "this_week", "next_week", "past_7_days",
                   "next_7_days", "this_month")
_STATUS_GROUPS = ("todo", "doing", "done")


def _check_filter_op(prop: dict[str, Any], op: str, value: Any) -> None:
    """Refuse an op (or relative date) the engine would silently ignore, naming the valid choices."""
    allowed = _OPS_BY_TYPE.get(prop["type"], ()) + _EMPTY_OPS
    if op not in allowed:
        raise invalid(f"{prop['name']!r} is a {prop['type']} property: op {op!r} isn't supported. "
                      f"Use one of: {', '.join(allowed)}")
    if op in _EMPTY_OPS or value is None or value == "":
        return  # no value yet: the engine skips such a condition (e.g. half-built in a saved view)
    if prop["type"] in ("date", "created_time", "last_edited_time") or (
            prop["type"] in ("formula", "rollup") and isinstance(value, dict)):
        if isinstance(value, dict):
            if value.get("relative") not in _RELATIVE_DATES:
                raise invalid(f"relative date {value.get('relative')!r} isn't supported. "
                              f"Use one of: {', '.join(_RELATIVE_DATES)} — or a YYYY-MM-DD date")
        elif not (isinstance(value, str) and _is_day(value[:10])):
            raise invalid(f"{prop['name']!r} needs a YYYY-MM-DD date or {{\"relative\": \"past_7_days\"}}-style value")
    if op == "in_group" and value not in _STATUS_GROUPS:
        raise invalid(f"in_group needs one of: {', '.join(_STATUS_GROUPS)}")


def _is_day(text: str) -> bool:
    try:
        date.fromisoformat(text)
        return len(text) == 10
    except ValueError:
        return False


def _translate_filter(session: Session, flt: Any, props: list[dict[str, Any]]) -> Any:
    """Property names -> ids, option names -> option ids (Ada may use names everywhere)."""
    if flt is None:
        return None
    if not isinstance(flt, dict):
        raise invalid("filter must be an object (a condition, or {\"and\": [...]} / {\"or\": [...]})")
    for group in ("and", "or"):
        if group in flt:
            children = flt[group]
            if not isinstance(children, list):
                raise invalid(f"{group} must be a list")
            return {group: [_translate_filter(session, c, props) for c in children]}
    if "property" not in flt or "op" not in flt:
        raise invalid("a filter condition needs property and op")
    prop = resolve_property(props, str(flt["property"]))
    value = flt.get("value")
    _check_filter_op(prop, str(flt["op"]), value)
    if prop["type"] in ("select", "status", "multi_select") and flt["op"] in ("is", "is_not", "contains",
                                                                               "does_not_contain") \
            and isinstance(value, str) and value:
        value = resolve_option(prop, value)
    if prop["type"] == "relation" and isinstance(value, str) and value and not is_uuid(value):
        target = prop["config"].get("database_id")
        value = resolve_page(session, value, what="related page", database_id=target).id
    return {"property": prop["id"], "op": flt["op"], "value": value}


def query_database(session: Session, ref: str, flt: Any = None, sorts: Any = None, limit: int = 50,
                   cursor: str | None = None, view: str | None = None) -> dict[str, Any]:
    """Rows of a database that match a filter, in sort order, a page at a time (cursor = offset)."""
    database = resolve_database(session, ref)
    ctx = query_context(session, database)
    props = ctx.properties
    if view:
        views = session.scalars(select(View).where(View.database_id == database.id, View.deleted_at.is_(None))).all()
        chosen = [v for v in views if v.id == view or v.name.strip().lower() == view.strip().lower()]
        if len(chosen) != 1:
            raise (ambiguous if chosen else not_found)(f"view {view!r}",
                                                       [{"id": v.id, "name": v.name} for v in views])
        config = chosen[0].config or {}
        flt = config.get("filter") if flt is None else flt
        sorts = config.get("sorts") if sorts is None else sorts
    flt = _translate_filter(session, flt, props)
    if sorts is not None and not isinstance(sorts, list):
        raise invalid("sorts must be a list of {property, direction}")
    translated_sorts = []
    for spec in sorts or []:
        if not isinstance(spec, dict) or "property" not in spec:
            raise invalid("each sort needs a property")
        direction = spec.get("direction", "asc")
        if direction not in ("asc", "desc"):
            raise invalid("direction must be asc or desc")
        translated_sorts.append({"property": resolve_property(props, str(spec["property"]))["id"],
                                 "direction": direction})
    try:
        offset = int(cursor or 0)
    except ValueError:
        raise invalid("cursor must be the next_cursor from a previous query") from None
    limit = max(1, min(int(limit or 50), 500))
    rows = query.run(load_rows(session, database.id), flt, translated_sorts, ctx)
    page_rows = rows[offset:offset + limit]
    shown = [p for p in props if p["type"] != "title"]
    return {
        "database_id": database.id, "database": database.title, "total": len(rows),
        "rows": [{"id": r["id"], "title": r["title"],
                  "properties": {p["name"]: display_value(r, p, ctx) for p in shown}} for r in page_rows],
        "next_cursor": str(offset + limit) if offset + limit < len(rows) else None,
    }


# --- rows ---------------------------------------------------------------------


def stored_value(session: Session, prop: dict[str, Any], value: Any) -> Any:
    """A value as Ada writes it ("Doing", "2026-12-14", ["Home", "Work"]) -> the stored form (spec §4)."""
    t = prop["type"]
    name = prop["name"]
    if value is None or value == "" or value == []:
        return False if t == "checkbox" else None
    if t in COMPUTED_TYPES:
        raise invalid(f"{name!r} is computed ({t}) and can't be set")
    if t == "text":
        if isinstance(value, str):
            return plain(value)
        try:
            return normalise(value)
        except ValueError as exc:
            raise invalid(f"{name}: {exc}") from exc
    if t == "number":
        if isinstance(value, bool):
            raise invalid(f"{name!r} needs a number")
        if isinstance(value, (int, float)):
            return value
        try:
            number = float(str(value).replace(",", "").strip())
        except ValueError:
            raise invalid(f"{name!r} needs a number, not {value!r}") from None
        return int(number) if number.is_integer() else number
    if t in ("select", "status"):
        return resolve_option(prop, value)
    if t == "multi_select":
        items = [v.strip() for v in value.split(",")] if isinstance(value, str) else list(value)
        return [resolve_option(prop, v) for v in items if v]
    if t == "date":
        return _date_value(name, value)
    if t == "checkbox":
        if isinstance(value, bool):
            return value
        text = str(value).strip().lower()
        if text in ("true", "yes", "1", "checked", "done"):
            return True
        if text in ("false", "no", "0", "unchecked"):
            return False
        raise invalid(f"{name!r} is a checkbox: true or false")
    if t in ("url", "email", "phone"):
        return str(value)
    if t == "relation":
        target = prop["config"].get("database_id")
        items = value if isinstance(value, list) else [value]
        return [resolve_page(session, v, what="related page", database_id=target).id for v in items]
    raise invalid(f"{name!r} has an unknown type {t}")


def _date_value(name: str, value: Any) -> dict[str, Any]:
    if isinstance(value, dict):
        start = value.get("start")
        end = value.get("end")
        tz = value.get("tz")
    else:
        start, end, tz = value, None, None
    if isinstance(start, str) and start.strip().lower() in ("today", "tomorrow", "yesterday"):
        offset = {"today": 0, "tomorrow": 1, "yesterday": -1}[start.strip().lower()]
        start = (local_now().date() + timedelta(days=offset)).isoformat()
    for v in (start, end):
        if v is None:
            continue
        if not isinstance(v, str) or not re.match(r"^\d{4}-\d{2}-\d{2}(T\d{2}:\d{2})?$", v):
            raise invalid(f"{name!r} needs a date like 2026-12-14 or 2026-12-14T09:30")
    if tz is not None:
        try:
            ZoneInfo(tz)
        except Exception:  # noqa: BLE001
            raise invalid(f"{name!r}: unknown timezone {tz!r}") from None
    return {"start": start, "end": end, "tz": tz}


def _props_fields(session: Session, database_id: str, values: Any) -> tuple[dict[str, Any], str | None]:
    """{"Status": "Doing", …} -> ({"prop:<id>": stored}, new title or None)."""
    if not isinstance(values, dict):
        raise invalid("properties must be an object like {\"Status\": \"Doing\"}")
    props = [_prop_dict(p) for p in live_properties(session, database_id)]
    fields: dict[str, Any] = {}
    title: str | None = None
    for key, value in values.items():
        if str(key).strip().lower() == "title":
            title = str(value)
            continue
        prop = resolve_property(props, str(key))
        if prop["type"] == "title":
            title = str(value)
            continue
        fields[PROP_PREFIX + prop["id"]] = stored_value(session, prop, value)
    return fields, title


def add_row(ops: Ops, database: Any, properties: Any, markdown: str | None = None, title: str | None = None,
            icon: str | None = None, template: Any = None) -> dict[str, Any]:
    """A new row (page) in a database, with property values by name, and optional Markdown content."""
    s = ops.session
    db_page = database if isinstance(database, Page) else resolve_database(s, database)
    template_page = resolve_page(s, template, what="template") if template else None
    fields, prop_title = _props_fields(s, db_page.id, properties or {})
    if template_page is not None:
        for key, value in (template_page.props or {}).items():
            fields.setdefault(PROP_PREFIX + key, value)
    row_title = (title if title is not None else prop_title) or ""
    row_id = str(uuid.uuid4())
    ops.write("pages", row_id, {"title": row_title.strip(), "database_id": db_page.id, "source": ops.source,
                                **({"icon": icon} if icon else {}), **fields})
    block_ids = _fill_content(ops, row_id, markdown, template_page)
    ctx = query_context(s, db_page)
    row = _row_dict(s.get(Page, row_id))
    return {"page_id": row_id, "title": row["title"], "database_id": db_page.id, "database": db_page.title,
            "properties": {p["name"]: display_value(row, p, ctx) for p in ctx.properties if p["type"] != "title"},
            "block_ids": block_ids}


def update_row(ops: Ops, row_ref: str, properties: Any) -> dict[str, Any]:
    s = ops.session
    row = resolve_page(s, row_ref, what="row")
    if not row.database_id:
        raise invalid("that page is not a database row")
    fields, title = _props_fields(s, row.database_id, properties or {})
    if title is not None:
        fields["title"] = title.strip()
    if fields:
        ops.write("pages", row.id, fields)
    database = s.get(Page, row.database_id)
    ctx = query_context(s, database)
    fresh = _row_dict(s.get(Page, row.id))
    return {"page_id": row.id, "title": fresh["title"], "database": database.title,
            "properties": {p["name"]: display_value(fresh, p, ctx) for p in ctx.properties if p["type"] != "title"}}


# ==========================================================================
# The daily note
# ==========================================================================


def journal_database(ops: Ops) -> Page:
    """The Journal database, made on first use (a normal database with a Date property)."""
    s = ops.session
    found = sorted(_live_pages(s, Page.is_database.is_(True), Page.database_id.is_(None)),
                   key=lambda p: (p.created_at, p.id))
    journals = [p for p in found if (p.title or "").strip().lower() == JOURNAL_TITLE.lower()]
    if journals:
        return journals[0]
    created = create_page(ops, JOURNAL_TITLE, icon="📔", properties=[{"name": "Date", "type": "date"}])
    return s.get(Page, created["page_id"])


def daily_note(ops: Ops, day: str) -> dict[str, Any]:
    """Today's (or any day's) row of the Journal, made if it doesn't exist yet."""
    s = ops.session
    text = (day or "today").strip().lower()
    if text in ("today", "tomorrow", "yesterday"):
        the_day = local_now().date() + timedelta(days={"today": 0, "tomorrow": 1, "yesterday": -1}[text])
    else:
        try:
            the_day = date.fromisoformat(text)
        except ValueError:
            raise invalid("day must be today, yesterday, tomorrow or YYYY-MM-DD") from None
    journal = journal_database(ops)
    iso = the_day.isoformat()
    row = s.scalars(select(Page).where(Page.database_id == journal.id, Page.journal_date == iso,
                                       Page.deleted_at.is_(None)).order_by(Page.created_at)).first()
    created = False
    if row is None:
        date_prop = next((p for p in live_properties(s, journal.id) if p.type == "date"), None)
        row_id = str(uuid.uuid4())
        fields: dict[str, Any] = {"title": f"{the_day:%a} {the_day.day} {the_day:%b %Y}", "database_id": journal.id,
                                  "journal_date": iso, "source": ops.source}
        if date_prop is not None:
            fields[PROP_PREFIX + date_prop.id] = {"start": iso, "end": None, "tz": None}
        ops.write("pages", row_id, fields)
        row = s.get(Page, row_id)
        created = True
    out = read_page(s, row.id)
    out["created"] = created
    return out

