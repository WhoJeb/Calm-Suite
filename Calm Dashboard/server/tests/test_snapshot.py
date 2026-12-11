"""GET /api/snapshot over a fake calm-server: the §6 shape, the mockup numbers, freshness."""

from __future__ import annotations

from datetime import UTC, datetime

import pytest

from . import friday as F

NOW_PARAM = {"now": "2026-12-12T02:48:00+11:00", "tz": F.TZ}


def snap(client, **params):
    r = client.get("/api/snapshot", params={**NOW_PARAM, **params})
    assert r.status_code == 200, r.text
    return r.json()


# ---- §6 shape, field for field ---------------------------------------------

TOP = {"version", "generated_at", "tz", "currency", "shift", "sources", "timer", "entries", "gaps", "flags",
       "calendar", "totals", "projects", "estimates", "goals", "commitments", "notes", "screen", "hours", "links"}
SHAPES = {
    "shift": {"day", "start", "end", "rollover_hour", "active_start", "left"},
    "timer": {"entry_id", "description", "project", "task", "billable", "start", "elapsed"},
    "entry": {"id", "start", "end", "running", "seconds", "description", "project", "task", "billable",
              "earnings_cents", "flag"},
    "gap": {"start", "end", "seconds", "longest", "overlaps"},
    "overlap": {"kind", "label", "seconds"},
    "flag": {"kind", "entry_id", "description", "project", "start", "end", "seconds", "held_out", "running"},
    "event": {"id", "title", "start", "end", "all_day", "calendar", "status", "commitment_id", "missed"},
    "calendar_ref": {"name", "colour", "glyph"},
    "today": {"tracked", "untracked", "billable", "earnings_cents", "after_midnight", "goal", "goal_left"},
    "week": {"start", "end", "tracked", "goal", "goal_left", "billable", "earnings_cents", "after_midnight", "days"},
    "day": {"day", "weekday", "tracked", "goal_met", "is_today"},
    "project_row": {"project", "client", "today", "week", "billable_week", "earnings_week_cents"},
    "project_ref": {"id", "name", "colour", "glyph"},
    "estimate": {"kind", "label", "project", "task", "estimate", "actual", "ratio"},
    "task_ref": {"id", "name"},
    "goals": {"daily", "weekly", "streak"},
    "goal": {"goal", "tracked", "met"},
    "streak": {"current", "best", "met_days"},
    "commitment": {"id", "name", "project", "period", "target", "tracked", "planned", "streak_days", "last_tracked_day",
                   "missed_event_ids"},
    "note": {"id", "title", "kind", "edited_at", "url"},
    "source": {"state", "as_of", "error"},
    "links": {"time", "calendar", "notes"},
}


def test_snapshot_matches_section_6_field_for_field(client, fake):
    fake.with_calendar()
    fake.notes_home = {"pinned": [{"id": "n1", "title": "Fjord Labs — Invoice export spec", "icon": None,
                                   "edited_at": "2026-12-11T05:00:00Z"}], "recent": []}
    client.post("/api/commitments", json={"name": "Reading", "project_id": F.READING, "period": "day",
                                          "target_minutes": 30, "plan_prefix": "Reading"})
    s = snap(client)
    assert set(s) == TOP
    assert set(s["shift"]) == SHAPES["shift"]
    assert set(s["sources"]) == {"time", "calendar", "notes", "screen"}
    assert all(set(v) == SHAPES["source"] for v in s["sources"].values())
    assert set(s["timer"]) == SHAPES["timer"]
    assert set(s["timer"]["project"]) == SHAPES["project_ref"]
    assert all(set(e) == SHAPES["entry"] for e in s["entries"])
    assert all(set(g) == SHAPES["gap"] for g in s["gaps"])
    assert all(set(o) == SHAPES["overlap"] for g in s["gaps"] for o in g["overlaps"])
    assert all(set(f) == SHAPES["flag"] for f in s["flags"]) and s["flags"]
    assert set(s["calendar"]) == {"today", "next", "tomorrow"}
    events = s["calendar"]["today"] + s["calendar"]["tomorrow"] + [s["calendar"]["next"]]
    assert all(set(e) == SHAPES["event"] for e in events)
    assert all(set(e["calendar"]) == SHAPES["calendar_ref"] for e in events)
    assert set(s["totals"]) == {"today", "week"}
    assert set(s["totals"]["today"]) == SHAPES["today"]
    assert set(s["totals"]["week"]) == SHAPES["week"]
    assert all(set(d) == SHAPES["day"] for d in s["totals"]["week"]["days"])
    assert all(set(p) == SHAPES["project_row"] for p in s["projects"])
    assert all(set(e) == SHAPES["estimate"] for e in s["estimates"]) and s["estimates"]
    assert all(set(e["task"]) == SHAPES["task_ref"] for e in s["estimates"] if e["kind"] == "task")
    assert set(s["goals"]) == SHAPES["goals"]
    assert set(s["goals"]["daily"]) == set(s["goals"]["weekly"]) == SHAPES["goal"]
    assert set(s["goals"]["streak"]) == SHAPES["streak"]
    assert all(set(c) == SHAPES["commitment"] for c in s["commitments"]) and s["commitments"]
    assert set(s["notes"]) == {"items"} and all(set(n) == SHAPES["note"] for n in s["notes"]["items"])
    assert s["screen"] is None
    assert set(s["links"]) == SHAPES["links"]
    assert len(s["hours"]) == 7 and all(len(r) == 24 for r in s["hours"])


