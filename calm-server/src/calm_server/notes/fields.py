"""What each synced field may hold, and the checks run on every incoming value.

A device can send anything over the network, so the sync engine checks each
field before it reaches the database (`Field.clean`). A bad value rejects the
mutation with a message saying which field and why; the device drops it.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from typing import Any

from calm_server.notes.positions import PositionError, validate_key
from calm_server.notes.richtext import RichTextError, normalise

UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
MAX_JSON_BYTES = 256 * 1024  # one field's JSON (a block's text, a view config); generous for one paragraph


def is_uuid(value: Any) -> bool:
    return isinstance(value, str) and bool(UUID_RE.match(value))


def _json_size_ok(value: Any) -> bool:
    return len(json.dumps(value, ensure_ascii=False)) <= MAX_JSON_BYTES


@dataclass(frozen=True)
class Field:
    """kind: text | richtext | bool | int | object (JSON object) | json (any JSON) | ref (UUID) |
    choice | position | date (YYYY-MM-DD) | sha256 | short (string up to 200 chars)"""

    kind: str
    nullable: bool = False
    default: Any = None
    choices: tuple[str, ...] = ()
    min_value: int | None = None
    max_value: int | None = None

    def fresh_default(self) -> Any:
        """The default for a new row (a copy, so rows never share one list or dict)."""
        return json.loads(json.dumps(self.default)) if isinstance(self.default, (list, dict)) else self.default

    def clean(self, name: str, value: Any) -> Any:
        """Check one incoming value; return it normalised or raise ValueError."""
        if value is None:
            if self.nullable:
                return None
            if self.kind == "richtext":
                return []
            raise ValueError(f"{name} may not be null")
        k = self.kind
        if k in ("text", "short"):
            if not isinstance(value, str):
                raise ValueError(f"{name} must be a string")
            if k == "short" and len(value) > 200:
                raise ValueError(f"{name} is too long (max 200 characters)")
            return value
        if k == "richtext":
            try:
                runs = normalise(value)
            except RichTextError as exc:
                raise ValueError(f"{name}: {exc}") from exc
            if not _json_size_ok(runs):
                raise ValueError(f"{name} is too large")
            return runs
        if k == "bool":
            if not isinstance(value, bool):
                raise ValueError(f"{name} must be true or false")
            return value
        if k == "int":
            if isinstance(value, bool) or not isinstance(value, int):
                raise ValueError(f"{name} must be a whole number")
            if self.min_value is not None and value < self.min_value:
                raise ValueError(f"{name} must be at least {self.min_value}")
            if self.max_value is not None and value > self.max_value:
                raise ValueError(f"{name} must be at most {self.max_value}")
            return value
        if k == "object":
            if not isinstance(value, dict):
                raise ValueError(f"{name} must be a JSON object")
            if not _json_size_ok(value):
                raise ValueError(f"{name} is too large")
            return value
        if k == "json":
            if not _json_size_ok(value):
                raise ValueError(f"{name} is too large")
            return value
        if k == "ref":
            if not is_uuid(value):
                raise ValueError(f"{name} must be a lowercase UUID")
            return value
        if k == "choice":
            if value not in self.choices:
                raise ValueError(f"{name} must be one of {', '.join(self.choices)}")
            return value
        if k == "position":
            try:
                validate_key(value)
            except PositionError as exc:
                raise ValueError(f"{name}: {exc}") from exc
            return value
        if k == "date":
            if not isinstance(value, str) or not DATE_RE.match(value):
                raise ValueError(f"{name} must be a date like 2026-12-16")
            return value
        if k == "sha256":
            if not isinstance(value, str) or not SHA256_RE.match(value):
                raise ValueError(f"{name} must be a lowercase hex sha256")
            return value
        raise ValueError(f"{name}: unknown field kind {k}")  # a bug in a table description
