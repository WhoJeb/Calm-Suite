"""REST endpoints under /v1/time (spec section 5)."""

from __future__ import annotations

import csv
import io
import uuid
from datetime import UTC, datetime, time, timedelta
from zoneinfo import ZoneInfo

import pytest

from calm_server.time.timeutil import today_in


@pytest.fixture
def catalog(client):
    """A small world: two similarly named projects, a client, a task and tags."""
    acme = client.post("/v1/time/clients", json={"name": "Acme", "rate_cents": 12000}).json()
    calm = client.post("/v1/time/projects", json={
        "name": "Calm Time", "glyph": "■", "colour": "#7A8B6F", "billable_default": True,
        "client": "Acme", "estimate_minutes": 600}).json()
    cal = client.post("/v1/time/projects", json={"name": "Calm Calendar", "glyph": "▲", "colour": "#333333"}).json()
    work = client.post("/v1/time/projects", json={"name": "Work", "glyph": "●", "colour": "#444444"}).json()
    sync = client.post("/v1/time/tasks", json={"project": "Calm Time", "name": "Sync", "rate_cents": 20000}).json()
    dev = client.post("/v1/time/tags", json={"name": "dev"}).json()
    admin = client.post("/v1/time/tags", json={"name": "admin"}).json()
    return {"acme": acme, "calm": calm, "cal": cal, "work": work, "sync": sync, "dev": dev, "admin": admin}


def put(client, **body):
    entry_id = body.pop("id", str(uuid.uuid4()))
    r = client.put(f"/v1/time/entries/{entry_id}", json=body)
    assert r.status_code == 200, r.text
    return r.json()["entry"]


# ---- auth and errors ------------------------------------------------------


def test_needs_token(client):
    r = client.get("/v1/time/timer", headers={"Authorization": ""})
    assert r.status_code == 401 and r.json()["error"]["kind"] == "unauthorized"


def test_device_token_from_cli_works(client, make_device):
    headers = make_device("script")
    assert client.get("/v1/time/timer", headers=headers).status_code == 200


# ---- timer ------------------------------------------------------------------


def test_timer_start_status_stop(client, catalog):
    assert client.get("/v1/time/timer").json() == {"running": None}
    started = client.post("/v1/time/timer/start", json={
        "description": "Calm Time API", "project": "calm time", "task": "sync", "tags": ["dev"]}).json()
    entry = started["entry"]
    assert started["stopped"] is None
    assert entry["running"] is True and entry["source"] == "api"
    assert entry["project"] == {"id": catalog["calm"]["id"], "name": "Calm Time", "glyph": "■"}
    assert entry["task"]["name"] == "Sync" and entry["tags"] == [{"id": catalog["dev"]["id"], "name": "dev"}]
    assert entry["billable"] is True  # project default
    assert entry["timezone"] == "Australia/Sydney"

    status = client.get("/v1/time/timer").json()["running"]
    assert status["id"] == entry["id"]

    # Starting another stops the first (by the user, not as a conflict).
    second = client.post("/v1/time/timer/start", json={"description": "Email", "tz": "Europe/London"}).json()
    assert second["stopped"]["id"] == entry["id"]
    assert second["stopped"]["stopped_by"] == "user"
    assert second["stopped"]["stop_at"] == second["entry"]["start_at"]
    assert second["stopped"]["rate_cents_snapshot"] == 20000  # task rate wins (R3)
    assert second["entry"]["timezone"] == "Europe/London" and second["entry"]["billable"] is False

    stopped = client.post("/v1/time/timer/stop", json={}).json()["entry"]
    assert stopped["running"] is False and stopped["stopped_by"] == "user"
    assert client.get("/v1/time/timer").json() == {"running": None}

    r = client.post("/v1/time/timer/stop")
    assert r.status_code == 404 and r.json()["error"]["kind"] == "not_found"


def test_backdated_start_and_stop_before_start_is_invalid(client):
    started = client.post("/v1/time/timer/start", json={"started_at": "2026-12-11T09:00:00Z"}).json()["entry"]
    assert started["start_at"] == "2026-12-11T09:00:00Z"
    r = client.post("/v1/time/timer/stop", json={"stopped_at": "2026-12-11T08:00:00Z"})
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"
    done = client.post("/v1/time/timer/stop", json={"stopped_at": "2026-12-11T10:30:00Z"}).json()["entry"]
    assert done["duration_seconds"] == 5400 and done["duration"] == "1:30"


