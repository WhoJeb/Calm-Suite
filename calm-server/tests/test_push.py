from sqlalchemy import select

from calm_server.db import History

from .conftest import delete, uid, upsert

CAL = {"name": "Personal", "colour": "#4a7bd0", "glyph": "●", "sort_order": 0,
       "default_reminders": [{"minutes_before": 10}]}


def test_create_returns_full_row(device_a):
    cid = uid()
    [res] = device_a.push(upsert("calendar", cid, CAL))
    assert res["status"] == "applied"
    row = res["row"]
    assert row["id"] == cid and row["version"] == 1 and row["deleted_at"] is None
    assert row["name"] == "Personal" and row["default_reminders"] == [{"minutes_before": 10}]
    assert row["created_at"].endswith("Z") and len(row["created_at"]) == 27


def test_unset_fields_are_null_in_row(device_a):
    [res] = device_a.push(upsert("label", uid(), {"name": "Work"}))
    assert res["row"]["colour"] is None


def test_update_bumps_version_and_only_touches_sent_fields(device_a):
    cid = uid()
    device_a.push(upsert("calendar", cid, CAL))
    [res] = device_a.push(upsert("calendar", cid, {"name": "Home"}, base_version=1))
    assert res["status"] == "applied"
    assert res["row"]["version"] == 2
    assert res["row"]["name"] == "Home" and res["row"]["colour"] == "#4a7bd0"


def test_unchanged_value_is_a_noop(device_a):
    cid = uid()
    device_a.push(upsert("calendar", cid, CAL))
    [res] = device_a.push(upsert("calendar", cid, {"name": "Personal"}, base_version=1))
    assert res["status"] == "applied" and res["row"]["version"] == 1


def test_delete_sets_tombstone(device_a):
    cid = uid()
    device_a.push(upsert("calendar", cid, CAL))
    [res] = device_a.push(delete("calendar", cid, base_version=1))
    assert res["status"] == "applied"
    assert res["row"]["deleted_at"] is not None and res["row"]["version"] == 2
    assert res["row"]["name"] == "Personal"


def test_delete_of_unknown_row_creates_tombstone(device_a):
    eid = uid()
    [res] = device_a.push(delete("event", eid))
    assert res["status"] == "applied" and res["row"]["deleted_at"] is not None
    [res] = device_a.push(upsert("event", eid, {"title": "zombie"}))
    assert res["status"] == "ignored_deleted"


def test_delete_wins_over_later_upsert(device_a, device_b):
    cid = uid()
    device_a.push(upsert("calendar", cid, CAL))
    device_a.push(delete("calendar", cid, base_version=1))
    # B edited offline from version 1 and pushes after the delete
    [res] = device_b.push(upsert("calendar", cid, {"name": "Renamed"}, base_version=1))
    assert res["status"] == "ignored_deleted"
    assert res["row"]["deleted_at"] is not None and res["row"]["name"] == "Personal"
    assert res["row"]["version"] == 2


def test_second_delete_is_ignored(device_a, device_b):
    cid = uid()
    device_a.push(upsert("calendar", cid, CAL))
    device_a.push(delete("calendar", cid, base_version=1))
    [res] = device_b.push(delete("calendar", cid, base_version=1))
    assert res["status"] == "ignored_deleted" and res["row"]["version"] == 2


def test_duplicate_mutation_id(device_a):
    cid = uid()
    m = upsert("calendar", cid, CAL)
    [first] = device_a.push(m)
    edit = upsert("calendar", cid, {"name": "Later"}, base_version=1)
    device_a.push(edit)
    [again] = device_a.push(m)
    assert first["status"] == "applied"
    assert again["status"] == "duplicate"
    assert again["row"]["name"] == "Later" and again["row"]["version"] == 2  # current row
    # retrying a whole batch is safe
    results = device_a.push(m, edit)
    assert [r["status"] for r in results] == ["duplicate", "duplicate"]


def test_duplicate_within_one_batch(device_a):
    m = upsert("label", uid(), {"name": "x"})
    results = device_a.push(m, m)
    assert [r["status"] for r in results] == ["applied", "duplicate"]


def test_same_device_sequential_edits_do_not_conflict(app, device_a):
    """Two queued edits from one device, both based on v1, are not a conflict."""
    cid = uid()
    device_a.push(upsert("calendar", cid, CAL))
    results = device_a.push(upsert("calendar", cid, {"name": "A"}, base_version=1),
                            upsert("calendar", cid, {"name": "B"}, base_version=1))
    assert [r["status"] for r in results] == ["applied", "applied"]
    with app.state.session_factory() as s:
        assert s.execute(select(History)).first() is None


