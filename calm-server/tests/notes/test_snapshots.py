"""Page snapshots and restoring them (issue #35).

The rule under test: just before the first change to a page after 10 quiet
minutes, the server saves the whole page; snapshots live 90 days; a restore
puts the page back through the sync engine, so devices pull it like any edit.

Waiting 10 real minutes is not an option, so `go_quiet` moves a page's
timestamps (page row, blocks, snapshots) back in time instead: to the server
that page has simply not been touched for a while.
"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

from sqlalchemy import select, update

from calm_server import admin
from calm_server.notes import db as notes_db
from calm_server.notes import snapshots
from calm_server.notes.models import Block, Page, PageSnapshot
from tests.notes.helpers import delete, make_block, make_page, pull_all, push, push_one, text, uid, upsert


def stamp(ago: timedelta) -> str:
    return (datetime.now(UTC) - ago).strftime(snapshots.STAMP)


def go_quiet(page_id: str, minutes: int = snapshots.IDLE_MINUTES + 1) -> None:
    """Pretend nobody has touched this page (or taken a snapshot of it) for `minutes`."""
    old = stamp(timedelta(minutes=minutes))
    with notes_db.session_scope() as s:
        s.execute(update(Page).where(Page.id == page_id).values(updated_at=old))
        s.execute(update(Block).where(Block.page_id == page_id).values(updated_at=old))
        s.execute(update(PageSnapshot).where(PageSnapshot.page_id == page_id).values(created_at=old))
        s.commit()


def snapshot_rows(page_id: str) -> list[PageSnapshot]:
    with notes_db.session_scope() as s:
        return list(s.scalars(select(PageSnapshot).where(PageSnapshot.page_id == page_id)
                              .order_by(PageSnapshot.created_at)))


def block_texts(snapshot: PageSnapshot) -> list[str]:
    return sorted("".join(run.get("t", "") for run in b["text"]) for b in snapshot.blocks)


def edit(client, block: dict, body: str, headers=None) -> dict:
    result = push_one(client, upsert("blocks", block["id"], {"text": text(body)}, base_version=block["version"]),
                      headers=headers)
    assert result["status"] in ("applied", "restored"), result
    return result["row"]


# --- when snapshots are taken ------------------------------------------------------


def test_first_edit_after_ten_quiet_minutes_saves_the_page_as_it_was(client):
    page_id, _ = make_page(client, "Garden plan")
    block = make_block(client, page_id, "Plant tomatoes")
    assert snapshot_rows(page_id) == []  # a page being written right now needs no snapshot

    go_quiet(page_id)
    block = edit(client, block, "Plant tomatoes and basil")
    (snap,) = snapshot_rows(page_id)
    assert snap.reason == "idle" and snap.title == "Garden plan" and snap.block_count == 1
    assert block_texts(snap) == ["Plant tomatoes"]          # the state BEFORE the edit
    assert snap.page["title"] == "Garden plan"

    # Typing on (within 10 minutes of the last change) takes no more snapshots.
    block = edit(client, block, "Plant tomatoes, basil")
    edit(client, block, "Plant tomatoes, basil, chives")
    assert len(snapshot_rows(page_id)) == 1


def test_nine_quiet_minutes_is_not_enough(client):
    page_id, _ = make_page(client, "Garden plan")
    block = make_block(client, page_id, "Plant tomatoes")
    go_quiet(page_id, minutes=snapshots.IDLE_MINUTES - 1)
    edit(client, block, "Plant basil")
    assert snapshot_rows(page_id) == []


def test_one_snapshot_per_quiet_spell_even_when_one_push_touches_many_blocks(client):
    page_id, _ = make_page(client, "Garden plan")
    blocks = [make_block(client, page_id, f"Bed {i}") for i in range(5)]
    go_quiet(page_id)
    results = push(client, *[upsert("blocks", b["id"], {"text": text(f"Bed {i}!")}, base_version=b["version"])
                             for i, b in enumerate(blocks)],
                   upsert("pages", page_id, {"title": "Garden plan 2027"}))
    assert {r["status"] for r in results} == {"applied"}
    (snap,) = snapshot_rows(page_id)
    assert block_texts(snap) == [f"Bed {i}" for i in range(5)]
    assert snap.title == "Garden plan"

    # A second quiet spell, a second snapshot.
    go_quiet(page_id)
    push_one(client, delete("blocks", blocks[0]["id"]))
    assert len(snapshot_rows(page_id)) == 2


def test_page_level_changes_and_deletes_also_count(client):
    page_id, _ = make_page(client, "Garden plan")
    make_block(client, page_id, "Plant tomatoes")
    go_quiet(page_id)
    push_one(client, upsert("pages", page_id, {"icon": "🌱"}))
    assert len(snapshot_rows(page_id)) == 1

    # Deleting the page after another quiet spell keeps its content too.
    go_quiet(page_id)
    push_one(client, delete("pages", page_id))
    snaps = snapshot_rows(page_id)
    assert len(snaps) == 2 and snaps[-1].block_count == 1


def test_empty_untitled_pages_get_no_snapshot(client):
    page_id, _ = make_page(client, "")
    go_quiet(page_id)
    make_block(client, page_id, "First words")
    assert snapshot_rows(page_id) == []


def test_snapshots_older_than_ninety_days_are_pruned(client):
    page_id, _ = make_page(client, "Garden plan")
    block = make_block(client, page_id, "Plant tomatoes")
    with notes_db.session_scope() as s:
        for name, days in (("ancient", snapshots.KEEP_DAYS + 1), ("recent", snapshots.KEEP_DAYS - 1)):
            s.add(PageSnapshot(id=uid(), page_id=page_id, created_at=stamp(timedelta(days=days)), reason="idle",
                               title=name, block_count=0, page={}, blocks=[]))
        s.commit()
    go_quiet(page_id)  # (also moves the two above to "11 minutes ago"; put them back)
    with notes_db.session_scope() as s:
        for snap in s.scalars(select(PageSnapshot)):
            days = snapshots.KEEP_DAYS + 1 if snap.title == "ancient" else snapshots.KEEP_DAYS - 1
            snap.created_at = stamp(timedelta(days=days))
        s.commit()

    edit(client, block, "Plant basil")  # a new snapshot is written, and the old one goes
    assert sorted(s.title for s in snapshot_rows(page_id)) == ["Garden plan", "recent"]


def test_every_sync_push_prunes_old_snapshots(client):
    with notes_db.session_scope() as s:
        s.add(PageSnapshot(id=uid(), page_id=uid(), created_at=stamp(timedelta(days=snapshots.KEEP_DAYS + 1)),
                           reason="idle", title="old", block_count=0, page={}, blocks=[]))
        s.commit()
    push(client)  # even an empty push tidies up first
    with notes_db.session_scope() as s:
        assert s.scalars(select(PageSnapshot)).all() == []


# --- REST: list, read, restore -------------------------------------------------------


def garden_with_history(client) -> dict:
    """A page with a snapshot of [A, B (with child B1)], then edited: A changed, B deleted, C added, renamed."""
    page_id, _ = make_page(client, "Garden plan")
    a = make_block(client, page_id, "Plant tomatoes", position="a0")
    b = make_block(client, page_id, "Water daily", position="a1")
    b1 = make_block(client, page_id, "Mornings", parent=b["id"])
    go_quiet(page_id)
    a = edit(client, a, "Plant chillies")                       # the snapshot is taken here
    push(client, delete("blocks", b["id"]),                     # takes B1 with it
         upsert("pages", page_id, {"title": "Chilli plan", "icon": "🌶️"}))
    c = make_block(client, page_id, "Buy stakes", position="a2")
    (snap,) = snapshot_rows(page_id)
    return {"page_id": page_id, "a": a, "b": b, "b1": b1, "c": c, "snapshot_id": snap.id}


def test_list_and_read_snapshots(client):
    g = garden_with_history(client)
    r = client.get(f"/v1/notes/pages/{g['page_id']}/snapshots")
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["page_id"] == g["page_id"] and body["title"] == "Chilli plan"
    (entry,) = body["snapshots"]
    assert entry["id"] == g["snapshot_id"] and entry["title"] == "Garden plan" and entry["block_count"] == 3
    assert entry["reason"] == "idle" and entry["created_at"].endswith("Z")
    # By title too, like every other page route.
    assert client.get("/v1/notes/pages/chilli plan/snapshots").json()["snapshots"] == body["snapshots"]

    md = client.get(f"/v1/notes/snapshots/{g['snapshot_id']}").json()
    assert md["snapshot"]["id"] == g["snapshot_id"] and md["page"]["title"] == "Garden plan"
    assert md["markdown"] == "Plant tomatoes\n\nWater daily\n\nMornings\n"  # as it was: no "Buy stakes"

    blocks = client.get(f"/v1/notes/snapshots/{g['snapshot_id']}", params={"format": "blocks"}).json()["blocks"]
    assert [b["id"] for b in blocks] == [g["a"]["id"], g["b"]["id"]]
    assert [c["id"] for c in blocks[1]["children"]] == [g["b1"]["id"]]


def test_unknown_page_or_snapshot_is_404_with_the_usual_error_shape(client):
    for r in (client.get(f"/v1/notes/pages/{uid()}/snapshots"),
              client.get("/v1/notes/pages/No such page/snapshots"),
              client.get(f"/v1/notes/snapshots/{uid()}"),
              client.post(f"/v1/notes/snapshots/{uid()}/restore")):
        assert r.status_code == 404, r.text
        assert r.json()["error"]["kind"] == "not_found"


def test_snapshot_routes_need_a_token(client):
    r = client.get(f"/v1/notes/pages/{uid()}/snapshots", headers={"Authorization": "Bearer nope"})
    assert r.status_code == 401


def test_restore_puts_the_page_back_and_devices_pull_it(client, make_device):
    g = garden_with_history(client)
    pixel = make_device("Pixel", "android")
    cursor = pull_all(client, headers=pixel)["cursor"]

    r = client.post(f"/v1/notes/snapshots/{g['snapshot_id']}/restore")
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["page_id"] == g["page_id"] and body["title"] == "Garden plan"
    assert body["restored_blocks"] == 3 and body["removed_blocks"] == 1 and body["undo_snapshot_id"]

    page = client.get(f"/v1/notes/pages/{g['page_id']}", params={"format": "blocks"}).json()
    assert page["page"]["title"] == "Garden plan" and page["page"]["icon"] is None
    top = page["blocks"]
    assert [b["id"] for b in top] == [g["a"]["id"], g["b"]["id"]]
    assert top[0]["text"] == text("Plant tomatoes")
    assert [c["id"] for c in top[1]["children"]] == [g["b1"]["id"]]   # the deleted child came back too

    # The phone pulls the restore like any other change: B and B1 alive again, C deleted.
    rows = pull_all(client, since=cursor, headers=pixel)["rows"]
    assert rows[("pages", g["page_id"])]["title"] == "Garden plan"
    assert rows[("blocks", g["a"]["id"])]["text"] == text("Plant tomatoes")
    assert rows[("blocks", g["b"]["id"])]["deleted_at"] is None
    assert rows[("blocks", g["b1"]["id"])]["deleted_at"] is None
    assert rows[("blocks", g["c"]["id"])]["deleted_at"] is not None

    # The restore can be undone: the state just before it was saved.
    undo = client.post(f"/v1/notes/snapshots/{body['undo_snapshot_id']}/restore").json()
    assert undo["title"] == "Chilli plan"
    after = client.get(f"/v1/notes/pages/{g['page_id']}", params={"format": "blocks"}).json()
    assert [b["id"] for b in after["blocks"]] == [g["a"]["id"], g["c"]["id"]]
    assert after["blocks"][0]["text"] == text("Plant chillies") and after["page"]["icon"] == "🌶️"


def test_restore_clears_property_values_set_since(client):
    db = client.post("/v1/notes/pages", json={"title": "Plants", "properties": [
        {"name": "Status", "type": "status", "options": ["Seed", "Growing"]}]}).json()
    row = client.post(f"/v1/notes/databases/{db['page_id']}/rows",
                      json={"properties": {"Name": "Basil"}, "markdown": "Sunny spot"}).json()
    row_id = row["page_id"]
    go_quiet(row_id)
    r = client.patch(f"/v1/notes/rows/{row_id}", json={"properties": {"Status": "Growing"}})
    assert r.status_code == 200, r.text
    (snap,) = snapshot_rows(row_id)
    client.post(f"/v1/notes/snapshots/{snap.id}/restore")
    assert client.get(f"/v1/notes/pages/{row_id}").json()["properties"]["Status"] is None


def test_restore_brings_a_trashed_page_back(client):
    g = garden_with_history(client)
    assert client.delete(f"/v1/notes/pages/{g['page_id']}").status_code == 200
    r = client.post(f"/v1/notes/snapshots/{g['snapshot_id']}/restore")
    assert r.status_code == 200, r.text
    page = client.get(f"/v1/notes/pages/{g['page_id']}").json()
    assert page["page"]["title"] == "Garden plan" and "Plant tomatoes" in page["markdown"]
    assert "Buy stakes" not in page["markdown"]


def test_restore_honours_idempotency_key(client):
    g = garden_with_history(client)
    headers = {"Idempotency-Key": "restore-1"}
    first = client.post(f"/v1/notes/snapshots/{g['snapshot_id']}/restore", headers=headers).json()
    again = client.post(f"/v1/notes/snapshots/{g['snapshot_id']}/restore", headers=headers).json()
    assert again == first
    assert len(snapshot_rows(g["page_id"])) == 2  # the original + one "before_restore", not two


# --- calm-admin ----------------------------------------------------------------------


def test_admin_lists_and_restores_snapshots(client, settings, monkeypatch, capsys):
    g = garden_with_history(client)
    monkeypatch.setenv("CALM_DATABASE_URL", settings.database_url)

    assert admin.main(["notes-snapshots", "Chilli plan"]) == 0
    out = capsys.readouterr().out
    assert g["snapshot_id"] in out and "Garden plan" in out and "3 blocks" in out

    assert admin.main(["notes-restore", g["snapshot_id"]]) == 0
    out = capsys.readouterr().out
    assert "Restored 'Garden plan'" in out and "To undo: calm-admin notes-restore" in out

    with notes_db.session_scope() as s:
        assert s.get(Page, g["page_id"]).title == "Garden plan"
        assert s.get(Block, g["b"]["id"]).deleted_at is None
        assert s.get(Block, g["c"]["id"]).deleted_at is not None

    assert admin.main(["notes-snapshots", "No such page"]) == 1
    assert admin.main(["notes-restore", uid()]) == 1
    assert "no snapshot with id" in capsys.readouterr().err
