"""The REST API for Ada (spec §10): `/v1/notes/…`, bearer token like everything else.

Each route checks the token, then calls one function in `service.py`; no rules
live here. Writes run through `service.run_write`, which:
- puts every change through the sync engine (so the apps pull Ada's edits),
- marks them `ada_unreviewed` when the token is Ada's,
- honours an `Idempotency-Key` header: a retried request gets the first answer.

Descriptions here are written for an AI reader: they say when to use a route
and what comes back, because Ada (or another agent) may read them.
"""

from __future__ import annotations

from typing import Any, Literal

from fastapi import APIRouter, Body, Depends, Header, Query
from pydantic import BaseModel, Field

from calm_server.notes import db, service, snapshots
from calm_server.time.auth import Device, require_device

router = APIRouter(prefix="/v1/notes", tags=["notes"])

IdempotencyKey = Header(None, alias="Idempotency-Key",
                        description="Any unique string. Retrying with the same key returns the first answer "
                                    "instead of writing twice.")
PageRef = "A page id, or its exact title (case-insensitive), or a title path like 'Projects/Calm'."


class PropertySpec(BaseModel):
    name: str
    type: str = Field(description="text, number, select, multi_select, status, date, checkbox, url, email, "
                                  "phone, relation, rollup, formula, created_time, last_edited_time")
    options: list[str] | None = Field(None, description="Option names for select, multi_select and status.")
    format: str | None = Field(None, description="number: plain, integer, percent, aud or usd.")
    database: str | None = Field(None, description="relation: the target database (title or id).")
    reverse_name: str | None = Field(None, description="relation: the column name shown on the target side.")
    expression: str | None = Field(None, description='formula: e.g. prop("Pages") / 30')
    relation: str | None = Field(None, description="rollup: the relation property (name or id).")
    property: str | None = Field(None, description="rollup: the property of the related rows (name or id).")
    function: str | None = Field(None, description="rollup: count, count_values, sum, average, min, max, "
                                                   "earliest, latest, percent_checked, show_original.")


class CreatePage(BaseModel):
    title: str = Field(description="The new page's title.")
    parent: str | None = Field(None, description=f"Where to put it. {PageRef} Omit for the top level. "
                                                 "If the parent is a database, the page becomes a row of it.")
    icon: str | None = Field(None, description="An emoji.")
    markdown: str | None = Field(None, description="Initial content, as Markdown.")
    template: str | None = Field(None, description="A template page whose content (and properties) to copy.")
    properties: list[PropertySpec] | None = Field(
        None, description="Give this to create a DATABASE: its columns (a title column 'Name' is added).")


class UpdatePage(BaseModel):
    title: str | None = None
    icon: str | None = Field(None, description='An emoji, or "" to remove it.')
    parent: str | None = Field(None, description=f"Move it under this page. {PageRef} null or '/' = top level.")


class Append(BaseModel):
    markdown: str = Field(description="Content to add, as Markdown.")
    after_block_id: str | None = Field(None, description="Insert after this top-level block instead of at the end.")


class Query_(BaseModel):
    filter: dict[str, Any] | None = Field(
        None, description='Property names or ids, option names or ids: {"and": [{"property": "Status", '
                          '"op": "is", "value": "Doing"}]}. Ops per type as in the spec §7.')
    sorts: list[dict[str, Any]] | None = Field(None, description='[{"property": "Due", "direction": "asc"}]')
    limit: int = Field(50, ge=1, le=500)
    cursor: str | None = Field(None, description="next_cursor from the previous answer.")
    view: str | None = Field(None, description="Use a saved view's filter and sorts (name or id).")


class NewRow(BaseModel):
    properties: dict[str, Any] = Field(default_factory=dict, description='{"Status": "Doing", "Due": "2026-12-14"}; '
                                                                         'the title column (or "title") names the row.')
    markdown: str | None = Field(None, description="The row's page content, as Markdown.")
    template: str | None = Field(None, description="A template page to copy content and values from.")


class RowUpdate(BaseModel):
    properties: dict[str, Any] = Field(description="Only the properties to change; null clears a value.")


