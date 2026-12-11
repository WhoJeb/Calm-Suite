"""Notes sync over HTTP (spec §9, issue #10): push, pull, stream, field-level detection, dedupe."""

from __future__ import annotations

import json
import socket
import threading
import time

import httpx
import pytest
import uvicorn

from tests.notes.conftest import PAIRING_CODE
from tests.notes.helpers import (
    delete, make_block, make_page, pull_all, push, push_one, text, uid, upsert,
)


def test_push_then_pull_every_table(client):
    page_id, placement_id = make_page(client, "Home", icon="🏠")
    db_id, _ = make_page(client, "Tasks", is_database=True)
    prop_id, view_id, row_id, fav_id, asset_id = uid(), uid(), uid(), uid(), uid()
    block = make_block(client, page_id, "Hello")
    results = push(
        client,
        upsert("properties", prop_id, {"database_id": db_id, "name": "Due", "type": "date"}),
        upsert("views", view_id, {"database_id": db_id, "name": "All", "type": "table",
                                  "config": {"filter": None, "sorts": []}}),
        upsert("pages", row_id, {"title": "Write spec", "database_id": db_id,
                                 f"prop:{prop_id}": {"start": "2026-12-14", "end": None, "tz": None}}),
        upsert("favourites", fav_id, {"page_id": page_id}),
        upsert("assets", asset_id, {"sha256": "a" * 64, "mime": "image/png", "bytes": 10, "filename": "x.png"}),
    )
    assert [r["status"] for r in results] == ["applied"] * 5

    pulled = pull_all(client)
    rows = pulled["rows"]
    assert isinstance(pulled["cursor"], int)
    assert {t for t, _ in rows} == {"pages", "placements", "blocks", "properties", "views", "favourites", "assets"}
    assert rows[("pages", page_id)]["icon"] == "🏠"
    assert rows[("blocks", block["id"])]["text"] == text("Hello")
    # Props travel flattened, one field per property.
    row = rows[("pages", row_id)]
    assert row[f"prop:{prop_id}"] == {"start": "2026-12-14", "end": None, "tz": None}
    assert "props" not in row
    # Server-only search columns never leave the server.
    assert "plain" not in rows[("blocks", block["id"])] and "search_text" not in row
    # Every row carries the metadata clients need.
    for r in rows.values():
        assert {"id", "version", "created_at", "updated_at", "deleted_at", "change_seq"} <= set(r)
        assert r["created_at"].endswith("Z")
    # Positions are assigned when a row arrives without one (appended at the end).
    assert rows[("favourites", fav_id)]["position"] == "a0"


def test_pull_pages_and_cursor(client):
    page_id, _ = make_page(client)
    for i in range(5):
        make_block(client, page_id, f"b{i}")
    first = client.get("/v1/notes/sync/pull", params={"since": 0, "limit": 3}).json()
    assert len(first["changes"]) == 3 and first["has_more"] is True
    rest = pull_all(client, since=first["cursor"])
    assert len(rest["rows"]) == 4  # 2 + 5 rows in all (page, placement, 5 blocks)
    empty = client.get("/v1/notes/sync/pull", params={"since": rest["cursor"]}).json()
    assert empty == {"changes": [], "cursor": rest["cursor"], "has_more": False}
    assert client.get("/v1/notes/sync/pull", params={"since": -1}).status_code == 400
    assert client.get("/v1/notes/sync/pull", params={"limit": 5000}).status_code == 400


def test_duplicate_mutation_is_not_applied_twice(client):
    page_id = uid()
    m = upsert("pages", page_id, {"title": "Once"})
    assert push_one(client, m)["status"] == "applied"
    again = push_one(client, m)
    assert again["status"] == "duplicate"
    assert again["row"]["version"] == 1