# ---- name resolution ----------------------------------------------------------


def test_ambiguous_and_not_found(client, catalog):
    r = client.post("/v1/time/timer/start", json={"project": "calm"})
    assert r.status_code == 409
    err = r.json()["error"]
    assert err["kind"] == "ambiguous"
    assert sorted(c["name"] for c in err["candidates"]) == ["Calm Calendar", "Calm Time"]

    r = client.post("/v1/time/timer/start", json={"project": "Clam Time"})
    assert r.status_code == 404
    err = r.json()["error"]
    assert err["kind"] == "not_found"
    assert "Calm Time" in [c["name"] for c in err["candidates"]]

    r = client.post("/v1/time/timer/start", json={"tags": ["nonexistent"]})
    assert r.status_code == 404
    # Nothing was created along the way.
    assert len(client.get("/v1/time/tags").json()["tags"]) == 2
    assert client.get("/v1/time/timer").json()["running"] is None

    matches = client.get("/v1/time/resolve", params={"project": "calm"}).json()["matches"]
    assert {m["name"] for m in matches} == {"Calm Time", "Calm Calendar"}
    assert [m["name"] for m in client.get("/v1/time/resolve", params={"project": "calendar"}).json()["matches"]] == [
        "Calm Calendar"]


# ---- entries -----------------------------------------------------------------


def test_entries_by_date_follow_each_entrys_timezone(client):
    # 23:30 UTC on the 10th is the 11th in Sydney, still the 10th in LA.
    syd = put(client, start_at="2026-12-10T23:30:00Z", stop_at="2026-12-11T00:30:00Z", timezone="Australia/Sydney")
    la = put(client, start_at="2026-12-10T23:30:00Z", stop_at="2026-12-11T00:00:00Z", timezone="America/Los_Angeles")
    day11 = client.get("/v1/time/entries", params={"date": "2026-12-11"}).json()
    assert [e["id"] for e in day11["entries"]] == [syd["id"]]
    assert day11["total_seconds"] == 3600 and day11["total"] == "1:00"
    day10 = client.get("/v1/time/entries", params={"date": "2026-12-10"}).json()
    assert [e["id"] for e in day10["entries"]] == [la["id"]]
    both = client.get("/v1/time/entries", params={"from": "2026-12-10", "to": "2026-12-11"}).json()
    assert len(both["entries"]) == 2
    # R7: they overlap, and say so.
    assert both["entries"][0]["overlaps_with"] in ([syd["id"]], [la["id"]])


def test_entries_today_uses_tz(client):
    tz = "Pacific/Kiritimati"  # UTC+14: often a different date from Sydney
    local_today = today_in(tz)
    start = datetime.combine(local_today, time(0, 30), tzinfo=ZoneInfo(tz))
    entry = put(client, start_at=start.isoformat(), stop_at=(start + timedelta(minutes=20)).isoformat(), tz=tz)
    assert entry["day"] == local_today.isoformat()
    got = client.get("/v1/time/entries", params={"date": "today", "tz": tz}).json()
    assert got["from"] == local_today.isoformat()
    assert [e["id"] for e in got["entries"]] == [entry["id"]]


def test_entry_filters_and_earnings(client, catalog):
    put(client, description="Build sync", project="Calm Time", task="Sync", tags=["dev"],
        start_at="2026-12-11T09:00", stop_at="2026-12-11T10:30")  # local Sydney times
    put(client, description="Standup", project="Work", tags=["admin"],
        start_at="2026-12-11T11:00", stop_at="2026-12-11T11:15")
    day = client.get("/v1/time/entries", params={"date": "2026-12-11"}).json()
    assert day["total_seconds"] == 6300 and day["billable_seconds"] == 5400
    assert day["earnings_cents"] == 30000 and day["earnings"] == "A$300.00"  # 1.5h x A$200 task rate
    assert [e["description"] for e in client.get("/v1/time/entries", params={
        "date": "2026-12-11", "tag": "admin"}).json()["entries"]] == ["Standup"]
    assert len(client.get("/v1/time/entries", params={"date": "2026-12-11", "q": "SYNC"}).json()["entries"]) == 1
    assert len(client.get("/v1/time/entries", params={"date": "2026-12-11", "client": "Acme"}).json()["entries"]) == 1
    assert len(client.get("/v1/time/entries", params={"date": "2026-12-11", "billable": "false"}).json()["entries"]) == 1


