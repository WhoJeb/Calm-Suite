"""Calm Notes' tables (spec §2).

Every synced table is one class here. Two names matter:
- the **sync name** (`SYNC_NAME`, e.g. "blocks"): what devices, the REST API
  and the spec call the table;
- the **database name** (`__tablename__`, e.g. "notes_blocks"): prefixed with
  `notes_`, because Calm Time already owns a table called `favourites` in the
  same database (spec decision "server table names").

`__sync_fields__` lists the fields a device may send, and what each may hold
(fields.py checks them). Page *properties* are not in that list: a page's
`props` dict travels flattened as one field per property, `prop:<property id>`,
so two devices setting different properties of the same row never conflict.

Every synced row also carries the bookkeeping the sync engine needs:
- `version` (bumped on every change) and `change_seq` (a server-wide counter
  for "give me everything after N");
- `field_versions` / `field_devices`: per field, the version at which it last
  changed and the device that changed it. That is what lets the server tell
  "another device changed this field after you last saw it" (a conflict) from
  "you changed it yourself twice" (not a conflict).

A few columns are the server's own and never synced: `notes_blocks.plain` and
`notes_pages.search_text` hold plain text for search (search.py keeps them up
to date).

Position columns use the "C" collation on Postgres so that ORDER BY compares
by code point ("Z" < "a"), exactly like every client (spec decision on §3).
"""

from __future__ import annotations

from typing import Any, ClassVar

from sqlalchemy import JSON, BigInteger, Boolean, Index, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from calm_server.notes.db import Base
from calm_server.notes.fields import Field

PROP_PREFIX = "prop:"
SOURCES = ("mac", "android", "ada", "api", "import")
BLOCK_TYPES = (
    "paragraph", "heading_1", "heading_2", "heading_3", "bulleted_list_item", "numbered_list_item",
    "to_do", "toggle", "quote", "callout", "divider", "code", "mermaid", "image", "file", "bookmark",
    "page_link", "linked_view", "table_of_contents",
)
PROPERTY_TYPES = (
    "title", "text", "number", "select", "multi_select", "status", "date", "checkbox", "url", "email",
    "phone", "relation", "rollup", "formula", "created_time", "last_edited_time",
)
VIEW_TYPES = ("table", "board", "list", "calendar", "timeline")

# Code-point ordering for fractional keys on Postgres; SQLite's default (BINARY) already is.
PositionType = String(64).with_variant(String(64, collation="C"), "postgresql")


class NotesRow:
    """Mixin: the metadata columns of every synced Notes row."""

    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    version: Mapped[int] = mapped_column(Integer, default=1)
    created_at: Mapped[str] = mapped_column(String(32))
    updated_at: Mapped[str] = mapped_column(String(32))
    deleted_at: Mapped[str | None] = mapped_column(String(32), nullable=True)
    change_seq: Mapped[int] = mapped_column(BigInteger, index=True)
    field_versions: Mapped[dict] = mapped_column(JSON, default=dict)
    field_devices: Mapped[dict] = mapped_column(JSON, default=dict)

    SYNC_NAME: ClassVar[str] = ""
    __sync_fields__: ClassVar[dict[str, Field]] = {}
    __sync_required__: ClassVar[tuple[str, ...]] = ()


class Page(NotesRow, Base):
    __tablename__ = "notes_pages"
    SYNC_NAME = "pages"

    title: Mapped[str] = mapped_column(Text, default="")
    icon: Mapped[str | None] = mapped_column(String(64), nullable=True)
    cover: Mapped[str | None] = mapped_column(String(64), nullable=True)
    cover_position: Mapped[int] = mapped_column(Integer, default=50)
    database_id: Mapped[str | None] = mapped_column(String(36), nullable=True, index=True)
    is_database: Mapped[bool] = mapped_column(Boolean, default=False)
    is_template: Mapped[bool] = mapped_column(Boolean, default=False)
    template_of: Mapped[str | None] = mapped_column(String(36), nullable=True)
    journal_date: Mapped[str | None] = mapped_column(String(10), nullable=True)
    props: Mapped[dict] = mapped_column(JSON, default=dict)
    full_width: Mapped[bool] = mapped_column(Boolean, default=False)
    source: Mapped[str] = mapped_column(String(16), default="api")
    ada_unreviewed: Mapped[bool] = mapped_column(Boolean, default=False)
    search_text: Mapped[str] = mapped_column(Text, default="")  # server-only: property values as text

    __sync_fields__ = {
        "title": Field("text", default=""),
        "icon": Field("short", nullable=True),
        "cover": Field("sha256", nullable=True),
        "cover_position": Field("int", default=50, min_value=0, max_value=100),
        "database_id": Field("ref", nullable=True),
        "is_database": Field("bool", default=False),
        "is_template": Field("bool", default=False),
        "template_of": Field("ref", nullable=True),
        "journal_date": Field("date", nullable=True),
        "full_width": Field("bool", default=False),
        "source": Field("choice", default="api", choices=SOURCES),
        "ada_unreviewed": Field("bool", default=False),
    }