def test_different_fields_merge_cleanly(device_a, device_b):
    eid = uid()
    device_a.push(upsert("event", eid, {"title": "Lunch", "location": "Cafe"}))
    [ra] = device_a.push(upsert("event", eid, {"title": "Team lunch"}, base_version=1))
    [rb] = device_b.push(upsert("event", eid, {"location": "Park"}, base_version=1))
    assert ra["status"] == "applied"
    assert rb["status"] == "applied"  # no field overlap → no conflict
    assert rb["row"]["title"] == "Team lunch" and rb["row"]["location"] == "Park"
    assert rb["row"]["version"] == 3


def test_same_field_conflict_merges_and_records_history(app, device_a, device_b):
    eid = uid()
    device_a.push(upsert("event", eid, {"title": "Lunch"}))
    device_a.push(upsert("event", eid, {"title": "A's title"}, base_version=1))
    [rb] = device_b.push(upsert("event", eid, {"title": "B's title", "location": "Park"},
                                base_version=1))
    assert rb["status"] == "merged"
    assert rb["row"]["title"] == "B's title"  # last arrival wins
    assert rb["row"]["version"] == 3
    with app.state.session_factory() as s:
        hist = s.execute(select(History)).scalars().all()
    assert len(hist) == 1
    h = hist[0]
    assert (h.entity, h.row_id, h.field) == ("event", eid, "title")
    assert h.losing_value == "A's title" and h.losing_version == 2
    assert h.winning_version == 3 and h.device_id == device_b.id
    assert h.losing_device_id == device_a.id


def test_up_to_date_base_version_is_not_a_conflict(device_a, device_b):
    eid = uid()
    device_a.push(upsert("event", eid, {"title": "Lunch"}))
    device_a.push(upsert("event", eid, {"title": "A"}, base_version=1))
    [rb] = device_b.push(upsert("event", eid, {"title": "B"}, base_version=2))
    assert rb["status"] == "applied"


def test_rejected_mutations(device_a):
    good = upsert("label", uid(), {"name": "ok"})
    bad = [
        upsert("task", uid(), {"name": "x"}),                       # unknown entity
        upsert("label", uid(), {"name": "x", "secret": 1}),         # unknown field
        upsert("label", uid(), {"colour": "blue"}),                 # malformed value
        upsert("calendar", uid(), {"glyph": "★"}),
        upsert("calendar", uid(), {"sort_order": "1"}),
        upsert("event", uid(), {"start": "2026-12-14T09:00:00Z"}),  # no UTC/offsets
        upsert("event", uid(), {"timezone": "Mars/Base"}),
        upsert("event", uid(), {"reminders": [{"minutes_before": -5}]}),
        upsert("event", uid(), {"all_day": "yes"}),
        upsert("event", uid(), {"calendar_id": "NOT-A-UUID"}),
        upsert("override", uid(), {"cancelled": None}),
        upsert("label", "ABC", {"name": "x"}),                       # bad id
        upsert("label", uid(), {"version": 3}),                      # metadata is not a field
        {**upsert("label", uid(), {"name": "x"}), "op": "patch"},
        {**upsert("label", uid(), {"name": "x"}), "base_version": -1},
        {"entity": "label", "id": uid(), "op": "upsert", "fields": {}},  # no mutation_id
    ]
    results = device_a.push(good, *bad)
    assert results[0]["status"] == "applied"
    for m, r in zip(bad, results[1:]):
        assert r["status"] == "rejected", (m, r)
        assert r["error"] and r["row"] is None
    # a rejected mutation is not remembered: same id is rejected again, not "duplicate"
    [again] = device_a.push(bad[0])
    assert again["status"] == "rejected"


def test_valid_event_and_override_shapes_are_accepted(device_a):
    eid = uid()
    event = {
        "calendar_id": uid(), "title": "Standup", "description": None, "location": "",
        "all_day": False, "start": "2026-12-14T09:00:00", "end": "2026-12-14T09:15:00",
        "timezone": "Europe/London", "rrule": "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
        "exdates": ["2026-12-25T09:00:00"], "label_ids": [uid()],
        "attendees": [{"name": "Sam", "email": "sam@example.com"}],
        "reminders": [{"minutes_before": 5}],
    }
    allday = {"all_day": True, "start": "2026-12-24", "end": "2026-12-26", "timezone": None,
              "reminders": [{"days_before": 1, "at": "09:00"}]}
    override = {"event_id": eid, "recurrence_id": "2026-12-15T09:00:00", "cancelled": False,
                "title": "Standup (moved)", "start": "2026-12-15T10:00:00", "location": None}
    results = device_a.push(upsert("event", eid, event), upsert("event", uid(), allday),
                            upsert("override", uid(), override))
    assert [r["status"] for r in results] == ["applied"] * 3, results


def test_malformed_push_body_is_400(client, device_a):
    for body in [{"nope": []}, {"mutations": "x"}, [1, 2]]:
        r = client.post("/v1/sync/push", json=body, headers=device_a.headers)
        assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"
    r = client.post("/v1/sync/push", content=b"not json", headers=device_a.headers)
    assert r.status_code == 400
