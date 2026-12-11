"""Shared Markdown vectors (spec §10): blocks -> Markdown byte for byte, and Markdown -> blocks.

Block trees are compared after filling in the defaults the vector file allows
to be missing (text [], attrs {}, children []) and normalising rich text.
"""

from __future__ import annotations

import pytest

from calm_server.notes.markdown import blocks_to_markdown, markdown_to_blocks
from calm_server.notes.richtext import normalise
from tests.notes.vectors import load

MARKDOWN = load("markdown")
TITLES = {p["id"]: p["title"] for p in MARKDOWN["pages"]}
FILES = {a["sha256"]: a["filename"] for a in MARKDOWN["assets"]}


def canonical(blocks: list[dict]) -> list[dict]:
    out = []
    for b in blocks:
        attrs = dict(b.get("attrs") or {})
        if "caption" in attrs:
            attrs["caption"] = normalise(attrs["caption"])
        out.append({"type": b["type"], "text": normalise(b.get("text") or []), "attrs": attrs,
                    "children": canonical(b.get("children") or [])})
    return out


EXPORT_CASES = [c for c in MARKDOWN["cases"] if c["direction"] in ("both", "export")]
IMPORT_CASES = [c for c in MARKDOWN["cases"] if c["direction"] in ("both", "import")]


@pytest.mark.parametrize("case", EXPORT_CASES, ids=lambda c: c["name"])
def test_export(case):
    assert blocks_to_markdown(case["blocks"], TITLES, FILES) == case["markdown"]


@pytest.mark.parametrize("case", IMPORT_CASES, ids=lambda c: c["name"])
def test_import(case):
    assert canonical(markdown_to_blocks(case["markdown"], MARKDOWN["pages"])) == canonical(case["blocks"])


@pytest.mark.parametrize("source", [
    "",
    "<div>\n<p>raw html block</p>\n</div>",
    "[unclosed link(",
    "> > > deeply\n> > nested",
    "| not | a table",
    "- [ ]",
    "<details>\n<summary>never closed</summary>\n\ntext",
    "```\nunclosed fence",
    "<!-- calm:linked_view {not json} -->",
    "\x00 odd � bytes",
])
def test_unknown_markdown_never_errors(source):
    blocks = markdown_to_blocks(source, [])
    assert isinstance(blocks, list)
    for b in blocks:
        assert isinstance(b["type"], str)
