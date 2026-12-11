from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from calm_dashboard.config import Config
from calm_dashboard.main import create_app

from . import friday as F
from .fake_calm import TOKEN, FakeCalm


@pytest.fixture
def fake() -> FakeCalm:
    return FakeCalm()


@pytest.fixture
def config(tmp_path) -> Config:
    return Config(calm_server_token=TOKEN, database_url=f"sqlite:///{tmp_path / 'dash.sqlite3'}",
                  calm_server_url="http://calm-server.test", allow_fake_now=True, web_dir=tmp_path / "web")


@pytest.fixture
def make_client(config, fake):
    """A TestClient for the dashboard over the fake calm-server; the real clock reads the demo's now."""
    clients = []

    def make(*, clock=lambda: F.NOW, cfg: Config | None = None) -> TestClient:
        app = create_app(cfg or config, transport=fake.transport(), clock=clock)
        c = TestClient(app)
        c.__enter__()
        clients.append(c)
        return c

    yield make
    for c in clients:
        c.__exit__(None, None, None)


@pytest.fixture
def client(make_client) -> TestClient:
    return make_client()
