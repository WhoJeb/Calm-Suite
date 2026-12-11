"""Three-way merge of a block's text (spec §9 rule 6, ADR 0001): never lose writing.

The situation: the Mac and the phone both edited the same paragraph offline.
The phone's version reached the server first ("server"); now the Mac's arrives
("incoming"). Both started from the same older text ("base", read from
`notes_history`). We want both edits if they don't touch each other, and if they
do, we keep both texts: incoming becomes the block's text and the server's text
goes into a *conflict copy* block right after it.

How (classic diff3, pinned exactly by `shared/test-vectors/merge.json`):

1. Cut each text into tokens: one per character (with its marks), one per mention.
   So making a word bold is a change to those characters, like retyping them.
2. Diff base→server and base→incoming. A base token that BOTH sides kept is a
   "sync point": everything between two sync points is one region.
3. Per region: if only one side changed it, take that side; if both made the
   same change, take it once; if both changed it differently, it overlaps.
4. Any overlap → no merge (incoming wins, server text goes to the conflict copy).

Changes that merely touch (no kept token between them) land in one region and
count as overlapping on purpose: an extra copy is better than a wrong merge.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any

from calm_server.notes.richtext import normalise

Token = tuple[str, str, str]  # (kind "c"|"m", char or mention JSON, marks JSON): hashable and comparable


@dataclass
class MergeResult:
    text: list[dict[str, Any]]                  # the block's new text
    conflict_copy: list[dict[str, Any]] | None  # text for the conflict copy block, or None if it merged


def _key(value: Any) -> str:
    return json.dumps(value, sort_keys=True, ensure_ascii=False)


def tokenise(runs: list[dict[str, Any]]) -> list[Token]:
    """Normalised rich text -> one token per code point (Python str iterates by code point) or mention."""
    tokens: list[Token] = []
    for run in runs:
        marks = _key(run.get("m") or {})
        if "mention" in run:
            tokens.append(("m", _key(run["mention"]), marks))
        else:
            tokens.extend(("c", ch, marks) for ch in run["t"])
    return tokens


def detokenise(tokens: list[Token]) -> list[dict[str, Any]]:
    runs: list[dict[str, Any]] = []
    for kind, value, marks in tokens:
        if kind == "m":
            runs.append({"mention": json.loads(value), "m": json.loads(marks)})
        else:
            runs.append({"t": value, "m": json.loads(marks)})
    return normalise(runs)


def diff(base: list[Token], other: list[Token]) -> dict[int, int]:
    """Which base token matches which `other` token: {base index: other index}.

    Pinned so every implementation aligns repeated characters the same way:
    common prefix, then common suffix, then an LCS table on the middle walked
    forward, preferring to skip a base token on ties.
    """
    matched: dict[int, int] = {}
    n, m = len(base), len(other)
    start = 0
    while start < n and start < m and base[start] == other[start]:
        matched[start] = start
        start += 1
    end_b, end_o = n, m
    while end_b > start and end_o > start and base[end_b - 1] == other[end_o - 1]:
        end_b -= 1
        end_o -= 1
    suffix = [(end_b + k, end_o + k) for k in range(n - end_b)]

    mid_b, mid_o = base[start:end_b], other[start:end_o]
    rows, cols = len(mid_b), len(mid_o)
    # lcs[i][j] = length of the longest common subsequence of mid_b[i:] and mid_o[j:].
    lcs = [[0] * (cols + 1) for _ in range(rows + 1)]
    for i in range(rows - 1, -1, -1):
        row, below = lcs[i], lcs[i + 1]
        for j in range(cols - 1, -1, -1):
            if mid_b[i] == mid_o[j]:
                row[j] = below[j + 1] + 1
            else:
                row[j] = max(below[j], row[j + 1])
    i = j = 0
    while i < rows and j < cols:
        if mid_b[i] == mid_o[j]:
            matched[start + i] = start + j
            i += 1
            j += 1
        elif lcs[i + 1][j] >= lcs[i][j + 1]:
            i += 1
        else:
            j += 1
    for b_index, o_index in suffix:
        matched[b_index] = o_index
    return matched


def merge_text(base: list | None, server: list, incoming: list) -> MergeResult:
    """Merge two edits of one block's text (see the module docstring)."""
    server_n, incoming_n = normalise(server), normalise(incoming)
    if server_n == incoming_n:
        return MergeResult(server_n, None)
    if base is None:  # base version unknown (older than 30 days): can't tell what changed
        return MergeResult(incoming_n, server_n)

    b, s, n = tokenise(normalise(base)), tokenise(server_n), tokenise(incoming_n)
    to_server, to_incoming = diff(b, s), diff(b, n)
    syncs = [(o, to_server[o], to_incoming[o]) for o in range(len(b)) if o in to_server and o in to_incoming]
    syncs.append((len(b), len(s), len(n)))  # virtual end

    out: list[Token] = []
    prev_o = prev_s = prev_n = -1
    for o, si, ni in syncs:
        base_part = b[prev_o + 1:o]
        server_part = s[prev_s + 1:si]
        incoming_part = n[prev_n + 1:ni]
        if server_part == base_part:
            out.extend(incoming_part)
        elif incoming_part == base_part:
            out.extend(server_part)
        elif server_part == incoming_part:
            out.extend(server_part)
        else:
            return MergeResult(incoming_n, server_n)  # overlapping: keep both whole texts
        if o < len(b):
            out.append(b[o])
        prev_o, prev_s, prev_n = o, si, ni
    return MergeResult(detokenise(out), None)
