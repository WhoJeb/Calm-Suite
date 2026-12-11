"""The REST API for Ada (spec §10, issue #16), plus search and backlinks (issue #15) through it."""

from __future__ import annotations

import pytest

from tests.notes.helpers import delete, make_block, pull_all, push_one, text, uid, upsert


@pytest.fixture
def ada(make_device):
    """Ada's own token: the device named "ada", as made by `calm-admin add-device --name ada`."""
    return make_device("ada", "other")


def create(client, headers=None, **body):
    r = client.post("/v1/notes/pages", json=body, headers=headers or {})
    assert r.status_code == 200, r.text
    return r.json()


def reading_list(client, headers=None):
    return create(client, headers, title="Reading list", icon="📚", properties=[
        {"name": "Author", "type": "text"},
        {"name": "Status", "type": "status", "options": ["To read", "Reading", "Read"]},
        {"name": "Pages", "type": "number"},
        {"name": "Tags", "type": "multi_select", "options": ["Fiction", "History", "Science"]},
        {"name": "Finished", "type": "date"},
        {"name": "Owned", "type": "checkbox"},
        {"name": "Days", "type": "formula", "expression": 'round(prop("Pages") / 30)'},
    ])


# --- pages ---------------------------------------------------------------------------


def test_create_and_read_a_page_as_markdown(client):
    parent = create(client, title="Projects")
    page = create(client, title="Calm Notes", parent="Projects", icon="🗒️",
                  markdown="# Plan\n\n- [ ] Server\n- [x] Spec\n\nSee [[Projects]].\n")
    assert page["path"] == ["Projects"]

    r = client.get(f"/v1/notes/pages/{page['page_id']}")
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["page"]["title"] == "Calm Notes" and body["page"]["icon"] == "🗒️"
    assert body["page"]["path"] == ["Projects"]
    assert body["markdown"] == (
        "# Plan\n\n- [ ] Server\n- [x] Spec\n\n"
        f"See @[Projects](calm:page/{parent['page_id']}).\n")
    # By title too (case-insensitive); title paths work wherever a page is named in a body.
    assert client.get("/v1/notes/pages/calm notes").json()["page"]["id"] == page["page_id"]
    child = create(client, title="Server", parent="Projects/Calm Notes")
    assert child["path"] == ["Projects", "Calm Notes"]


def test_read_as_blocks_has_ids_and_nesting(client):
    page = create(client, title="Nested", markdown="- parent\n  - child\n")
    body = client.get(f"/v1/notes/pages/{page['page_id']}", params={"format": "blocks"}).json()
    (item,) = body["blocks"]
    assert item["type"] == "bulleted_list_item" and item["id"] in page["block_ids"]
    assert item["children"][0]["text"] == text("child")


def test_writes_reach_the_devices_and_ada_is_marked(client, ada):
    cursor = pull_all(client)["cursor"]
    page = create(client, headers=ada, title="From Ada", markdown="Hello from Ada.")
    rows = pull_all(client, since=cursor)["rows"]
    page_row = rows[("pages", page["page_id"])]
    assert page_row["source"] == "ada" and page_row["ada_unreviewed"] is True
    (block,) = [r for (t, _), r in rows.items() if t == "blocks"]
    assert block["ada_unreviewed"] is True and block["text"] == text("Hello from Ada.")
    # A script's token (not Ada's) writes with source "api" and no badge.
    other = create(client, title="From a script")
    assert pull_all(client)["rows"][("pages", other["page_id"])]["ada_unreviewed"] is False


def test_append_at_end_and_after_a_block(client):
    page = create(client, title="Log", markdown="first\n\nlast")
    first_id, last_id = page["block_ids"]
    client.post(f"/v1/notes/pages/{page['page_id']}/append", json={"markdown": "the end"})
    client.post(f"/v1/notes/pages/{page['page_id']}/append", json={"markdown": "middle", "after_block_id": first_id})
    md = client.get(f"/v1/notes/pages/{page['page_id']}").json()["markdown"]
    assert md == "first\n\nmiddle\n\nlast\n\nthe end\n"
    bad = client.post(f"/v1/notes/pages/{page['page_id']}/append", json={"markdown": "x", "after_block_id": uid()})
    assert bad.status_code == 404


def test_update_rename_icon_and_move(client):
    a = create(client, title="A")
    b = create(client, title="B")
    r = client.patch(f"/v1/notes/pages/{b['page_id']}", json={"title": "B2", "icon": "🅱️", "parent": "A"})
    assert r.status_code == 200, r.text
    assert r.json()["page"]["title"] == "B2" and r.json()["page"]["path"] == ["A"]
    # A move into its own sub-page is refused, and nothing in that request is saved.
    cycle = client.patch(f"/v1/notes/pages/{a['page_id']}", json={"title": "A2", "parent": "B2"})
    assert cycle.status_code == 400 and "inside itself" in cycle.json()["error"]["message"]
    assert client.get(f"/v1/notes/pages/{a['page_id']}").json()["page"]["title"] == "A"
    # Back to the top level.
    top = client.patch(f"/v1/notes/pages/{b['page_id']}", json={"parent": None})
    assert top.json()["page"]["path"] == []


