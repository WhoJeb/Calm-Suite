"""The shift engine (spec §5), rule by rule. The mockup Friday is the main fixture."""

from __future__ import annotations

from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest

from calm_dashboard import shift
from calm_dashboard.shift import Commitment, Entry, Event, Rules, ShiftInput

from . import friday as F

H, M = 3600, 60


def hm(h: int, m: int = 0) -> int:
    return h * H + m * M


def entries(*, with_history: bool = True) -> list[Entry]:
    rows = F.raw_entries() + (F.history() if with_history else [])
    return [Entry(**r) for r in rows]


def events() -> list[Event]:
    return [Event(**{k: v for k, v in r.items()}) for r in F.raw_events()]


COMMITMENTS = [
    Commitment(id="c-norsk", name="Norwegian", project_id=F.NORSK, period="day", target_minutes=45),
    Commitment(id="c-read", name="Reading", project_id=F.READING, period="day", target_minutes=30,
               plan_prefix="reading"),
    Commitment(id="c-read-week", name="Reading (week)", project_id=F.READING, period="week",
               target_minutes=210, plan_prefix="Reading"),
]


def friday(**overrides) -> dict:
    inp = dict(now=F.NOW, tz=F.TZ, rules=Rules(), entries=entries(), events=events(),
               commitments=COMMITMENTS, acks={})
    inp.update(overrides)
    return shift.compute(ShiftInput(**inp))


@pytest.fixture(scope="module")
def snap() -> dict:
    return friday()


# ---- rule 1: time zone --------------------------------------------------


def test_tz_query_beats_override_beats_home():
    assert shift.resolve_tz("Europe/Oslo", "Asia/Tokyo", "Australia/Sydney") == "Europe/Oslo"
    assert shift.resolve_tz(None, "Asia/Tokyo", "Australia/Sydney") == "Asia/Tokyo"
    assert shift.resolve_tz("", None, "Australia/Sydney") == "Australia/Sydney"


def test_tz_skips_unknown_zones():
    assert shift.resolve_tz("Mars/Olympus", None, "Australia/Sydney") == "Australia/Sydney"
    assert shift.resolve_tz(None, None, None) == "UTC"


def test_same_instant_is_a_different_shift_in_another_zone():
    # 02:48 Sat in Sydney is 15:48 Fri UTC: still Friday's shift in both, but
    # in Los Angeles it is Friday 07:48, i.e. Friday's shift there too, while in
    # Tokyo it's 00:48 Sat -> Friday's shift (before the 06:00 rollover).
    assert shift.shift_day(F.NOW, "Australia/Sydney", 6) == F.FRIDAY
    assert shift.shift_day(F.NOW, "Asia/Tokyo", 6) == F.FRIDAY
    assert shift.shift_day(F.NOW, "UTC", 6) == F.FRIDAY
    assert shift.shift_day(F.NOW, "Australia/Sydney", 2) == date(2026, 12, 12)


# ---- the shift window ---------------------------------------------------


def test_shift_window(snap):
    assert snap["day"] == F.FRIDAY
    assert snap["start"] == datetime(2026, 12, 11, 6, tzinfo=F.Z)
    assert snap["end"] == datetime(2026, 12, 12, 6, tzinfo=F.Z)
    assert snap["rollover_hour"] == 6
    assert snap["left"] == 11520  # 3h12 to 06:00


def test_active_window_starts_at_first_event_or_entry(snap):
    # The 13:30 Norwegian lesson starts before the first entry (13:40).
    assert snap["active_start"] == datetime(2026, 12, 11, 13, 30, tzinfo=F.Z)
    # Without the calendar it starts at the first entry that counts. Thursday's
    # held-out timer reaches into Friday until 07:40 but doesn't open the window.
    assert friday(events=[])["active_start"] == datetime(2026, 12, 11, 13, 40, tzinfo=F.Z)


def test_no_entries_or_events_no_active_window():
    out = friday(entries=[], events=[])
    assert out["active_start"] is None
    assert out["gaps"] == []
    assert out["today"]["untracked"] == 0


# ---- rules 2 and 3: clipping and totals ---------------------------------