class Placement(NotesRow, Base):
    __tablename__ = "notes_placements"
    SYNC_NAME = "placements"

    page_id: Mapped[str] = mapped_column(String(36), index=True)
    parent_page_id: Mapped[str | None] = mapped_column(String(36), nullable=True, index=True)
    position: Mapped[str] = mapped_column(PositionType, default="a0")
    is_home: Mapped[bool] = mapped_column(Boolean, default=False)

    __sync_fields__ = {
        "page_id": Field("ref"),
        "parent_page_id": Field("ref", nullable=True),
        "position": Field("position", default="a0"),
        "is_home": Field("bool", default=False),
    }
    __sync_required__ = ("page_id",)


class Block(NotesRow, Base):
    __tablename__ = "notes_blocks"
    SYNC_NAME = "blocks"

    page_id: Mapped[str] = mapped_column(String(36), index=True)
    parent_block_id: Mapped[str | None] = mapped_column(String(36), nullable=True, index=True)
    position: Mapped[str] = mapped_column(PositionType, default="a0")
    type: Mapped[str] = mapped_column(String(32), default="paragraph")
    text: Mapped[list] = mapped_column(JSON, default=list)
    attrs: Mapped[dict] = mapped_column(JSON, default=dict)
    ada_unreviewed: Mapped[bool] = mapped_column(Boolean, default=False)
    conflict_of: Mapped[str | None] = mapped_column(String(36), nullable=True)
    plain: Mapped[str] = mapped_column(Text, default="")  # server-only: the text without marks, for search

    __sync_fields__ = {
        "page_id": Field("ref"),
        "parent_block_id": Field("ref", nullable=True),
        "position": Field("position", default="a0"),
        "type": Field("choice", default="paragraph", choices=BLOCK_TYPES),
        "text": Field("richtext", default=[]),
        "attrs": Field("object", default={}),
        "ada_unreviewed": Field("bool", default=False),
        "conflict_of": Field("ref", nullable=True),
    }
    __sync_required__ = ("page_id",)


class Property(NotesRow, Base):
    __tablename__ = "notes_properties"
    SYNC_NAME = "properties"

    database_id: Mapped[str] = mapped_column(String(36), index=True)
    name: Mapped[str] = mapped_column(Text, default="")
    type: Mapped[str] = mapped_column(String(32), default="text")
    config: Mapped[dict] = mapped_column(JSON, default=dict)
    position: Mapped[str] = mapped_column(PositionType, default="a0")

    __sync_fields__ = {
        "database_id": Field("ref"),
        "name": Field("text", default=""),
        "type": Field("choice", default="text", choices=PROPERTY_TYPES),
        "config": Field("object", default={}),
        "position": Field("position", default="a0"),
    }
    __sync_required__ = ("database_id", "type")


class View(NotesRow, Base):
    __tablename__ = "notes_views"
    SYNC_NAME = "views"

    database_id: Mapped[str] = mapped_column(String(36), index=True)
    name: Mapped[str] = mapped_column(Text, default="")
    type: Mapped[str] = mapped_column(String(16), default="table")
    config: Mapped[dict] = mapped_column(JSON, default=dict)
    position: Mapped[str] = mapped_column(PositionType, default="a0")

    __sync_fields__ = {
        "database_id": Field("ref"),
        "name": Field("text", default=""),
        "type": Field("choice", default="table", choices=VIEW_TYPES),
        "config": Field("object", default={}),
        "position": Field("position", default="a0"),
    }
    __sync_required__ = ("database_id",)


class Favourite(NotesRow, Base):
    __tablename__ = "notes_favourites"
    SYNC_NAME = "favourites"

    page_id: Mapped[str] = mapped_column(String(36), index=True)
    position: Mapped[str] = mapped_column(PositionType, default="a0")

    __sync_fields__ = {
        "page_id": Field("ref"),
        "position": Field("position", default="a0"),
    }
    __sync_required__ = ("page_id",)


class Asset(NotesRow, Base):
    __tablename__ = "notes_assets"
    SYNC_NAME = "assets"

    sha256: Mapped[str] = mapped_column(String(64), index=True)
    mime: Mapped[str] = mapped_column(String(128), default="application/octet-stream")
    bytes: Mapped[int] = mapped_column(BigInteger, default=0)
    filename: Mapped[str] = mapped_column(Text, default="")
    width: Mapped[int | None] = mapped_column(Integer, nullable=True)
    height: Mapped[int | None] = mapped_column(Integer, nullable=True)

    __sync_fields__ = {
        "sha256": Field("sha256"),
        "mime": Field("short", default="application/octet-stream"),
        "bytes": Field("int", default=0, min_value=0),
        "filename": Field("text", default=""),
        "width": Field("int", nullable=True, min_value=0),
        "height": Field("int", nullable=True, min_value=0),
    }
    __sync_required__ = ("sha256",)


