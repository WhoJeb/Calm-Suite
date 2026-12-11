//! End-to-end: this app's sync client against a REAL running Calm server.
//!
//! Ignored by default (it needs a server). To run it:
//!
//! ```sh
//! # terminal 1 (a throwaway database, so your real data isn't touched)
//! cd calm-server
//! export CALM_DATABASE_URL=sqlite:////tmp/calm-e2e.sqlite3 CALM_PAIRING_CODE=e2e CALM_PORT=8799
//! uv run calm-admin add-device --name e2e --platform mac   # prints a token
//! uv run calm-server
//! # terminal 2
//! cd "Calm Time/mac/src-tauri"
//! CALM_E2E_URL=http://127.0.0.1:8799 CALM_E2E_TOKEN=<token> cargo test --test e2e_server -- --ignored --nocapture
//! ```
//!
//! What it checks (spec §8):
//! 0. First-run sample projects/tags upload without rejections; settings come down.
//! 1. A timer started in the app, after a sync, is what `GET /v1/time/timer` says runs.
//! 2. A timer started over REST (`POST /v1/time/timer/start`) shows up running
//!    in the app after the next sync, and the app's timer is stopped.
//! 3. Another device pushing a later-started running timer: the server's R1
//!    stops the REST one with `stopped_by = "conflict"`, and the app's pull shows that.

use std::sync::{Arc, Mutex};

use calm_time_lib::models::TimerInput;
use calm_time_lib::rules::fmt_ts;
use calm_time_lib::{db, store, sync};
use chrono::{Duration, Utc};
use serde_json::{Value, json};

fn env() -> Option<(String, String)> {
    Some((std::env::var("CALM_E2E_URL").ok()?, std::env::var("CALM_E2E_TOKEN").ok()?))
}

#[tokio::test]
#[ignore = "needs a running Calm server (see the file comment)"]
async fn mac_and_server_agree_on_the_running_timer() {
    let Some((url, token)) = env() else { panic!("set CALM_E2E_URL and CALM_E2E_TOKEN") };
    let http = sync::http_client();
    let mut conn = db::open_in_memory().unwrap();
    // A first run: sample projects and tags, waiting in the outbox.
    assert!(store::seed_if_empty(&mut conn).unwrap());
    sync::set_config(&conn, &url, &token).unwrap();
    let db = Arc::new(Mutex::new(conn));

    // First sync pushes the samples and pulls whatever is there (settings etc.).
    let first = sync::sync_once(&db, &http).await.expect("first sync");
    assert_eq!(first.pushed, 6);
    assert!(first.rejected.is_empty(), "server rejected: {:?}", first.rejected);
    {
        let c = db.lock().unwrap();
        let s = store::get_settings(&c).unwrap();
        assert!(s.version >= 1, "the server's settings row arrived: {s:?}");
        assert!(store::list_projects(&c).unwrap().iter().all(|p| p.project.version >= 1), "projects now carry server versions");
    }

    // 1. Start a timer in the app (20 minutes ago), sync, ask the server.
    let mac = {
        let mut c = db.lock().unwrap();
        let start = fmt_ts(Utc::now() - Duration::minutes(20));
        store::start_timer(&mut c, TimerInput { description: "E2E from the Mac".into(), start_at: Some(start), ..Default::default() }, "mac_timer").unwrap()
    };
    let out = sync::sync_once(&db, &http).await.expect("push the running timer");
    assert!(out.pushed >= 1, "pushed {out:?}");
    assert!(out.rejected.is_empty(), "server rejected: {:?}", out.rejected);
    assert_eq!(sync::pending_count(&db.lock().unwrap()).unwrap(), 0);

    let timer: Value = http.get(format!("{url}/v1/time/timer")).bearer_auth(&token).send().await.unwrap().json().await.unwrap();
    println!("GET /v1/time/timer → {}", timer["running"]["description"]);
    assert_eq!(timer["running"]["id"], json!(mac.entry.id), "server shows the Mac's timer: {timer}");

    // 2. Start one over REST; the app's next pull shows it running and ours stopped.
    let started: Value = http
        .post(format!("{url}/v1/time/timer/start"))
        .bearer_auth(&token)
        .json(&json!({ "description": "E2E from REST" }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let rest_id = started["entry"]["id"].as_str().expect("entry id").to_string();
    assert_eq!(started["stopped"]["id"], json!(mac.entry.id));
    sync::sync_once(&db, &http).await.expect("pull the REST timer");
    {
        let c = db.lock().unwrap();
        let running = store::running(&c).unwrap().expect("something runs");
        assert_eq!(running.entry.id, rest_id);
        assert_eq!(running.entry.description, "E2E from REST");
        let ours = store::get_entry(&c, &mac.entry.id).unwrap();
        assert!(ours.stop_at.is_some());
        println!("after REST start: Mac entry stopped_by={:?}", ours.stopped_by);
    }

    // 3. A "phone" pushes a running timer that started after the REST one.
    let phone_id = calm_time_lib::mutation::new_id();
    let phone_start = fmt_ts(Utc::now() + Duration::seconds(1));
    let push: Value = http
        .post(format!("{url}/v1/time/sync/push"))
        .bearer_auth(&token)
        .json(&json!({ "mutations": [{
            "mutation_id": calm_time_lib::mutation::new_id(), "table": "entries", "row_id": phone_id, "op": "upsert", "base_version": 0,
            "fields": { "start_at": phone_start, "stop_at": null, "timezone": "Australia/Sydney", "description": "E2E from the phone",
                        "project_id": null, "task_id": null, "tag_ids": [], "billable": false, "rate_cents_snapshot": null,
                        "source": "android_timer", "device_id": "phone", "stopped_by": null }
        }]}))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(push["results"][0]["status"], json!("applied"), "{push}");
    sync::sync_once(&db, &http).await.expect("pull the conflict");
    {
        let c = db.lock().unwrap();
        assert_eq!(store::running(&c).unwrap().unwrap().entry.id, phone_id);
        let rest = store::get_entry(&c, &rest_id).unwrap();
        assert_eq!(rest.stopped_by.as_deref(), Some("conflict"));
        assert_eq!(rest.stop_at.as_deref(), Some(phone_start.as_str()));
        println!("REST entry stopped_by=conflict at {phone_start}; phone timer runs");
        assert_eq!(sync::pending_count(&c).unwrap(), 0, "nothing left to push");
    }

    // Tidy up: stop the phone timer from the Mac and push it.
    {
        let mut c = db.lock().unwrap();
        store::stop_timer(&mut c, None, "user").unwrap();
    }
    sync::sync_once(&db, &http).await.unwrap();
    let timer: Value = http.get(format!("{url}/v1/time/timer")).bearer_auth(&token).send().await.unwrap().json().await.unwrap();
    assert!(timer["running"].is_null(), "stopping in the app stops it on the server: {timer}");
}