def test_put_is_idempotent_and_patch_and_delete(client, catalog):
    body = {"id": "11111111-1111-1111-1111-111111111111", "description": "Read",
            "start_at": "2026-12-11T09:00:00Z", "stop_at": "2026-12-11T10:00:00Z"}
    first = put(client, **dict(body))
    again = put(client, **dict(body))
    assert again["version"] == first["version"]
    patched = client.patch(f"/v1/time/entries/{first['id']}", json={"project": "Work", "tags": ["dev", "admin"]}).json()
    assert patched["entry"]["project"]["name"] == "Work" and len(patched["entry"]["tags"]) == 2
    bad = client.patch(f"/v1/time/entries/{first['id']}", json={"colour": "red"})
    assert bad.status_code == 400
    gone = client.delete(f"/v1/time/entries/{first['id']}").json()
    assert gone["deleted"] is True and gone["entry"]["deleted_at"]
    assert client.patch(f"/v1/time/entries/{first['id']}", json={"description": "x"}).status_code == 404


def test_split(client):
    e = put(client, description="Long one", start_at="2026-12-11T09:00:00Z", stop_at="2026-12-11T11:00:00Z")
    parts = client.post(f"/v1/time/entries/{e['id']}/split", json={"at": "2026-12-11T10:15:00Z"}).json()["entries"]
    assert parts[0]["id"] == e["id"]
    assert (parts[0]["start_at"], parts[0]["stop_at"]) == ("2026-12-11T09:00:00Z", "2026-12-11T10:15:00Z")
    assert (parts[1]["start_at"], parts[1]["stop_at"]) == ("2026-12-11T10:15:00Z", "2026-12-11T11:00:00Z")
    assert parts[1]["source"] == "split" and parts[1]["description"] == "Long one"
    r = client.post(f"/v1/time/entries/{e['id']}/split", json={"at": "2026-12-11T12:00:00Z"})
    assert r.status_code == 400


def test_split_running_entry_keeps_second_part_running(client):
    now = datetime.now(UTC).replace(microsecond=0)
    started = (now - timedelta(hours=2)).isoformat()
    e = client.post("/v1/time/timer/start", json={"started_at": started}).json()["entry"]
    at = (now - timedelta(hours=1)).isoformat()
    parts = client.post(f"/v1/time/entries/{e['id']}/split", json={"at": at}).json()["entries"]
    assert parts[0]["running"] is False and parts[1]["running"] is True
    assert client.get("/v1/time/timer").json()["running"]["id"] == parts[1]["id"]


def test_continue_and_recent(client, catalog):
    e = put(client, description="Build sync", project="Calm Time", tags=["dev"], billable=True,
            start_at="2026-12-01T09:00:00Z", stop_at="2026-12-01T10:00:00Z")
    put(client, description="Build sync", project="Calm Time", tags=["dev"], billable=True,
        start_at="2026-11-30T09:00:00Z", stop_at="2026-11-30T10:00:00Z")
    put(client, description="Standup", start_at="2026-12-01T10:00:00Z", stop_at="2026-12-01T10:10:00Z")
    cont = client.post(f"/v1/time/entries/{e['id']}/continue", json={}).json()
    new = cont["entry"]
    assert new["running"] is True and new["id"] != e["id"]
    assert (new["description"], new["project"]["name"], new["billable"]) == ("Build sync", "Calm Time", True)
    assert [t["name"] for t in new["tags"]] == ["dev"]
    recent = client.get("/v1/time/entries/recent").json()["recent"]
    assert [r["description"] for r in recent] == ["Build sync", "Standup"]


# ---- catalog ---------------------------------------------------------------