# Sync name -> class, in the order pulls list tables (any order works; this one is readable).
TABLES: dict[str, type[NotesRow]] = {
    m.SYNC_NAME: m for m in (Page, Placement, Block, Property, View, Favourite, Asset)
}
# Tables where an edit brings a deleted row back ("edit beats delete", spec §9 rule 3).
EDIT_BEATS_DELETE = ("pages", "placements", "blocks")


# --------------------------------------------------------------------------
# Server bookkeeping (not synced)
# --------------------------------------------------------------------------


class SeenMutation(Base):
    """Mutation ids already applied (30 days), so a retried push is answered `duplicate`."""

    __tablename__ = "notes_mutations"
    mutation_id: Mapped[str] = mapped_column(String(64), primary_key=True)
    device_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    table_name: Mapped[str] = mapped_column(String(32))
    row_id: Mapped[str] = mapped_column(String(36))
    status: Mapped[str] = mapped_column(String(20))
    created_at: Mapped[str] = mapped_column(String(32), index=True)


class History(Base):
    """`notes_history`: old values, kept 30 days.

    kind "version": a block's text at a version (written whenever a block's text
    changes), so the text merge can find the text a device started from.
    kind "lost": a field value that lost a conflict (incoming wins), so it can be
    recovered by hand.
    """

    __tablename__ = "notes_history"
    pk: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    kind: Mapped[str] = mapped_column(String(16))
    table_name: Mapped[str] = mapped_column(String(32))
    row_id: Mapped[str] = mapped_column(String(36))
    field: Mapped[str] = mapped_column(String(80))
    value: Mapped[Any] = mapped_column(JSON, nullable=True)
    version: Mapped[int] = mapped_column(Integer)                       # row version the value belongs to
    winning_version: Mapped[int | None] = mapped_column(Integer, nullable=True)
    device_id: Mapped[str | None] = mapped_column(String(36), nullable=True)        # who wrote this value
    winning_device_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    mutation_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    created_at: Mapped[str] = mapped_column(String(32), index=True)

    __table_args__ = (Index("ix_notes_history_row", "table_name", "row_id", "version"),)


class Link(Base):
    """The backlinks index: block X (on page P) links to page T, by a mention or a page_link block.

    Rebuilt for a block every time the block is written (search.py), so it is
    always in step with the blocks; never synced.
    """

    __tablename__ = "notes_links"
    pk: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    source_block_id: Mapped[str] = mapped_column(String(36), index=True)
    source_page_id: Mapped[str] = mapped_column(String(36), index=True)
    target_page_id: Mapped[str] = mapped_column(String(36), index=True)


class IdempotentResponse(Base):
    """REST writes with an `Idempotency-Key` header: the first answer, replayed on retries (30 days)."""

    __tablename__ = "notes_idempotency"
    key: Mapped[str] = mapped_column(String(300), primary_key=True)  # device id + method + path + key
    status_code: Mapped[int] = mapped_column(Integer)
    body: Mapped[Any] = mapped_column(JSON)
    created_at: Mapped[str] = mapped_column(String(32), index=True)


class PageSnapshot(Base):
    """`notes_page_snapshots`: a whole page as it was at one moment, kept 90 days (issue #35).

    A snapshot is taken just before the first edit to a page after it has been
    left alone for 10 minutes (and just before a restore, so a restore can be
    undone). It is a safety net for "I deleted half this page yesterday", which
    `notes_history` (30 days, one field at a time) can't answer.

    Never synced: devices only ever see the *result* of a restore, which arrives
    as ordinary row changes. snapshots.py explains the rules.
    """

    __tablename__ = "notes_page_snapshots"
    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    page_id: Mapped[str] = mapped_column(String(36), index=True)
    created_at: Mapped[str] = mapped_column(String(32), index=True)
    reason: Mapped[str] = mapped_column(String(16))       # "idle" or "before_restore"
    title: Mapped[str] = mapped_column(Text, default="")  # copied out of `page`, for listing
    block_count: Mapped[int] = mapped_column(Integer, default=0)
    page: Mapped[dict] = mapped_column(JSON)              # the page row, as devices see it (sync.row_json)
    blocks: Mapped[list] = mapped_column(JSON)            # its live blocks, the same way


NOTES_COUNTER = "notes_change_seq"  # the row in the shared `counters` table that numbers Notes changes
