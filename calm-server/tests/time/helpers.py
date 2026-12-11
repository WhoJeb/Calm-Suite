"""Small helpers for building sync pushes in tests."""

from __future__ import annotations

import uuid


def entry_fields(**overrides) -> dict:
    """All entry fields, as a device sends them for a new row."""
    fields = {
        "start_at": "2026-12-11T09:00:00Z",
        "stop_at": None,
        "timezone": "Australia/Sydney",
        "description": "",
        "project_id": None,
        "task_id": None,
        "tag_ids": [],
        "billable": False,
        "rate_cents_snapshot": None,
        "source": "mac_timer",
        "device_id": None,
        "stopped_by": None,
    }
    fields.update(overrides)
    return fields


def mutation(table: str, row_id: str, fields: dict | None = None, *, op: str = "upsert",
             base_version: int = 0, mutation_id: str | None = None) -> dict:
    return {
        "mutation_id": mutation_id or str(uuid.uuid4()),
        "table": table,
        "row_id": row_id,
        "op": op,
        "base_version": base_version,
        "fields": fields or {},
    }


def push(client, mutations: list[dict], headers: dict | None = None) -> list[dict]:
    response = client.post("/v1/time/sync/push", json={"mutations": mutations}, headers=headers or {})
    assert response.status_code == 200, response.text
    return response.json()["results"]


def pull_all(client, headers: dict | None = None, since: int = 0) -> dict:
    """Pull every page; return {"cursor", "rows": {(table, id): row}}."""
    rows: dict = {}
    while True:
        body = client.get("/v1/time/sync/pull", params={"since": since}, headers=headers or {}).json()
        for change in body["changes"]:
            rows[(change["table"], change["row"]["id"])] = change["row"]
        since = body["cursor"]
        if not body["more"]:
            return {"cursor": since, "rows": rows}
