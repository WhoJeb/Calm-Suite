"""The conflict rules of spec §9 (issue #11), one scenario per rule, through the real HTTP push.

The devices here are the user's Mac (`client`'s own token) and phone
(`make_device("Pixel")`). Both "go offline" simply by pushing with a
`base_version` older than the row's current version.
"""

from __future__ import annotations

import pytest

from calm_server.notes import db
from calm_server.notes.models import History
from tests.notes.helpers import (
    delete, extras, make_block, make_page, pull_all, push, push_one, text, uid, upsert,
)
from tests.notes.vectors import load

MERGE = load("merge")


@pytest.fixture
def phone(make_device):
    return make_device("Pixel", "android")


# --- Rule 6: three-way text merge ---------------------------------------------


@pytest.mark.parametrize("case", [c for c in MERGE["cases"] if c["base"] is not None], ids=lambda c: c["name"])
def test_merge_vectors_through_the_sync_engine(client, phone, case):
    """Every merge.json case with a known base, played as two devices editing one block."""
    page_id, _ = make_page(client)
    block = make_block(client, page_id)
    base = push_one(client, upsert("blocks", block["id"], {"text": case["base"]}, base_version=1))["row"]
    v = base["version"]  # both devices start from the base text at this version
    push_one(client, upsert("blocks", block["id"], {"text": case["server"]}, base_version=v), headers=phone)
    result = push_one(client, upsert("blocks", block["id"], {"text": case["incoming"]}, base_version=v))

    copy = case["conflict_copy_text"]
    server_changed = case["server"] != case["base"]
    assert result["row"]["text"] == case["result_text"]
    copies = [r for (t, _), r in extras(result).items() if t == "blocks" and r["conflict_of"] == block["id"]]
    if copy is None:
        assert copies == []
        if server_changed and case["server"] != case["incoming"]:
            assert result["status"] == "merged"
    else:
        assert result["status"] == "merged"
        assert [c["text"] for c in copies] == [copy]


def test_conflict_copy_sits_right_after_the_block(client, phone):
    page_id, _ = make_page(client)
    first = make_block(client, page_id, "The quick fox", position="a0")
    after = make_block(client, page_id, "Next paragraph", position="a1")
    push_one(client, upsert("blocks", first["id"], {"text": text("The slow fox")}, base_version=1), headers=phone)
    result = push_one(client, upsert("blocks", first["id"], {"text": text("The red fox")}, base_version=1))

    assert result["status"] == "merged"
    assert result["row"]["text"] == text("The red fox")  # incoming wins
    (copy,) = [r for r in extras(result).values() if r.get("conflict_of") == first["id"]]
    assert copy["text"] == text("The slow fox")          # the server's text is kept, never lost
    assert copy["page_id"] == page_id and copy["parent_block_id"] is None and copy["type"] == "paragraph"
    assert first["position"] < copy["position"] < after["position"]
    # The copy is a normal row that every device pulls.
    assert ("blocks", copy["id"]) in pull_all(client, headers=phone)["rows"]


def test_unknown_base_counts_as_overlapping(client, phone):
    page_id, _ = make_page(client)
    block = make_block(client, page_id, "Buy milk")
    push_one(client, upsert("blocks", block["id"], {"text": text("Buy milk today")}, base_version=1), headers=phone)
    with db.session_scope() as s:  # as if the history were older than 30 days
        s.query(History).filter_by(row_id=block["id"]).delete()
        s.commit()
    result = push_one(client, upsert("blocks", block["id"], {"text": text("Buy oat milk")}, base_version=1))
    assert result["row"]["text"] == text("Buy oat milk")
    assert [r["text"] for r in extras(result).values() if r.get("conflict_of")] == [text("Buy milk today")]


def test_same_device_text_edits_never_merge(client):
    page_id, _ = make_page(client)
    block = make_block(client, page_id, "one")
    push_one(client, upsert("blocks", block["id"], {"text": text("one two")}, base_version=1))
    result = push_one(client, upsert("blocks", block["id"], {"text": text("one two three")}, base_version=1))
    assert result["status"] == "applied" and result["extra_rows"] == []


# --- Rule 3: edit beats delete --------------------------------------------------


def test_editing_a_block_on_a_deleted_page_brings_the_page_back(client, phone):
    page_id, placement_id = make_page(client, "Trip")
    keep = make_block(client, page_id, "Flights")
    other = make_block(client, page_id, "Hotel")
    deleted = push_one(client, delete("pages", page_id), headers=phone)
    assert {k for k in extras(deleted)} == {("blocks", keep["id"]), ("blocks", other["id"]),
                                           ("placements", placement_id)}

    result = push_one(client, upsert("blocks", keep["id"], {"text": text("Flights booked")}, base_version=1))
    assert result["status"] == "restored"
    assert result["row"]["deleted_at"] is None and result["row"]["text"] == text("Flights booked")
    back = extras(result)
    assert back[("pages", page_id)]["deleted_at"] is None
    assert back[("placements", placement_id)]["deleted_at"] is None  # deleted with the page, back with it
    assert back[("blocks", other["id"])]["deleted_at"] is None       # the rest of the page comes back too


