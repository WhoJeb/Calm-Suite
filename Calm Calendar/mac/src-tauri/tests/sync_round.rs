//! Sync rounds against a fake calm-server (tests/support/fake_server.rs):
//! wire mapping, push statuses, pull + rebase, the first-sync seed rule.

mod support;

use std::sync::{Arc, Mutex};

use calm_calendar_lib::models::*;
use calm_calendar_lib::mutation::{self, Table};
use calm_calendar_lib::sync::{self, Client, Db, SyncError, SyncEngine, SyncState, run_round, settings};
use calm_calendar_lib::{db, seed, store};
use rusqlite::Connection;
use serde_json::{Value, json};
use support::fake_server::FakeServer;

fn new_db() -> Db {
    Arc::new(Mutex::new(db::open_in_memory().unwrap()))
}

fn seeded_db() -> Db {
    let d = new_db();
    seed::seed(&mut d.lock().unwrap(), chrono::NaiveDate::from_ymd_opt(2026, 12, 9).unwrap(), "Europe/London").unwrap();
    d
}

fn conn(d: &Db) -> std::sync::MutexGuard<'_, Connection> {
    d.lock().unwrap()
}

fn outbox_len(d: &Db) -> i64 {
    mutation::outbox_len(&conn(d)).unwrap()
}

fn cal_input(name: &str) -> CalendarInput {
    CalendarInput { name: name.into(), colour: "#333333".into(), glyph: "●".into(), sort_order: None, default_reminders: vec![10], hidden: false }
}

fn event_input(cal: &str, title: &str) -> EventInput {
    EventInput {
        calendar_id: cal.into(), title: title.into(), description: String::new(), location: String::new(), all_day: false,
        start: "2026-12-14T09:00".into(), end: "2026-12-14T10:00".into(), timezone: Some("Europe/London".into()),
        rrule: None, exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![15],
    }
}

fn uuid() -> String {
    mutation::new_id()
}

fn upsert(entity: &str, id: &str, base: i64, fields: Value) -> Value {
    json!({"mutation_id": uuid(), "entity": entity, "id": id, "op": "upsert", "base_version": base, "fields": fields})
}

fn delete(entity: &str, id: &str, base: i64) -> Value {
    json!({"mutation_id": uuid(), "entity": entity, "id": id, "op": "delete", "base_version": base})
}

fn wire_calendar(name: &str) -> Value {
    json!({"name": name, "colour": "#112233", "glyph": "■", "sort_order": 0, "default_reminders": [{"minutes_before": 30}]})
}

/// A paired client: settings as `pair` leaves them, plus a token.
async fn paired(server: &FakeServer, d: &Db) -> Client {
    let token = server.register();
    settings::begin_server(&conn(d), &server.url).unwrap();
    Client::new(&server.url, Some(token))
}

#[tokio::test]
async fn first_sync_to_an_empty_server_uploads_the_samples() {
    let server = FakeServer::start("code").await;
    let d = seeded_db();
    let client = paired(&server, &d).await;
    let report = run_round(&d, &client).await.unwrap();
    assert!(report.first_sync);
    assert_eq!(report.seed_rows, 13, "3 calendars + 3 labels + 7 events adopted");
    let inner = server.inner.lock().unwrap();
    assert_eq!((inner.live("calendar").len(), inner.live("label").len(), inner.live("event").len()), (3, 3, 7));
    let personal = inner.live("calendar").into_iter().find(|r| r.fields["name"] == json!("Personal")).unwrap();
    assert!(!personal.fields.contains_key("hidden"), "show/hide stays on the Mac");
    assert_eq!(personal.fields["default_reminders"], json!([{"minutes_before": 10}]));
    drop(inner);
    assert_eq!(outbox_len(&d), 0);
    let seeded: i64 = conn(&d).query_row("SELECT COUNT(*) FROM events WHERE seeded = 1", [], |r| r.get(0)).unwrap();
    assert_eq!(seeded, 0);
    // A second round has nothing to do.
    let again = run_round(&d, &client).await.unwrap();
    assert_eq!((again.pushed, again.pulled_changed, again.first_sync), (0, 0, false));
}

