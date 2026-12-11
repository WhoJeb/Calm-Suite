"""GET /v1/calendar/events: Calm Calendar's rows read back as occurrences in a window (Dashboard spec §13)."""

from __future__ import annotations

from tests.conftest import delete, uid, upsert

SYD = "Australia/Sydney"


def make_calendar(dev, name="Personal", **fields):
    cal = uid()
    dev.push(upsert("calendar", cal, {"name": name, "colour": "#4a7bd0", "glyph": "●", "sort_order": 0, **fields}))
    return cal


def make_event(dev, cal, title, start, end, tz=SYD, all_day=False, **fields):
    ev = uid()
    body = {"calendar_id": cal, "title": title, "start": start, "end": end, "all_day": all_day,
            "timezone": None if all_day else tz, "rrule": None, "exdates": [], **fields}
    [res] = dev.push(upsert("event", ev, body))
    assert res["status"] == "applied", res
    return ev


def make_override(dev, event_id, recurrence_id, **fields):
    ov = uid()
    [res] = dev.push(upsert("override", ov, {"event_id": event_id, "recurrence_id": recurrence_id,
                                             "cancelled": False, **fields}))
    assert res["status"] == "applied", res
    return ov


def get(dev, frm, to, tz=SYD, status=200):
    r = dev.client.get("/v1/calendar/events", params={"from": frm, "to": to, "tz": tz}, headers=dev.headers)
    assert r.status_code == status, r.text
    return r.json()["events"] if status == 200 else r.json()


def starts(events):
    return [e["start"] for e in events]


# --------------------------------------------------------------------------


def test_needs_a_token(client):
    r = client.get("/v1/calendar/events", params={"from": "2026-12-12", "to": "2026-12-13"})
    assert r.status_code == 401
    assert r.json()["error"]["kind"] == "unauthorized"


def test_plain_event_shape(device_a):
    cal = make_calendar(device_a, "Work", glyph="■")
    ev = make_event(device_a, cal, "Dentist", "2026-12-14T09:30:00", "2026-12-14T10:15:00",
                    location="Crown St")
    [e] = get(device_a, "2026-12-14", "2026-12-15")
    assert e == {
        "id": ev, "occurrence_id": ev, "title": "Dentist",
        "start": "2026-12-14T09:30:00+11:00", "end": "2026-12-14T10:15:00+11:00",
        "all_day": False, "timezone": SYD, "location": "Crown St", "recurring": False,
        "calendar": {"id": cal, "name": "Work", "colour": "#4a7bd0", "glyph": "■"},
    }
    # Output follows the requested tz; the instant is the same.
    [utc] = get(device_a, "2026-12-13T00:00:00Z", "2026-12-15T00:00:00Z", tz="UTC")
    assert utc["start"] == "2026-12-13T22:30:00+00:00"
    assert get(device_a, "2026-12-15", "2026-12-16") == []


def test_weekly_recurrence_sorted_and_ids(device_a):
    cal = make_calendar(device_a)
    ev = make_event(device_a, cal, "Standup", "2026-12-07T09:00:00", "2026-12-07T09:15:00",
                    rrule="FREQ=WEEKLY;BYDAY=MO,TH")
    one_off = make_event(device_a, cal, "Lunch", "2026-12-10T12:00:00", "2026-12-10T13:00:00")
    events = get(device_a, "2026-12-07", "2026-12-21")
    assert [(e["title"], e["start"]) for e in events] == [
        ("Standup", "2026-12-07T09:00:00+11:00"),
        ("Standup", "2026-12-10T09:00:00+11:00"),
        ("Lunch", "2026-12-10T12:00:00+11:00"),
        ("Standup", "2026-12-14T09:00:00+11:00"),
        ("Standup", "2026-12-17T09:00:00+11:00"),
    ]
    assert events[1]["occurrence_id"] == f"{ev}/2026-12-10T09:00:00"
    assert events[1]["recurring"] is True and events[1]["id"] == ev
    assert events[2]["occurrence_id"] == one_off and events[2]["recurring"] is False


def test_exdate_removes_one_occurrence(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "Gym", "2026-12-07T18:00:00", "2026-12-07T19:00:00", rrule="FREQ=DAILY;COUNT=5",
               exdates=["2026-12-09T18:00:00"])
    assert [s[:10] for s in starts(get(device_a, "2026-12-01", "2027-01-01"))] == [
        "2026-12-07", "2026-12-08", "2026-12-10", "2026-12-11"]


