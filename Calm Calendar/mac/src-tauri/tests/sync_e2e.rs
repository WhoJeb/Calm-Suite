//! End-to-end against a REAL running calm-server. Skipped unless both
//! `CALM_E2E_URL` (e.g. http://127.0.0.1:8787) and `CALM_E2E_PAIRING_CODE`
//! are set:
//!
//!     CALM_E2E_URL=http://127.0.0.1:8787 CALM_E2E_PAIRING_CODE=… \
//!         cargo test --test sync_e2e -- --nocapture
//!
//! It pairs a fresh in-memory "Mac" (no sample data) plus a second device,
//! checks that a local create/edit/delete reaches the server and that a change
//! from the second device arrives locally. It cleans up by deleting the test
//! calendar (tombstones stay on the server).

use std::sync::{Arc, Mutex};

use calm_calendar_lib::models::*;
use calm_calendar_lib::mutation;
use calm_calendar_lib::sync::SyncEngine;
use calm_calendar_lib::{db, store};
use serde_json::{Value, json};

fn env() -> Option<(String, String)> {
    Some((std::env::var("CALM_E2E_URL").ok()?, std::env::var("CALM_E2E_PAIRING_CODE").ok()?))
}

/// All rows of `entity` with `id`, as a second device pulls them from 0.
async fn pull_row(http: &reqwest::Client, url: &str, token: &str, entity: &str, id: &str) -> Option<Value> {
    let mut since = "0".to_string();
    let mut found = None;
    loop {
        let page: Value = http.get(format!("{url}/v1/sync/pull")).bearer_auth(token)
            .query(&[("since", since.as_str()), ("limit", "1000")]).send().await.unwrap().json().await.unwrap();
        for ch in page["changes"].as_array().unwrap() {
            if ch["entity"] == json!(entity) && ch["row"]["id"] == json!(id) {
                found = Some(ch["row"].clone());
            }
        }
        since = page["cursor"].as_str().unwrap().to_string();
        if page["has_more"] != json!(true) {
            return found;
        }
    }
}

#[tokio::test]
async fn real_server_round_trip() {
    let Some((url, code)) = env() else {
        eprintln!("CALM_E2E_URL / CALM_E2E_PAIRING_CODE not set: skipping");
        return;
    };
    let d = Arc::new(Mutex::new(db::open_in_memory().unwrap()));
    let dir = std::env::temp_dir().join(format!("calm-e2e-{}", mutation::new_id()));
    let engine = SyncEngine::new(d.clone(), &dir, Arc::new(|_: &str, _: Value| {}));
    let st = engine.pair(&url, &code).await.expect("pairing");
    println!("paired Mac as device {:?}", st.device_id);

    let http = reqwest::Client::new();
    let reg: Value = http.post(format!("{url}/v1/devices"))
        .json(&json!({"name": "e2e second device", "platform": "android", "pairing_code": code}))
        .send().await.unwrap().json().await.unwrap();
    let token2 = reg["token"].as_str().expect("second device token").to_string();

    // Local create, edit, delete.
    let tag = &mutation::new_id()[..8];
    let (cal, keep, gone) = {
        let mut c = d.lock().unwrap();
        let cal = store::create_calendar(&mut c, CalendarInput {
            name: format!("E2E Mac {tag}"), colour: "#3F6C8C".into(), glyph: "◆".into(), sort_order: None,
            default_reminders: vec![10], hidden: false,
        }).unwrap();
        let ev = |title: &str| EventInput {
            calendar_id: cal.id.clone(), title: title.into(), description: String::new(), location: String::new(),
            all_day: false, start: "2026-12-14T09:00".into(), end: "2026-12-14T10:00".into(),
            timezone: Some("Europe/London".into()), rrule: None, exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![15],
        };
        let keep = store::create_event(&mut c, ev("E2E created")).unwrap();
        let gone = store::create_event(&mut c, ev("E2E to delete")).unwrap();
        (cal, keep, gone)
    };
    let r = engine.sync_once().await.expect("first round");
    println!("round 1: {r:?}");
    {
        let mut c = d.lock().unwrap();
        store::edit_occurrence(&mut c, &keep.id, None, Scope::All, EventChanges { title: Some("E2E edited".into()), ..Default::default() }).unwrap();
        store::delete_event(&mut c, &gone.id).unwrap();
    }
    let r = engine.sync_once().await.expect("second round");
    println!("round 2: {r:?}");

    let row = pull_row(&http, &url, &token2, "event", &keep.id).await.expect("edited event on server");
    println!("server event: {row}");
    assert_eq!(row["title"], json!("E2E edited"));
    assert_eq!(row["reminders"], json!([{"minutes_before": 15}]));
    let row = pull_row(&http, &url, &token2, "event", &gone.id).await.expect("deleted event on server");
    assert!(!row["deleted_at"].is_null(), "tombstone on server");
    let crow = pull_row(&http, &url, &token2, "calendar", &cal.id).await.unwrap();
    assert!(crow.get("hidden").is_none_or(Value::is_null));

    // The second device changes the event; the Mac pulls it.
    let resp: Value = http.post(format!("{url}/v1/sync/push")).bearer_auth(&token2).json(&json!({"mutations": [{
        "mutation_id": mutation::new_id(), "entity": "event", "id": keep.id, "op": "upsert",
        "base_version": row_version(&http, &url, &token2, &keep.id).await, "fields": {"location": "Pushed by device 2"}
    }]})).send().await.unwrap().json().await.unwrap();
    println!("device 2 push: {resp}");
    let r = engine.sync_once().await.expect("third round");
    println!("round 3: {r:?}");
    let e = store::get_event(&d.lock().unwrap(), &keep.id).unwrap();
    assert_eq!((e.title.as_str(), e.location.as_str()), ("E2E edited", "Pushed by device 2"));

    // Clean up: delete the test calendar (cascades to its events).
    store::delete_calendar(&mut d.lock().unwrap(), &cal.id).unwrap();
    engine.sync_once().await.unwrap();
    assert!(!pull_row(&http, &url, &token2, "calendar", &cal.id).await.unwrap()["deleted_at"].is_null());
    let _ = std::fs::remove_dir_all(dir);
}

async fn row_version(http: &reqwest::Client, url: &str, token: &str, id: &str) -> i64 {
    pull_row(http, url, token, "event", id).await.unwrap()["version"].as_i64().unwrap()
}
