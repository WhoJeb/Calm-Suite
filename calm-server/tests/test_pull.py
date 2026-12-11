from .conftest import delete, uid, upsert


def test_empty_pull(client, device_a):
    r = client.get("/v1/sync/pull", headers=device_a.headers)
    assert r.json() == {"changes": [], "cursor": "0", "has_more": False}


def test_pagination_and_cursor_monotonicity(client, device_a, device_b):
    ids = [uid() for _ in range(25)]
    device_a.push(*[upsert("label", i, {"name": f"l{n}"}) for n, i in enumerate(ids)])
    seen, cursors, pages = [], [], 0
    cursor = "0"
    while True:
        r = client.get("/v1/sync/pull", params={"since": cursor, "limit": 10},
                       headers=device_b.headers)
        body = r.json()
        pages += 1
        assert len(body["changes"]) <= 10
        seen += [c["row"]["id"] for c in body["changes"]]
        cursors.append(int(body["cursor"]))
        cursor = body["cursor"]
        if not body["has_more"]:
            break
    assert pages == 3
    assert seen == ids  # change order, no gaps, no repeats
    assert cursors == sorted(cursors) and len(set(cursors)) == len(cursors)
    # pulling again from the final cursor returns nothing and keeps the cursor
    r = client.get("/v1/sync/pull", params={"since": cursor}, headers=device_b.headers).json()
    assert r == {"changes": [], "cursor": cursor, "has_more": False}


def test_exact_page_boundary_has_more_false(client, device_a):
    device_a.push(*[upsert("label", uid(), {"name": "x"}) for _ in range(10)])
    body = client.get("/v1/sync/pull", params={"limit": 10}, headers=device_a.headers).json()
    assert len(body["changes"]) == 10 and body["has_more"] is False


def test_updated_row_moves_to_end_and_appears_once(device_a, device_b):
    first, second = uid(), uid()
    device_a.push(upsert("label", first, {"name": "1"}), upsert("label", second, {"name": "2"}))
    device_b.pull_all()
    device_a.push(upsert("label", first, {"name": "1b"}, base_version=1))
    rows = device_b.pull_all()
    assert list(rows) == [("label", first)]
    assert rows[("label", first)]["name"] == "1b"


def test_tombstones_are_pulled(device_a, device_b):
    cid = uid()
    device_a.push(upsert("calendar", cid, {"name": "Work"}))
    assert device_b.pull_all()[("calendar", cid)]["deleted_at"] is None
    device_a.push(delete("calendar", cid, base_version=1))
    rows = device_b.pull_all()
    assert rows[("calendar", cid)]["deleted_at"] is not None
    assert rows[("calendar", cid)]["version"] == 2


def test_bad_cursor_and_limit(client, device_a):
    for params in [{"since": "abc"}, {"since": "-1"}, {"limit": 0}, {"limit": 5000}]:
        r = client.get("/v1/sync/pull", params=params, headers=device_a.headers)
        assert r.status_code == 400, params
        assert r.json()["error"]["kind"] == "invalid"


def test_noop_and_rejected_do_not_advance_cursor(client, device_a):
    lid = uid()
    device_a.push(upsert("label", lid, {"name": "x"}))
    cur = client.get("/v1/sync/pull", headers=device_a.headers).json()["cursor"]
    device_a.push(upsert("label", lid, {"name": "x"}, base_version=1),
                  upsert("label", uid(), {"bogus": 1}))
    body = client.get("/v1/sync/pull", params={"since": cur}, headers=device_a.headers).json()
    assert body["changes"] == [] and body["cursor"] == cur