# --------------------------------------------------------------------------
# Reading
# --------------------------------------------------------------------------


@router.get("/search", summary="Find pages by words in their title, content or property values")
def search(
    q: str = Query(description="Words to find (every word must match; prefixes match)."),
    database: str | None = Query(None, description="Only rows of this database (title or id)."),
    under: str | None = Query(None, description="Only pages under this page in the tree."),
    updated_after: str | None = Query(None, description="Only pages edited on/after this date (YYYY-MM-DD)."),
    limit: int = Query(20, ge=1, le=100),
    device: Device = Depends(require_device),
) -> list[dict[str, Any]]:
    """Title matches come first, then by most recently edited. Each result has page_id, title, path
    (breadcrumb titles), snippet (the match in **bold**) and database (title, or null)."""
    with db.session_scope() as s:
        return service.search_pages(s, q, database, under, updated_after, limit)


@router.get("/pages/{page}", summary="Read a page: properties and content as Markdown (or blocks)")
def read_page(
    page: str,
    format: Literal["markdown", "blocks"] = Query("markdown", description="markdown (default) or blocks (with ids)."),
    device: Device = Depends(require_device),
) -> dict[str, Any]:
    """`page` is an id or a title. Rows of databases include `properties` by name; databases include their
    schema. Use format=blocks when you need block ids (e.g. for after_block_id)."""
    with db.session_scope() as s:
        return service.read_page(s, page, format)


@router.get("/pages/{page}/backlinks", summary="Pages that mention or link to this page")
def backlinks(page: str, device: Device = Depends(require_device)) -> dict[str, Any]:
    with db.session_scope() as s:
        return service.backlinks(s, page)


@router.get("/pages/{page}/snapshots", summary="Saved earlier versions of a page, newest first")
def page_snapshots(page: str, device: Device = Depends(require_device)) -> dict[str, Any]:
    """`page` is an id (a page in the Trash too) or a title. The server saves a page just before the first
    edit after 10 quiet minutes, and keeps it 90 days. Each entry: id, created_at, reason ("idle" or
    "before_restore"), title and block_count. Read one with GET /snapshots/{id}."""
    with db.session_scope() as s:
        return snapshots.list_for_page(s, page)


@router.get("/snapshots/{snapshot_id}", summary="Read one saved version of a page")
def read_snapshot(
    snapshot_id: str,
    format: Literal["markdown", "blocks"] = Query("markdown", description="markdown (default) or blocks (with ids)."),
    device: Device = Depends(require_device),
) -> dict[str, Any]:
    """Answers {snapshot, page (the page row as saved), markdown | blocks}."""
    with db.session_scope() as s:
        return snapshots.read(s, snapshot_id, format)


@router.get("/databases", summary="Every database, with its row count")
def databases(device: Device = Depends(require_device)) -> dict[str, Any]:
    with db.session_scope() as s:
        return {"databases": service.list_databases(s)}


@router.get("/databases/{database}", summary="A database's schema: properties (with option names) and views")
def describe(database: str, device: Device = Depends(require_device)) -> dict[str, Any]:
    with db.session_scope() as s:
        return service.describe_database(s, database)


@router.post("/databases/{database}/query", summary="Rows of a database matching a filter, sorted")
def query(database: str, body: Query_ = Body(default_factory=Query_),
          device: Device = Depends(require_device)) -> dict[str, Any]:
    """Answers {rows: [{id, title, properties: {name: value}}], total, next_cursor}. Reading only."""
    with db.session_scope() as s:
        return service.query_database(s, database, body.filter, body.sorts, body.limit, body.cursor, body.view)


@router.get("/home", summary="Pinned pages (favourites, in order) and the most recently edited pages")
def home(limit: int = Query(5, ge=1, le=50, description="How many recent pages (pinned are all listed)."),
         device: Device = Depends(require_device)) -> dict[str, Any]:
    """Answers {pinned: [{id, title, icon, edited_at}], recent: [...]}. `recent` is newest first and leaves
    out pinned pages, pages in the Trash, database rows and templates."""
    with db.session_scope() as s:
        return service.home(s, limit)