def test_mockup_totals(snap):
    today = snap["today"]
    assert today["tracked"] == hm(7, 10) == 25800
    assert today["untracked"] == hm(5, 58) == 21480
    assert today["billable"] == hm(3, 50) == 13800
    assert today["earnings_cents"] == 38333  # A$383.33
    assert today["after_midnight"] == hm(0, 50) == 3000
    assert today["goal"] == 28800
    assert today["goal_left"] == 3000


def test_running_entry_counts_up_to_now(snap):
    running = [e for e in snap["entries"] if e["entry"].running]
    assert len(running) == 1 and running[0]["seconds"] == 3000
    assert snap["timer"]["entry"].id == "fri-run"
    assert snap["timer"]["elapsed"] == 3000


def test_entry_crossing_the_rollover_is_split_between_shifts():
    e = Entry(id="x", start=datetime(2026, 12, 11, 5, 0, tzinfo=F.Z), end=datetime(2026, 12, 11, 7, 30, tzinfo=F.Z),
              project_id=F.FJORD, billable=True, earnings_cents=25000, duration_seconds=hm(2, 30))
    fri = friday(entries=[e], events=[], now=datetime(2026, 12, 11, 9, 0, tzinfo=F.Z))
    assert fri["day"] == F.FRIDAY
    assert fri["today"]["tracked"] == hm(1, 30)
    assert fri["today"]["billable"] == hm(1, 30)
    assert fri["today"]["earnings_cents"] == 15000  # server's 25000 scaled by 1.5/2.5
    thu = friday(entries=[e], events=[], now=datetime(2026, 12, 11, 5, 59, tzinfo=F.Z))
    assert thu["day"] == date(2026, 12, 10)
    # Nothing counts past now (the snapshot is "as of now"): 05:00-05:59.
    assert thu["today"]["tracked"] == hm(0, 59)


def test_entry_crossing_rollover_counts_its_inside_part():
    e = Entry(id="x", start=datetime(2026, 12, 11, 5, 0, tzinfo=F.Z), end=datetime(2026, 12, 11, 7, 30, tzinfo=F.Z))
    thu = friday(entries=[e], events=[], now=datetime(2026, 12, 11, 8, 0, tzinfo=F.Z),
                 rules=Rules(rollover_hour=6))
    # Asking on Friday 08:00: the week view has Thursday's part (1h) and Friday's (1:30).
    days = {d["day"]: d["tracked"] for d in thu["week"]["days"]}
    assert days[date(2026, 12, 10)] == hm(1)
    assert days[date(2026, 12, 11)] == hm(1, 30)


def test_earnings_fall_back_to_the_rate_when_the_server_has_no_duration():
    e = Entry(id="x", start=datetime(2026, 12, 11, 10, 0, tzinfo=F.Z), end=None, billable=True,
              rate_cents=12000, earnings_cents=0, duration_seconds=0)
    out = friday(entries=[e], events=[], now=datetime(2026, 12, 11, 10, 30, tzinfo=F.Z))
    assert out["today"]["earnings_cents"] == 6000


# ---- rule 4: gaps -------------------------------------------------------


def test_mockup_gaps(snap):
    got = [(g["start"].astimezone(F.Z).strftime("%H:%M"), g["end"].astimezone(F.Z).strftime("%H:%M"), g["seconds"], g["longest"])
           for g in snap["gaps"]]
    assert got == [
        ("14:25", "15:00", hm(0, 35), False),
        ("17:20", "19:05", hm(1, 45), False),
        ("20:35", "22:10", hm(1, 35), False),
        ("23:55", "01:58", hm(2, 3), True),
    ]
    # 13:30-13:40 (Norwegian lesson before the first entry) is only 10 min: not a gap.


def test_gaps_list_the_calendar_events_inside_them(snap):
    by_start = {g["start"].astimezone(F.Z).strftime("%H:%M"): g["overlaps"] for g in snap["gaps"]}
    assert by_start["14:25"] == [{"kind": "calendar", "label": "Norwegian lesson", "seconds": 300}]
    assert by_start["17:20"] == [{"kind": "calendar", "label": "Reading — Pachinko", "seconds": 300}]
    assert by_start["20:35"] == [{"kind": "calendar", "label": "Call · Mikkel", "seconds": 1800}]
    assert by_start["23:55"] == []


