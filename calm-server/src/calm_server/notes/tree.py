"""The page tree: who sits under whom (spec §2 placements).

A page appears in the sidebar through *placements*: (page, parent page or root,
position). A page may have several placements ("multi-homing"); exactly one is
its *home*, which gives the page its breadcrumb path. Database rows have no
placements: they live inside their database.
"""

from __future__ import annotations

from sqlalchemy import select
from sqlalchemy.orm import Session

from calm_server.notes.models import Page, Placement


def ancestors_of(session: Session, page_id: str | None) -> set[str]:
    """`page_id` and every page above it, through ANY of its live placements (used for cycle checks).

    A database row's database counts as its parent.
    """
    found: set[str] = set()
    todo = [page_id] if page_id else []
    while todo:
        current = todo.pop()
        if current in found:
            continue
        found.add(current)
        todo.extend(session.scalars(select(Placement.parent_page_id).where(
            Placement.page_id == current, Placement.deleted_at.is_(None), Placement.parent_page_id.is_not(None))))
        page = session.get(Page, current)
        if page is not None and page.database_id:
            todo.append(page.database_id)
    return found


def home_parent(session: Session, page_id: str) -> str | None:
    """The parent page of the page's home placement (None = at the root, or no placement)."""
    page = session.get(Page, page_id)
    if page is not None and page.database_id:
        return page.database_id
    home = session.scalars(select(Placement).where(
        Placement.page_id == page_id, Placement.deleted_at.is_(None)).order_by(
        Placement.is_home.desc(), Placement.created_at, Placement.id).limit(1)).first()
    return home.parent_page_id if home else None


def path_of(session: Session, page_id: str) -> list[str]:
    """Titles from the root down to the page's parent, along home placements (the breadcrumb)."""
    titles: list[str] = []
    seen = {page_id}
    parent = home_parent(session, page_id)
    while parent and parent not in seen:
        seen.add(parent)
        page = session.get(Page, parent)
        if page is None:
            break
        titles.append(page.title or "Untitled")
        parent = home_parent(session, parent)
    return list(reversed(titles))