#[tokio::test]
async fn first_sync_with_existing_calendars_drops_untouched_samples() {
    let server = FakeServer::start("code").await;
    let theirs = uuid();
    server.push_as("phone", &[upsert("calendar", &theirs, 0, wire_calendar("From phone"))]);
    let d = seeded_db();
    // The user edited one sample event and created their own calendar before pairing.
    let (mine, edited) = {
        let mut c = conn(&d);
        let mine = store::create_calendar(&mut c, cal_input("Mine")).unwrap();
        let yoga: Event = mutation::read_typed(&c, Table::Events, "title = 'Yoga'", &[]).unwrap().pop().unwrap();
        store::edit_occurrence(&mut c, &yoga.id, None, Scope::All, EventChanges { location: Some("Park".into()), ..Default::default() }).unwrap();
        (mine, yoga)
    };
    let client = paired(&server, &d).await;
    let report = run_round(&d, &client).await.unwrap();
    assert!(report.first_sync && report.data_changed());

    let c = conn(&d);
    let names: Vec<String> = store::list_calendars(&c).unwrap().into_iter().map(|c| c.name).collect();
    assert!(names.contains(&"From phone".to_string()) && names.contains(&"Mine".to_string()));
    assert!(names.contains(&"Health".to_string()), "the calendar of an edited sample event was adopted");
    assert!(!names.contains(&"Work".to_string()), "untouched samples are gone");
    assert!(store::list_labels(&c).unwrap().is_empty());
    assert_eq!(store::get_event(&c, &edited.id).unwrap().location, "Park");
    let phone_cal = store::get_calendar(&c, &theirs).unwrap();
    assert_eq!((phone_cal.default_reminders.clone(), phone_cal.version), (vec![30], 1));
    drop(c);
    let inner = server.inner.lock().unwrap();
    assert!(inner.get("calendar", &mine.id).is_some());
    assert!(inner.get("event", &edited.id).is_some());
    assert_eq!(inner.live("calendar").len(), 3, "phone + Mine + adopted Health");
    assert_eq!(inner.live("event").len(), 1);
}

#[tokio::test]
async fn local_create_edit_delete_reach_the_server() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    let (cal, ev) = {
        let mut c = conn(&d);
        let cal = store::create_calendar(&mut c, cal_input("Work")).unwrap();
        let mut all_day = event_input(&cal.id, "Holiday");
        all_day.all_day = true;
        all_day.start = "2026-12-24".into();
        all_day.end = "2026-12-27".into();
        all_day.reminders = vec![900];
        store::create_event(&mut c, all_day).unwrap();
        let ev = store::create_event(&mut c, event_input(&cal.id, "Standup")).unwrap();
        (cal, ev)
    };
    run_round(&d, &client).await.unwrap();
    {
        let inner = server.inner.lock().unwrap();
        let holiday = inner.live("event").into_iter().find(|r| r.fields["title"] == json!("Holiday")).unwrap();
        assert_eq!(holiday.fields["reminders"], json!([{"days_before": 1, "at": "09:00"}]));
        assert_eq!(holiday.fields["timezone"], Value::Null);
        assert_eq!(inner.get("event", &ev.id).unwrap().fields["start"], json!("2026-12-14T09:00:00"));
    }
    {
        let mut c = conn(&d);
        store::edit_occurrence(&mut c, &ev.id, None, Scope::All, EventChanges { title: Some("Daily standup".into()), ..Default::default() }).unwrap();
        store::toggle_calendar_hidden(&mut c, &cal.id).unwrap();
    }
    run_round(&d, &client).await.unwrap();
    {
        let inner = server.inner.lock().unwrap();
        let row = inner.get("event", &ev.id).unwrap();
        assert_eq!((row.fields["title"].clone(), row.version), (json!("Daily standup"), 2));
        let last_push = inner.pushes.last().unwrap();
        assert_eq!(last_push.len(), 1, "hiding a calendar is not sent");
        assert_eq!(last_push[0]["fields"], json!({"title": "Daily standup"}), "only changed fields");
        assert_eq!(last_push[0]["base_version"], json!(1));
    }
    assert!(store::list_calendars(&conn(&d)).unwrap()[0].hidden, "still hidden after the pull");
    store::delete_calendar(&mut conn(&d), &cal.id).unwrap();
    run_round(&d, &client).await.unwrap();
    let inner = server.inner.lock().unwrap();
    assert!(inner.get("calendar", &cal.id).unwrap().deleted);
    assert!(inner.get("event", &ev.id).unwrap().deleted, "cascade is sent as its own deletes");
    assert!(inner.live("event").is_empty());
}