def test_gap_threshold_is_a_setting(snap):
    out = friday(rules=Rules(gap_min_minutes=40))
    assert [g["seconds"] for g in out["gaps"]] == [hm(1, 45), hm(1, 35), hm(2, 3)]
    assert out["today"]["untracked"] == hm(5, 23)
    out = friday(rules=Rules(gap_min_minutes=5))
    assert out["gaps"][0]["seconds"] == 600  # 13:30-13:40 now counts
    assert out["today"]["untracked"] == hm(6, 8)


def test_longest_gap_tie_goes_to_the_earliest():
    day = F.FRIDAY
    es = [Entry(id="a", start=F.at(day, "10:00"), end=F.at(day, "11:00")),
          Entry(id="b", start=F.at(day, "12:00"), end=F.at(day, "13:00")),
          Entry(id="c", start=F.at(day, "14:00"), end=F.at(day, "15:00"))]
    out = friday(entries=es, events=[], now=F.at(day, "15:00"))
    assert [g["longest"] for g in out["gaps"]] == [True, False]


def test_a_gap_runs_up_to_now_when_nothing_is_running():
    day = F.FRIDAY
    es = [Entry(id="a", start=F.at(day, "10:00"), end=F.at(day, "11:00"))]
    out = friday(entries=es, events=[], now=F.at(day, "12:00"))
    assert [(g["start"], g["end"]) for g in out["gaps"]] == [(F.at(day, "11:00"), F.at(day, "12:00"))]


def test_overlapping_entries_cover_once():
    day = F.FRIDAY
    es = [Entry(id="a", start=F.at(day, "10:00"), end=F.at(day, "12:00")),
          Entry(id="b", start=F.at(day, "11:00"), end=F.at(day, "11:30")),
          Entry(id="c", start=F.at(day, "12:20"), end=F.at(day, "13:00"))]
    out = friday(entries=es, events=[], now=F.at(day, "13:00"))
    assert [g["seconds"] for g in out["gaps"]] == [hm(0, 20)]


# ---- rule 5: long timers ------------------------------------------------


def test_thursday_long_timer_is_flagged_and_held_out(snap):
    assert len(snap["flags"]) == 1
    flag = snap["flags"][0]
    assert flag["kind"] == "long_timer"
    assert flag["entry"].id == "thu-long"
    assert flag["seconds"] == hm(9, 12) == 33120
    assert flag["held_out"] is True and flag["running"] is False
    days = {d["day"]: d["tracked"] for d in snap["week"]["days"]}
    assert days[date(2026, 12, 10)] == hm(8, 30)  # without the 9h12
    # It reaches into Friday's shift (06:00-07:40), so it is listed there, flagged.
    listed = {e["entry"].id: e for e in snap["entries"]}
    assert listed["thu-long"]["flag"] == "long_timer"
    assert listed["thu-long"]["seconds"] == hm(1, 40)


def test_held_out_entries_still_cover_their_time():
    day = F.FRIDAY
    es = [Entry(id="a", start=F.at(day, "08:00"), end=F.at(day, "09:00")),
          Entry(id="long", start=F.at(day, "09:00"), end=F.at(day, "13:00")),
          Entry(id="b", start=F.at(day, "13:00"), end=F.at(day, "14:00"))]
    out = friday(entries=es, events=[], now=F.at(day, "14:00"))
    assert out["gaps"] == []
    assert out["today"]["tracked"] == hm(2)
    assert out["flags"][0]["held_out"] is True


def test_acknowledging_puts_it_back_and_an_edit_clears_the_ack():
    acks = {"thu-long": "2026-12-12T00:00:00Z"}
    out = friday(acks=acks)
    assert out["flags"] == []
    days = {d["day"]: d["tracked"] for d in out["week"]["days"]}
    assert days[date(2026, 12, 10)] == hm(8, 30) + hm(7, 32)  # 22:28 -> 06:00 inside Thursday
    assert days[date(2026, 12, 11)] == hm(7, 10) + hm(1, 40)
    # The entry was edited after the ack: its updated_at changed, so it's held out again.
    stale_ack = {"thu-long": "2026-12-11T00:00:00Z"}
    assert friday(acks=stale_ack)["flags"][0]["held_out"] is True


