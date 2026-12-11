"""GET /v1/notes/home: pinned (favourites) and recently edited pages for Calm Dashboard (spec §13)."""

from __future__ import annotations

from tests.notes.helpers import delete, make_block, make_page, push, uid, upsert


def home(client, **params):
    r = client.get("/v1/notes/home", params=params)
    assert r.status_code == 200, r.text
    return r.json()


def pin(client, page_id, position):
    fav = uid()
    push(client, upsert("favourites", fav, {"page_id": page_id, "position": position}))
    return fav


def titles(items):
    return [i["title"] for i in items]


def test_needs_a_token(app):
    from fastapi.testclient import TestClient

    with TestClient(app) as anonymous:
        r = anonymous.get("/v1/notes/home")
    assert r.status_code == 401
    assert r.json()["error"]["kind"] == "unauthorized"


def test_empty(client):
    assert home(client) == {"pinned": [], "recent": []}


def test_pinned_in_favourite_order_and_excluded_from_recent(client):
    a, _ = make_page(client, "Alpha", icon="🅰️")
    b, _ = make_page(client, "Bravo")
    c, _ = make_page(client, "Charlie")
    pin(client, c, "a2")
    pin(client, a, "a0")
    fav_b = pin(client, b, "a1")
    body = home(client)
    assert titles(body["pinned"]) == ["Alpha", "Bravo", "Charlie"]
    assert body["pinned"][0] == {"id": a, "title": "Alpha", "icon": "🅰️", "edited_at": body["pinned"][0]["edited_at"]}
    assert body["recent"] == []
    # Unpinning puts it back among the recent pages.
    push(client, delete("favourites", fav_b, base_version=1))
    body = home(client)
    assert titles(body["pinned"]) == ["Alpha", "Charlie"] and titles(body["recent"]) == ["Bravo"]


def test_recent_newest_first_counting_block_edits(client):
    old, _ = make_page(client, "Old")
    mid, _ = make_page(client, "Middle")
    make_page(client, "Newest page row")
    # Typing in "Old" only changes its blocks; that still makes it the most recently edited.
    block = make_block(client, old, "fresh words")
    body = home(client)
    assert titles(body["recent"]) == ["Old", "Newest page row", "Middle"]
    assert body["recent"][0]["edited_at"] == block["updated_at"]
    # Deleting a block is an edit too.
    gone = make_block(client, mid, "to remove")
    make_block(client, old, "more")
    push(client, delete("blocks", gone["id"], base_version=1))
    assert titles(home(client)["recent"])[0] == "Middle"


def test_limit(client):
    for i in range(8):
        make_page(client, f"P{i}")
    assert titles(home(client)["recent"]) == ["P7", "P6", "P5", "P4", "P3"]  # default 5
    assert titles(home(client, limit=2)["recent"]) == ["P7", "P6"]
    assert len(home(client, limit=50)["recent"]) == 8
    r = client.get("/v1/notes/home", params={"limit": 0})
    assert r.status_code == 400 and r.json()["error"]["kind"] == "invalid"


def test_trash_rows_and_templates_are_left_out(client):
    keep, _ = make_page(client, "Keep")
    trashed, _ = make_page(client, "Trashed")
    pinned_then_trashed, _ = make_page(client, "Pinned then trashed")
    pin(client, pinned_then_trashed, "a0")
    make_page(client, "A template", is_template=True)
    r = client.post("/v1/notes/pages", json={"title": "Reading list",
                                             "properties": [{"name": "Author", "type": "text"}]})
    assert r.status_code == 200, r.text
    r = client.post("/v1/notes/databases/Reading list/rows", json={"properties": {"Name": "Dune"}})
    assert r.status_code == 200, r.text
    assert client.delete(f"/v1/notes/pages/{trashed}").status_code == 200
    assert client.delete(f"/v1/notes/pages/{pinned_then_trashed}").status_code == 200

    body = home(client)
    assert body["pinned"] == []
    # The database itself is a page; its row ("Dune") is not.
    assert titles(body["recent"]) == ["Reading list", "Keep"]
    assert keep in {i["id"] for i in body["recent"]}
