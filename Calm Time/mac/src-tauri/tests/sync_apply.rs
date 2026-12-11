//! Sync without a network: what the app does with push answers and pulled
//! pages (spec §4). The HTTP part is exercised against a real server in
//! `e2e_server.rs` (ignored by default).

use calm_time_lib::models::TimerInput;
use calm_time_lib::mutation::{self, Table};
use calm_time_lib::sync::{self, PullResponse, PushResult};
use calm_time_lib::{db, store};
use rusqlite::Connection;
use serde_json::{Value, json};

fn page(cursor: i64, changes: Value) -> PullResponse {
    serde_json::from_value(json!({ "cursor": cursor, "changes": changes })).unwrap()
}

fn server_entry(id: &str, start: &str, stop: Option<&str>, stopped_by: Option<&str>, version: i64, deleted: Option<&str>) -> Value {
    json!({
        "id": id, "version": version, "change_seq": version, "owner_id": "me",
        "created_at": "2026-12-11T09:00:00.123456+00:00", "updated_at": "2026-12-11T09:31:00Z", "deleted_at": deleted,
        "start_at": start, "stop_at": stop, "timezone": "Australia/Sydney", "description": "From phone",
        "project_id": null, "task_id": null, "tag_ids": [], "billable": false, "rate_cents_snapshot": null,
        "source": "android_timer", "device_id": "phone", "stopped_by": stopped_by
    })
}

fn outbox_len(c: &Connection) -> i64 {
    sync::pending_count(c).unwrap()
}

#[test]
fn push_answers_clear_the_outbox_and_store_server_versions() {
    let mut c = db::open_in_memory().unwrap();
    let e = store::start_timer(&mut c, TimerInput { description: "API".into(), ..Default::default() }, "mac_timer").unwrap();
    let sent = sync::pending(&c, 100).unwrap();
    assert_eq!(sent.len(), 1);
    assert_eq!((sent[0].op.as_str(), sent[0].base_version, sent[0].table.as_str()), ("upsert", 0, "entries"));
    assert_eq!(sent[0].fields["stop_at"], Value::Null, "a new row is sent with ALL its fields");
    assert_eq!(sent[0].fields.as_object().unwrap().len(), 12);

    let mut row = serde_json::to_value(&e.entry).unwrap();
    row["version"] = json!(1);
    row["change_seq"] = json!(41);
    let results = vec![PushResult { mutation_id: sent[0].mutation_id.clone(), status: "applied".into(), error: None, row: Some(row) }];
    let report = sync::apply_push_results(&mut c, &sent, &results).unwrap();
    assert_eq!(report.done, 1);
    assert_eq!(outbox_len(&c), 0);
    let stored = mutation::read_one(&c, Table::Entries, &e.entry.id).unwrap().unwrap();
    assert_eq!(stored["version"], json!(1));

    // The next edit is based on version 1.
    let mut p = mutation::Patch::new();
    p.insert("description".into(), json!("API work"));
    store::update_entry(&mut c, &e.entry.id, p).unwrap();
    let next = sync::pending(&c, 100).unwrap();
    assert_eq!(next[0].base_version, 1);
    assert_eq!(next[0].fields, json!({"description": "API work"}));
}

#[test]
fn rejected_and_duplicate_answers_are_dropped_from_the_outbox() {
    let mut c = db::open_in_memory().unwrap();
    store::seed_if_empty(&mut c).unwrap();
    let sent = sync::pending(&c, 100).unwrap();
    assert_eq!(sent.len(), 6);
    let results: Vec<PushResult> = sent
        .iter()
        .enumerate()
        .map(|(i, m)| PushResult {
            mutation_id: m.mutation_id.clone(),
            status: if i == 0 { "rejected".into() } else { "duplicate".into() },
            error: if i == 0 { Some("nope".into()) } else { None },
            row: None,
        })
        .collect();
    let report = sync::apply_push_results(&mut c, &sent, &results).unwrap();
    assert_eq!(report.rejected.len(), 1);
    assert_eq!(outbox_len(&c), 0);
}

#[test]
fn pulling_a_tombstone_deletes_the_entry_here() {
    let mut c = db::open_in_memory().unwrap();
    let id = "00000000-0000-0000-0000-0000000000e1";
    sync::apply_pull(&mut c, &page(5, json!([{ "table": "entries", "row": server_entry(id, "2026-12-11T08:00:00Z", Some("2026-12-11T09:00:00Z"), None, 1, None) }]))).unwrap();
    assert_eq!(store::list_entries(&c, "2026-12-01", "2026-12-31").unwrap().len(), 1);
    assert_eq!(sync::cursor(&c).unwrap(), 5);

    let changed = sync::apply_pull(&mut c, &page(9, json!([{ "table": "entries",
        "row": server_entry(id, "2026-12-11T08:00:00Z", Some("2026-12-11T09:00:00Z"), None, 2, Some("2026-12-11T10:00:00Z")) }]))).unwrap();
    assert_eq!(changed, 1);
    assert!(store::list_entries(&c, "2026-12-01", "2026-12-31").unwrap().is_empty());
    assert_eq!(sync::cursor(&c).unwrap(), 9);
    assert_eq!(outbox_len(&c), 0, "remote rows never go to the outbox");
}