def test_ambiguous_and_unknown_names(client):
    create(client, title="Inbox")
    create(client, title="Inbox")
    r = client.get("/v1/notes/pages/inbox")
    assert r.status_code == 409
    body = r.json()
    assert body["error"]["kind"] == "ambiguous"
    assert len(body["error"]["candidates"]) == 2 and body["candidates"] == body["error"]["candidates"]
    missing = client.get("/v1/notes/pages/Inbx")
    assert missing.status_code == 404 and missing.json()["error"]["candidates"][0]["title"] == "Inbox"
    assert client.post("/v1/notes/pages", json={"title": "x", "parent": "inbox"}).status_code == 409


def test_idempotent_retries(client):
    headers = {"Idempotency-Key": "make-groceries-1"}
    first = client.post("/v1/notes/pages", json={"title": "Groceries"}, headers=headers).json()
    again = client.post("/v1/notes/pages", json={"title": "Groceries"}, headers=headers).json()
    assert again == first
    titles = [r["title"] for (t, _), r in pull_all(client)["rows"].items() if t == "pages"]
    assert titles.count("Groceries") == 1
    # The same key on another endpoint is a different request.
    append = client.post(f"/v1/notes/pages/{first['page_id']}/append", json={"markdown": "milk"}, headers=headers)
    assert append.status_code == 200 and append.json()["block_ids"]
    # A failed request isn't remembered: fixing it and retrying with the same key works.
    key = {"Idempotency-Key": "row-1"}
    assert client.post("/v1/notes/pages", json={"title": "x", "parent": "Nowhere"}, headers=key).status_code == 404
    assert client.post("/v1/notes/pages", json={"title": "x"}, headers=key).status_code == 200


def test_trash_and_restore(client):
    page = create(client, title="Old idea", markdown="keep this text")
    r = client.delete(f"/v1/notes/pages/{page['page_id']}")
    assert r.status_code == 200 and r.json()["restorable_until"] > r.json()["deleted_at"]
    assert client.get(f"/v1/notes/pages/{page['page_id']}").status_code == 404
    trash = client.get("/v1/notes/trash").json()["pages"]
    assert [p["page_id"] for p in trash] == [page["page_id"]]
    back = client.post(f"/v1/notes/trash/{page['page_id']}/restore")
    assert back.status_code == 200 and back.json()["restored"] is True
    assert client.get(f"/v1/notes/pages/{page['page_id']}").json()["markdown"] == "keep this text\n"
    assert client.get("/v1/notes/trash").json()["pages"] == []


def test_auth_required(client):
    assert client.get("/v1/notes/search", params={"q": "x"}, headers={"Authorization": ""}).status_code == 401
    assert client.post("/v1/notes/pages", json={"title": "x"}, headers={"Authorization": "Bearer no"}).status_code == 401


# --- databases -----------------------------------------------------------------------


def test_database_schema_rows_and_query_by_names(client):
    db = reading_list(client)
    assert db["is_database"] is True
    schema = client.get("/v1/notes/databases/reading list").json()
    names = [p["name"] for p in schema["properties"]]
    assert names == ["Name", "Author", "Status", "Pages", "Tags", "Finished", "Owned", "Days"]
    status = next(p for p in schema["properties"] if p["name"] == "Status")
    assert status["options"] == ["To read", "Reading", "Read"]
    assert status["groups"] == {"todo": ["To read"], "doing": ["Reading"], "done": ["Read"]}
    assert client.get("/v1/notes/databases").json()["databases"][0]["title"] == "Reading list"

    def add(**props):
        r = client.post("/v1/notes/databases/Reading list/rows", json={"properties": props})
        assert r.status_code == 200, r.text
        return r.json()

    dune = add(Name="Dune", Author="Frank Herbert", Status="reading", Pages=412, Tags=["Fiction", "Science"],
               Owned=True)
    add(Name="SPQR", Author="Mary Beard", Status="To read", Pages=608, Tags="History")
    add(Name="Piranesi", Author="Susanna Clarke", Status="Read", Pages=272, Finished="2026-12-01")
    assert dune["properties"]["Status"] == "Reading"
    assert dune["properties"]["Tags"] == ["Fiction", "Science"]
    assert dune["properties"]["Days"] == {"type": "number", "value": 14}

    q = client.post("/v1/notes/databases/Reading list/query", json={
        "filter": {"or": [{"property": "Status", "op": "is", "value": "Reading"},
                          {"property": "Pages", "op": ">", "value": 500}]},
        "sorts": [{"property": "Pages", "direction": "desc"}]}).json()
    assert [r["title"] for r in q["rows"]] == ["SPQR", "Dune"] and q["total"] == 2
    tags = client.post("/v1/notes/databases/Reading list/query", json={
        "filter": {"property": "tags", "op": "contains", "value": "fiction"}}).json()
    assert [r["title"] for r in tags["rows"]] == ["Dune"]
    paged = client.post("/v1/notes/databases/Reading list/query", json={"limit": 2}).json()
    assert len(paged["rows"]) == 2 and paged["next_cursor"] == "2"
    rest = client.post("/v1/notes/databases/Reading list/query", json={"limit": 2, "cursor": "2"}).json()
    assert len(rest["rows"]) == 1 and rest["next_cursor"] is None

    upd = client.patch(f"/v1/notes/rows/{dune['page_id']}", json={"properties": {"Status": "Read",
                                                                                 "Finished": "today"}})
    assert upd.status_code == 200 and upd.json()["properties"]["Status"] == "Read"
    assert upd.json()["properties"]["Finished"]["start"]


