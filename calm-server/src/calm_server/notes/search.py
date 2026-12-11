"""Full-text search and the backlinks index (issue #15).

Two jobs, both kept current by the sync engine on every write:

1. **Search text.** A block's text is rich-text JSON, which databases can't
   search well, so every time a block is written we also store its plain text in
   `notes_blocks.plain`; a page's property values go into
   `notes_pages.search_text`. Searching then looks at page titles, those two
   columns, and nothing else.
   - On Postgres (Tower) we use real full-text search: `to_tsvector` /
     `to_tsquery` with the 'simple' configuration (no language stemming, since
     notes mix languages and names) and a prefix match per word, so "meet"
     finds "meeting".
   - On SQLite (the Mac prototype and the tests) a LIKE per word does the same
     job well enough for one person's notes.
   Results rank title hits first, then by most recently edited.

2. **Backlinks.** Which pages link to a page? Every write of a block rebuilds
   that block's rows in `notes_links` from its mentions and its `page_link`
   target, so "what links here" is one indexed query, correct after any
   create, edit, delete or restore.
"""

from __future__ import annotations

import re
from typing import Any

from sqlalchemy import and_, delete, func, or_, select
from sqlalchemy.orm import Session

from calm_server.notes.richtext import mentioned_page_ids, plain_text

SNIPPET_RADIUS = 60
WORD_RE = re.compile(r"\w+", re.UNICODE)


# --------------------------------------------------------------------------
# Keeping the index current (called by sync.Writer on every write)
# --------------------------------------------------------------------------


def _titles(session: Session, page_ids: list[str]) -> dict[str, str]:
    from calm_server.notes.models import Page

    if not page_ids:
        return {}
    rows = session.execute(select(Page.id, Page.title).where(Page.id.in_(page_ids))).all()
    return {pid: title for pid, title in rows}


def link_targets(block: Any) -> list[str]:
    """Pages a block links to: its mentions, plus the target of a page_link block."""
    targets = list(mentioned_page_ids(block.text or []))
    if block.type == "page_link" and isinstance((block.attrs or {}).get("page_id"), str):
        targets.append(block.attrs["page_id"])
    return sorted(set(targets))


def index_block(session: Session, block: Any) -> None:
    from calm_server.notes.models import Link

    with session.no_autoflush:
        mentions = mentioned_page_ids(block.text or [])
        text = plain_text(block.text or [], _titles(session, mentions))
    attrs = block.attrs or {}
    extra = [plain_text(attrs.get("caption")) if isinstance(attrs.get("caption"), list) else "",
             str(attrs.get("title") or ""), str(attrs.get("url") or "")]
    block.plain = " ".join(part for part in [text, *extra] if part)
    session.execute(delete(Link).where(Link.source_block_id == block.id))
    if block.deleted_at is None:
        for target in link_targets(block):
            session.add(Link(source_block_id=block.id, source_page_id=block.page_id, target_page_id=target))


def index_page(session: Session, page: Any) -> None:
    """Property values as searchable text (text, url, email, phone, number and option names)."""
    from calm_server.notes.models import Property

    if not page.database_id or not page.props:
        page.search_text = ""
        return
    with session.no_autoflush:
        props = session.scalars(select(Property).where(Property.database_id == page.database_id)).all()
    parts: list[str] = []
    for prop in props:
        value = page.props.get(prop.id)
        if value is None:
            continue
        if prop.type == "text" and isinstance(value, list):
            parts.append(plain_text(value))
        elif prop.type in ("url", "email", "phone") and isinstance(value, str):
            parts.append(value)
        elif prop.type == "number" and isinstance(value, (int, float)):
            parts.append(str(value))
        elif prop.type in ("select", "status", "multi_select"):
            names = {o.get("id"): o.get("name", "") for o in (prop.config or {}).get("options") or []}
            for option_id in value if isinstance(value, list) else [value]:
                if option_id in names:
                    parts.append(names[option_id])
    page.search_text = " ".join(p for p in parts if p)


# --------------------------------------------------------------------------
# Searching
# --------------------------------------------------------------------------


def words(q: str) -> list[str]:
    return [w.lower() for w in WORD_RE.findall(q or "")][:12]


def _matches(session: Session, column, terms: list[str]):
    """SQL condition: `column` contains every term (tsvector on Postgres, LIKE on SQLite)."""
    if session.get_bind().dialect.name == "postgresql":
        query = " & ".join(f"{t}:*" for t in terms)
        return func.to_tsvector("simple", func.coalesce(column, "")).op("@@")(func.to_tsquery("simple", query))
    conditions = []
    for term in terms:
        escaped = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        conditions.append(func.lower(column).like(f"%{escaped}%", escape="\\"))
    return and_(*conditions)