#[test]
fn pulling_a_conflict_stopped_entry_shows_the_other_device_running() {
    // Our Mac started a timer at 09:00 and pushed it (version 1). The phone
    // started one at 09:30; the server's R1 stopped ours at 09:30.
    let mut c = db::open_in_memory().unwrap();
    let mac = "00000000-0000-0000-0000-00000000000a";
    let phone = "00000000-0000-0000-0000-00000000000b";
    sync::apply_pull(&mut c, &page(1, json!([{ "table": "entries", "row": server_entry(mac, "2026-12-11T09:00:00Z", None, None, 1, None) }]))).unwrap();
    assert_eq!(store::running(&c).unwrap().unwrap().entry.id, mac);

    sync::apply_pull(&mut c, &page(3, json!([
        { "table": "entries", "row": server_entry(mac, "2026-12-11T09:00:00+00:00", Some("2026-12-11T09:30:00.000Z"), Some("conflict"), 2, None) },
        { "table": "entries", "row": server_entry(phone, "2026-12-11T09:30:00Z", None, None, 1, None) },
        { "table": "devices", "row": { "id": "x" } }
    ]))).unwrap();
    let running = store::running(&c).unwrap().unwrap();
    assert_eq!(running.entry.id, phone);
    let ours = mutation::read_one(&c, Table::Entries, mac).unwrap().unwrap();
    assert_eq!(ours["stop_at"], json!("2026-12-11T09:30:00Z"), "times are normalised");
    assert_eq!(ours["stopped_by"], json!("conflict"));
    assert_eq!(outbox_len(&c), 0);
}

#[test]
fn an_unpushed_local_timer_and_a_pulled_one_are_resolved_by_r1_locally() {
    let mut c = db::open_in_memory().unwrap();
    // Local timer starts now (not yet pushed); the server has one that started an hour ago.
    let local = store::start_timer(&mut c, TimerInput::default(), "mac_timer").unwrap();
    let earlier = calm_time_lib::rules::fmt_ts(chrono::Utc::now() - chrono::Duration::hours(1));
    let other = "00000000-0000-0000-0000-0000000000f1";
    sync::apply_pull(&mut c, &page(2, json!([{ "table": "entries", "row": server_entry(other, &earlier, None, None, 1, None) }]))).unwrap();
    assert_eq!(store::running(&c).unwrap().unwrap().entry.id, local.entry.id, "the later start keeps running");
    let theirs = mutation::read_one(&c, Table::Entries, other).unwrap().unwrap();
    assert_eq!(theirs["stopped_by"], json!("conflict"));
    assert_eq!(theirs["stop_at"].as_str(), Some(local.entry.start_at.as_str()));
    // The fix is a local change, so it is pushed too (server's R1 will agree).
    assert_eq!(outbox_len(&c), 2);
}

#[test]
fn pulled_row_keeps_unsent_local_edit_on_top() {
    let mut c = db::open_in_memory().unwrap();
    let id = "00000000-0000-0000-0000-0000000000e2";
    sync::apply_pull(&mut c, &page(1, json!([{ "table": "entries", "row": server_entry(id, "2026-12-11T08:00:00Z", Some("2026-12-11T09:00:00Z"), None, 1, None) }]))).unwrap();
    let mut p = mutation::Patch::new();
    p.insert("description".into(), json!("Mine"));
    store::update_entry(&mut c, id, p).unwrap();
    // Server sends a newer version (someone changed billable) before we pushed.
    let mut row = server_entry(id, "2026-12-11T08:00:00Z", Some("2026-12-11T09:00:00Z"), None, 2, None);
    row["billable"] = json!(true);
    sync::apply_pull(&mut c, &page(2, json!([{ "table": "entries", "row": row }]))).unwrap();
    let e = store::get_entry(&c, id).unwrap();
    assert_eq!((e.description.as_str(), e.billable, e.version), ("Mine", true, 2));
}

#[test]
fn status_reads_local_only_until_paired() {
    let c = db::open_in_memory().unwrap();
    let s = sync::status(&c, false).unwrap();
    assert_eq!((s.mode.as_str(), s.paired), ("local", false));
    assert!(sync::save_pairing(&c, "tower:8484", "t", "dev-1", "Mac (Calm Time)").is_err());
    sync::save_pairing(&c, "http://tower:8484/", "secret", "dev-1", "Mac (Calm Time)").unwrap();
    let s = sync::status(&c, false).unwrap();
    assert_eq!(s.server_url.as_deref(), Some("http://tower:8484"));
    assert!(s.paired);
    assert_eq!(s.device_name.as_deref(), Some("Mac (Calm Time)"));
    assert_eq!(s.mode, "offline", "paired but never synced");
}

#[test]
fn unpairing_goes_local_but_keeps_the_address_and_the_waiting_changes() {
    let mut c = db::open_in_memory().unwrap();
    store::start_timer(&mut c, TimerInput { description: "Waiting".into(), ..Default::default() }, "mac").unwrap();
    let waiting = sync::pending_count(&c).unwrap();
    assert!(waiting > 0);
    sync::save_pairing(&c, "https://tower:8787", "secret", "dev-1", "Mac (Calm Time)").unwrap();
    sync::clear_pairing(&c).unwrap();
    let s = sync::status(&c, false).unwrap();
    assert_eq!((s.mode.as_str(), s.paired, s.device_name.as_deref()), ("local", false, None));
    assert_eq!(s.server_url.as_deref(), Some("https://tower:8787"));
    assert_eq!(sync::config(&c).unwrap(), None);
    assert_eq!(sync::pending_count(&c).unwrap(), waiting);
}