def test_running_long_timer_is_flagged_but_counts():
    day = F.FRIDAY
    es = [Entry(id="run", start=F.at(day, "09:00"), end=None)]
    out = friday(entries=es, events=[], now=F.at(day, "13:00"))
    assert out["flags"][0]["running"] is True and out["flags"][0]["held_out"] is False
    assert out["today"]["tracked"] == hm(4)
    assert out["entries"][0]["flag"] == "long_timer"


def test_exactly_the_threshold_is_not_long():
    day = F.FRIDAY
    es = [Entry(id="a", start=F.at(day, "09:00"), end=F.at(day, "12:00"))]
    assert friday(entries=es, events=[], now=F.at(day, "13:00"))["flags"] == []


# ---- rule 6: after midnight ---------------------------------------------


def test_after_midnight_week(snap):
    assert snap["week"]["after_midnight"] == hm(9, 20) == 33600


def test_after_midnight_is_empty_with_rollover_at_midnight():
    out = friday(rules=Rules(rollover_hour=0), now=F.at(F.FRIDAY, "23:00"))
    assert out["today"]["after_midnight"] == 0


# ---- rule 7: week -------------------------------------------------------


def test_mockup_week(snap):
    week = snap["week"]
    assert week["start"] == date(2026, 12, 7) and week["end"] == date(2026, 12, 13)
    assert [(d["day"].isoformat(), d["weekday"], d["tracked"], d["goal_met"], d["is_today"]) for d in week["days"]] == [
        ("2026-12-07", 1, hm(7, 40), False, False),
        ("2026-12-08", 2, hm(8, 15), True, False),
        ("2026-12-09", 3, hm(6, 5), False, False),
        ("2026-12-10", 4, hm(8, 30), True, False),
        ("2026-12-11", 5, hm(7, 10), False, True),
        ("2026-12-12", 6, 0, False, False),
        ("2026-12-13", 7, 0, False, False),
    ]
    assert week["tracked"] == hm(37, 40) == 135600
    assert week["goal"] == 144000 and week["goal_left"] == hm(2, 20) == 8400
    assert week["billable"] == hm(19, 10) == 69000
    assert week["earnings_cents"] == 191667  # A$1,916.67


def test_week_start_comes_from_calm_time():
    out = friday(rules=Rules(week_start=7))  # Sunday
    assert out["week"]["start"] == date(2026, 12, 6)
    assert out["week"]["days"][0]["weekday"] == 7
    assert out["week"]["tracked"] == hm(37, 40) + hm(0, 30)  # + Sun 6 Dec's Norwegian


def test_projects_today_and_week(snap):
    rows = {r["project_id"]: r for r in snap["projects"]}
    assert [r["project_id"] for r in snap["projects"]] == [F.FJORD, F.CALM, F.NORSK, F.ADMIN, F.READING]
    assert rows[F.FJORD] == {"project_id": F.FJORD, "today": hm(3, 50), "week": hm(19, 10),
                             "billable_week": hm(19, 10), "earnings_week_cents": 191667}
    assert rows[F.CALM]["today"] == hm(2, 35) and rows[F.CALM]["week"] == hm(12, 20)
    assert rows[F.NORSK]["today"] == hm(0, 45) and rows[F.NORSK]["week"] == hm(3, 5)
    assert rows[F.ADMIN]["week"] == hm(2, 20)
    assert rows[F.READING]["today"] == 0 and rows[F.READING]["week"] == hm(0, 45)


# ---- rule 8: goals and streaks -------------------------------------------


def test_mockup_goals(snap):
    goals = snap["goals"]
    assert goals["daily"] == {"goal": 28800, "tracked": 25800, "met": False}
    assert goals["weekly"] == {"goal": 144000, "tracked": 135600, "met": False}
    assert goals["streak"] == {"current": 1, "best": 9,
                               "met_days": [date(2026, 12, 8), date(2026, 12, 10)]}


