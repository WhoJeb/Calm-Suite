"""Ada's Calm Notes tools, through the official `mcp` SDK client over real HTTP (issue #17).

Same set-up as tests/time/test_mcp.py: a real uvicorn server in a background
thread, and the SDK's streamable-HTTP client talking to `/mcp` with Ada's token.
"""

from __future__ import annotations

import json
import socket
import threading
import time

import anyio
import httpx
import httpx2
import pytest
import uvicorn
from mcp import Client
from mcp.client.streamable_http import streamable_http_client

from calm_server.auth import register_device

NOTES_TOOLS = {
    "notes_search", "notes_read_page", "notes_create_page", "notes_append_to_page", "notes_update_page",
    "notes_trash_page", "notes_backlinks", "notes_list_databases", "notes_describe_database",
    "notes_query_database", "notes_add_row", "notes_update_row", "notes_daily_note",
}
TIME_TOOLS = {"time_status", "time_start_timer", "time_stop_timer"}


class BaseURL(str):
    token: str


@pytest.fixture
def server(settings):
    from calm_server.main import create_app

    app = create_app(settings)
    _, token = register_device(app.state.session_factory, "ada", "other")
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]
    srv = uvicorn.Server(uvicorn.Config(app, host="127.0.0.1", port=port, log_level="warning"))
    thread = threading.Thread(target=srv.run, daemon=True)
    thread.start()
    deadline = time.time() + 10
    while not srv.started:
        assert time.time() < deadline, "server did not start"
        time.sleep(0.05)
    url = BaseURL(f"http://127.0.0.1:{port}")
    url.token = token
    yield url
    srv.should_exit = True
    thread.join(timeout=10)


def call(base_url: BaseURL, steps):
    async def main():
        async with httpx2.AsyncClient(headers={"Authorization": f"Bearer {base_url.token}"}, timeout=30) as http:
            async with Client(streamable_http_client(f"{base_url}/mcp", http_client=http)) as client:
                return await steps(client)

    return anyio.run(main)


def data(result):
    assert not result.is_error, result.content[0].text if result.content else result
    return result.structured_content


def error(result) -> dict:
    assert result.is_error
    return json.loads(result.content[0].text.split(": ", 1)[1])


def test_tools_listed_next_to_time_tools(server):
    async def steps(client):
        return {t.name: t for t in (await client.list_tools()).tools}

    tools = call(server, steps)
    assert NOTES_TOOLS <= set(tools) and TIME_TOOLS <= set(tools)
    assert len(NOTES_TOOLS) == 13
    for name in NOTES_TOOLS:
        assert len(tools[name].description) > 60, f"{name} needs a real description"


def test_reading_list_end_to_end(server):
    """The build plan's "done when": Ada makes a Reading list, adds rows and finds them again."""

    async def steps(client):
        made = data(await client.call_tool("notes_create_page", {
            "title": "Reading list", "icon": "📚",
            "properties": [{"name": "Author", "type": "text"},
                           {"name": "Status", "type": "status", "options": ["To read", "Reading", "Read"]},
                           {"name": "Pages", "type": "number"}]}))
        listed = data(await client.call_tool("notes_list_databases", {}))
        schema = data(await client.call_tool("notes_describe_database", {"database": "reading list"}))
        dune = data(await client.call_tool("notes_add_row", {
            "database": "Reading list",
            "properties": {"Name": "Dune", "Author": "Frank Herbert", "Status": "Reading", "Pages": 412},
            "markdown": "Started on the train. **Great** so far."}))
        data(await client.call_tool("notes_add_row", {
            "database": "Reading list", "properties": {"Name": "SPQR", "Author": "Mary Beard", "Pages": 608}}))
        bad = await client.call_tool("notes_add_row", {"database": "Reading list",
                                                       "properties": {"Name": "x", "Status": "Abandoned"}})
        reading = data(await client.call_tool("notes_query_database", {
            "database": "Reading list", "filter": {"property": "Status", "op": "is", "value": "reading"}}))
        by_pages = data(await client.call_tool("notes_query_database", {
            "database": "Reading list", "sorts": [{"property": "Pages", "direction": "desc"}]}))
        updated = data(await client.call_tool("notes_update_row", {"row": "Dune", "properties": {"Status": "Read"}}))
        found = data(await client.call_tool("notes_search", {"query": "herbert"}))
        page = data(await client.call_tool("notes_read_page", {"page": dune["page_id"]}))
        return made, listed, schema, dune, bad, reading, by_pages, updated, found, page

    made, listed, schema, dune, bad, reading, by_pages, updated, found, page = call(server, steps)
    assert made["is_database"] is True
    assert [d["title"] for d in listed["databases"]] == ["Reading list"]
    assert [p["name"] for p in schema["properties"]] == ["Name", "Author", "Status", "Pages"]
    assert dune["properties"]["Status"] == "Reading"
    assert error(bad)["kind"] == "not_found"
    assert [c["name"] for c in error(bad)["candidates"]] == ["To read", "Reading", "Read"]
    assert [r["title"] for r in reading["rows"]] == ["Dune"]
    assert [r["title"] for r in by_pages["rows"]] == ["SPQR", "Dune"]
    assert updated["properties"]["Status"] == "Read"
    assert [r["title"] for r in found["results"]] == ["Dune"]
    assert page["properties"] == {"Author": "Frank Herbert", "Status": "Read", "Pages": 412}
    assert page["markdown"] == "Started on the train. **Great** so far.\n"
    assert page["page"]["path"] == ["Reading list"]


