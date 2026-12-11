"""Rich text (spec §6): the text of a block, as a list of *runs*.

    [{"t": "Hello ", "m": {}}, {"t": "world", "m": {"b": true}}]

Each run is some characters (`t`) with the same marks (`m`: b bold, i italic,
s strike, u underline, c inline code, link, color, bg). A *mention* of another
page is its own run: {"mention": {"page_id": "…"}} with no `t`.

The same text can be written as runs in many ways ("Hel"+"lo" vs "Hello"), so
every implementation *normalises* before comparing or storing:
- a missing `m` is `{}`, and mark keys whose value is false, null or "" are dropped;
- runs with empty `t` are dropped;
- neighbouring text runs with equal marks are joined;
- mention runs never join with anything.
Then two equal texts are equal lists, and the merge (merge.py) can compare them.
"""

from __future__ import annotations

from typing import Any

MARK_KEYS = ("b", "i", "s", "u", "c", "link", "color", "bg")


class RichTextError(ValueError):
    pass


def clean_marks(marks: Any) -> dict[str, Any]:
    """Drop empty mark values (false, null, "")."""
    if marks is None:
        return {}
    if not isinstance(marks, dict):
        raise RichTextError("marks (m) must be an object")
    return {k: v for k, v in marks.items() if v is not False and v is not None and v != ""}


def normalise(runs: Any) -> list[dict[str, Any]]:
    """Return the normalised form of `runs`; raise RichTextError if it isn't rich text.

    `None` counts as empty text, so a missing value and [] are the same.
    """
    if runs is None:
        return []
    if not isinstance(runs, list):
        raise RichTextError("rich text must be a list of runs")
    out: list[dict[str, Any]] = []
    for run in runs:
        if not isinstance(run, dict):
            raise RichTextError("each rich-text run must be an object")
        marks = clean_marks(run.get("m"))
        if "mention" in run:
            mention = run["mention"]
            if not isinstance(mention, dict) or not isinstance(mention.get("page_id"), str):
                raise RichTextError('a mention run needs {"mention": {"page_id": "…"}}')
            item: dict[str, Any] = {"mention": dict(mention)}
            if marks:
                item["m"] = marks
            out.append(item)
            continue
        text = run.get("t", "")
        if not isinstance(text, str):
            raise RichTextError("a text run's t must be a string")
        if text == "":
            continue
        prev = out[-1] if out else None
        if prev is not None and "mention" not in prev and prev["m"] == marks:
            prev["t"] += text
        else:
            out.append({"t": text, "m": marks})
    return out


def plain_text(runs: Any, titles: dict[str, str] | None = None) -> str:
    """The characters of the text. Mentions give the page's title if `titles` knows it, else ""."""
    parts = []
    for run in normalise(runs) if runs else []:
        if "mention" in run:
            parts.append((titles or {}).get(run["mention"]["page_id"], ""))
        else:
            parts.append(run["t"])
    return "".join(parts)


def plain(text: str) -> list[dict[str, Any]]:
    """Rich text holding one unmarked string (or nothing for "")."""
    return [{"t": text, "m": {}}] if text else []


def mentioned_page_ids(runs: Any) -> list[str]:
    """Page ids of every mention in the text, in order (used for backlinks)."""
    return [r["mention"]["page_id"] for r in (runs or []) if isinstance(r, dict) and isinstance(r.get("mention"), dict)
            and isinstance(r["mention"].get("page_id"), str)]