def test_streak_counts_today_once_met_and_skips_weekends():
    z = F.Z
    es = []
    # Thu 3 Dec, Fri 4 Dec, Mon 7 Dec met; Sat/Sun empty; Tue 8 Dec (today) met by now.
    for d in (3, 4, 7, 8):
        s = datetime(2026, 12, d, 9, tzinfo=z)
        es += [Entry(id=f"{d}-{i}", start=s + timedelta(hours=3 * i), end=s + timedelta(hours=3 * i, minutes=170))
               for i in range(3)]
    out = friday(entries=es, events=[], now=datetime(2026, 12, 8, 20, tzinfo=z))
    assert out["goals"]["streak"]["current"] == 4
    assert out["goals"]["streak"]["best"] == 4
    # Earlier in the day today isn't met yet: it doesn't count, and doesn't break.
    out = friday(entries=es, events=[], now=datetime(2026, 12, 8, 12, tzinfo=z))
    assert out["goals"]["streak"]["current"] == 3


def test_held_out_time_does_not_meet_a_goal():
    day = F.FRIDAY
    es = [Entry(id="long", start=F.at(day, "08:00"), end=F.at(day, "17:00"))]
    out = friday(entries=es, events=[], now=F.at(day, "18:00"))
    assert out["goals"]["daily"]["met"] is False
    assert out["goals"]["streak"]["current"] == 0


# ---- rule 9: commitments -------------------------------------------------


def test_commitments(snap):
    rows = {c["id"]: c for c in snap["commitments"]}
    norsk = rows["c-norsk"]
    assert norsk["tracked"] == hm(0, 45) and norsk["target"] == hm(0, 45)
    assert norsk["streak_days"] == 23
    assert norsk["last_tracked_day"] == F.FRIDAY
    assert norsk["planned"] == 0 and norsk["missed_event_ids"] == []

    read = rows["c-read"]
    assert read["tracked"] == 0
    assert read["streak_days"] == 0
    assert read["last_tracked_day"] == date(2026, 12, 8)
    # Friday's shift has two reading slots: 19:00 (missed) and 03:30 (still ahead).
    assert read["planned"] == hm(1)
    assert read["missed_event_ids"] == ["ev-pachinko"]

    week = rows["c-read-week"]
    assert week["period"] == "week" and week["target"] == hm(3, 30)
    assert week["tracked"] == hm(0, 45)
    assert week["planned"] == hm(3, 30)
    assert week["missed_event_ids"] == ["ev-mon-read", "ev-wed-read", "ev-thu-read", "ev-pachinko"]


def test_commitment_streak_counts_today_once_tracked():
    out = friday(now=F.at(F.FRIDAY, "13:00"))  # before Friday's Norwegian
    norsk = next(c for c in out["commitments"] if c["id"] == "c-norsk")
    assert norsk["tracked"] == 0
    assert norsk["streak_days"] == 22


# ---- calendar -------------------------------------------------------------


def test_calendar_today_next_and_tomorrow(snap):
    cal = snap["calendar"]
    got = [(c["event"].id, c["status"], c["commitment_id"], c["missed"]) for c in cal["today"]]
    assert got == [
        ("ev-norsk", "past", None, False),
        ("ev-pachinko", "past", "c-read", True),
        ("ev-mikkel", "past", None, False),
        ("ev-read-next", "next", "c-read", False),
    ]
    assert cal["next"]["event"].id == "ev-read-next"
    assert [c["event"].id for c in cal["tomorrow"]] == ["ev-gym", "ev-sat-norsk"]


def test_all_day_events_sit_on_their_dates_and_open_no_window():
    ev = Event(id="hol", title="Holiday", all_day=True, start_date=F.FRIDAY, end_date=F.FRIDAY + timedelta(days=1))
    out = friday(entries=[], events=[ev])
    assert [c["event"].id for c in out["calendar"]["today"]] == ["hol"]
    assert out["calendar"]["today"][0]["status"] == "now"
    assert out["active_start"] is None


# ---- rule 10: estimates ---------------------------------------------------


def test_estimates_projects_first_then_tasks():
    projects = [dict(p) for p in F.PROJECTS]
    projects[1]["estimate_minutes"] = 100 * 60  # Calm Suite
    actuals = dict(F.ACTUALS)
    actuals[("project", F.CALM)] = hm(50)
    held = [e for e in entries() if e.id == "thu-long"]  # 9h12 on Invoice export, held out
    got = shift.estimates(projects, F.TASKS, actuals, held_out=held, now=F.NOW)
    assert [(g["kind"], g["project_id"], g.get("task_id"), g["estimate"], g["actual"], g["ratio"]) for g in got] == [
        ("project", F.CALM, None, hm(100), hm(50), 0.5),
        ("task", F.FJORD, F.TASK_INVOICE, hm(30), 96000, 0.889),
        ("task", F.CALM, F.TASK_NOTES, hm(20), 113400, 1.575),
    ]
    assert got[1]["label"] == "Fjord Labs · Invoice export"
    assert got[0]["label"] == "Calm Suite"


