"""Issue #14's speed check: a 5,000-row database query (filter + sort + formula) under 300 ms.

The rows are inserted straight into the table (bypassing sync, which would only
slow the set-up down); the query itself runs through the real service function
Ada's REST route and MCP tool call. The time is printed so a run with `-s`
shows the number.
"""

from __future__ import annotations

import random
import time
import uuid

from calm_server.notes import db, service
from calm_server.notes.models import Page

ROWS = 5_000
BUDGET_SECONDS = 0.300


def test_query_5000_rows_under_300ms(client):
    made = client.post("/v1/notes/pages", json={"title": "Big list", "properties": [
        {"name": "Status", "type": "select", "options": ["Open", "Doing", "Done"]},
        {"name": "Pages", "type": "number"},
        {"name": "Due", "type": "date"},
        {"name": "Done", "type": "checkbox"},
        {"name": "Score", "type": "formula", "expression": 'if(prop("Done"), 0, prop("Pages") * 2)'},
    ]}).json()
    schema = client.get(f"/v1/notes/databases/{made['page_id']}").json()
    ids = {p["name"]: p["id"] for p in schema["properties"]}
    with db.session_scope() as s:
        status = next(p for p in service.live_properties(s, made["page_id"]) if p.name == "Status")
        options = [o["id"] for o in status.config["options"]]

    rng = random.Random(14)
    stamp = "2026-12-11T00:00:00.000000Z"
    with db.session_scope() as s:
        s.add_all(Page(
            id=str(uuid.uuid4()), version=1, created_at=stamp, updated_at=stamp, change_seq=1_000_000 + i,
            title=f"Row {i}", database_id=made["page_id"], field_versions={}, field_devices={},
            props={ids["Status"]: rng.choice(options), ids["Pages"]: rng.randint(1, 900),
                   ids["Due"]: {"start": f"2026-{rng.randint(1, 12):02d}-{rng.randint(1, 28):02d}",
                                "end": None, "tz": None},
                   ids["Done"]: rng.random() < 0.3},
        ) for i in range(ROWS))
        s.commit()

    body = {"filter": {"and": [{"property": "Status", "op": "is_not", "value": "Done"},
                               {"property": "Pages", "op": ">", "value": 100}]},
            "sorts": [{"property": "Score", "direction": "desc"}, {"property": "Due", "direction": "asc"}],
            "limit": 50}
    timings = []
    for _ in range(3):
        with db.session_scope() as s:
            started = time.perf_counter()
            result = service.query_database(s, made["page_id"], body["filter"], body["sorts"], body["limit"])
            timings.append(time.perf_counter() - started)
    best = min(timings)
    print(f"\n5,000-row query: best {best * 1000:.0f} ms of {[round(t * 1000) for t in timings]} ms")
    assert result["total"] > 1_000 and len(result["rows"]) == 50
    scores = [r["properties"]["Score"]["value"] for r in result["rows"]]
    assert scores == sorted(scores, reverse=True)
    assert best < BUDGET_SECONDS