def test_cancelled_override_removes_and_deleted_override_restores(device_a):
    cal = make_calendar(device_a)
    ev = make_event(device_a, cal, "Standup", "2026-12-07T09:00:00", "2026-12-07T09:15:00", rrule="FREQ=WEEKLY")
    ov = make_override(device_a, ev, "2026-12-14T09:00:00", cancelled=True)
    assert [s[:10] for s in starts(get(device_a, "2026-12-07", "2026-12-28"))] == ["2026-12-07", "2026-12-21"]
    device_a.push(delete("override", ov, base_version=1))
    assert [s[:10] for s in starts(get(device_a, "2026-12-07", "2026-12-28"))] == [
        "2026-12-07", "2026-12-14", "2026-12-21"]


def test_moved_override_and_changed_fields(device_a):
    cal = make_calendar(device_a, "Work")
    other = make_calendar(device_a, "Home", colour="#aa3355", glyph="▲")
    ev = make_event(device_a, cal, "1:1", "2026-12-07T10:00:00", "2026-12-07T10:30:00", rrule="FREQ=WEEKLY",
                    location="Room 1")
    # Moved to Wednesday afternoon, retitled, with a new calendar; end inherits the duration.
    make_override(device_a, ev, "2026-12-14T10:00:00", start="2026-12-16T15:00:00", title="1:1 (moved)",
                  calendar_id=other, location=None)
    events = get(device_a, "2026-12-07", "2026-12-21")
    assert [(e["title"], e["start"], e["end"]) for e in events] == [
        ("1:1", "2026-12-07T10:00:00+11:00", "2026-12-07T10:30:00+11:00"),
        ("1:1 (moved)", "2026-12-16T15:00:00+11:00", "2026-12-16T15:30:00+11:00"),
    ]
    moved = events[1]
    assert moved["occurrence_id"] == f"{ev}/2026-12-14T10:00:00"  # still keyed by its nominal start
    assert moved["calendar"]["name"] == "Home" and moved["location"] == "Room 1"  # null = inherit
    # Moved out of the window it was generated in -> gone from that window, shown in its new one.
    assert get(device_a, "2026-12-14", "2026-12-15") == []
    assert [e["title"] for e in get(device_a, "2026-12-16", "2026-12-17")] == ["1:1 (moved)"]
    # Moved INTO a window from a nominal start far outside it.
    make_override(device_a, ev, "2027-03-01T10:00:00", start="2026-12-18T08:00:00", end="2026-12-18T09:00:00")
    assert [e["occurrence_id"] for e in get(device_a, "2026-12-18", "2026-12-19")] == [f"{ev}/2027-03-01T10:00:00"]


def test_orphan_override_is_not_shown(device_a):
    cal = make_calendar(device_a)
    ev = make_event(device_a, cal, "Standup", "2026-12-07T09:00:00", "2026-12-07T09:15:00", rrule="FREQ=WEEKLY")
    make_override(device_a, ev, "2026-12-08T09:00:00", start="2026-12-08T12:00:00")  # a Tuesday: not generated
    assert len(get(device_a, "2026-12-07", "2026-12-14")) == 1


def test_dst_starts_first_sunday_of_october_keeps_wall_time(device_a):
    cal = make_calendar(device_a)
    # Sydney: AEST (+10) until Sun 4 Oct 2026 02:00, then AEDT (+11).
    make_event(device_a, cal, "Swim", "2026-09-27T07:00:00", "2026-09-27T08:00:00", rrule="FREQ=WEEKLY")
    events = get(device_a, "2026-09-27", "2026-10-12")
    assert starts(events) == ["2026-09-27T07:00:00+10:00", "2026-10-04T07:00:00+11:00", "2026-10-11T07:00:00+11:00"]
    # The same instants seen from UTC: one hour earlier after the change.
    utc = get(device_a, "2026-09-26T00:00:00Z", "2026-10-12T00:00:00Z", tz="UTC")
    assert starts(utc) == ["2026-09-26T21:00:00+00:00", "2026-10-03T20:00:00+00:00", "2026-10-10T20:00:00+00:00"]