def test_projects_show_tracked_and_estimate(client, catalog):
    put(client, project="Calm Time", start_at="2026-12-11T09:00:00Z", stop_at="2026-12-11T11:30:00Z")
    projects = {p["name"]: p for p in client.get("/v1/time/projects").json()["projects"]}
    calm = projects["Calm Time"]
    assert calm["tracked_seconds"] == 9000 and calm["estimate_minutes"] == 600
    assert calm["estimate_progress"] == 0.25
    assert calm["client"]["name"] == "Acme"
    client.patch(f"/v1/time/projects/{calm['id']}", json={"active": False})
    assert "Calm Time" not in {p["name"] for p in client.get("/v1/time/projects").json()["projects"]}
    assert "Calm Time" in {p["name"] for p in client.get(
        "/v1/time/projects", params={"include_archived": True}).json()["projects"]}
    client.delete(f"/v1/time/tags/{catalog['admin']['id']}")
    assert [t["name"] for t in client.get("/v1/time/tags").json()["tags"]] == ["dev"]


def test_fixed_fee_project_has_no_entry_rate(client):
    client.post("/v1/time/projects", json={"name": "Site", "fee_type": "fixed", "fixed_fee_cents": 500000,
                                           "billable_default": True})
    e = put(client, project="Site", start_at="2026-12-11T09:00:00Z", stop_at="2026-12-11T10:00:00Z")
    assert e["rate_cents_snapshot"] is None and e["earnings_cents"] == 0


# ---- reports -----------------------------------------------------------------


@pytest.fixture
def week(client, catalog):
    """Mon 7 - Fri 11 Dec 2026, Sydney."""
    put(client, description="a", project="Calm Time", task="Sync", tags=["dev"],
        start_at="2026-12-07T09:00", stop_at="2026-12-07T11:00")  # 2h billable @200
    put(client, description="b", project="Calm Time", tags=["dev", "admin"],
        start_at="2026-12-08T09:00", stop_at="2026-12-08T09:07")  # 7 min billable @120 (client)
    put(client, description="c", project="Work", tags=["admin"],
        start_at="2026-12-11T13:00", stop_at="2026-12-11T14:00")  # 1h not billable
    put(client, description="d", start_at="2026-12-13T10:00", stop_at="2026-12-13T10:30")  # Sunday, no project


def test_summary_by_project_then_task(client, week):
    r = client.get("/v1/time/reports/summary", params={
        "from": "2026-12-07", "to": "2026-12-13", "group_by": "project,task"}).json()
    assert r["total_seconds"] == 7200 + 420 + 3600 + 1800
    assert r["billable_seconds"] == 7620
    assert r["earnings_cents"] == 40000 + 1400
    assert r["earnings"] == "A$414.00"
    names = [g["name"] for g in r["groups"]]
    assert names == ["Calm Time", "Work", "(no project)"]
    calm = r["groups"][0]
    assert calm["glyph"] == "■"
    assert {g["name"]: g["total_seconds"] for g in calm["groups"]} == {"Sync": 7200, "(no task)": 420}


def test_summary_by_tag_counts_multi_tag_entries_in_each(client, week):
    r = client.get("/v1/time/reports/summary", params={
        "from": "2026-12-07", "to": "2026-12-13", "group_by": "tag"}).json()
    tags = {g["name"]: g["total_seconds"] for g in r["groups"]}
    assert tags == {"dev": 7620, "admin": 4020, "(no tag)": 1800}


def test_summary_rounding_and_csv(client, week):
    client.post("/v1/time/sync/push", json={"mutations": [{
        "mutation_id": str(uuid.uuid4()), "table": "settings", "row_id": "settings", "op": "upsert",
        "base_version": 1, "fields": {"rounding_minutes": 15}}]})
    r = client.get("/v1/time/reports/summary", params={"from": "2026-12-07", "to": "2026-12-13"}).json()
    # 2h, 7min->0, 1h, 30min
    assert r["rounding_minutes"] == 15 and r["total_seconds"] == 7200 + 0 + 3600 + 1800
    # Entries list itself is never rounded.
    raw = client.get("/v1/time/entries", params={"from": "2026-12-07", "to": "2026-12-13"}).json()
    assert raw["total_seconds"] == 7200 + 420 + 3600 + 1800

    res = client.get("/v1/time/reports/summary", params={
        "from": "2026-12-07", "to": "2026-12-13", "group_by": "project,task", "format": "csv"})
    assert res.headers["content-type"].startswith("text/csv")
    assert "attachment" in res.headers["content-disposition"]
    rows = list(csv.reader(io.StringIO(res.text)))
    assert rows[0] == ["project", "task", "duration", "hours", "billable_hours", "earnings_aud"]
    assert ["Calm Time", "Sync", "2:00", "2.00", "2.00", "400.00"] in rows
    assert rows[-1][0] == "TOTAL" and rows[-1][2] == "3:30"


