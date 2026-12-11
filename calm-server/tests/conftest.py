import os
import uuid

import pytest
from fastapi.testclient import TestClient

from calm_server.config import Settings
from calm_server.main import create_app

PAIRING_CODE = "TESTCODE"

# Set CALM_TEST_DATABASE_URL (e.g. a throwaway Postgres) to run every test
# against it instead of a temporary SQLite file. All tables are dropped
# before and after each test, so never point it at real data.
TEST_DATABASE_URL = os.environ.get("CALM_TEST_DATABASE_URL", "").strip()


def database_url_for_test(tmp_path) -> str:
    return TEST_DATABASE_URL or f"sqlite:///{tmp_path / 'test.sqlite3'}"


def _drop_all_tables() -> None:
    from sqlalchemy import MetaData, create_engine

    engine = create_engine(TEST_DATABASE_URL)
    try:
        # Reflect what is really there (not just what the models describe), so
        # Alembic's `alembic_version` and any table a test made goes too. If
        # `alembic_version` survived, the next test's server would think the
        # empty database was already migrated.
        existing = MetaData()
        existing.reflect(engine)
        existing.drop_all(engine)
    finally:
        engine.dispose()


@pytest.fixture(autouse=True)
def _clean_shared_test_database():
    if TEST_DATABASE_URL:
        _drop_all_tables()
    yield
    if TEST_DATABASE_URL:
        _drop_all_tables()


def uid() -> str:
    return str(uuid.uuid4())


@pytest.fixture
def settings(tmp_path):
    return Settings(
        pairing_code=PAIRING_CODE,
        database_url=database_url_for_test(tmp_path),
        sse_ping_seconds=0.5,
    )


@pytest.fixture
def app(settings):
    return create_app(settings)


@pytest.fixture
def client(app):
    with TestClient(app) as c:
        yield c


class Device:
    """A tiny test client for one registered device."""

    def __init__(self, client: TestClient, name: str):
        r = client.post("/v1/devices", json={"name": name, "platform": "mac",
                                             "pairing_code": PAIRING_CODE})
        assert r.status_code == 200, r.text
        self.client = client
        self.id = r.json()["device_id"]
        self.token = r.json()["token"]
        self.headers = {"Authorization": f"Bearer {self.token}"}
        self.cursor = "0"

    def push(self, *mutations):
        r = self.client.post("/v1/sync/push", json={"mutations": list(mutations)},
                             headers=self.headers)
        assert r.status_code == 200, r.text
        return r.json()["results"]

    def pull_all(self, limit=500):
        """Pull until has_more is false; return {(entity, id): row}."""
        rows = {}
        while True:
            r = self.client.get("/v1/sync/pull", params={"since": self.cursor, "limit": limit},
                                headers=self.headers)
            assert r.status_code == 200, r.text
            body = r.json()
            for ch in body["changes"]:
                rows[(ch["entity"], ch["row"]["id"])] = ch["row"]
            self.cursor = body["cursor"]
            if not body["has_more"]:
                return rows


def upsert(entity, id, fields, base_version=0, mutation_id=None):
    return {"mutation_id": mutation_id or uid(), "entity": entity, "id": id,
            "op": "upsert", "base_version": base_version, "fields": fields}


def delete(entity, id, base_version=0, mutation_id=None):
    return {"mutation_id": mutation_id or uid(), "entity": entity, "id": id,
            "op": "delete", "base_version": base_version}


@pytest.fixture
def device_a(client):
    return Device(client, "Mac")


@pytest.fixture
def device_b(client):
    return Device(client, "Pixel")