@router.get("/trash", summary="Pages deleted in the last 30 days (restorable)")
def trash(device: Device = Depends(require_device)) -> dict[str, Any]:
    with db.session_scope() as s:
        return {"pages": service.list_trash(s)}


# --------------------------------------------------------------------------
# Writing (all through the sync engine; Idempotency-Key honoured)
# --------------------------------------------------------------------------


@router.post("/pages", summary="Create a page (or a database, or a row)")
def create_page(body: CreatePage, device: Device = Depends(require_device),
                idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    """Returns page_id. With `properties` the page is a new database; with a database as `parent`
    it is a new row of that database."""
    props = [p.model_dump(exclude_none=True) for p in body.properties] if body.properties is not None else None
    return service.run_write(device, idempotency_key, "POST /pages", lambda ops: service.create_page(
        ops, body.title, body.parent, body.icon, body.markdown, body.template, props))


@router.patch("/pages/{page}", summary="Rename a page, change its icon, or move it")
def update_page(page: str, body: UpdatePage, device: Device = Depends(require_device),
                idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    parent = body.parent if "parent" in body.model_fields_set else "__unchanged__"
    return service.run_write(device, idempotency_key, f"PATCH /pages/{page}", lambda ops: service.update_page(
        ops, page, body.title, body.icon, parent))


@router.post("/pages/{page}/append", summary="Add Markdown content to a page")
def append(page: str, body: Append, device: Device = Depends(require_device),
           idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    return service.run_write(device, idempotency_key, f"POST /pages/{page}/append",
                             lambda ops: service.append_to_page(ops, page, body.markdown, body.after_block_id))


@router.delete("/pages/{page}", summary="Move a page to the Trash (restorable for 30 days)")
def delete_page(page: str, device: Device = Depends(require_device),
                idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    return service.run_write(device, idempotency_key, f"DELETE /pages/{page}",
                             lambda ops: service.trash_page(ops, page))


@router.post("/trash/{page_id}/restore", summary="Bring a page back from the Trash")
def restore(page_id: str, device: Device = Depends(require_device),
            idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    return service.run_write(device, idempotency_key, f"POST /trash/{page_id}/restore",
                             lambda ops: service.restore_page(ops, page_id))


@router.post("/snapshots/{snapshot_id}/restore", summary="Put a page back the way a snapshot saved it")
def restore_snapshot(snapshot_id: str, device: Device = Depends(require_device),
                     idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    """Sets the page's title, icon and property values back, brings back the saved blocks (deleted ones
    too) and deletes blocks added since. The current state is saved first: `undo_snapshot_id` restores it.
    Every device pulls the result like any other edit."""
    return service.run_write(device, idempotency_key, f"POST /snapshots/{snapshot_id}/restore",
                             lambda ops: snapshots.restore(ops, snapshot_id))


@router.post("/databases/{database}/rows", summary="Add a row to a database")
def add_row(database: str, body: NewRow, device: Device = Depends(require_device),
            idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    """Property values by name: select/status by option name, dates as YYYY-MM-DD (or today), relations by
    row title or id. An unknown option or property is an error listing what exists."""
    return service.run_write(device, idempotency_key, f"POST /databases/{database}/rows",
                             lambda ops: service.add_row(ops, database, body.properties, body.markdown,
                                                         template=body.template))


@router.patch("/rows/{row}", summary="Change some property values of a database row")
def update_row(row: str, body: RowUpdate, device: Device = Depends(require_device),
               idempotency_key: str | None = IdempotencyKey) -> dict[str, Any]:
    return service.run_write(device, idempotency_key, f"PATCH /rows/{row}",
                             lambda ops: service.update_row(ops, row, body.properties))


@router.get("/daily/{day}", summary="The daily note for a day (created if missing)")
def daily(day: str, device: Device = Depends(require_device)) -> dict[str, Any]:
    """`day` is today, yesterday, tomorrow or YYYY-MM-DD. The Journal database is created on first use.
    Answers like GET /pages/{page}, plus `created`."""
    return service.run_write(device, None, "daily", lambda ops: service.daily_note(ops, day))
