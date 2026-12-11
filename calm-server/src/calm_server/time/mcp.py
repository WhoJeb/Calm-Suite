"""Ada's tools: Calm Time over MCP (Model Context Protocol).

MCP is how an AI agent discovers and calls tools on a server. We use the
official `mcp` Python SDK. (In SDK version 2 the class formerly called
`FastMCP` is named `MCPServer`; it is the same idea.) The server speaks
"streamable HTTP" at `/mcp`, inside the same FastAPI app, behind the same
bearer token as REST (see `calm_server.time.auth.BearerAuthMiddleware`).

Each tool is a thin wrapper: open a session, call the matching function in
`service.py` / `reports.py`, return its dict. So Ada gets exactly the same
behaviour and rules as REST and sync. Entries Ada creates get
`source = "ada"`. Tool descriptions are written for an agent: they say
when to use the tool and what comes back.

Errors come back as tool errors whose text is the JSON error object
(`{"kind": "ambiguous", "message": ..., "candidates": [...]}`), so Ada can
read the candidates and ask the user which one they meant.
"""

from __future__ import annotations

import json
from collections.abc import Callable
from typing import Annotated, Any

from mcp.server.mcpserver import MCPServer
from mcp.server.mcpserver.exceptions import ToolError
from pydantic import Field

from calm_server.time.db import session_scope
from calm_server.time.errors import CalmError
from calm_server.time import reports, service

SOURCE = "ada"

INSTRUCTIONS = """Calm Time is the user's personal time tracker (single user).
Times: pass `tz` (the user's current IANA timezone) whenever you can; relative
dates like "today" resolve in it. Times may be ISO 8601 or HH:MM local.
Projects, tasks and tags are referred to by name (case-insensitive, prefix or
contains match) or id. Nothing is ever created from a name: an unknown name is
a `not_found` error with the closest names, and a name matching several items
is `ambiguous` with candidates; ask the user which one they meant.
Only one timer runs at a time; starting a new one stops the current one."""

Tz = Annotated[str | None, Field(description="User's IANA timezone, e.g. Australia/Sydney. Default: home timezone.")]
Day = Annotated[str | None, Field(description="today, yesterday or YYYY-MM-DD. Default: today.")]
Project = Annotated[str | None, Field(description="Project name or id (never created from a name).")]
TaskArg = Annotated[str | None, Field(description="Task name or id within the project.")]
Tags = Annotated[list[str] | None, Field(description="Tag names or ids.")]
Billable = Annotated[bool | None, Field(description="Billable? Default: the project's default.")]


def _run(fn: Callable[..., Any], *args: Any, **kwargs: Any) -> Any:
    """Call a service function with a fresh session; CalmError -> ToolError."""
    try:
        with session_scope() as session:
            return fn(session, *args, **kwargs)
    except CalmError as err:
        raise ToolError(json.dumps(err.to_dict()["error"])) from err


