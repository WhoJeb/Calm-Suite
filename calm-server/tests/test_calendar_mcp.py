"""Ada's `calendar_list_events`, through the official `mcp` SDK client over real HTTP (issue #53).

Same set-up as the Time and Notes MCP tests: a real uvicorn server in a
background thread and the SDK's streamable-HTTP client on `/mcp`.
"""

from __future__ import annotations

import httpx

from tests.conftest import uid, upsert
from tests.notes.test_mcp import call, data, error, server  # noqa: F401  (server is a fixture)


def seed(base_url):
    cal, ev = uid(), uid()
    r = httpx.post(f"{base_url}/v1/sync/push", headers={"Authorization": f"Bearer {base_url.token}"}, json={
        "mutations": [
            upsert("calendar", cal, {"name": "Personal", "colour": "#4a7bd0", "glyph": "●", "sort_order": 0}),
            upsert("event", ev, {"calendar_id": cal, "title": "Reading — Pachinko", "start": "2026-12-07T21:00:00",
                                 "end": "2026-12-07T21:30:00", "all_day": False, "timezone": "Australia/Sydney",
                                 "rrule": "FREQ=DAILY", "exdates": ["2026-12-13T21:00:00"]}),
        ]})
    assert r.status_code == 200, r.text
    return cal, ev


def test_calendar_list_events(server):  # noqa: F811
    cal, ev = seed(server)

    async def steps(client):
        tools = {t.name: t for t in (await client.list_tools()).tools}
        listed = data(await client.call_tool("calendar_list_events", {
            "from": "2026-12-12", "to": "2026-12-15", "tz": "Australia/Sydney"}))
        utc = data(await client.call_tool("calendar_list_events", {"from": "2026-12-12T00:00:00Z",
                                                                   "to": "2026-12-13T00:00:00Z"}))
        bad = await client.call_tool("calendar_list_events", {"from": "2026-12-12", "to": "2026-12-15",
                                                              "tz": "Nowhere/Land"})
        return tools, listed, utc, bad

    tools, listed, utc, bad = call(server, steps)
    assert {"calendar_list_events", "time_status", "notes_search"} <= set(tools)
    assert len(tools["calendar_list_events"].description) > 60
    events = listed["events"]
    assert [e["start"] for e in events] == ["2026-12-12T21:00:00+11:00", "2026-12-14T21:00:00+11:00"]
    assert events[0]["occurrence_id"] == f"{ev}/2026-12-12T21:00:00"
    assert events[0]["calendar"] == {"id": cal, "name": "Personal", "colour": "#4a7bd0", "glyph": "●"}
    # tz defaults to UTC: 21:00 Sydney on the 12th is 10:00Z.
    assert [e["start"] for e in utc["events"]] == ["2026-12-12T10:00:00+00:00"]
    assert error(bad)["kind"] == "invalid"


def test_mcp_needs_a_token(server):  # noqa: F811
    r = httpx.post(f"{server}/mcp", json={})
    assert r.status_code == 401
