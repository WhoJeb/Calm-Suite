"""Small helpers for Notes sync tests: build mutations, push, pull, and make rows."""

from __future__ import annotations

import uuid


def uid() -> str:
    return str(uuid.uuid4())


def text(s: str, **marks) -> list[dict]:
    return [{"t": s, "m": marks}] if s else []


def upsert(table: str, row_id: str, fields: dict | None = None, base_version: int = 0,
           mutation_id: str | None = None) -> dict:
    return {"mutation_id": mutation_id or uid(), "table": table, "row_id": row_id, "op": "upsert",
            "base_version": base_version, "fields": fields or {}}


def delete(table: str, row_id: str, base_version: int = 0, mutation_id: str | None = None) -> dict:
    return {"mutation_id": mutation_id or uid(), "table": table, "row_id": row_id, "op": "delete",
            "base_version": base_version}


def push(client, *mutations, headers: dict | None = None) -> list[dict]:
    r = client.post("/v1/notes/sync/push", json={"mutations": list(mutations)}, headers=headers or {})
    assert r.status_code == 200, r.text
    return r.json()["results"]


def push_one(client, mutation, headers: dict | None = None) -> dict:
    return push(client, mutation, headers=headers)[0]


def pull_all(client, since: int = 0, headers: dict | None = None, limit: int = 500) -> dict:
    """Pull every page; {"cursor", "rows": {(table, id): row}}."""
    rows: dict = {}
    while True:
        r = client.get("/v1/notes/sync/pull", params={"since": since, "limit": limit}, headers=headers or {})
        assert r.status_code == 200, r.text
        body = r.json()
        for change in body["changes"]:
            rows[(change["table"], change["row"]["id"])] = change["row"]
        since = body["cursor"]
        if not body["has_more"]:
            return {"cursor": since, "rows": rows}


def extras(result: dict) -> dict:
    """extra_rows as {(table, id): row}."""
    return {(e["table"], e["row"]["id"]): e["row"] for e in result["extra_rows"]}


def make_page(client, title: str = "Page", parent: str | None = None, headers: dict | None = None,
              **fields) -> tuple[str, str]:
    """A page with a home placement. Returns (page_id, placement_id)."""
    page_id, placement_id = uid(), uid()
    results = push(client,
                   upsert("pages", page_id, {"title": title, **fields}),
                   upsert("placements", placement_id, {"page_id": page_id, "parent_page_id": parent,
                                                       "is_home": True}),
                   headers=headers)
    assert [r["status"] for r in results] == ["applied", "applied"], results
    return page_id, placement_id


def make_block(client, page_id: str, body: str = "", parent: str | None = None, position: str | None = None,
               headers: dict | None = None, **fields) -> dict:
    block_id = uid()
    f = {"page_id": page_id, "parent_block_id": parent, "type": "paragraph", "text": text(body), **fields}
    if position:
        f["position"] = position
    result = push_one(client, upsert("blocks", block_id, f), headers=headers)
    assert result["status"] == "applied", result
    return result["row"]