def build_mcp_server() -> MCPServer:
    """A fresh MCP server with all Calm Time tools (one per FastAPI app)."""
    mcp = MCPServer("calm-time", instructions=INSTRUCTIONS)

    @mcp.tool()
    def time_status(date: Day = None, tz: Tz = None) -> dict[str, Any]:
        """What's happening now: the running timer (or null), the day's entries with totals and
        earnings, and progress toward the daily goal. Use this first when the user asks what
        they're working on or how their day is going."""

        def go(session):
            flt = service.build_filter(session, date=date, tz=tz)
            day = service.list_entries(session, flt)
            goals = reports.goals(session, tz)
            return {"running": service.timer_status(session)["running"], **day, "goals": goals}

        return _run(go)

    @mcp.tool()
    def time_start_timer(
        description: Annotated[str, Field(description="What the user is working on.")] = "",
        project: Project = None,
        task: TaskArg = None,
        tags: Tags = None,
        billable: Billable = None,
        started_at: Annotated[str | None, Field(description="When it started (ISO or HH:MM). Default: now.")] = None,
        tz: Tz = None,
    ) -> dict[str, Any]:
        """Start a timer. Any timer already running is stopped at this start time.
        Returns `entry` (the new running entry) and `stopped` (the previous one, or null)."""
        return _run(service.start_timer, description=description, project=project, task=task, tags=tags,
                    billable=billable, started_at=started_at, tz=tz, source=SOURCE)

    @mcp.tool()
    def time_stop_timer(
        stopped_at: Annotated[str | None, Field(description="When it stopped (ISO or HH:MM). Default: now.")] = None,
        tz: Tz = None,
    ) -> dict[str, Any]:
        """Stop the running timer. Error `not_found` if nothing is running. Returns the stopped entry."""
        return _run(service.stop_timer, stopped_at=stopped_at, tz=tz)

    @mcp.tool()
    def time_log_entry(
        description: Annotated[str, Field(description="What was done.")] = "",
        project: Project = None,
        task: TaskArg = None,
        tags: Tags = None,
        billable: Billable = None,
        date: Day = None,
        start: Annotated[str | None, Field(description="Start (HH:MM on `date`, or ISO).")] = None,
        end: Annotated[str | None, Field(description="End (HH:MM on `date`, or ISO).")] = None,
        duration_minutes: Annotated[int | None, Field(description="Length in minutes.")] = None,
        tz: Tz = None,
    ) -> dict[str, Any]:
        """Record time already spent (a finished entry). Give start+end, start or end plus
        duration_minutes, or ONLY duration_minutes: then it is placed right after that day's last
        finished entry, or at 09:00 if the day is empty. `placed` says where it went; tell the user."""
        return _run(service.log_entry, description=description, project=project, task=task, tags=tags,
                    billable=billable, date=date, start=start, end=end, duration_minutes=duration_minutes,
                    tz=tz, source=SOURCE)

    @mcp.tool()
    def time_list_entries(
        date: Day = None,
        from_: Annotated[str | None, Field(validation_alias="from", description="First day (inclusive), instead of date.")] = None,
        to: Annotated[str | None, Field(description="Last day (inclusive).")] = None,
        project: Project = None,
        tag: Annotated[str | None, Field(description="Tag name or id.")] = None,
        text: Annotated[str | None, Field(description="Text the description contains.")] = None,
        limit: Annotated[int | None, Field(description="Only the most recent N entries (totals cover all).")] = None,
        tz: Tz = None,
    ) -> dict[str, Any]:
        """List entries for a day or a date range, oldest first, with totals and earnings.
        Each entry has id, description, project, task, tags, duration, earnings, day,
        running and overlaps_with (ids of entries overlapping it)."""

        def go(session):
            flt = service.build_filter(session, date=date, from_=from_, to=to, project=project, tag=tag,
                                       q=text, tz=tz)
            return service.list_entries(session, flt, limit=limit)

        return _run(go)

    @mcp.tool()
    def time_update_entry(
        id: Annotated[str, Field(description="Entry id.")],
        fields: Annotated[dict[str, Any], Field(description=(
            "Fields to change: description, project, task, tags, billable, start_at, stop_at "
            "(ISO or HH:MM on the entry's day), timezone. Use null to clear project/task."))],
        tz: Tz = None,
    ) -> dict[str, Any]:
        """Edit an entry; only the given fields change. Returns the updated entry."""
        return _run(service.patch_entry, id, fields, tz=tz)

    @mcp.tool()
    def time_delete_entry(id: Annotated[str, Field(description="Entry id.")]) -> dict[str, Any]:
        """Delete an entry (it can be restored from the server's history if needed)."""
        return _run(service.delete_entry, id)

    @mcp.tool()
    def time_list_projects(
        include_archived: Annotated[bool, Field(description="Include archived projects.")] = False,
    ) -> dict[str, Any]:
        """All projects with glyph, client, billable default, rate, tracked time and estimate progress."""
        return _run(service.list_catalog, "projects", include_archived=include_archived)

    @mcp.tool()
    def time_list_tags() -> dict[str, Any]:
        """All tags."""
        return _run(service.list_catalog, "tags")

    @mcp.tool()
    def time_report(
        from_: Annotated[str, Field(validation_alias="from", description="First day (inclusive): YYYY-MM-DD or today/yesterday.")],
        to: Annotated[str, Field(description="Last day (inclusive).")],
        group_by: Annotated[str, Field(description="project, task, tag, client or day; comma list for two levels, e.g. project,task.")] = "project",
        project: Project = None,
        tag: Annotated[str | None, Field(description="Tag name or id.")] = None,
        tz: Tz = None,
    ) -> dict[str, Any]:
        """Totals for a period, grouped, with billable time and earnings. Use for 'how much did I
        work on X last week' or invoicing questions."""

        def go(session):
            flt = service.build_filter(session, from_=from_, to=to, project=project, tag=tag, tz=tz)
            return reports.summary(session, flt, group_by)

        return _run(go)

    @mcp.tool()
    def time_goals(tz: Tz = None) -> dict[str, Any]:
        """Progress toward today's and this week's goals, and the current streak of weekdays
        that met the daily goal."""
        return _run(reports.goals, tz)

    return mcp
