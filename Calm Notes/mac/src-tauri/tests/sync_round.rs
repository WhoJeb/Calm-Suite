//! Sync rounds against a fake calm-server (tests/support/fake_server.rs):
//! pairing, push statuses, coalescing, extra_rows, restores, paging, pending
//! local fields surviving a pull, asset upload before push, failures.

mod support;

use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use calm_notes_lib::assets::{self, AssetCache};
use calm_notes_lib::mutation::{self, Patch, Table, new_id, patch, read_one};
use calm_notes_lib::store::{self, RowPatch};
use calm_notes_lib::sync::{Client, Db, SyncEngine, SyncError, SyncState, run_round, settings};
use calm_notes_lib::db;
use rusqlite::Connection;
use serde_json::{Value, json};
use support::fake_server::FakeServer;

fn new_db() -> Db {
    Arc::new(Mutex::new(db::open_in_memory().unwrap()))
}

fn conn(d: &Db) -> std::sync::MutexGuard<'_, Connection> {
    d.lock().unwrap()
}

fn temp_dir() -> PathBuf {
    let dir = std::env::temp_dir().join(format!("calm-notes-sync-test-{}", new_id()));
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

/// A paired client (settings as pairing leaves them).
fn paired(server: &FakeServer, d: &Db) -> Client {
    let token = server.register();
    settings::begin_server(&conn(d), &server.url).unwrap();
    Client::new(&server.url, Some(token))
}

fn save(d: &Db, table: &str, id: &str, fields: Value) {
    store::apply_patches(&mut conn(d), &[RowPatch { table: table.into(), row_id: id.into(), op: "upsert".into(), fields: patch(fields) }]).unwrap();
}

fn remove(d: &Db, table: &str, id: &str) {
    store::apply_patches(&mut conn(d), &[RowPatch { table: table.into(), row_id: id.into(), op: "delete".into(), fields: Patch::new() }]).unwrap();
}

fn outbox_len(d: &Db) -> i64 {
    mutation::outbox_len(&conn(d)).unwrap()
}

fn row(d: &Db, table: Table, id: &str) -> Patch {
    read_one(&conn(d), table, id).unwrap().expect("row exists")
}

fn upsert(table: &str, id: &str, base: i64, fields: Value) -> Value {
    json!({"mutation_id": new_id(), "table": table, "row_id": id, "op": "upsert", "base_version": base, "fields": fields})
}

#[tokio::test]
async fn local_pages_and_blocks_reach_the_server_and_come_back_versioned() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let page = store::create_page(&mut conn(&d), None, "Design review", Some("¶")).unwrap();
    let block = new_id();
    save(&d, "blocks", &block, json!({"page_id": page, "position": "a0", "type": "paragraph", "text": [{"t": "Hello"}]}));
    assert_eq!(outbox_len(&d), 3, "page, placement, block");

    let cache = AssetCache::new(&temp_dir());
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(report.pushed, 3);
    assert_eq!(outbox_len(&d), 0);
    {
        let inner = server.inner.lock().unwrap();
        assert_eq!(inner.live("pages").len(), 1);
        let b = inner.get("blocks", &block).unwrap();
        assert_eq!(b.fields["text"], json!([{"t": "Hello"}]));
        assert_eq!(b.fields["page_id"], json!(page));
        // The page went first: the outbox keeps first-change order.
        let first = &inner.pushes[0];
        assert_eq!(first[0]["table"], json!("pages"));
        assert_eq!(first[0]["base_version"], json!(0));
        assert_eq!(first[0]["fields"]["title"], json!("Design review"));
    }
    assert_eq!(row(&d, Table::Blocks, &block)["version"], json!(1), "the server's version is stored");
    assert!(settings::get(&conn(&d), settings::CURSOR).unwrap().is_some());
}

#[tokio::test]
async fn several_edits_to_one_block_are_one_mutation_with_the_first_base_version() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let page = store::create_page(&mut conn(&d), None, "P", None).unwrap();
    let block = new_id();
    save(&d, "blocks", &block, json!({"page_id": page, "text": [{"t": "a"}]}));
    run_round(&d, &client, &cache).await.unwrap();

    for t in ["ab", "abc", "abcd"] {
        save(&d, "blocks", &block, json!({"text": [{"t": t}]}));
    }
    save(&d, "blocks", &block, json!({"type": "quote"}));
    assert_eq!(outbox_len(&d), 1);
    run_round(&d, &client, &cache).await.unwrap();
    let inner = server.inner.lock().unwrap();
    let last = inner.pushes.last().unwrap();
    assert_eq!(last.len(), 1);
    assert_eq!(last[0]["base_version"], json!(1));
    assert_eq!(last[0]["fields"], json!({"text": [{"t": "abcd"}], "type": "quote"}));
    assert_eq!(inner.get("blocks", &block).unwrap().fields["type"], json!("quote"));
}

