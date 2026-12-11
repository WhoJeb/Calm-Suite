import pytest

from calm_server.config import ConfigError, Settings

from .conftest import PAIRING_CODE, Device


def test_health_needs_no_auth(client):
    r = client.get("/v1/health")
    assert r.status_code == 200
    assert r.json() == {"ok": True, "version": "1"}


def test_register_with_good_code(client):
    r = client.post("/v1/devices", json={"name": "Ethan's Mac", "platform": "mac",
                                         "pairing_code": PAIRING_CODE})
    assert r.status_code == 200
    body = r.json()
    assert len(body["device_id"]) == 36 and len(body["token"]) >= 32


def test_pairing_code_is_forgiving_about_case_and_spaces(client):
    r = client.post("/v1/devices", json={"name": "x", "platform": "android",
                                         "pairing_code": " testcode "})
    assert r.status_code == 200


def test_register_with_bad_code_is_403(client):
    r = client.post("/v1/devices", json={"name": "x", "platform": "mac", "pairing_code": "WRONG123"})
    assert r.status_code == 403
    assert r.json()["error"]["kind"] == "forbidden"


def test_register_with_bad_platform_is_400(client):
    r = client.post("/v1/devices", json={"name": "x", "platform": "windows",
                                         "pairing_code": PAIRING_CODE})
    assert r.status_code == 400
    assert r.json()["error"]["kind"] == "invalid"


def test_token_is_stored_only_as_hash(client, app, device_a):
    from calm_server.db import Device as DeviceRow
    with app.state.session_factory() as s:
        row = s.get(DeviceRow, device_a.id)
    assert row.token_hash != device_a.token
    assert device_a.token not in row.token_hash


@pytest.mark.parametrize("headers", [{}, {"Authorization": "Bearer nope"},
                                     {"Authorization": "Basic abc"}])
def test_missing_or_unknown_token_is_401(client, headers):
    for method, path in [("get", "/v1/sync/pull"), ("post", "/v1/sync/push"),
                         ("get", "/v1/sync/stream")]:
        r = getattr(client, method)(path, headers=headers,
                                    **({"json": {"mutations": []}} if method == "post" else {}))
        assert r.status_code == 401, path
        assert r.json()["error"]["kind"] == "unauthorized"


def test_revoked_token_is_401(client, device_a, device_b):
    assert client.get("/v1/sync/pull", headers=device_b.headers).status_code == 200
    r = client.post(f"/v1/devices/{device_b.id}/revoke", headers=device_b.headers)
    assert r.status_code == 200 and r.json()["revoked_at"]
    r = client.get("/v1/sync/pull", headers=device_b.headers)
    assert r.status_code == 401
    assert r.json()["error"]["kind"] == "unauthorized"
    # device A is unaffected
    assert client.get("/v1/sync/pull", headers=device_a.headers).status_code == 200


def test_a_device_cannot_revoke_another(client, device_a, device_b):
    r = client.post(f"/v1/devices/{device_b.id}/revoke", headers=device_a.headers)
    assert r.status_code == 403
    assert r.json()["error"]["kind"] == "forbidden"
    assert client.get("/v1/sync/pull", headers=device_b.headers).status_code == 200


def test_revoke_unknown_device_is_403(client, device_a):
    r = client.post("/v1/devices/00000000-0000-0000-0000-000000000000/revoke",
                    headers=device_a.headers)
    assert r.status_code == 403
    assert r.json()["error"]["kind"] == "forbidden"


def test_list_devices(client, device_a, device_b):
    r = client.get("/v1/devices", headers=device_a.headers)
    names = [d["name"] for d in r.json()["devices"]]
    assert names == ["Mac", "Pixel"]
    assert "token" not in r.json()["devices"][0]


def test_unknown_route_has_structured_error(client):
    r = client.get("/v1/nope")
    assert r.status_code == 404
    assert r.json() == {"error": {"kind": "not_found", "message": "Not Found"}}


def test_server_refuses_to_start_without_pairing_code(monkeypatch):
    monkeypatch.delenv("CALM_PAIRING_CODE", raising=False)
    with pytest.raises(ConfigError):
        Settings.from_env(load_env_file=False)


def test_last_seen_is_updated(client, app, device_a):
    from calm_server.db import Device as DeviceRow
    with app.state.session_factory.begin() as s:
        s.get(DeviceRow, device_a.id).last_seen_at = None
    client.get("/v1/sync/pull", headers=device_a.headers)
    with app.state.session_factory() as s:
        assert s.get(DeviceRow, device_a.id).last_seen_at is not None


def test_second_device_registration_gets_distinct_token(client):
    a, b = Device(client, "a"), Device(client, "b")
    assert a.token != b.token and a.id != b.id
