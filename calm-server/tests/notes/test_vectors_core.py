"""Shared vectors for positions (spec §3) and the text merge (spec §9 rule 6).

These files are shared with the TypeScript editor, the Rust Mac core and the
Android app (`Calm Notes/shared/test-vectors/`). Every case becomes its own
pytest test, named after the case, so a failure says exactly which rule broke.
"""

from __future__ import annotations

import pytest

from calm_server.notes.merge import merge_text
from calm_server.notes.positions import PositionError, key_between
from calm_server.notes.richtext import normalise
from tests.notes.vectors import load

POSITIONS = load("positions")
MERGE = load("merge")


@pytest.mark.parametrize("case", POSITIONS["between"], ids=lambda c: c["name"])
def test_position_between(case):
    if case["error"]:
        with pytest.raises(PositionError):
            key_between(case["a"], case["b"])
    else:
        assert key_between(case["a"], case["b"]) == case["expected"]


@pytest.mark.parametrize("case", POSITIONS["chains"], ids=lambda c: c["name"])
def test_position_chain(case):
    a, b = case["start_a"], case["start_b"]
    produced = []
    previous = None
    for i in range(len(case["expected"])):
        move = case["move"]
        if move == "append":
            key = key_between(a if i == 0 else previous, None)
        elif move == "prepend":
            key = key_between(None, b if i == 0 else previous)
        elif move == "insert_after_a":
            key = key_between(a, b if i == 0 else previous)
        elif move == "insert_before_b":
            key = key_between(a if i == 0 else previous, b)
        else:  # pragma: no cover - a vector-file typo
            raise AssertionError(move)
        produced.append(key)
        previous = key
    assert produced == case["expected"]


@pytest.mark.parametrize("case", POSITIONS["sort"], ids=lambda c: c["name"])
def test_position_sort(case):
    ordered = sorted(case["items"], key=lambda r: (r["position"], r["id"]))
    assert [r["id"] for r in ordered] == case["expected"]


@pytest.mark.parametrize("case", MERGE["cases"], ids=lambda c: c["name"])
def test_merge(case):
    result = merge_text(case["base"], case["server"], case["incoming"])
    assert result.text == normalise(case["result_text"])
    expected_copy = case["conflict_copy_text"]
    assert result.conflict_copy == (None if expected_copy is None else normalise(expected_copy))
