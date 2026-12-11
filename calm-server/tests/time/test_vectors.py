"""The shared rule cases (Calm Time/shared/test-vectors/timer.json).

The Mac app runs the same file in Rust. Every case runs here against the
pure functions in `app/time/rules.py`, and the running-timer cases also run
end to end through the real sync push path.
"""

from __future__ import annotations

from datetime import date

import pytest

from calm_server.time import rules
from tests.time.conftest import load_vectors
from tests.time.helpers import entry_fields, mutation, pull_all, push

V = load_vectors()


def ids(cases):
    return [c["name"] for c in cases]


# ---- R1 running conflicts -------------------------------------------------


def _check(case, final: dict[str, dict]):
    for exp in case["expect"]:
        row = final[exp["id"]]
        assert row["stop_at"] == exp["stop_at"], (case["name"], exp["id"])
        assert row.get("stopped_by") == exp["stopped_by"], (case["name"], exp["id"])


@pytest.mark.parametrize("case", V["running_conflict"], ids=ids(V["running_conflict"]))
def test_running_conflict_pure(case):
    """Apply R1 after each arrival, as the server does after each push."""
    rows: dict[str, dict] = {}
    for e in case["existing"]:
        rows[e["id"]] = {"stopped_by": None, "deleted_at": None, **e}
    for arrival in case["arrivals"]:
        rows[arrival["id"]] = {"stopped_by": None, "deleted_at": None, **arrival}
        for change in rules.resolve_running_conflicts(rows.values()):
            rows[change["id"]].update(stop_at=change["stop_at"], stopped_by=change["stopped_by"])
    _check(case, rows)


@pytest.mark.parametrize("case", V["running_conflict"], ids=ids(V["running_conflict"]))
def test_running_conflict_through_sync(case, client, make_device):
    """Each arrival is a separate push from its own device token."""
    devices: dict[str, dict] = {}

    def headers_for(name):
        if name not in devices:
            devices[name] = make_device(name)
        return devices[name]

    for e in case["existing"]:
        fields = entry_fields(start_at=e["start_at"], stop_at=e["stop_at"], device_id=e["device_id"])
        muts = [mutation("entries", e["id"], fields)]
        if e.get("deleted_at"):
            muts.append(mutation("entries", e["id"], op="delete", base_version=1))
        results = push(client, muts, headers_for(e["device_id"]))
        assert all(r["status"] == "applied" for r in results), results
    for a in case["arrivals"]:
        fields = entry_fields(start_at=a["start_at"], stop_at=a["stop_at"], device_id=a["device_id"])
        (result,) = push(client, [mutation("entries", a["id"], fields)], headers_for(a["device_id"]))
        assert result["status"] == "applied", result

    pulled = pull_all(client)["rows"]
    _check(case, {row_id: row for (table, row_id), row in pulled.items() if table == "entries"})


# ---- R3 rate, R4 earnings, R5 day, weeks, R6 rounding -----------------------


@pytest.mark.parametrize("case", V["rate"], ids=ids(V["rate"]))
def test_rate(case):
    got = rules.effective_rate_cents(case["default_rate_cents"], case["client"], case["project"], case["task"])
    assert got == case["expect_rate_cents"]


@pytest.mark.parametrize("case", V["earnings"], ids=ids(V["earnings"]))
def test_earnings(case):
    got = rules.earnings_cents(case["duration_seconds"], case["billable"], case["rate_cents"])
    assert got == case["expect_cents"]


@pytest.mark.parametrize("case", V["day"], ids=ids(V["day"]))
def test_day(case):
    assert rules.entry_day(case["start_at"], case["timezone"]).isoformat() == case["expect_day"]


@pytest.mark.parametrize("case", V["week_start"], ids=ids(V["week_start"]))
def test_week_start(case):
    got = rules.week_start_date(date.fromisoformat(case["date"]), case["week_start"])
    assert got.isoformat() == case["expect"]


@pytest.mark.parametrize("case", V["rounding"], ids=ids(V["rounding"]))
def test_rounding(case):
    assert rules.rounded_total(case["durations_seconds"], case["rounding_minutes"]) == case["expect_total_seconds"]


def test_every_vector_group_is_covered():
    """If someone adds a new group to timer.json, this reminds us to test it."""
    covered = {"running_conflict", "rate", "earnings", "day", "week_start", "rounding"}
    assert {k for k in V if not k.startswith("$")} == covered