#[tokio::test]
async fn remote_changes_arrive_and_rebase_keeps_pending_local_fields() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    let ev = {
        let mut c = conn(&d);
        let cal = store::create_calendar(&mut c, cal_input("Work")).unwrap();
        store::create_event(&mut c, event_input(&cal.id, "Standup")).unwrap()
    };
    run_round(&d, &client).await.unwrap();

    // Phone changes the location and the title; this Mac (offline) changes the title.
    server.push_as("phone", &[upsert("event", &ev.id, 1, json!({"location": "Room 4", "title": "Phone title"}))]);
    store::edit_occurrence(&mut conn(&d), &ev.id, None, Scope::All, EventChanges { title: Some("Mac title".into()), ..Default::default() }).unwrap();

    // Pull only (as the first half of a round would see it): rebase.
    {
        let rows: Vec<mutation::RemoteRow> = {
            let inner = server.inner.lock().unwrap();
            let r = inner.get("event", &ev.id).unwrap();
            vec![sync::wire::row_from_wire("event", &json!({
                "id": r.id, "version": r.version, "deleted_at": null,
                "calendar_id": r.fields["calendar_id"], "title": r.fields["title"], "location": r.fields["location"],
                "description": "", "all_day": false, "start": r.fields["start"], "end": r.fields["end"],
                "timezone": r.fields["timezone"], "rrule": null, "exdates": [], "label_ids": [], "attendees": [],
                "reminders": r.fields["reminders"],
            })).unwrap()]
        };
        let mut c = conn(&d);
        mutation::apply_remote_rows(&mut c, &rows, |_| Ok(())).unwrap();
        let e = store::get_event(&c, &ev.id).unwrap();
        assert_eq!((e.title.as_str(), e.location.as_str(), e.version), ("Mac title", "Room 4", 2), "server row + pending field");
        assert_eq!(mutation::outbox_len(&c).unwrap(), 1, "the pending change is still queued");
    }

    let report = run_round(&d, &client).await.unwrap();
    assert_eq!(report.merged, 1, "the server saw both titles");
    let e = store::get_event(&conn(&d), &ev.id).unwrap();
    assert_eq!((e.title.as_str(), e.location.as_str()), ("Mac title", "Room 4"));
    let inner = server.inner.lock().unwrap();
    assert_eq!(inner.get("event", &ev.id).unwrap().fields["title"], json!("Mac title"));
    assert_eq!(e.version, inner.get("event", &ev.id).unwrap().version, "local version follows the server");
}

#[tokio::test]
async fn a_server_tombstone_wins_over_a_pending_edit() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    let ev = {
        let mut c = conn(&d);
        let cal = store::create_calendar(&mut c, cal_input("Work")).unwrap();
        store::create_event(&mut c, event_input(&cal.id, "Standup")).unwrap()
    };
    run_round(&d, &client).await.unwrap();
    server.push_as("phone", &[delete("event", &ev.id, 1)]);
    store::edit_occurrence(&mut conn(&d), &ev.id, None, Scope::All, EventChanges { title: Some("Mine".into()), ..Default::default() }).unwrap();
    let report = run_round(&d, &client).await.unwrap();
    assert_eq!(report.ignored_deleted, 1);
    assert_eq!(store::get_event(&conn(&d), &ev.id).unwrap_err().kind(), "not_found");
    assert_eq!(outbox_len(&d), 0);
}

