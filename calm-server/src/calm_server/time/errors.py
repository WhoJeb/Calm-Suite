"""Calm Time's error type.

Every endpoint on the server answers errors in one shape:

    { "error": { "kind": "not_found|invalid|ambiguous|unauthorized|...",
                 "message": "...", "candidates": [ {"id": ..., "name": ...} ] } }

`candidates` only appears when there are some (an ambiguous or unknown name),
so Ada can ask which one was meant. `calm_server.main` installs the handler.
"""

from __future__ import annotations

from typing import Any

STATUS = {"invalid": 400, "unauthorized": 401, "not_found": 404, "ambiguous": 409}


class CalmError(Exception):
    def __init__(self, kind: str, message: str, candidates: list[dict[str, Any]] | None = None):
        super().__init__(message)
        self.kind = kind
        self.message = message
        self.candidates = candidates or []

    @property
    def status(self) -> int:
        return STATUS.get(self.kind, 400)

    def to_dict(self) -> dict[str, Any]:
        err: dict[str, Any] = {"kind": self.kind, "message": self.message}
        if self.candidates:
            err["candidates"] = self.candidates
        return {"error": err}


def invalid(message: str) -> CalmError:
    return CalmError("invalid", message)


def not_found(message: str, candidates: list[dict[str, Any]] | None = None) -> CalmError:
    return CalmError("not_found", message, candidates)