@pytest.mark.parametrize("mutation, message", [
    ({"mutation_id": "m1", "table": "nope", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert"},
     "unknown table"),
    ({"mutation_id": "m2", "table": "pages", "row_id": "NOT-A-UUID", "op": "upsert"}, "UUID"),
    ({"mutation_id": "m3", "table": "pages", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert",
      "fields": {"colour": "red"}}, "unknown field"),
    ({"mutation_id": "m4", "table": "pages", "row_id": "00000000-0000-0000-0000-000000000001", "op": "delete",
      "fields": {"title": "x"}}, "delete must not carry fields"),
    ({"mutation_id": "m5", "table": "blocks", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert",
      "fields": {"type": "paragraph"}}, "needs: page_id"),
    ({"mutation_id": "m6", "table": "blocks", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert",
      "fields": {"page_id": "00000000-0000-0000-0000-000000000002", "type": "banner"}}, "type must be one of"),
    ({"mutation_id": "m7", "table": "blocks", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert",
      "fields": {"page_id": "00000000-0000-0000-0000-000000000002", "position": "a00"}}, "position"),
    ({"mutation_id": "m8", "table": "pages", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert",
      "base_version": -1}, "base_version"),
    ({"mutation_id": "m9", "table": "pages", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert",
      "fields": {"prop:Status": "x"}}, "prop:"),
    ({"table": "pages", "row_id": "00000000-0000-0000-0000-000000000001", "op": "upsert"}, "mutation_id"),
])
def test_invalid_mutations_are_rejected_one_by_one(client, mutation, message):
    good = upsert("pages", uid(), {"title": "fine"})
    bad, ok = push(client, mutation, good)
    assert bad["status"] == "rejected" and message in bad["error"], bad
    assert ok["status"] == "applied"
    # A rejected mutation is not remembered: sending it again is rejected again.
    assert push_one(client, mutation)["status"] == "rejected"


def test_rich_text_is_normalised_on_the_way_in(client):
    page_id, _ = make_page(client)
    block_id = uid()
    result = push_one(client, upsert("blocks", block_id, {"page_id": page_id, "text": [
        {"t": "Hel", "m": {"b": True, "i": False}}, {"t": "lo", "m": {"b": True}}, {"t": ""}, {"t": "!"}]}))
    assert result["row"]["text"] == [{"t": "Hello", "m": {"b": True}}, {"t": "!", "m": {}}]


def test_setting_a_prop_to_null_removes_it(client):
    page_id, prop_id = uid(), uid()
    push_one(client, upsert("pages", page_id, {"title": "Row", f"prop:{prop_id}": 3}))
    row = push_one(client, upsert("pages", page_id, {f"prop:{prop_id}": None}, base_version=1))["row"]
    assert f"prop:{prop_id}" not in row


def test_unchanged_values_are_not_changes(client):
    page_id, _ = make_page(client, "Same")
    before = pull_all(client)["cursor"]
    result = push_one(client, upsert("pages", page_id, {"title": "Same"}, base_version=1))
    assert result["status"] == "applied" and result["row"]["version"] == 1
    assert pull_all(client, since=before)["rows"] == {}


def test_different_fields_from_two_devices_both_win(client, make_device):
    phone = make_device("Pixel", "android")
    page_id, _ = make_page(client, "Plan")
    a = push_one(client, upsert("pages", page_id, {"title": "Plan v2"}, base_version=1))
    b = push_one(client, upsert("pages", page_id, {"icon": "📋"}, base_version=1), headers=phone)
    assert a["status"] == "applied" and b["status"] == "applied"
    assert b["row"]["title"] == "Plan v2" and b["row"]["icon"] == "📋"


def test_same_field_from_two_devices_incoming_wins_and_loser_is_kept(client, make_device, app):
    phone = make_device("Pixel", "android")
    page_id, _ = make_page(client, "Plan")
    push_one(client, upsert("pages", page_id, {"icon": "🅰️"}, base_version=1))
    result = push_one(client, upsert("pages", page_id, {"icon": "🅱️"}, base_version=1), headers=phone)
    assert result["status"] == "merged"
    assert result["row"]["icon"] == "🅱️"

    from calm_server.notes import db
    from calm_server.notes.models import History
    with db.session_scope() as s:
        lost = s.query(History).filter_by(kind="lost", row_id=page_id).one()
        assert lost.field == "icon" and lost.value == "🅰️"


def test_a_device_never_conflicts_with_itself(client):
    page_id, _ = make_page(client, "One")
    push_one(client, upsert("pages", page_id, {"title": "Two"}, base_version=1))
    # Still based on version 1 (the outbox hasn't heard back), but it's the same device.
    result = push_one(client, upsert("pages", page_id, {"title": "Three"}, base_version=1))
    assert result["status"] == "applied"


def test_two_devices_offline_edits_to_different_blocks_and_properties_survive(client, make_device):
    """Issue #10's acceptance scenario."""
    phone = make_device("Pixel", "android")
    page_id, _ = make_page(client, "Trip")
    db_id, _ = make_page(client, "Tasks", is_database=True)
    status_id, due_id, row_id = uid(), uid(), uid()
    push(client,
         upsert("properties", status_id, {"database_id": db_id, "name": "Status", "type": "select",
                                          "config": {"options": [{"id": "o1", "name": "Doing"}]}}),
         upsert("properties", due_id, {"database_id": db_id, "name": "Due", "type": "date"}),
         upsert("pages", row_id, {"title": "Pack", "database_id": db_id}))
    b1 = make_block(client, page_id, "Flights")
    b2 = make_block(client, page_id, "Hotel")
    mac_seen = pull_all(client)
    phone_seen = pull_all(client, headers=phone)

    # Both go offline and edit. The Mac edits block 1 and the row's Status;
    # the phone edits block 2 and the row's Due date.
    mac = push(client,
               upsert("blocks", b1["id"], {"text": text("Flights booked")}, base_version=1),
               upsert("pages", row_id, {f"prop:{status_id}": "o1"}, base_version=1))
    ph = push(client,
              upsert("blocks", b2["id"], {"text": text("Hotel: two nights")}, base_version=1),
              upsert("pages", row_id, {f"prop:{due_id}": {"start": "2026-12-20", "end": None, "tz": None}},
                     base_version=1),
              headers=phone)
    assert [r["status"] for r in mac + ph] == ["applied"] * 4

    # After syncing, both devices see all four edits.
    for headers, seen in ((None, mac_seen), (phone, phone_seen)):
        rows = pull_all(client, since=seen["cursor"], headers=headers)["rows"]
        assert rows[("blocks", b1["id"])]["text"] == text("Flights booked")
        assert rows[("blocks", b2["id"])]["text"] == text("Hotel: two nights")
        row = rows[("pages", row_id)]
        assert row[f"prop:{status_id}"] == "o1"
        assert row[f"prop:{due_id}"]["start"] == "2026-12-20"


def test_delete_wins_for_properties_views_favourites_and_assets(client, make_device):
    phone = make_device("Pixel", "android")
    page_id, _ = make_page(client, "DB", is_database=True)
    rows = {
        "properties": {"database_id": page_id, "name": "Due", "type": "date"},
        "views": {"database_id": page_id, "name": "All"},
        "favourites": {"page_id": page_id},
        "assets": {"sha256": "b" * 64},
    }
    for table, fields in rows.items():
        row_id = uid()
        push_one(client, upsert(table, row_id, fields))
        assert push_one(client, delete(table, row_id), headers=phone)["status"] == "applied"
        edit = {"name": "Renamed"} if "name" in fields else {"position": "a5"} if table == "favourites" \
            else {"filename": "x"}
        result = push_one(client, upsert(table, row_id, edit, base_version=1))
        assert result["status"] == "ignored_deleted", table
        assert result["row"]["deleted_at"] is not None


def test_deleting_twice_or_deleting_an_unknown_row_is_harmless(client):
    page_id, _ = make_page(client)
    first = push_one(client, delete("pages", page_id))
    second = push_one(client, delete("pages", page_id))
    assert first["status"] == second["status"] == "applied"
    assert second["row"]["version"] == first["row"]["version"]
    unknown = push_one(client, delete("blocks", uid()))
    assert unknown["status"] == "applied" and unknown["row"] is None


def test_push_requires_auth(client):
    r = client.post("/v1/notes/sync/push", json={"mutations": []}, headers={"Authorization": "Bearer nope"})
    assert r.status_code == 401
    assert client.get("/v1/notes/sync/pull", headers={"Authorization": ""}).status_code == 401


def test_push_body_must_be_a_mutation_list(client):
    assert client.post("/v1/notes/sync/push", json={"mutations": {}}).status_code == 400
    assert client.post("/v1/notes/sync/push", content=b"not json").status_code == 400


def test_calm_time_and_notes_cursors_are_separate(client):
    """Notes changes never show up in Calm Time's or Calendar's pulls, and the other way round."""
    make_page(client, "Only Notes")
    time_tables = {c["table"] for c in client.get("/v1/time/sync/pull").json()["changes"]}
    assert time_tables <= {"settings"}  # Calm Time's own settings row, nothing from Notes
    assert client.get("/v1/sync/pull").json()["changes"] == []


# --- SSE stream (needs a real server: TestClient buffers whole responses) ---


@pytest.fixture
def live_server(app):
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    server = uvicorn.Server(uvicorn.Config(app, log_level="warning", timeout_graceful_shutdown=1))
    thread = threading.Thread(target=server.run, kwargs={"sockets": [sock]}, daemon=True)
    thread.start()
    deadline = time.time() + 10
    while not server.started:
        assert time.time() < deadline, "server did not start"
        time.sleep(0.05)
    yield f"http://127.0.0.1:{port}"
    server.should_exit = True
    thread.join(timeout=10)


def test_stream_nudges_after_a_notes_push(live_server):
    r = httpx.post(f"{live_server}/v1/devices", json={"name": "t", "platform": "mac",
                                                      "pairing_code": PAIRING_CODE})
    headers = {"Authorization": f"Bearer {r.json()['token']}"}
    events: list[str] = []
    got_change = threading.Event()

    def listen():
        with httpx.stream("GET", f"{live_server}/v1/notes/sync/stream", headers=headers, timeout=10) as resp:
            assert resp.status_code == 200
            buf = ""
            for chunk in resp.iter_text():
                buf += chunk
                while "\n\n" in buf:
                    msg, buf = buf.split("\n\n", 1)
                    events.append(msg)
                    if msg.startswith("event: changed"):
                        got_change.set()
                        return

    t = threading.Thread(target=listen, daemon=True)
    t.start()
    time.sleep(1.2)  # at least one ping (0.5 s in tests)
    # A Calendar push must NOT nudge the Notes stream...
    httpx.post(f"{live_server}/v1/sync/push", headers=headers, json={"mutations": [
        {"mutation_id": uid(), "entity": "label", "id": uid(), "op": "upsert", "fields": {"name": "x"}}]})
    time.sleep(0.3)
    assert not got_change.is_set()
    # ...a Notes push does.
    result = httpx.post(f"{live_server}/v1/notes/sync/push", headers=headers, json={"mutations": [
        upsert("pages", uid(), {"title": "Hi"})]}).json()["results"][0]
    assert result["status"] == "applied"
    assert got_change.wait(5), events
    t.join(5)
    assert ": connected" in events and ": ping" in events
    changed = events[-1].split("\n")
    assert changed[0] == "event: changed"
    assert json.loads(changed[1].removeprefix("data: ")) == {"cursor": result["row"]["change_seq"]}