#[tokio::test]
async fn new_rows_from_another_device_appear_even_before_their_calendar() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    run_round(&d, &client).await.unwrap();
    let (cal, ev, ov) = (uuid(), uuid(), uuid());
    // The calendar is changed after the event, so it comes later in change order.
    server.push_as("phone", &[
        upsert("calendar", &cal, 0, wire_calendar("Phone")),
        upsert("event", &ev, 0, json!({"calendar_id": cal, "title": "Weekly", "all_day": false, "start": "2026-12-14T09:00:00",
            "end": "2026-12-14T10:00:00", "timezone": "Europe/London", "rrule": "FREQ=WEEKLY", "exdates": [],
            "label_ids": [], "attendees": [], "reminders": []})),
        upsert("override", &ov, 0, json!({"event_id": ev, "recurrence_id": "2026-12-21T09:00:00", "cancelled": false,
            "title": "Moved", "start": null, "end": null, "reminders": null})),
        upsert("calendar", &cal, 1, json!({"name": "Phone (renamed)"})),
    ]);
    let report = run_round(&d, &client).await.unwrap();
    assert!(report.data_changed());
    let c = conn(&d);
    assert_eq!(store::get_calendar(&c, &cal).unwrap().name, "Phone (renamed)");
    let occ = store::get_occurrences(&c, "2026-12-14", "2026-12-28", "Europe/London").unwrap();
    let titles: Vec<&str> = occ.iter().map(|o| o.title.as_str()).collect();
    assert_eq!(titles, vec!["Weekly", "Moved"]);
    assert_eq!(mutation::outbox_len(&c).unwrap(), 0, "remote rows are not echoed back");
    let fk: i64 = c.query_row("SELECT COUNT(*) FROM pragma_foreign_key_check", [], |r| r.get(0)).unwrap();
    assert_eq!(fk, 0);
    let fk_on: i64 = c.query_row("PRAGMA foreign_keys", [], |r| r.get(0)).unwrap();
    assert_eq!(fk_on, 1, "foreign keys are back on");
}

#[tokio::test]
async fn pull_pages_until_has_more_is_false() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    let muts: Vec<Value> = (0..620).map(|i| upsert("label", &uuid(), 0, json!({"name": format!("L{i}"), "colour": "#123"}))).collect();
    server.push_as("phone", &muts);
    let report = run_round(&d, &client).await.unwrap();
    assert_eq!(report.pulled_changed, 620);
    let c = conn(&d);
    assert_eq!(store::list_labels(&c).unwrap().len(), 620);
    assert_eq!(settings::get(&c, settings::CURSOR).unwrap().as_deref(), Some("620"));
}

#[tokio::test]
async fn push_statuses_and_failures() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    run_round(&d, &client).await.unwrap();
    {
        let mut c = conn(&d);
        store::create_label(&mut c, "A", "#111").unwrap();
        store::create_label(&mut c, "B", "#222").unwrap();
    }
    // A 500 keeps the outbox.
    server.inner.lock().unwrap().fail_next_push = Some(500);
    let e = run_round(&d, &client).await.unwrap_err();
    assert!(matches!(e, SyncError::Server { status: 500, .. }), "{e:?}");
    assert_eq!(outbox_len(&d), 2);
    // `rejected` and `duplicate` both leave the outbox.
    server.inner.lock().unwrap().force_status = vec!["duplicate".into(), "rejected".into()];
    let report = run_round(&d, &client).await.unwrap();
    assert_eq!((report.pushed, report.rejected), (2, 1));
    assert_eq!(outbox_len(&d), 0);
    // Unknown token.
    let bad = Client::new(&server.url, Some("nope".into()));
    assert!(matches!(run_round(&d, &bad).await.unwrap_err(), SyncError::Unauthorized(_)));
    // Nobody listening: a network error, outbox kept.
    store::create_label(&mut conn(&d), "C", "#333").unwrap();
    let gone = Client::new("http://127.0.0.1:9", Some("t".into()));
    assert!(run_round(&d, &gone).await.unwrap_err().is_network());
    assert_eq!(outbox_len(&d), 1);
}

#[tokio::test]
async fn old_snapshot_outbox_rows_are_rebuilt_on_first_sync() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let cal = store::create_calendar(&mut conn(&d), cal_input("Old")).unwrap();
    {
        // What a version-1 database left behind: full snapshots, several per row.
        let c = conn(&d);
        c.execute("DELETE FROM outbox", []).unwrap();
        for (op, base) in [("insert", 0), ("update", 1), ("update", 2)] {
            let snap = json!({"id": cal.id, "name": "Old", "colour": "#333333", "glyph": "●", "sort_order": 0,
                              "default_reminders": [10], "hidden": false, "version": base + 1, "created_at": "x", "updated_at": "x", "deleted_at": null});
            c.execute(r#"INSERT INTO outbox (mutation_id, "table", row_id, op, payload, base_version, created_at) VALUES (?1, 'calendars', ?2, ?3, ?4, ?5, 'x')"#,
                      rusqlite::params![uuid(), cal.id, op, snap.to_string(), base]).unwrap();
        }
    }
    let client = paired(&server, &d).await;
    run_round(&d, &client).await.unwrap();
    let inner = server.inner.lock().unwrap();
    assert_eq!(inner.pushes.concat().len(), 1, "one clean insert instead of three snapshots");
    let row = inner.get("calendar", &cal.id).unwrap();
    assert!(!row.fields.contains_key("id") && !row.fields.contains_key("version"));
    assert_eq!(row.fields["name"], json!("Old"));
}