def test_row_value_errors_list_what_exists(client):
    reading_list(client)
    bad_option = client.post("/v1/notes/databases/Reading list/rows",
                             json={"properties": {"Name": "x", "Status": "Abandoned"}})
    assert bad_option.status_code == 404
    assert [c["name"] for c in bad_option.json()["error"]["candidates"]] == ["To read", "Reading", "Read"]
    bad_prop = client.post("/v1/notes/databases/Reading list/rows", json={"properties": {"Rating": 5}})
    assert bad_prop.status_code == 404 and "Rating" in bad_prop.json()["error"]["message"]
    computed = client.post("/v1/notes/databases/Reading list/rows", json={"properties": {"Days": 3}})
    assert computed.status_code == 400
    # Nothing half-written: no rows exist.
    assert client.post("/v1/notes/databases/Reading list/query", json={}).json()["total"] == 0


def test_relations_reverse_side_and_rollups(client):
    create(client, title="Projects DB", properties=[{"name": "Budget", "type": "number"}])
    create(client, title="Tasks", properties=[
        {"name": "Project", "type": "relation", "database": "Projects DB", "reverse_name": "Tasks"},
        {"name": "Hours", "type": "number"}])
    calm = client.post("/v1/notes/databases/Projects DB/rows", json={"properties": {"Name": "Calm"}}).json()
    client.post("/v1/notes/databases/Tasks/rows", json={"properties": {"Name": "Spec", "Project": ["Calm"],
                                                                         "Hours": 3}})
    client.post("/v1/notes/databases/Tasks/rows", json={"properties": {"Name": "Server", "Project": calm["page_id"],
                                                                         "Hours": 5}})
    schema = client.get("/v1/notes/databases/Projects DB").json()
    reverse = next(p for p in schema["properties"] if p["name"] == "Tasks")
    assert reverse["computed"] is True
    rows = client.post("/v1/notes/databases/Projects DB/query", json={}).json()["rows"]
    assert sorted(t["title"] for t in rows[0]["properties"]["Tasks"]) == ["Server", "Spec"]
    page = client.get(f"/v1/notes/pages/{calm['page_id']}").json()
    assert len(page["properties"]["Tasks"]) == 2


def test_daily_note_creates_journal_once(client):
    first = client.get("/v1/notes/daily/2026-12-16")
    assert first.status_code == 200, first.text
    body = first.json()
    assert body["created"] is True and body["page"]["journal_date"] == "2026-12-16"
    assert body["page"]["database"] == "Journal"
    assert body["properties"]["Date"]["start"] == "2026-12-16"
    again = client.get("/v1/notes/daily/2026-12-16").json()
    assert again["created"] is False and again["page"]["id"] == body["page"]["id"]
    assert [d["title"] for d in client.get("/v1/notes/databases").json()["databases"]] == ["Journal"]
    assert client.get("/v1/notes/daily/today").status_code == 200
    assert client.get("/v1/notes/daily/someday").status_code == 400


def test_templates_copy_content(client):
    tpl = create(client, title="Meeting template", markdown="## Agenda\n\n- [ ] ")
    page = create(client, title="Standup", template=tpl["page_id"])
    assert client.get(f"/v1/notes/pages/{page['page_id']}").json()["markdown"].startswith("## Agenda")


# --- search and backlinks (issue #15) ------------------------------------------------


