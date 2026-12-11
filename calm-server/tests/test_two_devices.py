"""End-to-end: two devices, offline edits, push A then B, both pull."""

from sqlalchemy import select

from calm_server.db import History

from .conftest import uid, upsert


def test_two_device_scenario(app, device_a, device_b):
    cal, ev = uid(), uid()

    # A creates a calendar and an event.
    results = device_a.push(
        upsert("calendar", cal, {"name": "Home", "colour": "#88aa66", "glyph": "●",
                                 "sort_order": 0, "default_reminders": []}),
        upsert("event", ev, {"calendar_id": cal, "title": "Dentist", "location": "High St",
                             "all_day": False, "start": "2026-12-15T10:00:00",
                             "end": "2026-12-15T11:00:00", "timezone": "Europe/London",
                             "rrule": None, "exdates": [], "label_ids": [], "attendees": [],
                             "reminders": [{"minutes_before": 30}]}),
    )
    assert [r["status"] for r in results] == ["applied", "applied"]
    device_a.pull_all()

    # B pulls and sees both.
    rows_b = device_b.pull_all()
    assert rows_b[("event", ev)]["title"] == "Dentist"
    assert rows_b[("calendar", cal)]["name"] == "Home"
    base = rows_b[("event", ev)]["version"]
    assert base == 1

    # Round 1, both offline: A edits title, B edits location (different fields).
    a_out = [upsert("event", ev, {"title": "Dentist (Dr Lee)"}, base_version=base)]
    b_out = [upsert("event", ev, {"location": "Market Sq"}, base_version=base)]
    assert device_a.push(*a_out)[0]["status"] == "applied"
    assert device_b.push(*b_out)[0]["status"] == "applied"
    row_a = device_a.pull_all()[("event", ev)]
    row_b = device_b.pull_all()[("event", ev)]
    assert row_a == row_b
    assert row_a["title"] == "Dentist (Dr Lee)" and row_a["location"] == "Market Sq"
    assert row_a["version"] == 3
    base = row_a["version"]

    # Round 2, both offline: both edit the title.
    ra = device_a.push(upsert("event", ev, {"title": "A title"}, base_version=base))[0]
    rb = device_b.push(upsert("event", ev, {"title": "B title"}, base_version=base))[0]
    assert ra["status"] == "applied"
    assert rb["status"] == "merged"
    final_a = device_a.pull_all()[("event", ev)]
    final_b = device_b.pull_all()[("event", ev)]
    assert final_a == final_b
    assert final_a["title"] == "B title"            # last arrival wins
    assert final_a["location"] == "Market Sq"       # untouched by the conflict
    assert final_a["version"] == 5

    with app.state.session_factory() as s:
        hist = s.execute(select(History)).scalars().all()
    assert [(h.field, h.losing_value, h.device_id) for h in hist] == [
        ("title", "A title", device_b.id)
    ]

    # Both devices now agree on everything.
    everything_a = device_a.pull_all() or {}
    assert everything_a == {}  # nothing new since their last pull