# ---- the mockup, end to end --------------------------------------------------


def test_mockup_numbers_through_the_api(client, fake):
    s = snap(client)
    assert s["generated_at"] == "2026-12-12T02:48:00+11:00"
    assert s["tz"] == F.TZ and s["currency"] == "AUD"
    assert s["shift"] == {"day": "2026-12-11", "start": "2026-12-11T06:00:00+11:00",
                          "end": "2026-12-12T06:00:00+11:00", "rollover_hour": 6,
                          "active_start": "2026-12-11T13:40:00+11:00", "left": 11520}
    # Calm-server's clock says 09:00; the dashboard's now (02:48) wins (rule 0).
    assert s["timer"]["elapsed"] == 3000 and s["timer"]["start"] == "2026-12-12T01:58:00+11:00"
    assert s["timer"]["description"] == "Dashboard design read"
    assert s["timer"]["project"] == {"id": F.CALM, "name": "Calm Suite", "colour": "#B8592F", "glyph": "●"}
    assert s["totals"]["today"] == {"tracked": 25800, "untracked": 21480, "billable": 13800, "earnings_cents": 38333,
                                    "after_midnight": 3000, "goal": 28800, "goal_left": 3000}
    week = s["totals"]["week"]
    assert (week["start"], week["end"], week["tracked"], week["goal_left"], week["billable"], week["earnings_cents"],
            week["after_midnight"]) == ("2026-12-07", "2026-12-13", 135600, 8400, 69000, 191667, 33600)
    assert [g["seconds"] for g in s["gaps"]] == [2100, 6300, 5700, 7380]
    assert s["gaps"][3] == {"start": "2026-12-11T23:55:00+11:00", "end": "2026-12-12T01:58:00+11:00",
                            "seconds": 7380, "longest": True, "overlaps": []}
    assert s["flags"] == [{"kind": "long_timer", "entry_id": "thu-long", "description": "deploy",
                           "project": {"id": F.FJORD, "name": "Fjord Labs", "colour": "#5A6C9A", "glyph": "■"},
                           "start": "2026-12-10T22:28:00+11:00", "end": "2026-12-11T07:40:00+11:00",
                           "seconds": 33120, "held_out": True, "running": False}]
    assert s["goals"]["streak"] == {"current": 1, "best": 9, "met_days": ["2026-12-08", "2026-12-10"]}
    fjord = s["projects"][0]
    assert fjord["client"] == "Fjord Labs" and fjord["today"] == 13800 and fjord["earnings_week_cents"] == 191667
    running = [e for e in s["entries"] if e["running"]]
    assert running[0]["end"] is None and running[0]["seconds"] == 3000
    # Invoice export: all-time from the summary minus the held-out 9h12.
    invoice = next(e for e in s["estimates"] if e["label"] == "Fjord Labs · Invoice export")
    assert invoice["actual"] == (100 + 130 + 100 + 170 + 140) * 60
    assert invoice["estimate"] == 108000
    assert s["sources"]["time"]["state"] == "live"
    assert s["sources"]["screen"] == {"state": "not_connected", "as_of": None, "error": None}


def test_calendar_and_notes_not_connected_on_404(client):
    s = snap(client)
    assert s["sources"]["calendar"]["state"] == "not_connected"
    assert s["sources"]["notes"]["state"] == "not_connected"
    assert s["calendar"] == {"today": [], "next": None, "tomorrow": []}
    assert s["notes"] == {"items": []}