def test_summary_bad_group_by(client):
    r = client.get("/v1/time/reports/summary", params={"from": "2026-12-07", "to": "2026-12-13", "group_by": "colour"})
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"


def test_weekly_grid(client, week):
    g = client.get("/v1/time/reports/weekly", params={"week": "2026-12-10"}).json()
    assert g["week_start"] == "2026-12-07"
    assert g["days"][0] == "2026-12-07" and g["days"][-1] == "2026-12-13"
    rows = {(r["project"] or {}).get("name"): r for r in g["rows"]}
    assert rows["Calm Time"]["seconds"] == [7200, 420, 0, 0, 0, 0, 0]
    assert rows["Calm Time"]["total"] == "2:07"
    assert {(t["task"] or {}).get("name"): t["total_seconds"] for t in rows["Calm Time"]["tasks"]} == {
        "Sync": 7200, None: 420}
    assert rows["Work"]["seconds"][4] == 3600
    assert rows[None]["seconds"][6] == 1800
    assert g["day_totals"]["seconds"] == [7200, 420, 0, 0, 3600, 0, 1800]
    assert g["total_seconds"] == 13020


def test_goals_and_streak(client):
    tz = "Australia/Sydney"
    today = today_in(tz)
    # The three weekdays before today meet the 8h goal; the weekday before them doesn't.
    days, d = [], today - timedelta(days=1)
    while len(days) < 4:
        if d.isoweekday() <= 5:
            days.append(d)
        d -= timedelta(days=1)
    for day in days[:3]:
        put(client, start_at=f"{day}T09:00", stop_at=f"{day}T17:00")
    put(client, start_at=f"{days[3]}T09:00", stop_at=f"{days[3]}T12:00")
    put(client, start_at=f"{today}T09:00", stop_at=f"{today}T10:00")

    goals = client.get("/v1/time/goals", params={"tz": tz}).json()
    assert goals["date"] == today.isoformat()
    assert goals["today"]["seconds"] == 3600 and goals["today"]["goal_minutes"] == 480
    assert goals["today"]["progress"] == 0.125 and goals["today"]["met"] is False
    assert goals["streak_days"] == 3  # today unfinished doesn't break it
    assert goals["week"]["goal_minutes"] == 2400

    # Meeting today's goal extends the streak (if today is a weekday).
    put(client, start_at=f"{today}T10:00", stop_at=f"{today}T17:00")
    again = client.get("/v1/time/goals", params={"tz": tz}).json()
    assert again["streak_days"] == (4 if today.isoweekday() <= 5 else 3)


def test_hand_edited_stop_is_not_pulled_back_by_r1(client):
    """Undo of a conflict stop: once you set the stop yourself, R1 leaves it alone."""
    a = put(client, description="API", start_at="2026-12-11T09:00:00Z", stop_at=None)
    b = put(client, description="Walk", start_at="2026-12-11T09:30:00Z", stop_at=None)
    a = client.get("/v1/time/entries", params={"date": "2026-12-11", "tz": "UTC"}).json()["entries"][0]
    assert a["stop_at"] == "2026-12-11T09:30:00Z" and a["stopped_by"] == "conflict"

    edited = client.patch(f"/v1/time/entries/{a['id']}", json={"stop_at": "2026-12-11T10:15:00Z"}).json()["entry"]
    assert edited["stopped_by"] == "user"

    # Any later write runs R1 again; the hand-set stop must survive it.
    put(client, description="Lunch", start_at="2026-12-11T12:00:00Z", stop_at=None)
    entries = {e["id"]: e for e in client.get("/v1/time/entries", params={"date": "2026-12-11", "tz": "UTC"}).json()["entries"]}
    assert entries[a["id"]]["stop_at"] == "2026-12-11T10:15:00Z"
    assert entries[b["id"]]["stop_at"] == "2026-12-11T12:00:00Z"
    assert a["id"] in entries[b["id"]]["overlaps_with"]  # left for you to tidy (R7)
