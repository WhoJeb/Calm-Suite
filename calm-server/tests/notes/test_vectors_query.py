"""Shared vectors for formulas (spec §8) and view queries (spec §7).

The TypeScript editor package runs the same two files, so the server and the
apps' database views can never disagree about which rows a view shows.
"""

from __future__ import annotations

from datetime import date, datetime

import pytest

from calm_server.notes import formula as fx
from calm_server.notes import query
from tests.notes.vectors import load

FORMULA = load("formula")
QUERY = load("query")


@pytest.mark.parametrize("case", FORMULA["cases"], ids=lambda c: c["name"])
def test_formula(case):
    props = {name: fx.from_json(value) for name, value in FORMULA["props"].items()}
    now = datetime.strptime(FORMULA["now"], "%Y-%m-%dT%H:%M")
    today = date.fromisoformat(FORMULA["today"])
    result = fx.evaluate(case["expression"], props, now, today)
    assert fx.to_json(result) == case["result"]


def query_context() -> query.Context:
    today = date.fromisoformat(QUERY["today"])
    return query.Context(
        properties=QUERY["database"]["properties"],
        today=today,
        now=datetime(today.year, today.month, today.day, 12, 0),
    )


@pytest.mark.parametrize("case", QUERY["cases"], ids=lambda c: c["name"])
def test_query(case):
    rows = QUERY["database"]["rows"]
    result = query.run(rows, case["filter"], case["sorts"], query_context())
    assert [r["id"] for r in result] == case["expected"]
