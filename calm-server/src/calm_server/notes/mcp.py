"""Ada's Calm Notes tools, added to the same `/mcp` server as Calm Time (spec §11).

Each tool is a thin wrapper around `service.py`, exactly like the REST routes,
so Ada gets the same behaviour whichever way she comes in. Every tool write is
Ada's: `source = "ada"` on pages she creates and `ada_unreviewed` on her blocks
(the little `a` badge in the apps).

Errors come back as tool errors whose text is the JSON error object
(`{"kind": "ambiguous", "message": ..., "candidates": [...]}`), the same shape
as Calm Time's tools, so Ada can read the candidates and ask which one was meant.

Ada can delete only to the Trash (restorable for 30 days); there is no
"delete forever" tool on purpose.
"""

from __future__ import annotations

import json
from collections.abc import Callable
from dataclasses import dataclass
from typing import Annotated, Any, Literal

from mcp.server.mcpserver import MCPServer
from mcp.server.mcpserver.exceptions import ToolError
from pydantic import Field

from calm_server.notes import db, service
from calm_server.time.errors import CalmError


@dataclass(frozen=True)
class _Ada:
    """Who MCP writes are made as. The bearer token was already checked by the middleware; every
    MCP caller is Ada, so her writes are marked `ada_unreviewed`. The id is what goes in
    `field_devices` (it only matters for "a device never conflicts with itself")."""

    id: str = "ada-mcp"
    name: str = "ada"


ADA = _Ada()

PageArg = Annotated[str, Field(description="Page id, or its exact title (case-insensitive), "
                                           "or a title path like 'Projects/Calm'.")]
DatabaseArg = Annotated[str, Field(description="Database id or title, e.g. 'Reading list'.")]
Markdown = Annotated[str, Field(description="Content as Markdown: headings, lists, - [ ] to-dos, > quotes, "
                                            "```code```, tables, [[Page title]] links.")]


def _read(fn: Callable[..., Any], *args: Any, **kwargs: Any) -> Any:
    """Call a reading service function with a fresh session; CalmError -> ToolError."""
    try:
        with db.session_scope() as session:
            return fn(session, *args, **kwargs)
    except CalmError as err:
        raise ToolError(json.dumps(err.to_dict()["error"])) from err


def _write(fn: Callable[..., Any]) -> Any:
    """Run `fn(ops)` as one all-or-nothing write made as Ada."""
    try:
        return service.run_write(ADA, None, "mcp", fn)
    except CalmError as err:
        raise ToolError(json.dumps(err.to_dict()["error"])) from err