def test_calendar_live(client, fake):
    fake.with_calendar()
    client.post("/api/commitments", json={"name": "Reading", "project_id": F.READING, "period": "day",
                                          "target_minutes": 30, "plan_prefix": "Reading"})
    s = snap(client)
    assert s["sources"]["calendar"]["state"] == "live"
    assert s["shift"]["active_start"] == "2026-12-11T13:30:00+11:00"
    assert s["totals"]["today"]["untracked"] == 21480
    today = s["calendar"]["today"]
    assert [(e["title"], e["status"], e["missed"]) for e in today] == [
        ("Norwegian lesson", "past", False), ("Reading — Pachinko", "past", True),
        ("Call · Mikkel", "past", False), ("Reading — 30 min", "next", False)]
    assert s["calendar"]["next"]["start"] == "2026-12-12T03:30:00+11:00"
    assert [e["title"] for e in s["calendar"]["tomorrow"]] == ["Gym", "Norwegian lesson"]
    reading = s["commitments"][0]
    assert reading["project"]["name"] == "Reading"
    assert reading["planned"] == 3600 and reading["missed_event_ids"] == ["ev-pachinko"]
    assert reading["last_tracked_day"] == "2026-12-08"
    gap = next(g for g in s["gaps"] if g["start"].startswith("2026-12-11T20:35"))
    assert gap["overlaps"] == [{"kind": "calendar", "label": "Call · Mikkel", "seconds": 1800}]


def test_notes_items_and_link_scheme(client, fake):
    fake.notes_home = {
        "pinned": [{"id": "p1", "title": "Fjord Labs — Invoice export spec", "icon": "📄", "edited_at": "2026-12-10T01:00:00Z"}],
        "recent": [{"id": "r0", "title": "Older", "icon": None, "edited_at": "2026-12-01T12:00:00Z"},
                   {"id": "r1", "title": "Daily note — Fri 11 Dec", "icon": None, "edited_at": "2026-12-11T12:00:00Z"}],
    }
    client.put("/api/settings", json={"notes_link_scheme": "calm-notes://page/{id}"})
    s = snap(client)
    assert s["sources"]["notes"]["state"] == "live"
    assert s["notes"]["items"] == [
        {"id": "p1", "title": "Fjord Labs — Invoice export spec", "kind": "pinned",
         "edited_at": "2026-12-10T01:00:00Z", "url": "calm-notes://page/p1"},
        {"id": "r1", "title": "Daily note — Fri 11 Dec", "kind": "recent",
         "edited_at": "2026-12-11T12:00:00Z", "url": "calm-notes://page/r1"},
        {"id": "r0", "title": "Older", "kind": "recent",
         "edited_at": "2026-12-01T12:00:00Z", "url": "calm-notes://page/r0"},
    ]


# ---- freshness (§4) ------------------------------------------------------------


@pytest.mark.parametrize("how", ["timeout", "connect", 500, 503])
def test_calm_server_down_with_no_cache_is_unavailable_but_200(client, fake, how):
    fake.fail["/v1/"] = how
    s = snap(client)
    expected = "calm-server had an error" if isinstance(how, int) else "couldn't reach calm-server"
    assert s["sources"]["time"] == {"state": "unavailable", "as_of": None, "error": expected}
    assert s["timer"] is None and s["entries"] == [] and s["gaps"] == [] and s["hours"] is None
    assert s["totals"]["today"]["tracked"] == 0
    assert s["shift"]["day"] == "2026-12-11"  # the shift still comes from the tz and now


def test_calm_server_down_after_a_good_fetch_is_stale_with_the_same_numbers(make_client, fake):
    client = make_client()
    first = snap(client)
    fake.fail["/v1/time"] = "timeout"
    second = snap(client)
    t = second["sources"]["time"]
    assert t["state"] == "stale" and t["error"] == "couldn't reach calm-server" and t["as_of"] is not None
    assert second["totals"] == first["totals"]
    assert second["gaps"] == first["gaps"]
    assert second["timer"] == first["timer"]


def test_a_bad_token_reads_as_a_failure(client, fake, config):
    from dataclasses import replace

    from fastapi.testclient import TestClient

    from calm_dashboard.main import create_app

    app = create_app(replace(config, calm_server_token="wrong"), transport=fake.transport(), clock=lambda: F.NOW)
    with TestClient(app) as c:
        s = snap(c)
    assert s["sources"]["time"]["state"] == "unavailable"
    assert s["sources"]["time"]["error"] == "calm-server refused the dashboard's token"


def test_one_failing_source_never_fails_the_others(client, fake):
    fake.with_calendar()
    fake.fail["/v1/notes"] = 500
    s = snap(client)
    assert s["sources"]["notes"]["state"] == "unavailable"
    assert s["sources"]["time"]["state"] == "live" and s["sources"]["calendar"]["state"] == "live"
    assert s["totals"]["today"]["tracked"] == 25800


