"""Asset upload and download (spec §9, issue #12)."""

from __future__ import annotations

import hashlib
import os

from calm_server.notes import assets
from tests.notes.helpers import push_one, uid, upsert

PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 64


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def test_upload_then_download(client, tmp_path):
    digest = sha(PNG)
    r = client.put(f"/v1/notes/assets/{digest}", content=PNG, headers={"Content-Type": "application/octet-stream"})
    assert r.status_code == 201, r.text
    assert r.json() == {"sha256": digest, "bytes": len(PNG), "mime": "image/png", "stored": True}
    # Sharded on disk by the first two hex characters, under CALM_ASSETS_DIR.
    assert (tmp_path / "assets" / digest[:2] / digest).read_bytes() == PNG

    got = client.get(f"/v1/notes/assets/{digest}")
    assert got.status_code == 200
    assert got.content == PNG
    assert got.headers["content-type"] == "image/png"


def test_repeat_upload_is_200_and_does_not_rewrite(client):
    data = b"%PDF-1.7 hello"
    digest = sha(data)
    assert client.put(f"/v1/notes/assets/{digest}", content=data).status_code == 201
    path = assets.path_for(digest)
    os.utime(path, (1_000_000, 1_000_000))
    again = client.put(f"/v1/notes/assets/{digest}", content=data)
    assert again.status_code == 200 and again.json()["stored"] is False
    assert again.json()["mime"] == "application/pdf"
    assert path.stat().st_mtime == 1_000_000  # untouched


def test_wrong_hash_is_400_and_nothing_is_stored(client):
    digest = sha(b"something else")
    r = client.put(f"/v1/notes/assets/{digest}", content=b"the real bytes")
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"
    assert not assets.path_for(digest).exists()
    assert list(assets.path_for(digest).parent.iterdir()) == []  # no temporary file left behind


def test_bad_hash_format_and_missing_asset(client):
    assert client.put("/v1/notes/assets/NOT-A-HASH", content=b"x").status_code == 400
    assert client.get(f"/v1/notes/assets/{'0' * 64}").status_code == 404


def test_auth_required(client):
    digest = sha(PNG)
    no_auth = {"Authorization": ""}
    assert client.put(f"/v1/notes/assets/{digest}", content=PNG, headers=no_auth).status_code == 401
    assert client.get(f"/v1/notes/assets/{digest}", headers=no_auth).status_code == 401


def test_size_limit(client, monkeypatch):
    monkeypatch.setattr(assets, "MAX_BYTES", 10)
    data = b"x" * 11
    r = client.put(f"/v1/notes/assets/{sha(data)}", content=data)
    assert r.status_code == 413 and r.json()["error"]["kind"] == "too_large"
    assert not assets.path_for(sha(data)).exists()


def test_declared_type_is_used_when_bytes_say_nothing(client):
    data = b"just,some,csv\n1,2,3\n"
    r = client.put(f"/v1/notes/assets/{sha(data)}", content=data, headers={"Content-Type": "text/csv"})
    assert r.json()["mime"] == "text/csv"


def test_asset_row_mime_wins_on_download(client):
    data = b"plain words"
    digest = sha(data)
    client.put(f"/v1/notes/assets/{digest}", content=data)
    push_one(client, upsert("assets", uid(), {"sha256": digest, "mime": "text/markdown", "filename": "a.md"}))
    assert client.get(f"/v1/notes/assets/{digest}").headers["content-type"].startswith("text/markdown")