def test_dst_spring_forward_gap_and_fall_back_overlap(device_a):
    cal = make_calendar(device_a)
    # 02:30 doesn't exist on 4 Oct 2026 in Sydney: shown at 03:30 (+11), length kept, id nominal.
    ev = make_event(device_a, cal, "Night job", "2026-10-03T02:30:00", "2026-10-03T03:00:00", rrule="FREQ=DAILY;COUNT=3")
    events = get(device_a, "2026-10-03", "2026-10-06")
    assert [(e["start"], e["end"]) for e in events] == [
        ("2026-10-03T02:30:00+10:00", "2026-10-03T03:00:00+10:00"),
        ("2026-10-04T03:30:00+11:00", "2026-10-04T04:00:00+11:00"),
        ("2026-10-05T02:30:00+11:00", "2026-10-05T03:00:00+11:00"),
    ]
    assert events[1]["occurrence_id"] == f"{ev}/2026-10-04T02:30:00"
    # Sun 5 Apr 2026: 02:00-03:00 happens twice; the earlier (+11) instant wins.
    make_event(device_a, cal, "Twice", "2026-04-05T02:30:00", "2026-04-05T02:45:00")
    [twice] = get(device_a, "2026-04-05", "2026-04-06")
    assert twice["start"] == "2026-04-05T02:30:00+11:00"


def test_dst_ends_first_sunday_of_april(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "Swim", "2027-03-28T07:00:00", "2027-03-28T08:00:00", rrule="FREQ=WEEKLY;COUNT=3")
    assert starts(get(device_a, "2027-03-01", "2027-05-01")) == [
        "2027-03-28T07:00:00+11:00", "2027-04-04T07:00:00+10:00", "2027-04-11T07:00:00+10:00"]


def test_series_zone_differs_from_viewer(device_a):
    cal = make_calendar(device_a)
    # A London meeting every Monday at 09:00 London, seen from Sydney (Monday evening / Monday night).
    make_event(device_a, cal, "London sync", "2026-12-07T09:00:00", "2026-12-07T10:00:00", tz="Europe/London",
               rrule="FREQ=WEEKLY")
    [e] = get(device_a, "2026-12-07T12:00:00", "2026-12-08T12:00:00")
    assert e["start"] == "2026-12-07T20:00:00+11:00" and e["timezone"] == "Europe/London"


def test_all_day_events(device_a):
    cal = make_calendar(device_a)
    one = make_event(device_a, cal, "Leave", "2026-12-14", "2026-12-17", all_day=True)
    make_event(device_a, cal, "Bins", "2026-12-07", "2026-12-08", all_day=True, rrule="FREQ=WEEKLY")
    events = get(device_a, "2026-12-15", "2026-12-16")
    assert [(e["title"], e["start"], e["end"], e["all_day"], e["timezone"]) for e in events] == [
        ("Leave", "2026-12-14", "2026-12-17", True, None)]
    assert events[0]["occurrence_id"] == one
    # All-day sorts before a timed event on the same day; a window ending at midnight excludes the next day.
    make_event(device_a, cal, "Breakfast", "2026-12-14T00:00:00", "2026-12-14T00:30:00")
    events = get(device_a, "2026-12-14", "2026-12-15")
    assert [e["title"] for e in events] == ["Bins", "Leave", "Breakfast"]
    assert events[0]["occurrence_id"].endswith("/2026-12-14")
    # A window that covers part of a day still includes that day's all-day events (dates in the request tz).
    assert {e["title"] for e in get(device_a, "2026-12-16T10:00:00", "2026-12-16T11:00:00")} == {"Leave"}
    # The same window as an instant in UTC is still the 16th in Sydney.
    assert {e["title"] for e in get(device_a, "2026-12-15T23:00:00Z", "2026-12-16T00:00:00Z")} == {"Leave"}


def test_cross_midnight_event(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "Overnight deploy", "2026-12-12T22:00:00", "2026-12-13T02:00:00")
    make_event(device_a, cal, "Night shift", "2026-12-07T23:00:00", "2026-12-08T07:00:00", rrule="FREQ=DAILY")
    # A window on the 13th only (from 00:00) still includes things that started the evening before.
    events = get(device_a, "2026-12-13", "2026-12-14")
    assert [(e["title"], e["start"], e["end"]) for e in events] == [
        ("Overnight deploy", "2026-12-12T22:00:00+11:00", "2026-12-13T02:00:00+11:00"),
        ("Night shift", "2026-12-12T23:00:00+11:00", "2026-12-13T07:00:00+11:00"),
        ("Night shift", "2026-12-13T23:00:00+11:00", "2026-12-14T07:00:00+11:00"),
    ]
    assert events[1]["occurrence_id"].endswith("/2026-12-12T23:00:00")
    # And the evening before sees the deploy too, but not the 13th's shift.
    assert [e["start"][:13] for e in get(device_a, "2026-12-12T20:00:00", "2026-12-13T00:00:00")] == [
        "2026-12-12T22", "2026-12-12T23"]