def test_phone_deletes_a_toggle_while_mac_adds_a_child(client, phone):
    """The issue's scenario: the new child brings its parent toggle (and the toggle's old children) back."""
    page_id, _ = make_page(client)
    toggle = make_block(client, page_id, "Details", type="toggle")
    old_child = make_block(client, page_id, "Old child", parent=toggle["id"])
    gone = push_one(client, delete("blocks", toggle["id"]), headers=phone)
    assert gone["status"] == "applied" and ("blocks", old_child["id"]) in extras(gone)

    new_child_id = uid()
    result = push_one(client, upsert("blocks", new_child_id, {"page_id": page_id, "parent_block_id": toggle["id"],
                                                              "text": text("Mac's new child")}))
    assert result["status"] == "applied"
    back = extras(result)
    assert back[("blocks", toggle["id"])]["deleted_at"] is None
    assert back[("blocks", old_child["id"])]["deleted_at"] is None
    # The phone pulls the toggle back with both children.
    rows = pull_all(client, headers=phone)["rows"]
    children = [r for (t, _), r in rows.items() if t == "blocks" and r["parent_block_id"] == toggle["id"]]
    assert {c["id"] for c in children if c["deleted_at"] is None} == {old_child["id"], new_child_id}


def test_restoring_a_block_restores_its_deleted_ancestors(client, phone):
    page_id, _ = make_page(client)
    outer = make_block(client, page_id, "outer", type="toggle")
    inner = make_block(client, page_id, "inner", parent=outer["id"], type="toggle")
    leaf = make_block(client, page_id, "leaf", parent=inner["id"])
    push_one(client, delete("blocks", inner["id"]), headers=phone)
    push_one(client, delete("blocks", outer["id"]), headers=phone)  # a separate, later delete
    result = push_one(client, upsert("blocks", leaf["id"], {"text": text("leaf, edited")}, base_version=1))
    assert result["status"] == "restored"
    back = extras(result)
    assert back[("blocks", inner["id"])]["deleted_at"] is None
    assert back[("blocks", outer["id"])]["deleted_at"] is None


def test_restoring_a_page_with_no_live_placement_gets_one(client, phone):
    page_id, placement_id = make_page(client, "Lonely")
    push_one(client, delete("placements", placement_id), headers=phone)   # removed from the tree...
    push_one(client, delete("pages", page_id), headers=phone)             # ...then deleted
    result = push_one(client, upsert("pages", page_id, {"title": "Lonely, edited"}, base_version=1))
    assert result["status"] == "restored"
    back = extras(result)
    # Its most recently deleted placement returns, and is its home.
    assert back[("placements", placement_id)]["deleted_at"] is None
    assert back[("placements", placement_id)]["is_home"] is True


def test_restoring_a_page_that_never_had_a_placement_creates_a_root_one(client, phone):
    page_id = uid()
    push_one(client, upsert("pages", page_id, {"title": "No home"}))
    push_one(client, delete("pages", page_id), headers=phone)
    result = push_one(client, upsert("pages", page_id, {"icon": "🏡"}, base_version=1))
    placements = [r for (t, _), r in extras(result).items() if t == "placements"]
    assert len(placements) == 1
    assert placements[0]["page_id"] == page_id and placements[0]["parent_page_id"] is None
    assert placements[0]["is_home"] is True


def test_editing_a_deleted_placement_restores_it(client, phone):
    page_id, placement_id = make_page(client)
    other_parent, _ = make_page(client, "Elsewhere")
    push_one(client, delete("placements", placement_id), headers=phone)
    result = push_one(client, upsert("placements", placement_id, {"parent_page_id": other_parent}, base_version=1))
    assert result["status"] == "restored"
    assert result["row"]["parent_page_id"] == other_parent and result["row"]["is_home"] is True


# --- Rule 4: server-side cascades -------------------------------------------------


def test_deleting_a_page_cascades(client):
    page_id, placement_id = make_page(client)
    block = make_block(client, page_id, "content")
    child = make_block(client, page_id, "child", parent=block["id"])
    fav = uid()
    push_one(client, upsert("favourites", fav, {"page_id": page_id}))
    result = push_one(client, delete("pages", page_id))
    gone = extras(result)
    assert set(gone) == {("blocks", block["id"]), ("blocks", child["id"]), ("placements", placement_id),
                         ("favourites", fav)}
    stamps = {r["deleted_at"] for r in gone.values()} | {result["row"]["deleted_at"]}
    assert len(stamps) == 1  # one delete, one timestamp: that is how a restore finds them again


