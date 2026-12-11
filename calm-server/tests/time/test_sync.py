"""The sync protocol (spec section 4), through real HTTP calls."""

from __future__ import annotations

import uuid

import pytest
from sqlalchemy import select

from calm_server.time import db
from calm_server.time.sync import RowHistory
from calm_server.time import rules
from tests.time.helpers import entry_fields, mutation, pull_all, push

A = "00000000-0000-0000-0000-0000000000a1"
B = "00000000-0000-0000-0000-0000000000b2"


def test_health_needs_no_token(client):
    assert client.get("/v1/health", headers={"Authorization": ""}).json()["ok"] is True


def test_push_needs_a_valid_token(client):
    r = client.post("/v1/time/sync/push", json={"mutations": []}, headers={"Authorization": "Bearer nope"})
    assert r.status_code == 401
    assert r.json()["error"]["kind"] == "unauthorized"


@pytest.mark.parametrize("order", ["mac_first", "phone_first"])
def test_two_devices_offline_running_timers_converge(client, make_device, order):
    """Both devices started a timer while offline. Whatever order they sync in,
    both end up with the same state: the earlier one stopped where the later began."""
    mac, phone = make_device("mac"), make_device("phone")
    mac_push = (mac, [mutation("entries", A, entry_fields(start_at="2026-12-11T09:00:00Z", device_id="mac"))])
    phone_push = (phone, [mutation("entries", B, entry_fields(start_at="2026-12-11T09:30:00Z",
                                                                 device_id="phone", source="android_timer"))])
    pushes = [mac_push, phone_push] if order == "mac_first" else [phone_push, mac_push]
    for headers, muts in pushes:
        assert push(client, muts, headers)[0]["status"] == "applied"

    mac_view = pull_all(client, mac)
    phone_view = pull_all(client, phone)
    assert mac_view == phone_view
    rows = mac_view["rows"]
    assert rows[("entries", A)]["stop_at"] == "2026-12-11T09:30:00Z"
    assert rows[("entries", A)]["stopped_by"] == "conflict"
    assert rows[("entries", B)]["stop_at"] is None
    # R3: the stopped one got its rate frozen (default A$100/h).
    assert rows[("entries", A)]["rate_cents_snapshot"] == 10000
    # Every row change bumped change_seq; the cursor is the highest one.
    assert mac_view["cursor"] == max(r["change_seq"] for r in rows.values())


def test_retrying_a_mutation_is_a_duplicate(client):
    m = mutation("entries", A, entry_fields(stop_at="2026-12-11T10:00:00Z"))
    (first,) = push(client, [m])
    (again,) = push(client, [m])
    assert first["status"] == "applied"
    assert again["status"] == "duplicate"
    assert again["row"]["version"] == first["row"]["version"]
    assert again["row"]["change_seq"] == first["row"]["change_seq"]
    # Even a changed payload under the same id is ignored: ids name one change.
    m2 = dict(m, fields={"description": "changed"})
    (third,) = push(client, [m2])
    assert third["status"] == "duplicate"
    assert third["row"]["description"] == ""


def test_field_level_merge_keeps_both_sides_and_records_history(client, make_device):
    mac, phone = make_device("mac"), make_device("phone")
    (created,) = push(client, [mutation("entries", A, entry_fields(
        start_at="2026-12-11T09:00:00Z", stop_at="2026-12-11T10:00:00Z", description="draft"))], mac)
    v1 = created["row"]["version"]

    # Phone edits description and tags, based on v1.
    (p,) = push(client, [mutation("entries", A, {"description": "Phone wording", "tag_ids": ["t1"]},
                                  base_version=v1)], phone)
    assert p["status"] == "applied"
    # Mac, still on v1, edits description and billable.
    (m,) = push(client, [mutation("entries", A, {"description": "Mac wording", "billable": True},
                                  base_version=v1)], mac)
    assert m["status"] == "applied"
    row = m["row"]
    assert row["description"] == "Mac wording"  # last writer wins per field
    assert row["tag_ids"] == ["t1"]  # phone's other field survives
    assert row["billable"] is True
    assert row["version"] == p["row"]["version"] + 1

    with db.session_scope() as s:
        history = s.scalars(select(RowHistory).where(RowHistory.row_id == A)).all()
    assert len(history) == 1
    h = history[0]
    assert h.fields == {"description": "Phone wording", "billable": False}
    assert h.incoming == {"description": "Mac wording", "billable": True}
    assert h.base_version == v1 and h.row_version == p["row"]["version"]