#[tokio::test]
async fn two_overrides_for_one_occurrence_keep_the_smaller_id() {
    let server = FakeServer::start("code").await;
    let d = new_db();
    let client = paired(&server, &d).await;
    let ev = {
        let mut c = conn(&d);
        let cal = store::create_calendar(&mut c, cal_input("Work")).unwrap();
        let mut i = event_input(&cal.id, "Weekly");
        i.rrule = Some("FREQ=WEEKLY".into());
        store::create_event(&mut c, i).unwrap()
    };
    run_round(&d, &client).await.unwrap();
    store::edit_occurrence(&mut conn(&d), &ev.id, Some("2026-12-21T09:00:00"), Scope::This, EventChanges { title: Some("Mac".into()), ..Default::default() }).unwrap();
    let phone_ov = "00000000-0000-4000-8000-000000000000"; // sorts first
    server.push_as("phone", &[upsert("override", phone_ov, 0, json!({"event_id": ev.id, "recurrence_id": "2026-12-21T09:00:00", "cancelled": false, "title": "Phone"}))]);
    run_round(&d, &client).await.unwrap();
    run_round(&d, &client).await.unwrap();
    let inner = server.inner.lock().unwrap();
    let live: Vec<&str> = inner.live("override").iter().map(|r| r.id.as_str()).collect();
    assert_eq!(live, vec![phone_ov]);
    drop(inner);
    let d2 = store::get_occurrence(&conn(&d), &ev.id, Some("2026-12-21T09:00:00")).unwrap();
    assert_eq!(d2.title, "Phone");
}

#[tokio::test]
async fn the_engine_pairs_syncs_and_reports() {
    let server = FakeServer::start("PAIR-ME").await;
    let d = seeded_db();
    let dir = std::env::temp_dir().join(format!("calm-engine-test-{}", uuid()));
    let events: Arc<Mutex<Vec<(String, Value)>>> = Arc::default();
    let sink = events.clone();
    let engine = SyncEngine::new(d.clone(), &dir, Arc::new(move |n: &str, v: Value| sink.lock().unwrap().push((n.to_string(), v))));
    assert_eq!(engine.status().state, SyncState::Unpaired);
    assert_eq!(engine.status().server_url, "http://127.0.0.1:8787");
    assert!(engine.sync_once().await.is_ok(), "unpaired: nothing to do, no error");

    let err = engine.pair(&server.url, "wrong").await.unwrap_err();
    assert_eq!(err.kind(), "invalid");
    assert!(!engine.is_paired());

    let st = engine.pair(&server.url, "PAIR-ME").await.unwrap();
    assert!(st.paired && st.device_id.is_some());
    assert_eq!(st.state, SyncState::Idle);
    let report = engine.sync_once().await.unwrap();
    assert_eq!(report.seed_rows, 13);
    let st = engine.status();
    assert_eq!((st.state, st.pending_count), (SyncState::Idle, 0));
    assert!(st.last_synced_at.is_some());
    let names: Vec<String> = events.lock().unwrap().iter().map(|e| e.0.clone()).collect();
    assert!(names.contains(&"sync-status".to_string()) && names.contains(&"data-changed".to_string()));
    let syncing = events.lock().unwrap().iter().any(|(n, v)| n == "sync-status" && v["state"] == json!("syncing"));
    assert!(syncing);

    // Changing the server while paired is refused; unpair keeps the data.
    assert!(engine.set_server_url("http://elsewhere").is_err());
    let st = engine.unpair().await.unwrap();
    assert_eq!((st.state, st.paired), (SyncState::Unpaired, false));
    assert_eq!(store::list_calendars(&conn(&d)).unwrap().len(), 3);

    // A revoked token unpairs the Mac.
    engine.pair(&server.url, "PAIR-ME").await.unwrap();
    server.inner.lock().unwrap().tokens.clear();
    assert!(matches!(engine.sync_once().await.unwrap_err(), SyncError::Unauthorized(_)));
    assert_eq!(engine.status().state, SyncState::Unpaired);
    assert!(engine.status().message.unwrap().contains("Pair this Mac again"));
    let _ = std::fs::remove_dir_all(dir);
}

