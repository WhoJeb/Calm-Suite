"""Shared setup for Calm Time's tests.

Each test gets its own SQLite file in a temporary folder and a fresh app (the
whole suite server). `client` is a test client already carrying the token of a
device registered with the pairing code, exactly as a real device does.
"""

from __future__ import annotations

import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from calm_server.config import Settings
from calm_server.main import create_app
from tests.conftest import database_url_for_test

PAIRING_CODE = "TESTCODE"
VECTORS_PATH = Path(__file__).resolve().parents[3] / "Calm Time" / "shared" / "test-vectors" / "timer.json"


def load_vectors() -> dict:
    return json.loads(VECTORS_PATH.read_text())


def register(client: TestClient, name: str) -> dict[str, str]:
    """Register a device with the pairing code; return its auth header."""
    r = client.post("/v1/devices", json={"name": name, "platform": "mac", "pairing_code": PAIRING_CODE})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


@pytest.fixture
def env(tmp_path, monkeypatch) -> Settings:
    monkeypatch.setenv("CALM_TIMEZONE", "Australia/Sydney")
    return Settings(
        pairing_code=PAIRING_CODE,
        database_url=database_url_for_test(tmp_path),
        sse_ping_seconds=0.5,
    )


@pytest.fixture
def client(env):
    with TestClient(create_app(env)) as c:
        c.headers.update(register(c, "test"))
        yield c


@pytest.fixture
def make_device(client):
    """make_device("mac") -> headers dict for a brand-new device token."""
    return lambda name: register(client, name)