def test_no_history_when_base_version_is_current(client):
    (c,) = push(client, [mutation("entries", A, entry_fields())])
    push(client, [mutation("entries", A, {"description": "x"}, base_version=c["row"]["version"])])
    with db.session_scope() as s:
        assert s.scalars(select(RowHistory)).all() == []


def test_delete_is_a_tombstone_that_pulls(client):
    (c,) = push(client, [mutation("entries", A, entry_fields(stop_at="2026-12-11T10:00:00Z"))])
    cursor = pull_all(client)["cursor"]
    (d,) = push(client, [mutation("entries", A, op="delete", base_version=c["row"]["version"])])
    assert d["status"] == "applied" and d["row"]["deleted_at"]
    later = pull_all(client, since=cursor)
    assert list(later["rows"]) == [("entries", A)]
    assert later["rows"][("entries", A)]["deleted_at"] == d["row"]["deleted_at"]
    # Gone from REST lists.
    assert client.get("/v1/time/entries", params={"date": "2026-12-11"}).json()["entries"] == []


def test_rejections_are_per_mutation(client):
    results = push(client, [
        mutation("entries", A, entry_fields(start_at="2026-12-11T10:00:00Z", stop_at="2026-12-11T09:00:00Z")),
        mutation("nope", B, {}),
        mutation("entries", B, entry_fields(glyph="x")),
        mutation("projects", B, {"name": "Calm", "glyph": "■", "colour": "#7A8B6F"}),
    ])
    assert [r["status"] for r in results] == ["rejected", "rejected", "rejected", "applied"]
    assert "before start_at" in results[0]["error"]


def test_pull_pages(client):
    muts = [mutation("tags", str(uuid.uuid4()), {"name": f"t{i}"}) for i in range(5)]
    push(client, muts)
    first = client.get("/v1/time/sync/pull", params={"since": 0, "limit": 3}).json()
    assert len(first["changes"]) == 3 and first["more"] is True
    rest = client.get("/v1/time/sync/pull", params={"since": first["cursor"], "limit": 1000}).json()
    assert rest["more"] is False
    seqs = [c["row"]["change_seq"] for c in first["changes"] + rest["changes"]]
    assert seqs == sorted(seqs) and len(seqs) == 6  # 5 tags + the seeded settings row


def test_settings_row_is_seeded_and_syncs(client):
    rows = pull_all(client)["rows"]
    settings = rows[("settings", "settings")]
    assert settings["currency"] == "AUD"
    assert settings["default_rate_cents"] == 10000
    assert settings["week_start"] == 1
    assert settings["home_timezone"] == "Australia/Sydney"
    assert settings["daily_goal_minutes"] == 480
    (r,) = push(client, [mutation("settings", "settings", {"rounding_minutes": 15}, base_version=1)])
    assert r["status"] == "applied" and r["row"]["rounding_minutes"] == 15


def test_old_conflict_stop_is_never_stretched():
    """A conflict-stopped entry whose successor was stopped by the user must not
    be extended to a timer started much later."""
    rows = [
        {"id": "a", "start_at": "2026-12-07T09:00:00Z", "stop_at": "2026-12-07T10:00:00Z", "stopped_by": "conflict"},
        {"id": "b", "start_at": "2026-12-07T10:00:00Z", "stop_at": "2026-12-07T12:00:00Z", "stopped_by": "user"},
        {"id": "c", "start_at": "2026-12-11T09:00:00Z", "stop_at": None, "stopped_by": None},
    ]
    assert rules.resolve_running_conflicts(rows) == []
