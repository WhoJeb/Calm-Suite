"""Calendar and Time share one server: one device token works for both, and
each app's sync only carries its own rows."""

from __future__ import annotations

import uuid

from tests.time.helpers import entry_fields, mutation, pull_all, push


def test_one_token_syncs_both_apps_and_their_rows_stay_apart(client):
    cal_id = str(uuid.uuid4())
    r = client.post("/v1/sync/push", json={"mutations": [{
        "mutation_id": str(uuid.uuid4()), "entity": "calendar", "id": cal_id, "op": "upsert",
        "base_version": 0, "fields": {"name": "Work", "colour": "#4a7bd0", "glyph": "●", "sort_order": 0,
                                      "default_reminders": []}}]})
    assert r.status_code == 200 and r.json()["results"][0]["status"] == "applied"

    entry_id = str(uuid.uuid4())
    (res,) = push(client, [mutation("entries", entry_id, entry_fields(stop_at="2026-12-11T10:00:00Z"))])
    assert res["status"] == "applied"

    cal = client.get("/v1/sync/pull", params={"since": "0"}).json()
    assert [(c["entity"], c["row"]["id"]) for c in cal["changes"]] == [("calendar", cal_id)]

    time_rows = pull_all(client)["rows"]
    assert ("entries", entry_id) in time_rows
    assert not any(row_id == cal_id for _, row_id in time_rows)

    # The same device list backs both.
    assert len(client.get("/v1/devices").json()["devices"]) == 1


def test_errors_share_one_shape(client):
    cal = client.get("/v1/sync/pull", params={"since": "x"}).json()["error"]
    time = client.patch(f"/v1/time/projects/{uuid.uuid4()}", json={"name": "x"}).json()["error"]
    assert cal["kind"] == "invalid" and time["kind"] == "not_found"
    assert "code" not in cal and "code" not in time
