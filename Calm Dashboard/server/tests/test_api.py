"""Health, settings, commitments, projects pass-through, static serving, config."""

from __future__ import annotations

from dataclasses import replace

import pytest
from fastapi.testclient import TestClient

from calm_dashboard import VERSION
from calm_dashboard.config import Config, ConfigError
from calm_dashboard.main import create_app

from . import friday as F


def test_health(client):
    assert client.get("/api/health").json() == {"ok": True, "version": VERSION}


def test_unknown_api_path_is_a_json_404(client):
    r = client.get("/api/nope")
    assert r.status_code == 404 and r.json()["error"]["kind"] == "not_found"


# ---- settings -----------------------------------------------------------------


def test_settings_defaults(client):
    assert client.get("/api/settings").json() == {
        "rollover_hour": 6, "gap_min_minutes": 15, "tz_override": None,
        "sources_enabled": {"time": True, "calendar": True, "notes": True, "screen": False},
        "links": {"time": None, "calendar": None, "notes": None}, "notes_link_scheme": None,
    }


def test_settings_partial_update(client):
    r = client.put("/api/settings", json={"rollover_hour": 5, "links": {"time": "https://time.example"},
                                          "sources_enabled": {"notes": False}})
    assert r.status_code == 200
    assert r.json()["rollover_hour"] == 5
    s = client.get("/api/settings").json()
    assert s["rollover_hour"] == 5 and s["gap_min_minutes"] == 15
    assert s["links"] == {"time": "https://time.example", "calendar": None, "notes": None}
    assert s["sources_enabled"]["notes"] is False and s["sources_enabled"]["time"] is True
    snap = client.get("/api/snapshot", params={"now": "2026-12-12T02:48:00+11:00"}).json()
    assert snap["shift"]["rollover_hour"] == 5 and snap["links"]["time"] == "https://time.example"


@pytest.mark.parametrize("body", [
    {"rollover_hour": 13}, {"rollover_hour": -1}, {"rollover_hour": "6"}, {"gap_min_minutes": 4},
    {"gap_min_minutes": 121}, {"tz_override": "Mars/Base"}, {"sources_enabled": {"tv": True}},
    {"sources_enabled": {"time": "yes"}}, {"links": {"bank": "x"}}, {"colour": "red"}, [1, 2],
])
def test_settings_validation(client, body):
    r = client.put("/api/settings", json=body)
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"


def test_settings_bounds_are_inclusive(client):
    assert client.put("/api/settings", json={"rollover_hour": 0, "gap_min_minutes": 5}).status_code == 200
    assert client.put("/api/settings", json={"rollover_hour": 12, "gap_min_minutes": 120}).status_code == 200


# ---- commitments ----------------------------------------------------------------


def test_commitments_crud(client):
    r = client.post("/api/commitments", json={"name": "Reading", "project_id": F.READING, "period": "day",
                                              "target_minutes": 30, "plan_prefix": "Reading"})
    assert r.status_code == 200
    c = r.json()
    assert set(c) == {"id", "name", "project_id", "period", "target_minutes", "plan_prefix", "sort", "active"}
    assert c["name"] == "Reading" and c["active"] is True and c["sort"] == 0 and c["plan_prefix"] == "Reading"
    second = client.post("/api/commitments", json={"name": "Norwegian", "project_id": F.NORSK, "period": "week",
                                                   "target_minutes": 300}).json()
    assert second["sort"] == 1 and second["plan_prefix"] is None
    r = client.put(f"/api/commitments/{c['id']}", json={"target_minutes": 45, "active": False})
    assert r.json()["target_minutes"] == 45
    listed = client.get("/api/commitments").json()["commitments"]
    assert [x["name"] for x in listed] == ["Reading", "Norwegian"]
    # Inactive commitments stay out of the snapshot.
    snap = client.get("/api/snapshot", params={"now": "2026-12-12T02:48:00+11:00"}).json()
    assert [x["name"] for x in snap["commitments"]] == ["Norwegian"]
    assert snap["commitments"][0]["tracked"] == 185 * 60  # Norsk 3:05 this week
    assert client.delete(f"/api/commitments/{c['id']}").json() == {"deleted": True, "id": c["id"]}
    assert client.delete(f"/api/commitments/{c['id']}").status_code == 404
    assert client.put("/api/commitments/missing", json={"name": "x"}).status_code == 404