def test_pages_append_move_backlinks_trash_and_daily(server):
    async def steps(client):
        home = data(await client.call_tool("notes_create_page", {"title": "Home"}))
        ideas = data(await client.call_tool("notes_create_page", {
            "title": "Ideas", "markdown": "# Ideas\n\n- Garden\n\nSee [[Home]]."}))
        data(await client.call_tool("notes_append_to_page", {"page": "Ideas", "markdown": "- [ ] Compost bin"}))
        moved = data(await client.call_tool("notes_update_page", {"page": "Ideas", "move_to": "Home",
                                                                  "icon": "💡"}))
        links = data(await client.call_tool("notes_backlinks", {"page": "Home"}))
        md = data(await client.call_tool("notes_read_page", {"page": "Home/Ideas"}))
        daily = data(await client.call_tool("notes_daily_note", {"date": "2026-12-11"}))
        data(await client.call_tool("notes_append_to_page", {"page": daily["page"]["id"],
                                                             "markdown": "Talked to Ada."}))
        again = data(await client.call_tool("notes_daily_note", {"date": "2026-12-11"}))
        trashed = data(await client.call_tool("notes_trash_page", {"page": "Ideas"}))
        gone = await client.call_tool("notes_read_page", {"page": ideas["page_id"]})
        dupe = data(await client.call_tool("notes_create_page", {"title": "Home"}))
        ambiguous = await client.call_tool("notes_read_page", {"page": "home"})
        return home, moved, links, md, daily, again, trashed, gone, dupe, ambiguous

    home, moved, links, md, daily, again, trashed, gone, dupe, ambiguous = call(server, steps)
    assert moved["page"]["path"] == ["Home"] and moved["page"]["icon"] == "💡"
    assert [b["title"] for b in links["backlinks"]] == ["Ideas"]
    assert md["markdown"].endswith("- Garden\n\nSee @[Home](calm:page/" + home["page_id"] + ").\n\n- [ ] Compost bin\n")
    assert md["page"]["ada_unreviewed"] is True
    assert daily["created"] is True and again["created"] is False
    assert again["markdown"] == "Talked to Ada.\n"
    assert trashed["restorable_until"] > trashed["deleted_at"]
    assert error(gone)["kind"] == "not_found"
    assert error(ambiguous)["kind"] == "ambiguous"
    assert {c["id"] for c in error(ambiguous)["candidates"]} == {home["page_id"], dupe["page_id"]}


def test_mcp_writes_reach_devices_as_ada(server):
    async def steps(client):
        return data(await client.call_tool("notes_create_page", {"title": "Note from Ada", "markdown": "Hi"}))

    made = call(server, steps)
    r = httpx.get(f"{server}/v1/notes/sync/pull", params={"since": 0},
                  headers={"Authorization": f"Bearer {server.token}"})
    rows = {(c["table"], c["row"]["id"]): c["row"] for c in r.json()["changes"]}
    assert rows[("pages", made["page_id"])]["source"] == "ada"
    (block,) = [row for (t, _), row in rows.items() if t == "blocks"]
    assert block["ada_unreviewed"] is True