def test_stale_calendar_keeps_its_events(client, fake):
    fake.with_calendar()
    snap(client)
    fake.fail["/v1/calendar"] = "timeout"
    s = snap(client)
    assert s["sources"]["calendar"]["state"] == "stale"
    assert len(s["calendar"]["today"]) == 4


def test_switched_off_source_is_not_connected_and_not_called(client, fake):
    fake.with_calendar()
    client.put("/api/settings", json={"sources_enabled": {"calendar": False}})
    s = snap(client)
    assert s["sources"]["calendar"]["state"] == "not_connected"
    assert fake.calls("/v1/calendar/events") == []
    assert s["calendar"]["today"] == []


def test_history_is_fetched_at_most_every_ten_minutes(make_client, fake):
    client = make_client()
    ticks = [1000.0]
    client.app.state.ctx.time_source.monotonic = lambda: ticks[0]

    def history_calls():
        return [r for r in fake.calls("/v1/time/entries") if r.url.params["from"] == "2026-09-11"]

    snap(client)
    snap(client)
    assert len(history_calls()) == 1
    assert len(fake.calls("/v1/time/reports/summary")) == 1
    ticks[0] += 601
    snap(client)
    assert len(history_calls()) == 2
    # The week itself is fetched every time.
    week_calls = [r for r in fake.calls("/v1/time/entries") if r.url.params["from"] == "2026-12-06"]
    assert len(week_calls) == 3


# ---- now and tz -------------------------------------------------------------------


def test_fake_now_is_ignored_unless_allowed(make_client, config):
    from dataclasses import replace

    real = datetime(2026, 12, 11, 4, 0, tzinfo=UTC)  # 15:00 Fri in Sydney
    client = make_client(cfg=replace(config, allow_fake_now=False), clock=lambda: real)
    s = snap(client)
    assert s["generated_at"] == "2026-12-11T15:00:00+11:00"


def test_bad_fake_now_is_an_error(client):
    r = client.get("/api/snapshot", params={"now": "tomorrow-ish"})
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"


def test_tz_param_then_override_then_home(client):
    assert snap(client, tz="Europe/Oslo")["tz"] == "Europe/Oslo"
    client.put("/api/settings", json={"tz_override": "Asia/Tokyo"})
    r = client.get("/api/snapshot", params={"now": NOW_PARAM["now"]})
    assert r.json()["tz"] == "Asia/Tokyo"
    client.put("/api/settings", json={"tz_override": None})
    r = client.get("/api/snapshot", params={"now": NOW_PARAM["now"], "tz": "Not/AZone"})
    assert r.json()["tz"] == F.TZ  # unknown zone skipped, Calm Time's home zone used


# ---- flags (§5.5, §9) ---------------------------------------------------------------


def test_ack_puts_the_long_timer_back_and_an_edit_clears_it(client, fake):
    before = snap(client)
    r = client.post("/api/flags/thu-long/ack")
    assert r.status_code == 200 and r.json()["ack"]["entry_updated_at"] == "2026-12-12T00:00:00Z"
    after = snap(client)
    assert after["flags"] == []
    days = {d["day"]: d["tracked"] for d in after["totals"]["week"]["days"]}
    assert days["2026-12-10"] == 30600 + (7 * 3600 + 32 * 60)
    assert after["totals"]["week"]["tracked"] > before["totals"]["week"]["tracked"]
    # Someone edits the entry in Calm Time: new updated_at, the ack no longer applies.
    fake.entries["thu-long"]["updated_at"] = "2026-12-12T01:00:00Z"
    edited = snap(client)
    assert edited["flags"][0]["held_out"] is True
    assert edited["totals"] == before["totals"]


def test_ack_unknown_entry_is_404(client):
    snap(client)
    r = client.post("/api/flags/nope/ack")
    assert r.status_code == 404 and r.json()["error"]["kind"] == "not_found"


def test_ack_with_explicit_updated_at(client):
    r = client.post("/api/flags/anything/ack", json={"updated_at": "2026-12-01T00:00:00Z"})
    assert r.status_code == 200 and r.json()["ack"]["entry_id"] == "anything"


def test_commitments_have_no_plan_side_without_a_calendar(client):
    client.post("/api/commitments", json={"name": "Reading", "project_id": F.READING, "period": "day",
                                          "target_minutes": 30, "plan_prefix": "Reading"})
    c = snap(client)["commitments"][0]
    assert c["planned"] is None and c["missed_event_ids"] == []
    assert c["last_tracked_day"] == "2026-12-08"
