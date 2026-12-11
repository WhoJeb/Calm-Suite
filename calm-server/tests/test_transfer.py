"""calm-admin export/import: a copied database keeps tokens, cursors and rows."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from calm_server.config import Settings
from calm_server.db import init_db, make_engine
from calm_server.main import create_app
from calm_server.time import db as time_db
from calm_server.transfer import ImportRefused, export_db, import_db
from tests.conftest import PAIRING_CODE, Device, uid, upsert

CAL = {"name": "Work", "colour": "#4a7bd0", "glyph": "●", "sort_order": 0, "default_reminders": []}


def test_copied_database_keeps_tokens_cursors_history_and_time_rows(tmp_path, settings):
    source = Settings(pairing_code=PAIRING_CODE, database_url=f"sqlite:///{tmp_path / 'src.sqlite3'}")
    cal_id, entry_id = uid(), uid()
    with TestClient(create_app(source)) as c:
        mac, pixel = Device(c, "Mac"), Device(c, "Pixel")
        mac.push(upsert("calendar", cal_id, CAL))
        pixel.push(upsert("calendar", cal_id, {"name": "Job"}))  # base 0 -> merged, one history row
        r = c.post("/v1/time/sync/push", headers=mac.headers, json={"mutations": [{
            "mutation_id": uid(), "table": "entries", "row_id": entry_id, "op": "upsert",
            "fields": {"start_at": "2026-12-11T09:00:00Z", "stop_at": "2026-12-11T10:00:00Z",
                       "timezone": "Australia/Adelaide"}}]})
        assert r.json()["results"][0]["status"] == "applied"
        before = mac.pull_all()
        cursor = mac.cursor
    src_engine = make_engine(source.database_url)
    data = export_db(src_engine)
    src_engine.dispose()

    target = make_engine(settings.database_url)
    init_db(target)
    time_db.bind(target)
    counts = import_db(target, data)
    assert counts["devices"] == 2 and counts["history"] == 1 and counts["entries"] == 1
    with pytest.raises(ImportRefused):
        import_db(target, data)  # already in use
    assert import_db(target, data, replace=True) == counts
    target.dispose()

    with TestClient(create_app(settings)) as c:
        mac.client = pixel.client = c
        # Same token, same rows, and the old cursor is still valid (nothing new after it).
        mac.cursor = "0"
        assert mac.pull_all() == before
        mac.cursor = cursor
        assert mac.pull_all() == {}
        # New writes continue after the copied counters and history ids.
        mac.push(upsert("calendar", cal_id, {"name": "Office"}, base_version=1))  # conflicts with Pixel's edit
        assert int(mac.cursor) < int(c.get("/v1/sync/pull", params={"since": cursor},
                                           headers=mac.headers).json()["cursor"])
        rows = c.get("/v1/time/sync/pull", params={"since": 0}, headers=pixel.headers).json()["changes"]
        assert any(ch["row"]["id"] == entry_id for ch in rows)