def test_search_ranks_title_hits_first_with_snippets(client):
    body_hit = create(client, title="Groceries", markdown="Remember the garden hose and compost for the garden.")
    title_hit = create(client, title="Garden plans", markdown="Tomatoes.")
    results = client.get("/v1/notes/search", params={"q": "garden"}).json()
    assert [r["page_id"] for r in results] == [title_hit["page_id"], body_hit["page_id"]]
    assert "**garden**" in results[1]["snippet"]
    assert "**Garden**" in results[0]["snippet"]
    # Prefixes and several words.
    assert [r["page_id"] for r in client.get("/v1/notes/search", params={"q": "gard compo"}).json()] == \
        [body_hit["page_id"]]


def test_search_filters(client):
    reading_list(client)
    client.post("/v1/notes/databases/Reading list/rows", json={"properties": {"Name": "Dune", "Author": "Herbert"}})
    parent = create(client, title="Notes")
    create(client, title="Dune thoughts", parent="Notes")
    create(client, title="Dune elsewhere")
    in_db = client.get("/v1/notes/search", params={"q": "dune", "database": "Reading list"}).json()
    assert [r["title"] for r in in_db] == ["Dune"] and in_db[0]["database"] == "Reading list"
    under = client.get("/v1/notes/search", params={"q": "dune", "under": parent["page_id"]}).json()
    assert [r["title"] for r in under] == ["Dune thoughts"]
    by_value = client.get("/v1/notes/search", params={"q": "herbert"}).json()
    assert [r["title"] for r in by_value] == ["Dune"]
    later = client.get("/v1/notes/search", params={"q": "dune", "updated_after": "2999-01-01"}).json()
    assert later == []


def test_backlinks_follow_create_edit_delete_restore(client):
    target = create(client, title="Target")
    source = create(client, title="Source", markdown="See [[Target]] for more.")
    links = client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"]
    assert [b["page_id"] for b in links] == [source["page_id"]]
    assert links[0]["blocks"][0]["text"] == "See Target for more."

    (block_id,) = source["block_ids"]
    push_one(client, upsert("blocks", block_id, {"text": text("No link now")}, base_version=1))
    assert client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"] == []

    link_block = make_block(client, source["page_id"], type="page_link", attrs={"page_id": target["page_id"]})
    assert len(client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"]) == 1
    push_one(client, delete("blocks", link_block["id"]))
    assert client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"] == []
    push_one(client, upsert("blocks", link_block["id"], {"attrs": {"page_id": target["page_id"]}},
                            base_version=2))  # an edit restores it (edit beats delete)
    assert len(client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"]) == 1
    # A deleted source page doesn't count; restoring it brings the link back.
    client.delete(f"/v1/notes/pages/{source['page_id']}")
    assert client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"] == []
    client.post(f"/v1/notes/trash/{source['page_id']}/restore")
    assert len(client.get(f"/v1/notes/pages/{target['page_id']}/backlinks").json()["backlinks"]) == 1


def test_openapi_descriptions_exist_for_every_notes_route(app):
    """Issue #16: descriptions written for an AI reader."""
    schema = app.openapi()
    for path, methods in schema["paths"].items():
        if path.startswith("/v1/notes/") and "/sync/" not in path and "/assets/" not in path:
            for method, op in methods.items():
                assert op.get("summary"), f"{method.upper()} {path} has no summary"



def test_query_refuses_ops_the_engine_would_ignore(client):
    """Ada once got every row back for an invented `is_within` op: now she gets the valid list instead."""
    reading_list(client)
    client.post("/v1/notes/databases/Reading list/rows",
                json={"properties": {"Name": "Old", "Status": "Read", "Finished": "2026-01-01"}})
    client.post("/v1/notes/databases/Reading list/rows",
                json={"properties": {"Name": "New", "Status": "Read", "Finished": "today"}})
    url = "/v1/notes/databases/Reading list/query"

    bad = client.post(url, json={"filter": {"property": "Finished", "op": "is_within", "value": "past_week"}})
    assert bad.status_code == 400 and "on_or_after" in bad.json()["error"]["message"]
    bad_rel = client.post(url, json={"filter": {"property": "Finished", "op": "is",
                                                "value": {"relative": "past_week"}}})
    assert bad_rel.status_code == 400 and "past_7_days" in bad_rel.json()["error"]["message"]
    bad_group = client.post(url, json={"filter": {"property": "Status", "op": "in_group", "value": "finished"}})
    assert bad_group.status_code == 400

    week = client.post(url, json={"filter": {"property": "Finished", "op": "is",
                                             "value": {"relative": "past_7_days"}}}).json()
    assert [r["title"] for r in week["rows"]] == ["New"]
    done = client.post(url, json={"filter": {"property": "Status", "op": "in_group", "value": "done"}}).json()
    assert {r["title"] for r in done["rows"]} == {"Old", "New"}
