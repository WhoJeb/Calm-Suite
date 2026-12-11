"""Ada's MCP tools, through the official `mcp` SDK client over real HTTP.

A real uvicorn server runs in a background thread on a free port with a
temporary database, and the SDK's streamable-HTTP client talks to `/mcp`
with a bearer token, exactly as Ada will.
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

EXPECTED_TOOLS = {
    "time_status", "time_start_timer", "time_stop_timer", "time_log_entry", "time_list_entries",
    "time_update_entry", "time_delete_entry", "time_list_projects", "time_list_tags", "time_report",
    "time_goals",
}


class BaseURL(str):
    """The server's base URL, carrying a device token for Ada."""

    token: str


@pytest.fixture
def server(env):
    from calm_server.main import create_app

    app = create_app(env)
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


def call(base_url: str, steps):
    """Open an MCP session with the device token and run `steps(client)`."""

    async def main():
        async with httpx2.AsyncClient(headers={"Authorization": f"Bearer {base_url.token}"}, timeout=30) as http:
            async with Client(streamable_http_client(f"{base_url}/mcp", http_client=http)) as client:
                return await steps(client)

    return anyio.run(main)


def data(result):
    """A tool result's structured content, or fail with its error text."""
    assert not result.is_error, result.content[0].text if result.content else result
    return result.structured_content


def test_mcp_needs_a_token(server):
    r = httpx.post(f"{server}/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "ping"})
    assert r.status_code == 401
    assert r.json()["error"]["kind"] == "unauthorized"


def test_tools_listed_and_timer_round_trip(server):
    httpx.post(f"{server}/v1/time/projects", headers={"Authorization": f"Bearer {server.token}"},
               json={"name": "Calm Time", "glyph": "■", "billable_default": True})

    async def steps(client):
        tools = await client.list_tools()
        names = {t.name for t in tools.tools}
        list_entries = next(t for t in tools.tools if t.name == "time_list_entries")
        started = data(await client.call_tool("time_start_timer", {
            "description": "Talking to Ada", "project": "calm", "tz": "Australia/Sydney"}))
        status = data(await client.call_tool("time_status", {"tz": "Australia/Sydney"}))
        stopped = data(await client.call_tool("time_stop_timer", {}))
        again = await client.call_tool("time_stop_timer", {})
        return names, list_entries, started, status, stopped, again

    names, list_entries, started, status, stopped, again = call(server, steps)
    assert EXPECTED_TOOLS <= names
    assert "from" in list_entries.input_schema["properties"]
    entry = started["entry"]
    assert entry["running"] is True and entry["source"] == "ada"
    assert entry["project"]["name"] == "Calm Time" and entry["billable"] is True
    assert status["running"]["id"] == entry["id"]
    assert status["goals"]["today"]["goal_minutes"] == 480
    assert stopped["entry"]["id"] == entry["id"] and stopped["entry"]["running"] is False
    assert again.is_error
    assert json.loads(again.content[0].text.split(": ", 1)[1])["kind"] == "not_found"


def test_log_entry_with_only_date_and_duration(server):
    async def steps(client):
        first = data(await client.call_tool("time_log_entry", {
            "description": "Emails", "date": "2026-12-01", "duration_minutes": 45, "tz": "Australia/Sydney"}))
        second = data(await client.call_tool("time_log_entry", {
            "description": "Review", "date": "2026-12-01", "duration_minutes": 30, "tz": "Australia/Sydney"}))
        explicit = data(await client.call_tool("time_log_entry", {
            "description": "Lunch walk", "date": "2026-12-01", "start": "12:00", "end": "12:40",
            "tz": "Australia/Sydney"}))
        third = data(await client.call_tool("time_log_entry", {
            "description": "Notes", "date": "2026-12-01", "duration_minutes": 15, "tz": "Australia/Sydney"}))
        listed = data(await client.call_tool("time_list_entries", {
            "from": "2026-12-01", "to": "2026-12-01", "tz": "Australia/Sydney"}))
        ambiguous = await client.call_tool("time_log_entry", {"duration_minutes": 5, "project": "nope"})
        report = data(await client.call_tool("time_report", {
            "from": "2026-12-01", "to": "2026-12-01", "group_by": "day", "tz": "Australia/Sydney"}))
        updated = data(await client.call_tool("time_update_entry", {
            "id": first["entry"]["id"], "fields": {"description": "Inbox zero", "start_at": "08:45"}}))
        deleted = data(await client.call_tool("time_delete_entry", {"id": third["entry"]["id"]}))
        projects = data(await client.call_tool("time_list_projects", {}))
        tags = data(await client.call_tool("time_list_tags", {}))
        goals = data(await client.call_tool("time_goals", {"tz": "Australia/Sydney"}))
        return first, second, explicit, third, listed, ambiguous, report, updated, deleted, projects, tags, goals

    (first, second, explicit, third, listed, ambiguous, report, updated, deleted,
     projects, tags, goals) = call(server, steps)
    assert report["total"] == "2:10" and report["groups"][0]["name"] == "2026-12-01"
    assert updated["entry"]["description"] == "Inbox zero"
    assert updated["entry"]["start_at"] == "2026-11-30T21:45:00Z"
    assert deleted["deleted"] is True
    assert projects == {"projects": []} and tags == {"tags": []}
    assert "streak_days" in goals
    # Empty day: 09:00 Sydney (UTC+11 in December) = 22:00Z the day before.
    assert first["entry"]["start_at"] == "2026-11-30T22:00:00Z"
    assert first["entry"]["stop_at"] == "2026-11-30T22:45:00Z"
    assert "09:00" in first["placed"] and "09:00–09:45" in first["placed"]
    assert first["entry"]["source"] == "ada" and first["entry"]["day"] == "2026-12-01"
    # Next one goes right after the last entry.
    assert second["entry"]["start_at"] == "2026-11-30T22:45:00Z"
    assert "right after" in second["placed"]
    assert explicit["entry"]["start_at"] == "2026-12-01T01:00:00Z"
    # After the lunch walk, the day's last entry.
    assert third["entry"]["start_at"] == "2026-12-01T01:40:00Z"
    assert [e["description"] for e in listed["entries"]] == ["Emails", "Review", "Lunch walk", "Notes"]
    assert listed["total"] == "2:10"
    assert ambiguous.is_error and "not_found" in ambiguous.content[0].text
