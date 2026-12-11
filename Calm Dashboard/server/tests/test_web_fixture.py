"""The snapshot the web app was built against (`web/src/lib/fixtures/friday.json`) has
the same structure as the real one built from the demo data: same keys, same types."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from . import friday as F

FIXTURE = Path(__file__).resolve().parents[2] / "web" / "src" / "lib" / "fixtures" / "friday.json"

# Fields the spec added after the fixture was written: allowed in ours, not required in it.
ADDED_SINCE = {"commitments[].project", "estimates[].task"}
# Parts that are null in our demo data but filled in the fixture (Phase 5 / 4).
NULL_HERE = {"screen"}


def compare(ours, theirs, path: str, problems: list[str]) -> None:
    if ours is None or theirs is None:
        return  # nullable fields: either side may be empty
    if isinstance(theirs, dict):
        if not isinstance(ours, dict):
            problems.append(f"{path}: object in the fixture, {type(ours).__name__} here")
            return
        for key in theirs.keys() - ours.keys():
            problems.append(f"{path}.{key}: missing here")
        for key in ours.keys() - theirs.keys():
            if f"{path}.{key}".lstrip(".") not in ADDED_SINCE:
                problems.append(f"{path}.{key}: not in the fixture")
        for key in theirs.keys() & ours.keys():
            if f"{path}.{key}".lstrip(".") not in NULL_HERE:
                compare(ours[key], theirs[key], f"{path}.{key}", problems)
    elif isinstance(theirs, list):
        if not isinstance(ours, list):
            problems.append(f"{path}: list in the fixture, {type(ours).__name__} here")
            return
        for a in ours[:3]:
            for b in theirs[:3]:
                compare(a, b, f"{path}[]", problems)
    else:
        number = (int, float)
        same = (isinstance(ours, number) and isinstance(theirs, number) and not isinstance(ours, bool)
                and not isinstance(theirs, bool)) or type(ours) is type(theirs)
        if not same:
            problems.append(f"{path}: {type(theirs).__name__} in the fixture, {type(ours).__name__} here")


@pytest.mark.skipif(not FIXTURE.exists(), reason="web fixture not present")
def test_real_snapshot_matches_the_web_fixture_structure(client, fake):
    fake.with_calendar()
    fake.notes_home = {"pinned": [{"id": "n1", "title": "Fjord Labs — Invoice export spec", "icon": None,
                                   "edited_at": "2026-12-11T05:00:00Z"}],
                       "recent": [{"id": "n2", "title": "Daily note", "icon": None, "edited_at": "2026-12-11T09:00:00Z"}]}
    client.put("/api/settings", json={"notes_link_scheme": "calm-notes://page/{id}",
                                      "links": {"time": "https://t", "calendar": "https://c", "notes": "https://n"}})
    client.post("/api/commitments", json={"name": "Reading", "project_id": F.READING, "period": "day",
                                          "target_minutes": 30, "plan_prefix": "Reading"})
    ours = client.get("/api/snapshot", params={"now": "2026-12-12T02:48:00+11:00", "tz": F.TZ}).json()
    theirs = json.loads(FIXTURE.read_text())
    problems: list[str] = []
    compare(ours, theirs, "", problems)
    assert problems == []