def register_tools(mcp: MCPServer) -> MCPServer:
    """Add the 13 Calm Notes tools to the server Calm Time built."""

    @mcp.tool()
    def notes_search(
        query: Annotated[str, Field(description="Words to find; every word must match, prefixes count.")],
        database: Annotated[str | None, Field(description="Only rows of this database (title or id).")] = None,
        under: Annotated[str | None, Field(description="Only pages under this page in the tree.")] = None,
        updated_after: Annotated[str | None, Field(description="Only pages edited since YYYY-MM-DD.")] = None,
        limit: Annotated[int, Field(ge=1, le=100)] = 20,
    ) -> dict[str, Any]:
        """Find pages in the user's notes by words in their title, content or property values. Use this
        first when the user mentions a note you don't have an id for. Title matches come first, then the
        most recently edited; each result has page_id, title, path (breadcrumb), snippet (match in
        **bold**) and database."""
        return {"results": _read(service.search_pages, query, database, under, updated_after, limit)}

    @mcp.tool()
    def notes_read_page(
        page: PageArg,
        format: Annotated[Literal["markdown", "blocks"], Field(description="markdown (default) or blocks "
                                                                           "(with block ids).")] = "markdown",
    ) -> dict[str, Any]:
        """Read one page: its title, path, properties by name (if it is a database row) and its content as
        Markdown. Ask for format=blocks when you need block ids, e.g. to append after a specific block."""
        return _read(service.read_page, page, format)

    @mcp.tool()
    def notes_create_page(
        title: Annotated[str, Field(description="The new page's title.")],
        parent: Annotated[str | None, Field(description="Parent page (title, path or id). Omit for the top "
                                                        "level. A database as parent makes a row.")] = None,
        markdown: Annotated[str | None, Field(description="Initial content as Markdown.")] = None,
        icon: Annotated[str | None, Field(description="An emoji.")] = None,
        template: Annotated[str | None, Field(description="A template page to copy content from.")] = None,
        properties: Annotated[list[dict[str, Any]] | None, Field(description=(
            "Give this to make a DATABASE instead of a page: its columns, e.g. [{\"name\": \"Author\", "
            "\"type\": \"text\"}, {\"name\": \"Status\", \"type\": \"status\", \"options\": [\"To read\", "
            "\"Reading\", \"Read\"]}]. Types: text, number, select, multi_select, status, date, checkbox, "
            "url, email, phone, relation (database), formula (expression), rollup. A 'Name' title column "
            "is added for you."))] = None,
    ) -> dict[str, Any]:
        """Create a new page (or, with `properties`, a new database) in the user's notes. Pages you create
        are marked as Ada's until the user reviews them. Returns page_id and its path."""
        return _write(lambda ops: service.create_page(ops, title, parent, icon, markdown, template, properties))

    @mcp.tool()
    def notes_append_to_page(
        page: PageArg,
        markdown: Markdown,
        after_block_id: Annotated[str | None, Field(description="Insert after this block (from "
                                                                "notes_read_page format=blocks).")] = None,
    ) -> dict[str, Any]:
        """Add content to the end of an existing page (or after one of its blocks). Use this to add to a
        note rather than rewriting it; the user's existing text is never touched."""
        return _write(lambda ops: service.append_to_page(ops, page, markdown, after_block_id))

    @mcp.tool()
    def notes_update_page(
        page: PageArg,
        title: Annotated[str | None, Field(description="New title.")] = None,
        icon: Annotated[str | None, Field(description='New emoji, or "" to remove.')] = None,
        move_to: Annotated[str | None, Field(description="Move under this page (title, path or id); '/' for "
                                                         "the top level.")] = None,
    ) -> dict[str, Any]:
        """Rename a page, change its icon, or move it elsewhere in the tree. To change a database row's
        values use notes_update_row instead."""
        parent = move_to if move_to is not None else "__unchanged__"
        return _write(lambda ops: service.update_page(ops, page, title, icon, parent))

    @mcp.tool()
    def notes_trash_page(page: PageArg) -> dict[str, Any]:
        """Move a page to the Trash. It (and its content and sub-pages) can be restored by the user for
        30 days; nothing is deleted forever. Only do this when the user asked for it."""
        return _write(lambda ops: service.trash_page(ops, page))

    @mcp.tool()
    def notes_backlinks(page: PageArg) -> dict[str, Any]:
        """Which pages mention or link to this page, with the text of each linking block. Useful to see
        how a topic connects to the rest of the user's notes."""
        return _read(service.backlinks, page)

    @mcp.tool()
    def notes_list_databases() -> dict[str, Any]:
        """Every database in the user's notes (title, id, path, number of rows). Use before querying or
        adding rows when you don't know the exact database name."""
        return {"databases": _read(service.list_databases)}

    @mcp.tool()
    def notes_describe_database(database: DatabaseArg) -> dict[str, Any]:
        """A database's columns: each property's name, type and (for select/status) option names, plus
        its saved views. Read this before adding rows or filtering so you use real names."""
        return _read(service.describe_database, database)

    @mcp.tool()
    def notes_query_database(
        database: DatabaseArg,
        filter: Annotated[dict[str, Any] | None, Field(description=(
            'A condition {"property": "Status", "op": "is", "value": "Reading"} or {"and": [...]} / '
            '{"or": [...]}. Ops by type: text is/is_not/contains/does_not_contain/starts_with/ends_with; '
            'number = != > >= < <=; select is/is_not; status is/is_not/in_group (todo|doing|done); '
            'multi_select and relation contains/does_not_contain; checkbox is; every type is_empty/'
            'is_not_empty. Dates: is/before/after/on_or_before/on_or_after with "YYYY-MM-DD" or '
            '{"relative": "today"|"tomorrow"|"yesterday"|"this_week"|"next_week"|"past_7_days"|'
            '"next_7_days"|"this_month"}; "is" with a relative value means "within that range" '
            '(e.g. Due is {"relative": "past_7_days"}). Any other op is refused with the valid list. '
            'Names work for properties and options.'))] = None,
        sorts: Annotated[list[dict[str, Any]] | None, Field(description='[{"property": "Pages", '
                                                                        '"direction": "desc"}]')] = None,
        view: Annotated[str | None, Field(description="Use a saved view's filter and sorts.")] = None,
        limit: Annotated[int, Field(ge=1, le=500)] = 50,
        cursor: Annotated[str | None, Field(description="next_cursor from the previous call.")] = None,
    ) -> dict[str, Any]:
        """Rows of a database that match a filter, sorted, with every property value by name (options as
        names, relations as titles, formulas computed). Reading only."""
        return _read(service.query_database, database, filter, sorts, limit, cursor, view)

    @mcp.tool()
    def notes_add_row(
        database: DatabaseArg,
        properties: Annotated[dict[str, Any], Field(description=(
            '{"Name": "Dune", "Status": "Reading", "Pages": 412, "Tags": ["Fiction"], "Due": "2026-12-14"}. '
            "Options by name (must already exist), dates as YYYY-MM-DD or today, relations by row title."))],
        markdown: Annotated[str | None, Field(description="The row's page content as Markdown.")] = None,
    ) -> dict[str, Any]:
        """Add a row to a database. An unknown property or option name is an error listing the real ones;
        nothing is created from a misspelt name."""
        return _write(lambda ops: service.add_row(ops, database, properties, markdown))

    @mcp.tool()
    def notes_update_row(
        row: Annotated[str, Field(description="The row's page id (or exact title).")],
        properties: Annotated[dict[str, Any], Field(description="Only the values to change; null clears one.")],
    ) -> dict[str, Any]:
        """Change some property values of a database row, e.g. {"Status": "Read"}."""
        return _write(lambda ops: service.update_row(ops, row, properties))

    @mcp.tool()
    def notes_daily_note(
        date: Annotated[str, Field(description="today, yesterday, tomorrow or YYYY-MM-DD.")] = "today",
    ) -> dict[str, Any]:
        """The user's daily note for a day (a row of the Journal database), created if it doesn't exist.
        Returns it like notes_read_page plus `created`. Append to it with notes_append_to_page."""
        return _write(lambda ops: service.daily_note(ops, date))

    return mcp