def test_compute_lists_estimates_without_held_out_time():
    out = friday(projects=F.PROJECTS, tasks=F.TASKS, actuals=F.ACTUALS)
    invoice = out["estimates"][0]
    assert (invoice["label"], invoice["estimate"], invoice["actual"], invoice["ratio"]) == (
        "Fjord Labs · Invoice export", 108000, 96000, 0.889)  # 35:52 - 9:12 = 26:40
    acked = friday(projects=F.PROJECTS, tasks=F.TASKS, actuals=F.ACTUALS, acks={"thu-long": "2026-12-12T00:00:00Z"})
    assert acked["estimates"][0]["actual"] == 129120


def test_estimates_skip_done_tasks_and_missing_actuals():
    tasks = [dict(F.TASKS[0], done=True), dict(F.TASKS[1])]
    got = shift.estimates(F.PROJECTS, tasks, {})
    assert [(g["task_id"], g["actual"], g["ratio"]) for g in got] == [(F.TASK_NOTES, 0, 0.0)]


# ---- rule 11: week-by-hour grid --------------------------------------------


def test_hours_grid(snap):
    hours = snap["hours"]
    assert len(hours) == 7 and all(len(row) == 24 for row in hours)
    fri, sat = hours[4], hours[5]
    assert fri[13] == 20 and fri[14] == 25  # 13:40-14:25
    assert fri[15] == 60 and fri[16] == 60 and fri[17] == 20
    assert fri[23] == 55
    assert sat[1] == 2 and sat[2] == 48 and sat[3] == 0  # running 01:58 -> now 02:48
    # Thursday's held-out timer isn't drawn.
    assert hours[3][23] == 0
    assert all(0 <= m <= 60 for row in hours for m in row)
    total = sum(sum(r) for r in hours)
    assert total == 135600 // 60


# ---- DST ---------------------------------------------------------------------


def test_dst_spring_forward_shift_is_23_hours():
    # Sydney: Sun 4 Oct 2026 02:00 -> 03:00. Saturday's shift is 23 h long.
    z = ZoneInfo(F.TZ)
    start, end = shift.shift_bounds(date(2026, 10, 3), F.TZ, 6)
    assert (end - start) == timedelta(hours=23)
    es = [Entry(id="n", start=datetime(2026, 10, 4, 1, 0, tzinfo=z), end=datetime(2026, 10, 4, 4, 0, tzinfo=z))]
    out = friday(entries=es, events=[], now=datetime(2026, 10, 4, 5, 0, tzinfo=z))
    assert out["day"] == date(2026, 10, 3)
    assert out["today"]["tracked"] == hm(2)  # 01:00 -> 04:00 wall clock is 2 real hours
    assert out["today"]["after_midnight"] == hm(2)
    assert out["left"] == hm(1)
    sun = out["hours"][6]  # week of Mon 28 Sep: Sunday 4 Oct
    assert sun[1] == 60 and sun[2] == 0 and sun[3] == 60


def test_dst_fall_back_shift_is_25_hours():
    # Sydney: Sun 5 Apr 2026 03:00 -> 02:00. Saturday's shift is 25 h long.
    z = ZoneInfo(F.TZ)
    start, end = shift.shift_bounds(date(2026, 4, 4), F.TZ, 6)
    assert (end - start) == timedelta(hours=25)
    es = [Entry(id="n", start=datetime(2026, 4, 5, 1, 0, tzinfo=z), end=datetime(2026, 4, 5, 4, 0, tzinfo=z))]
    # 01:00 -> 04:00 wall clock is 4 real hours (over the 3 h long-timer default).
    out = friday(entries=es, events=[], now=datetime(2026, 4, 5, 5, 0, tzinfo=z), rules=Rules(long_timer_hours=5))
    assert out["today"]["tracked"] == hm(4)
    assert out["today"]["after_midnight"] == hm(4)
    assert out["hours"][6][2] == 60  # two 02:00 hours, capped at 60 minutes