#[tokio::test]
async fn pulls_page_through_has_more_and_keep_unsent_local_fields_on_top() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let page = new_id();
    let blocks: Vec<String> = (0..7).map(|_| new_id()).collect();
    server.push_as("phone", &[upsert("pages", &page, 0, json!({"title": "From the phone"}))]);
    for (i, b) in blocks.iter().enumerate() {
        server.push_as("phone", &[upsert("blocks", b, 0, json!({"page_id": page, "position": format!("a{i}"), "text": [{"t": format!("line {i}")}]}))]);
    }
    server.inner.lock().unwrap().max_page = 3;
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(report.changed_rows, 8);
    assert!(report.changed_pages.contains(&page));
    assert_eq!(server.inner.lock().unwrap().log.iter().filter(|l| *l == "pull").count(), 3, "3 + 3 + 2 rows");
    assert_eq!(store::get_page(&conn(&d), &page).unwrap().blocks.len(), 7);
    assert_eq!(row(&d, Table::Pages, &page)["title"], json!("From the phone"));

    // Offline: we change line 0's type; the phone changes its text. A pull
    // shows both (our field stays on top until it is pushed).
    save(&d, "blocks", &blocks[0], json!({"type": "heading_2"}));
    server.push_as("phone", &[upsert("blocks", &blocks[0], 1, json!({"text": [{"t": "edited on phone"}]}))]);
    // Pull only (simulate the round's second half by pushing nothing new first).
    let pending_before = outbox_len(&d);
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(pending_before, 1);
    assert_eq!(report.pushed, 1);
    let b = row(&d, Table::Blocks, &blocks[0]);
    assert_eq!(b["text"], json!([{"t": "edited on phone"}]));
    assert_eq!(b["type"], json!("heading_2"));
    let inner = server.inner.lock().unwrap();
    assert_eq!(inner.get("blocks", &blocks[0]).unwrap().fields["type"], json!("heading_2"));
}

#[tokio::test]
async fn pending_fields_survive_a_pull_that_arrives_before_the_push() {
    // apply_remote directly: a pulled row with a waiting local edit.
    let d = new_db();
    let page = store::create_page(&mut conn(&d), None, "P", None).unwrap();
    conn(&d).execute("DELETE FROM outbox", []).unwrap();
    conn(&d).execute("UPDATE pages SET version = 1", []).unwrap();
    save(&d, "pages", &page, json!({"icon": "◆"}));
    let remote = json!({"id": page, "version": 2, "title": "Renamed elsewhere", "icon": null});
    {
        let mut c = conn(&d);
        let tx = c.transaction().unwrap();
        let mut touched = std::collections::BTreeSet::new();
        mutation::apply_remote(&tx, Table::Pages, remote.as_object().unwrap(), &mut touched).unwrap();
        tx.commit().unwrap();
    }
    let p = row(&d, Table::Pages, &page);
    assert_eq!((p["title"].clone(), p["icon"].clone()), (json!("Renamed elsewhere"), json!("◆")));
    let e = mutation::outbox_entry(&conn(&d), Table::Pages, &page).unwrap().unwrap();
    assert_eq!(e.base_version, 1, "still based on what we saw");
}