def snippet(text: str, terms: list[str]) -> str:
    """A short piece of `text` around the first match, with every matching word in **bold**."""
    lower = text.lower()
    hits = [lower.find(t) for t in terms if lower.find(t) >= 0]
    first = min(hits) if hits else 0
    start = max(0, first - SNIPPET_RADIUS)
    end = min(len(text), first + SNIPPET_RADIUS * 2)
    piece = text[start:end]
    pattern = re.compile("|".join(re.escape(t) for t in sorted(terms, key=len, reverse=True)), re.IGNORECASE)
    piece = pattern.sub(lambda m: f"**{m.group(0)}**", piece)
    return ("…" if start > 0 else "") + piece + ("…" if end < len(text) else "")


def search(session: Session, q: str, *, database_id: str | None = None, under: str | None = None,
           updated_after: str | None = None, limit: int = 20) -> list[dict[str, Any]]:
    """Pages matching `q` in their title, content or property values. Title hits rank first."""
    from calm_server.notes.models import Block, Page
    from calm_server.notes.tree import ancestors_of, path_of

    terms = words(q)
    if not terms:
        return []
    live_page = and_(Page.deleted_at.is_(None), Page.is_template.is_(False))
    title_hits = set(session.scalars(select(Page.id).where(live_page, _matches(session, Page.title, terms))))
    prop_hits = set(session.scalars(select(Page.id).where(live_page, _matches(session, Page.search_text, terms))))
    block_hits: dict[str, str] = {}
    for page_id, plain in session.execute(
        select(Block.page_id, Block.plain).where(Block.deleted_at.is_(None), _matches(session, Block.plain, terms))
        .order_by(Block.position, Block.id)
    ):
        block_hits.setdefault(page_id, plain)

    ids = title_hits | prop_hits | set(block_hits)
    if not ids:
        return []
    filters = [Page.id.in_(ids), live_page]
    if database_id:
        filters.append(Page.database_id == database_id)
    if updated_after:
        filters.append(Page.updated_at >= updated_after)
    pages = session.scalars(select(Page).where(*filters)).all()
    if under:
        pages = [p for p in pages if p.id != under and under in ancestors_of(session, p.id)]
    pages.sort(key=lambda p: (p.id not in title_hits, _desc(p.updated_at)))

    out = []
    for page in pages[:limit]:
        if page.id in block_hits:
            snip = snippet(block_hits[page.id], terms)
        elif page.id in prop_hits and page.id not in title_hits:
            snip = snippet(page.search_text, terms)
        else:
            snip = snippet(page.title, terms)
        database = session.get(Page, page.database_id) if page.database_id else None
        out.append({"page_id": page.id, "title": page.title, "path": path_of(session, page.id),
                    "snippet": snip, "database": database.title if database else None,
                    "database_id": page.database_id, "updated_at": page.updated_at})
    return out


def _desc(text: str | None) -> tuple:
    """Sort key that puts later timestamps first (they are fixed-width ISO strings)."""
    return tuple(-ord(c) for c in (text or ""))


def backlinks(session: Session, page_id: str) -> list[dict[str, Any]]:
    """Live pages that mention or link to `page_id`, each with the linking blocks' text."""
    from calm_server.notes.models import Block, Link, Page
    from calm_server.notes.tree import path_of

    rows = session.execute(
        select(Link.source_page_id, Block.id, Block.plain)
        .join(Block, Block.id == Link.source_block_id)
        .join(Page, Page.id == Link.source_page_id)
        .where(Link.target_page_id == page_id, Block.deleted_at.is_(None), Page.deleted_at.is_(None),
               or_(Link.source_page_id != page_id))
        .order_by(Link.source_page_id, Block.position, Block.id)
    ).all()
    grouped: dict[str, list[dict[str, str]]] = {}
    for source_page_id, block_id, plain in rows:
        grouped.setdefault(source_page_id, []).append({"block_id": block_id, "text": plain})
    out = []
    for source_page_id, blocks in grouped.items():
        page = session.get(Page, source_page_id)
        out.append({"page_id": page.id, "title": page.title, "path": path_of(session, page.id), "blocks": blocks})
    out.sort(key=lambda r: (r["title"].lower(), r["page_id"]))
    return out