def test_deleting_a_block_cascades_to_descendants_only(client):
    page_id, _ = make_page(client)
    parent = make_block(client, page_id, "parent", type="toggle")
    child = make_block(client, page_id, "child", parent=parent["id"])
    grandchild = make_block(client, page_id, "grandchild", parent=child["id"])
    sibling = make_block(client, page_id, "sibling")
    result = push_one(client, delete("blocks", parent["id"]))
    assert set(extras(result)) == {("blocks", child["id"]), ("blocks", grandchild["id"])}
    assert pull_all(client)["rows"][("blocks", sibling["id"])]["deleted_at"] is None


def test_deleting_a_database_takes_rows_properties_and_views(client):
    db_id, db_placement = make_page(client, "Reading list", is_database=True)
    prop, view, row = uid(), uid(), uid()
    push(client, upsert("properties", prop, {"database_id": db_id, "name": "Author", "type": "text"}),
         upsert("views", view, {"database_id": db_id, "name": "All"}),
         upsert("pages", row, {"title": "Dune", "database_id": db_id}))
    row_block = make_block(client, row, "notes on Dune")
    result = push_one(client, delete("pages", db_id))
    assert set(extras(result)) == {("placements", db_placement), ("properties", prop), ("views", view),
                                   ("pages", row), ("blocks", row_block["id"])}
    # Editing the row's block brings the whole database back (the row's "ancestor").
    back = push_one(client, upsert("blocks", row_block["id"], {"text": text("notes, edited")}, base_version=1))
    assert back["status"] == "restored"
    assert {("pages", db_id), ("pages", row), ("properties", prop), ("views", view)} <= set(extras(back))


# --- Rule 5: no cycles in the tree --------------------------------------------------


def test_a_move_that_would_make_a_cycle_keeps_the_old_parent(client, phone):
    a, a_place = make_page(client, "A")
    b, b_place = make_page(client, "B")
    # The phone moves A under B; the Mac (offline) moves B under A.
    assert push_one(client, upsert("placements", a_place, {"parent_page_id": b}, base_version=1),
                    headers=phone)["status"] == "applied"
    result = push_one(client, upsert("placements", b_place, {"parent_page_id": a, "position": "a5"},
                                     base_version=1))
    assert result["status"] == "merged" and result["error"] == "cycle"
    assert result["row"]["parent_page_id"] is None   # B stays where it was
    assert result["row"]["position"] == "a5"         # the other fields still apply


def test_a_page_cannot_be_placed_under_itself_or_its_descendant(client):
    a, _ = make_page(client, "A")
    b, _ = make_page(client, "B", parent=a)
    for parent in (a, b):
        result = push_one(client, upsert("placements", uid(), {"page_id": a, "parent_page_id": parent}))
        assert result["status"] == "merged" and result["error"] == "cycle"
        assert result["row"]["parent_page_id"] is None


# --- Rule 7: exactly one home placement ------------------------------------------------


def test_a_new_home_placement_takes_over(client):
    page_id, first = make_page(client)
    other, _ = make_page(client, "Other")
    result = push_one(client, upsert("placements", uid(), {"page_id": page_id, "parent_page_id": other,
                                                           "is_home": True}))
    assert result["row"]["is_home"] is True
    assert extras(result)[("placements", first)]["is_home"] is False


def test_zero_homes_are_fixed_by_the_oldest_placement(client):
    page_id, first = make_page(client)
    other, _ = make_page(client, "Other")
    second = uid()
    r = push_one(client, upsert("placements", second, {"page_id": page_id, "parent_page_id": other}))
    assert r["row"]["is_home"] is False and r["extra_rows"] == []
    # Deleting the home placement leaves none: the oldest live one (here the only one) becomes home.
    gone = push_one(client, delete("placements", first))
    assert extras(gone)[("placements", second)]["is_home"] is True
    # Clearing is_home on the only home is undone the same way.
    cleared = push_one(client, upsert("placements", second, {"is_home": False}, base_version=2))
    assert cleared["row"]["is_home"] is True


def test_first_placement_becomes_home_even_if_not_marked(client):
    page_id = uid()
    push_one(client, upsert("pages", page_id, {"title": "x"}))
    result = push_one(client, upsert("placements", uid(), {"page_id": page_id}))
    assert result["row"]["is_home"] is True


def test_every_server_made_change_gets_a_change_seq_and_is_pulled(client, phone):
    """`extra_rows` are real changes: other devices see them on their next pull."""
    page_id, placement_id = make_page(client)
    block = make_block(client, page_id, "x")
    cursor = pull_all(client, headers=phone)["cursor"]
    result = push_one(client, delete("pages", page_id))
    pulled = pull_all(client, since=cursor, headers=phone)["rows"]
    for key, row in extras(result).items():
        assert pulled[key]["change_seq"] == row["change_seq"] and row["change_seq"] > cursor
    assert {("pages", page_id), ("blocks", block["id"]), ("placements", placement_id)} <= set(pulled)