@pytest.mark.parametrize("body", [
    {"name": "x", "project_id": "p", "period": "month", "target_minutes": 30},
    {"name": "", "project_id": "p", "period": "day", "target_minutes": 30},
    {"name": "x", "project_id": "p", "period": "day", "target_minutes": 0},
    {"name": "x", "project_id": "p", "period": "day"},
    {"name": "x", "project_id": "p", "period": "day", "target_minutes": 30, "colour": "red"},
])
def test_commitment_validation(client, body):
    r = client.post("/api/commitments", json=body)
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"


# ---- projects pass-through ----------------------------------------------------------


def test_projects_pass_through_and_cache_fallback(client, fake):
    projects = client.get("/api/projects").json()["projects"]
    assert [p["name"] for p in projects] == [p["name"] for p in F.PROJECTS]
    assert projects[0] == {"id": F.FJORD, "name": "Fjord Labs", "colour": "#5A6C9A", "glyph": "■",
                           "client": "Fjord Labs"}
    assert projects[1]["client"] is None
    client.get("/api/snapshot")  # caches Calm Time's payload
    fake.fail["/v1/"] = "timeout"
    assert [p["id"] for p in client.get("/api/projects").json()["projects"]] == [p["id"] for p in F.PROJECTS]


def test_projects_unavailable_without_cache(client, fake):
    fake.fail["/v1/"] = "connect"
    r = client.get("/api/projects")
    assert r.status_code == 502 and r.json()["error"]["kind"] == "unavailable"


# ---- static web build ------------------------------------------------------------


def test_static_files_and_spa_fallback(client, config):
    web = config.web_dir
    (web / "_app").mkdir(parents=True)
    (web / "index.html").write_text("<html>index</html>")
    (web / "_app" / "app.js").write_text("console.log(1)")
    assert client.get("/").text == "<html>index</html>"
    assert client.get("/_app/app.js").text == "console.log(1)"
    assert client.get("/settings").text == "<html>index</html>"  # SPA route
    assert client.get("/../../etc/passwd").text == "<html>index</html>"


def test_missing_web_build_is_a_clear_404(client):
    r = client.get("/")
    assert r.status_code == 404 and "web build" in r.json()["error"]["message"]


# ---- config and database ---------------------------------------------------------------


def test_refuses_to_start_without_a_token(monkeypatch):
    monkeypatch.delenv("CALM_SERVER_TOKEN", raising=False)
    with pytest.raises(ConfigError):
        Config.from_env(load_env_file=False)


def test_config_from_env(monkeypatch, tmp_path):
    monkeypatch.setenv("CALM_SERVER_TOKEN", "t")
    monkeypatch.setenv("CALM_SERVER_URL", "http://calm-server:8787/")
    monkeypatch.setenv("DASHBOARD_DATABASE_URL", f"sqlite:///{tmp_path}/x.sqlite3")
    monkeypatch.setenv("DASHBOARD_PORT", "9999")
    monkeypatch.setenv("DASHBOARD_ALLOW_FAKE_NOW", "1")
    monkeypatch.setenv("DASHBOARD_WEB_DIR", str(tmp_path / "web"))
    c = Config.from_env(load_env_file=False)
    assert (c.calm_server_url, c.port, c.allow_fake_now, c.web_dir) == (
        "http://calm-server:8787", 9999, True, tmp_path / "web")
    monkeypatch.delenv("DASHBOARD_ALLOW_FAKE_NOW")
    monkeypatch.delenv("DASHBOARD_WEB_DIR")
    c = Config.from_env(load_env_file=False)
    assert c.allow_fake_now is False and c.web_dir.name == "build" and c.web_dir.parent.name == "web"


def test_migrations_run_on_start_and_again_harmlessly(config, fake):
    for _ in range(2):
        with TestClient(create_app(config, transport=fake.transport())) as c:
            assert c.get("/api/health").status_code == 200
    from sqlalchemy import create_engine, inspect

    tables = set(inspect(create_engine(config.database_url)).get_table_names())
    assert {"panel_cache", "settings", "commitments", "flag_acks", "alembic_version"} <= tables


def test_settings_survive_a_restart(config, fake):
    with TestClient(create_app(config, transport=fake.transport())) as c:
        c.put("/api/settings", json={"gap_min_minutes": 20})
    with TestClient(create_app(replace(config), transport=fake.transport())) as c:
        assert c.get("/api/settings").json()["gap_min_minutes"] == 20
