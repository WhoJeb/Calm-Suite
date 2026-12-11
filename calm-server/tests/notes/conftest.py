"""Shared setup for Calm Notes' tests.

Each test gets a fresh server (the whole suite app) on its own SQLite file, or
on the throwaway Postgres in CALM_TEST_DATABASE_URL, and its own assets folder.
`client` already carries a device token, like a paired Mac; `make_device`
registers more devices (a phone, Ada) for conflict scenarios.
"""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from calm_server.config import Settings
from calm_server.main import create_app
from tests.conftest import database_url_for_test

PAIRING_CODE = "TESTCODE"


def register(client: TestClient, name: str, platform: str = "mac") -> dict[str, str]:
    r = client.post("/v1/devices", json={"name": name, "platform": platform, "pairing_code": PAIRING_CODE})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


@pytest.fixture
def settings(tmp_path, monkeypatch) -> Settings:
    monkeypatch.setenv("CALM_TIMEZONE", "Australia/Adelaide")
    monkeypatch.setenv("CALM_ASSETS_DIR", str(tmp_path / "assets"))
    return Settings(pairing_code=PAIRING_CODE, database_url=database_url_for_test(tmp_path),
                    sse_ping_seconds=0.5)


@pytest.fixture
def app(settings):
    return create_app(settings)


@pytest.fixture
def client(app):
    with TestClient(app) as c:
        c.headers.update(register(c, "Mac"))
        yield c


@pytest.fixture
def make_device(client):
    """make_device("Pixel") -> auth headers for a new device."""
    return lambda name, platform="mac": register(client, name, platform)
