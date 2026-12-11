"""The server's recurrence expansion against Calm Calendar's shared vectors.

`Calm Calendar/shared/test-vectors/recurrence.json` is what the Mac and Android
apps are tested against, so passing it means the server shows the same
occurrences as the apps. One case is skipped: `detached` overrides are a
local-only flag in the Mac app (imports) and are not a synced override field.
"""

from __future__ import annotations

import json
from datetime import UTC, datetime
from pathlib import Path
from zoneinfo import ZoneInfo

import pytest

from calm_server.calendar_read import Window, _bound, expand

VECTORS = Path(__file__).resolve().parents[2] / "Calm Calendar" / "shared" / "test-vectors" / "recurrence.json"
CASES = json.loads(VECTORS.read_text())["cases"] if VECTORS.exists() else []
SKIP = {"detached override is drawn although the rule does not generate its id"}


def _key(sp):
    if sp.all_day:
        return datetime.combine(sp.start, datetime.min.time(), tzinfo=UTC)
    return sp.start


def _fmt(value, all_day: bool, tz: ZoneInfo) -> str:
    return value.isoformat() if all_day else value.astimezone(tz).isoformat(timespec="seconds")


@pytest.mark.parametrize("case", [c for c in CASES if c["name"] not in SKIP], ids=lambda c: c["name"])
def test_shared_recurrence_vector(case):
    event = {"title": "Event", **case["event"]}
    rng = case["range"]
    zone = ZoneInfo(rng.get("timezone") or (None if event["all_day"] else event["timezone"]) or "UTC")
    win = Window(_bound(rng["from"], zone, "from"), _bound(rng["to"], zone, "to"), zone)
    overrides = [{"cancelled": False, **o} for o in case.get("overrides", [])]

    got = expand(event, overrides, win)
    got.sort(key=lambda o: _key(o.span))

    def occ_zone(o):
        ov = o.override or {}
        return ZoneInfo(ov.get("timezone") or event.get("timezone") or "UTC")

    assert [_fmt(o.span.start, o.span.all_day, occ_zone(o)) for o in got] == case["expected"]
    if "expected_ends" in case:
        assert [_fmt(o.span.end, o.span.all_day, occ_zone(o)) for o in got] == case["expected_ends"]
    if "expected_ids" in case:
        assert [o.recurrence_id for o in got] == case["expected_ids"]
    if "expected_titles" in case:
        titles = [(o.override or {}).get("title") or event["title"] for o in got]
        assert titles == case["expected_titles"]


@pytest.mark.skipif(not VECTORS.exists(), reason="Calm Calendar's vectors are not next to calm-server")
def test_only_the_detached_case_is_skipped():
    assert SKIP <= {c["name"] for c in CASES}
