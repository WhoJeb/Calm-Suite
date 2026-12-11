"""Calm Notes' errors: the suite's one error shape, plus two statuses Notes needs.

Same JSON as everywhere on the server (`calm_server.time.errors.CalmError`):

    {"error": {"kind": "ambiguous", "message": "...", "candidates": [...]}, "candidates": [...]}

Spec §10 writes `candidates` next to `error`; Calm Time puts them inside it.
Notes answers with both, so either reading works for Ada.
"""

from __future__ import annotations

from typing import Any

from calm_server.time.errors import CalmError

STATUS = {"invalid": 400, "unauthorized": 401, "not_found": 404, "ambiguous": 409, "too_large": 413}


class NotesError(CalmError):
    @property
    def status(self) -> int:
        return STATUS.get(self.kind, 400)

    def to_dict(self) -> dict[str, Any]:
        out = super().to_dict()
        if self.candidates:
            out["candidates"] = self.candidates
        return out


def invalid(message: str) -> NotesError:
    return NotesError("invalid", message)


def not_found(message: str, candidates: list[dict[str, Any]] | None = None) -> NotesError:
    return NotesError("not_found", message, candidates)


def ambiguous(message: str, candidates: list[dict[str, Any]]) -> NotesError:
    return NotesError("ambiguous", message, candidates)


def too_large(message: str) -> NotesError:
    return NotesError("too_large", message)
