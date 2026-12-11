"""Loading the shared Calm Notes test vectors (`Calm Notes/shared/test-vectors/*.json`)."""

from __future__ import annotations

import json
from pathlib import Path

VECTORS_DIR = Path(__file__).resolve().parents[3] / "Calm Notes" / "shared" / "test-vectors"


def load(name: str) -> dict:
    return json.loads((VECTORS_DIR / f"{name}.json").read_text(encoding="utf-8"))