def test_window_edges_are_half_open(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "A", "2026-12-14T09:00:00", "2026-12-14T10:00:00")
    assert len(get(device_a, "2026-12-14T10:00:00", "2026-12-14T11:00:00")) == 0  # ends exactly at from
    assert len(get(device_a, "2026-12-14T08:00:00", "2026-12-14T09:00:00")) == 0  # starts exactly at to
    assert len(get(device_a, "2026-12-14T09:59:59", "2026-12-14T11:00:00")) == 1
    assert len(get(device_a, "2026-12-14T08:00:00", "2026-12-14T09:00:01")) == 1
    # A zero-length event counts when it starts inside the window.
    make_event(device_a, cal, "Reminder", "2026-12-14T12:00:00", "2026-12-14T12:00:00")
    assert [e["title"] for e in get(device_a, "2026-12-14T12:00:00", "2026-12-14T13:00:00")] == ["Reminder"]
    assert get(device_a, "2026-12-14T11:00:00", "2026-12-14T12:00:00") == []


def test_tombstones_and_deleted_calendars_are_excluded(device_a):
    cal, gone = make_calendar(device_a, "Keep"), make_calendar(device_a, "Gone")
    ev = make_event(device_a, cal, "Deleted event", "2026-12-14T09:00:00", "2026-12-14T10:00:00")
    make_event(device_a, gone, "In a deleted calendar", "2026-12-14T11:00:00", "2026-12-14T12:00:00")
    series = make_event(device_a, cal, "Moves to gone", "2026-12-14T13:00:00", "2026-12-14T14:00:00",
                        rrule="FREQ=DAILY;COUNT=2")
    make_override(device_a, series, "2026-12-15T13:00:00", calendar_id=gone)
    make_event(device_a, cal, "Kept", "2026-12-14T15:00:00", "2026-12-14T16:00:00")
    assert len(get(device_a, "2026-12-14", "2026-12-16")) == 5
    device_a.push(delete("event", ev, base_version=1), delete("calendar", gone, base_version=1))
    assert [e["title"] for e in get(device_a, "2026-12-14", "2026-12-16")] == ["Moves to gone", "Kept"]


def test_cap_of_1000_occurrences_per_series(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "Tick", "2026-12-14T00:00:00", "2026-12-14T00:01:00", rrule="FREQ=MINUTELY")
    events = get(device_a, "2026-12-14", "2026-12-16")
    assert len(events) == 1000
    assert events[0]["start"] == "2026-12-14T00:00:00+11:00"


def test_bad_rule_shows_the_event_once(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "Odd", "2026-12-14T09:00:00", "2026-12-14T10:00:00", rrule="FREQ=SOMETIMES")
    assert [e["recurring"] for e in get(device_a, "2026-12-01", "2027-01-01")] == [True]


def test_until_and_rrule_prefix(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "Course", "2026-12-07T18:00:00", "2026-12-07T19:00:00",
               rrule="RRULE:FREQ=WEEKLY;UNTIL=20261221")
    make_event(device_a, cal, "UTC until", "2026-12-07T18:00:00", "2026-12-07T19:00:00",
               rrule="FREQ=DAILY;UNTIL=20261208T070000Z")  # = 18:00 on the 8th in Sydney: included
    events = get(device_a, "2026-12-01", "2027-02-01")
    assert sorted((e["title"], e["start"][:10]) for e in events) == [
        ("Course", "2026-12-07"), ("Course", "2026-12-14"), ("Course", "2026-12-21"),
        ("UTC until", "2026-12-07"), ("UTC until", "2026-12-08")]


def test_invalid_requests(device_a):
    def err(params):
        r = device_a.client.get("/v1/calendar/events", params=params, headers=device_a.headers)
        assert r.status_code == 400, r.text
        return r.json()["error"]

    assert err({"to": "2026-12-14"})["kind"] == "invalid"
    assert "time zone" in err({"from": "2026-12-14", "to": "2026-12-15", "tz": "Mars/Base"})["message"]
    assert "from" in err({"from": "yesterday", "to": "2026-12-15"})["message"]
    assert "after" in err({"from": "2026-12-15", "to": "2026-12-14"})["message"]


def test_tz_defaults_to_utc(device_a):
    cal = make_calendar(device_a)
    make_event(device_a, cal, "UTC", "2026-12-14T09:00:00", "2026-12-14T10:00:00", tz="UTC")
    r = device_a.client.get("/v1/calendar/events", params={"from": "2026-12-14", "to": "2026-12-15"},
                            headers=device_a.headers)
    assert [e["start"] for e in r.json()["events"]] == ["2026-12-14T09:00:00+00:00"]