#[tokio::test]
async fn a_page_delete_comes_back_with_its_cascade_in_extra_rows() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let page = store::create_page(&mut conn(&d), None, "Old notes", None).unwrap();
    let (b1, b2) = (new_id(), new_id());
    save(&d, "blocks", &b1, json!({"page_id": page, "position": "a0", "text": [{"t": "one"}]}));
    save(&d, "blocks", &b2, json!({"page_id": page, "position": "a1", "text": [{"t": "two"}]}));
    run_round(&d, &client, &cache).await.unwrap();

    store::delete_page(&mut conn(&d), &page).unwrap();
    assert_eq!(outbox_len(&d), 1, "only the page's delete is sent; the server cascades");
    assert!(mutation::is_live(&row(&d, Table::Blocks, &b1)), "locally the blocks wait for the server");
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert!(report.changed_tables.contains("blocks"));
    assert!(!mutation::is_live(&row(&d, Table::Blocks, &b1)));
    assert!(!mutation::is_live(&row(&d, Table::Blocks, &b2)));
    assert_eq!(store::trash(&conn(&d)).unwrap().len(), 1);

    // Restore from Trash: the page and its blocks (same stamp) come back.
    store::restore_page(&mut conn(&d), &page).unwrap();
    assert!(mutation::is_live(&row(&d, Table::Blocks, &b1)), "restored locally at once");
    run_round(&d, &client, &cache).await.unwrap();
    assert!(server.inner.lock().unwrap().get("pages", &page).unwrap().deleted.is_none());
}

#[tokio::test]
async fn editing_a_block_of_a_page_deleted_elsewhere_restores_it() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let page = store::create_page(&mut conn(&d), None, "Shared", None).unwrap();
    let b = new_id();
    save(&d, "blocks", &b, json!({"page_id": page, "text": [{"t": "keep me"}]}));
    run_round(&d, &client, &cache).await.unwrap();

    // The phone deletes the page; we, offline, keep typing in the block.
    server.push_as("phone", &[json!({"mutation_id": new_id(), "table": "pages", "row_id": page, "op": "delete", "base_version": 1})]);
    save(&d, "blocks", &b, json!({"text": [{"t": "keep me, edited"}]}));
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(report.restored, 1, "edit beats delete");
    assert!(mutation::is_live(&row(&d, Table::Pages, &page)), "the page came back via extra_rows");
    assert!(mutation::is_live(&row(&d, Table::Blocks, &b)));
    assert_eq!(row(&d, Table::Blocks, &b)["text"], json!([{"t": "keep me, edited"}]));
}

#[tokio::test]
async fn deleted_views_stay_deleted_and_rejected_changes_are_dropped() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let dbid = store::create_database(&mut conn(&d), None, "Tasks").unwrap();
    run_round(&d, &client, &cache).await.unwrap();
    let view = mutation::ids_where(&conn(&d), Table::Views, "database_id = ?1", &[&dbid]).unwrap().remove(0);

    // The phone deletes the view; we rename it meanwhile → ignored_deleted, and our row ends up deleted.
    server.push_as("phone", &[json!({"mutation_id": new_id(), "table": "views", "row_id": view, "op": "delete", "base_version": 1})]);
    save(&d, "views", &view, json!({"name": "Board"}));
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(report.ignored_deleted, 1);
    assert!(!mutation::is_live(&row(&d, Table::Views, &view)), "delete wins for views");

    server.inner.lock().unwrap().force_status.push("rejected".into());
    save(&d, "pages", &dbid, json!({"title": "Tasks!"}));
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!((report.rejected, outbox_len(&d)), (1, 0), "a refused change is dropped, not retried forever");
}

#[tokio::test]
async fn image_files_are_uploaded_before_the_block_that_shows_them() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let page = store::create_page(&mut conn(&d), None, "Photos", None).unwrap();
    let png = b"\x89PNG\r\n\x1a\nfake image bytes".to_vec();
    let stored = assets::store(&mut conn(&d), &cache, &png, "rose.png", Some("image/png"), Some(10), Some(5)).unwrap();
    save(&d, "blocks", &new_id(), json!({"page_id": page, "type": "image", "attrs": {"asset": stored.sha256, "caption": [], "width": null}}));

    run_round(&d, &client, &cache).await.unwrap();
    {
        let inner = server.inner.lock().unwrap();
        assert_eq!(inner.assets.get(&stored.sha256), Some(&png));
        let put = inner.log.iter().position(|l| l == &format!("put {}", stored.sha256)).unwrap();
        let push = inner.log.iter().position(|l| l.starts_with("push")).unwrap();
        assert!(put < push, "upload first: {:?}", inner.log);
        assert_eq!(inner.live("assets")[0].fields["filename"], json!("rose.png"));
    }
    // Uploaded once: a later change to that block doesn't upload again.
    let before = server.inner.lock().unwrap().log.len();
    let blk = mutation::ids_where(&conn(&d), Table::Blocks, "type = 'image'", &[]).unwrap().remove(0);
    save(&d, "blocks", &blk, json!({"attrs": {"asset": stored.sha256, "caption": [{"t": "Roses"}], "width": 50}}));
    run_round(&d, &client, &cache).await.unwrap();
    assert!(!server.inner.lock().unwrap().log[before..].iter().any(|l| l.starts_with("put")));

    // Another Mac without the file fetches it on demand.
    let other_cache = AssetCache::new(&temp_dir());
    let bytes = calm_notes_lib::sync::round::fetch_asset(&client, &other_cache, &stored.sha256).await.unwrap();
    assert_eq!(bytes, png);
    assert!(other_cache.has(&stored.sha256));
}

