//! End-to-end: this app's sync client against a REAL running calm-server.
//!
//! Skipped unless `CALM_E2E_URL` and `CALM_E2E_PAIRING_CODE` are set. Use a
//! throwaway server so your real notes are never touched:
//!
//! ```sh
//! # terminal 1
//! cd calm-server
//! CALM_DATABASE_URL=sqlite:////tmp/calm-notes-e2e.sqlite3 CALM_ASSETS_DIR=/tmp/calm-notes-e2e-assets \
//!   CALM_PAIRING_CODE=e2e CALM_HOST=127.0.0.1 CALM_PORT=8799 uv run python -m calm_server.serve
//! # terminal 2
//! cd "Calm Notes/mac/src-tauri"
//! CALM_E2E_URL=http://127.0.0.1:8799 CALM_E2E_PAIRING_CODE=e2e cargo test --test e2e_server -- --nocapture
//! ```
//!
//! What it checks (spec §9), with two "devices": this Mac (the real engine,
//! paired with the pairing code) and a second device talking raw HTTP:
//! 1. pairing; a page, its placement and blocks (and an image) reach the server;
//! 2. a change from the other device arrives locally;
//! 3. both devices edit the SAME block's text at the same spot → the server
//!    keeps ours and adds a conflict copy holding theirs (`extra_rows`), which
//!    arrives here;
//! 4. the other device deletes the page; our offline edit restores it;
//! 5. deleting the page here cascades on the server (blocks come back as tombstones).

use std::sync::{Arc, Mutex};

use calm_notes_lib::assets;
use calm_notes_lib::db;
use calm_notes_lib::mutation::{self, Patch, Table, new_id, patch, read_one, read_rows};
use calm_notes_lib::store::{self, RowPatch};
use calm_notes_lib::sync::SyncEngine;
use serde_json::{Value, json};

fn env() -> Option<(String, String)> {
    Some((std::env::var("CALM_E2E_URL").ok()?, std::env::var("CALM_E2E_PAIRING_CODE").ok()?))
}

fn save(d: &Arc<Mutex<rusqlite::Connection>>, table: &str, id: &str, fields: Value) {
    store::apply_patches(&mut d.lock().unwrap(), &[RowPatch { table: table.into(), row_id: id.into(), op: "upsert".into(), fields: patch(fields) }]).unwrap();
}

/// The second device's view of one row: pull everything and keep the last version of it.
async fn server_row(http: &reqwest::Client, url: &str, token: &str, table: &str, id: &str) -> Option<Value> {
    let mut since = 0i64;
    let mut found = None;
    loop {
        let page: Value = http.get(format!("{url}/v1/notes/sync/pull")).bearer_auth(token)
            .query(&[("since", since.to_string()), ("limit", "1000".into())]).send().await.unwrap().json().await.unwrap();
        for ch in page["changes"].as_array().unwrap() {
            if ch["table"] == json!(table) && ch["row"]["id"] == json!(id) {
                found = Some(ch["row"].clone());
            }
        }
        since = page["cursor"].as_i64().unwrap();
        if page["has_more"] != json!(true) {
            return found;
        }
    }
}

/// Rich text without empty marks (the server writes `"m": {}`, spec §6 says a missing `m` equals `{}`).
fn norm(v: &Value) -> Value {
    Value::Array(v.as_array().unwrap().iter().map(|r| {
        let mut r = r.as_object().unwrap().clone();
        if r.get("m") == Some(&json!({})) {
            r.remove("m");
        }
        Value::Object(r)
    }).collect())
}

async fn push(http: &reqwest::Client, url: &str, token: &str, m: Value) -> Value {
    let body: Value = http.post(format!("{url}/v1/notes/sync/push")).bearer_auth(token)
        .json(&json!({"mutations": [m]})).send().await.unwrap().json().await.unwrap();
    body["results"][0].clone()
}