/// A Mac paired with the fake server through the engine (in a temp dir).
async fn paired_engine(server: &FakeServer) -> (Arc<SyncEngine>, Db, std::path::PathBuf) {
    let d = seeded_db();
    let dir = std::env::temp_dir().join(format!("calm-unpair-test-{}", uuid()));
    let engine = SyncEngine::new(d.clone(), &dir, Arc::new(|_: &str, _: Value| {}));
    engine.pair(&server.url, "PAIR-ME").await.unwrap();
    (engine, d, dir)
}

fn assert_forgotten(engine: &SyncEngine, d: &Db, dir: &std::path::Path) {
    let st = engine.status();
    assert_eq!((st.state, st.paired, st.device_id.as_deref()), (SyncState::Unpaired, false, None));
    assert!(!engine.is_paired());
    assert!(!dir.join("sync-token").exists(), "token file removed");
    assert_eq!(settings::get(&conn(d), settings::DEVICE_ID).unwrap(), None);
}

#[tokio::test]
async fn unpair_revokes_this_mac_on_the_server() {
    let server = FakeServer::start("PAIR-ME").await;
    let (engine, d, dir) = paired_engine(&server).await;
    let device_id = engine.status().device_id.unwrap();
    let st = engine.unpair().await.unwrap();
    assert_eq!(st.message, None);
    assert_forgotten(&engine, &d, &dir);
    let inner = server.inner.lock().unwrap();
    assert_eq!(inner.revoked, vec![device_id.clone()]);
    assert!(!inner.tokens.values().any(|dev| *dev == device_id), "the token no longer works");
    drop(inner);
    let _ = std::fs::remove_dir_all(dir);
}

#[tokio::test]
async fn unpair_with_an_already_revoked_token_just_forgets_it() {
    let server = FakeServer::start("PAIR-ME").await;
    let (engine, d, dir) = paired_engine(&server).await;
    server.inner.lock().unwrap().tokens.clear(); // revoked from another device: 401
    let st = engine.unpair().await.unwrap();
    assert_eq!(st.message, None, "nothing left to revoke");
    assert_forgotten(&engine, &d, &dir);
    assert!(server.inner.lock().unwrap().revoked.is_empty());
    let _ = std::fs::remove_dir_all(dir);
}

#[tokio::test]
async fn unpair_while_the_server_is_unreachable_still_unpairs() {
    let server = FakeServer::start("PAIR-ME").await;
    let (engine, d, dir) = paired_engine(&server).await;
    // Point this Mac at a port nobody listens on.
    let dead = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let dead_url = format!("http://{}", dead.local_addr().unwrap());
    drop(dead);
    settings::set(&conn(&d), settings::SERVER_URL, &dead_url).unwrap();
    let started = std::time::Instant::now();
    let st = engine.unpair().await.unwrap();
    assert!(started.elapsed() <= sync::REVOKE_TIMEOUT + std::time::Duration::from_secs(1));
    assert_eq!(st.message.as_deref(), Some(sync::UNPAIRED_OFFLINE));
    assert!(st.message.unwrap().contains("revoke it later on the server"));
    assert_forgotten(&engine, &d, &dir);
    assert!(server.inner.lock().unwrap().revoked.is_empty());
    let _ = std::fs::remove_dir_all(dir);
}

#[tokio::test]
async fn unpair_when_the_server_refuses_the_revoke_still_unpairs() {
    let server = FakeServer::start("PAIR-ME").await;
    let (engine, d, dir) = paired_engine(&server).await;
    // A device may only revoke itself: a wrong id gets 403.
    settings::set(&conn(&d), settings::DEVICE_ID, "someone-else").unwrap();
    let st = engine.unpair().await.unwrap();
    let msg = st.message.clone().unwrap();
    assert!(msg.starts_with("Unpaired on this Mac; the server could not revoke it"), "{msg}");
    assert_forgotten(&engine, &d, &dir);
    assert!(server.inner.lock().unwrap().revoked.is_empty());
    let _ = std::fs::remove_dir_all(dir);
}