#[tokio::test]
async fn a_failed_push_keeps_the_outbox_and_an_edit_during_a_push_is_not_lost() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    store::create_page(&mut conn(&d), None, "P", None).unwrap();
    server.inner.lock().unwrap().fail_next_push = Some(503);
    let err = run_round(&d, &client, &cache).await.unwrap_err();
    assert!(err.is_network(), "{err}");
    assert_eq!(outbox_len(&d), 2);
    run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(outbox_len(&d), 0);

    // An entry sent, then edited before its answer came back: the answer to
    // the OLD mutation id must not remove the newer change.
    let page = mutation::ids_where(&conn(&d), Table::Pages, "1 = 1", &[]).unwrap().remove(0);
    save(&d, "pages", &page, json!({"title": "v1"}));
    let sent = mutation::pending_outbox(&conn(&d), 10).unwrap();
    save(&d, "pages", &page, json!({"title": "v2"}));
    assert!(!mutation::remove_outbox(&conn(&d), &sent[0].mutation_id).unwrap());
    assert_eq!(outbox_len(&d), 1);
    run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(server.inner.lock().unwrap().get("pages", &page).unwrap().fields["title"], json!("v2"));
}

#[tokio::test]
async fn pairing_with_the_code_then_unpairing_revokes_the_mac() {
    let server = FakeServer::start("let-me-in").await;
    let d = new_db();
    let dir = temp_dir();
    let events = Arc::new(Mutex::new(Vec::<String>::new()));
    let ev = events.clone();
    let engine = SyncEngine::new(d.clone(), &dir, Arc::new(move |name: &str, _p: Value| ev.lock().unwrap().push(name.to_string())));
    assert_eq!(engine.status().state, SyncState::Unpaired);

    assert!(engine.pair(&server.url, "wrong").await.is_err());
    let st = engine.pair(&server.url, "let-me-in").await.unwrap();
    assert!(st.paired);
    assert!(st.device_name.unwrap().ends_with("(Calm Notes)"));
    assert!(engine.pair(&server.url, "let-me-in").await.is_err(), "unpair first");

    store::create_page(&mut conn(&d), None, "Hello", None).unwrap();
    let report = engine.sync_once().await.unwrap();
    assert_eq!(report.pushed, 2);
    assert_eq!(engine.status().state, SyncState::Idle);
    assert!(events.lock().unwrap().iter().any(|e| e == "sync-status"));

    let st = engine.unpair().await.unwrap();
    assert!(!st.paired);
    assert_eq!(server.inner.lock().unwrap().revoked, vec!["dev-1".to_string()]);
    let _ = std::fs::remove_dir_all(dir);
}

#[tokio::test]
async fn a_revoked_token_unpairs_the_mac() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let dir = temp_dir();
    let engine = SyncEngine::new(d.clone(), &dir, Arc::new(|_: &str, _: Value| {}));
    engine.pair(&server.url, "code").await.unwrap();
    server.inner.lock().unwrap().tokens.clear();
    let err = engine.sync_once().await.unwrap_err();
    assert!(matches!(err, SyncError::Unauthorized(_)));
    assert_eq!(engine.status().state, SyncState::Unpaired);
    let _ = std::fs::remove_dir_all(dir);
}

#[tokio::test]
async fn deletes_of_never_pushed_rows_and_unknown_tables_are_harmless() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d);
    let cache = AssetCache::new(&temp_dir());
    let b = new_id();
    save(&d, "blocks", &b, json!({"page_id": new_id(), "text": [{"t": "draft"}]}));
    remove(&d, "blocks", &b);
    let report = run_round(&d, &client, &cache).await.unwrap();
    assert_eq!(report.pushed, 1);
    assert_eq!(outbox_len(&d), 0);
}