#[tokio::test]
async fn real_server_round_trip() {
    let Some((url, code)) = env() else {
        eprintln!("CALM_E2E_URL / CALM_E2E_PAIRING_CODE not set: skipping");
        return;
    };
    let d = Arc::new(Mutex::new(db::open_in_memory().unwrap()));
    let dir = std::env::temp_dir().join(format!("calm-notes-e2e-{}", new_id()));
    let engine = SyncEngine::new(d.clone(), &dir, Arc::new(|_: &str, _: Value| {}));
    let st = engine.pair(&url, &code).await.expect("pairing");
    println!("paired as {:?}", st.device_name);

    let http = reqwest::Client::new();
    let reg: Value = http.post(format!("{url}/v1/devices"))
        .json(&json!({"name": "e2e phone", "platform": "android", "pairing_code": code}))
        .send().await.unwrap().json().await.unwrap();
    let phone = reg["token"].as_str().expect("second device token").to_string();

    // 1. A page with blocks and an image.
    let page = store::create_page(&mut d.lock().unwrap(), None, "E2E page", Some("¶")).unwrap();
    let (b1, b2, img) = (new_id(), new_id(), new_id());
    save(&d, "blocks", &b1, json!({"page_id": page, "position": "a0", "type": "paragraph", "text": [{"t": "The quick brown fox"}]}));
    save(&d, "blocks", &b2, json!({"page_id": page, "position": "a1", "type": "to_do", "text": [{"t": "check"}], "attrs": {"checked": false}}));
    let png = b"\x89PNG\r\n\x1a\ne2e image".to_vec();
    let stored = assets::store(&mut d.lock().unwrap(), &engine.cache, &png, "e2e.png", None, None, None).unwrap();
    save(&d, "blocks", &img, json!({"page_id": page, "position": "a2", "type": "image", "attrs": {"asset": stored.sha256, "caption": [], "width": null}}));
    let r = engine.sync_once().await.expect("first sync");
    println!("first sync: {r:?}");
    assert_eq!(r.rejected, 0, "{r:?}");
    assert_eq!(r.uploaded_assets, 1);
    assert_eq!(mutation::outbox_len(&d.lock().unwrap()).unwrap(), 0);
    let srv = server_row(&http, &url, &phone, "blocks", &b1).await.expect("block on server");
    assert_eq!(norm(&srv["text"]), json!([{"t": "The quick brown fox"}]));
    let got = http.get(format!("{url}/v1/notes/assets/{}", stored.sha256)).bearer_auth(&phone).send().await.unwrap();
    assert!(got.status().is_success());
    assert_eq!(got.bytes().await.unwrap().to_vec(), png);
    let v1 = srv["version"].as_i64().unwrap();

    // 2. The phone ticks the to-do; it arrives here.
    let res = push(&http, &url, &phone, json!({"mutation_id": new_id(), "table": "blocks", "row_id": b2, "op": "upsert", "base_version": 1, "fields": {"attrs": {"checked": true}}})).await;
    assert_eq!(res["status"], json!("applied"), "{res}");
    let r = engine.sync_once().await.unwrap();
    assert!(r.changed_pages.contains(&page), "{r:?}");
    assert_eq!(read_one(&d.lock().unwrap(), Table::Blocks, &b2).unwrap().unwrap()["attrs"], json!({"checked": true}));

    // 3. Same spot, different words: phone first, then us (based on the old version).
    let res = push(&http, &url, &phone, json!({"mutation_id": new_id(), "table": "blocks", "row_id": b1, "op": "upsert", "base_version": v1,
        "fields": {"text": [{"t": "The quick red fox"}]}})).await;
    assert_eq!(res["status"], json!("applied"));
    save(&d, "blocks", &b1, json!({"text": [{"t": "The quick grey fox"}]}));
    let r = engine.sync_once().await.unwrap();
    assert_eq!(r.merged, 1, "{r:?}");
    let blocks = read_rows(&d.lock().unwrap(), Table::Blocks, "page_id = ?1 AND deleted_at IS NULL ORDER BY position", &[&page]).unwrap();
    let mine = blocks.iter().find(|b| b["id"] == json!(b1)).unwrap();
    assert_eq!(norm(&mine["text"]), json!([{"t": "The quick grey fox"}]), "incoming (ours) wins the block");
    let copy = blocks.iter().find(|b| b["conflict_of"] == json!(b1)).expect("a conflict copy arrived in extra_rows");
    assert_eq!(norm(&copy["text"]), json!([{"t": "The quick red fox"}]), "the other text is kept, never discarded");
    println!("conflict copy {} holds the phone's text", copy["id"]);

    // 4. The phone deletes the page; we edit a block offline → restored.
    let pv = server_row(&http, &url, &phone, "pages", &page).await.unwrap()["version"].as_i64().unwrap();
    let res = push(&http, &url, &phone, json!({"mutation_id": new_id(), "table": "pages", "row_id": page, "op": "delete", "base_version": pv})).await;
    assert_eq!(res["status"], json!("applied"));
    save(&d, "blocks", &b2, json!({"text": [{"t": "check, edited while it was deleted"}]}));
    let r = engine.sync_once().await.unwrap();
    assert_eq!(r.restored, 1, "{r:?}");
    let c = d.lock().unwrap();
    assert!(mutation::is_live(&read_one(&c, Table::Pages, &page).unwrap().unwrap()), "page restored");
    assert!(mutation::is_live(&read_one(&c, Table::Blocks, &b1).unwrap().unwrap()), "its other blocks too");
    drop(c);
    let srv_page = server_row(&http, &url, &phone, "pages", &page).await.unwrap();
    assert!(srv_page["deleted_at"].is_null());

    // 5. We delete the page: the server cascades and the tombstones come back.
    store::delete_page(&mut d.lock().unwrap(), &page).unwrap();
    engine.sync_once().await.unwrap();
    let c = d.lock().unwrap();
    for b in [&b1, &b2, &img] {
        assert!(!mutation::is_live(&read_one(&c, Table::Blocks, b).unwrap().unwrap()), "block {b} tombstoned by the cascade");
    }
    assert_eq!(store::trash(&c).unwrap().len(), 1);
    let placements: Vec<Patch> = read_rows(&c, Table::Placements, "page_id = ?1", &[&page]).unwrap();
    assert!(placements.iter().all(|p| !mutation::is_live(p)));
    drop(c);

    engine.unpair().await.unwrap();
    let _ = std::fs::remove_dir_all(dir);
}
