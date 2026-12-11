//! The things that happen without the user clicking anything:
//!
//! - **Sync loop** (async task): sync every 30 s, 2 s after a local change
//!   (several quick changes = one sync), and whenever "Sync now" is pressed.
//! - **Ticker** (plain thread, every 10 s): keeps the menu-bar title's
//!   minutes current, watches for idle time, and sends the long-timer reminder.
//! - **Menu-bar clicks** and the **global hotkey** ⌃⌥Space.
//!
//! The UI learns about changes it didn't make through events:
//! `data-changed` (reload), `sync-status`, `idle-away`, `focus-quick-start`.


use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use chrono::Utc;
use tauri::{AppHandle, Emitter, Manager};
use tokio::sync::Notify;

use crate::commands::AppState;
use crate::idle;
use crate::rules::parse_ts;
use crate::store;
use crate::sync::{self, SyncStatus};
use crate::tray;

const SYNC_EVERY: Duration = Duration::from_secs(30);
const DEBOUNCE: Duration = Duration::from_secs(2);
const TICK: Duration = Duration::from_secs(10);

/// Lets the rest of the app poke the sync loop.
pub struct SyncHandle {
    nudge: Notify,
    /// Only one sync at a time (the loop and "Sync now" could overlap).
    gate: tokio::sync::Mutex<()>,
    syncing: AtomicBool,
    http: reqwest::Client,
}

impl SyncHandle {
    pub fn new() -> SyncHandle {
        SyncHandle { nudge: Notify::new(), gate: tokio::sync::Mutex::new(()), syncing: AtomicBool::new(false), http: sync::http_client() }
    }
    pub fn is_syncing(&self) -> bool {
        self.syncing.load(Ordering::Relaxed)
    }
    /// "Something changed locally": sync after a short quiet pause.
    pub fn nudge(&self) {
        self.nudge.notify_one();
    }
}

impl Default for SyncHandle {
    fn default() -> Self {
        Self::new()
    }
}

/// Call after any local change. `tell_ui` = the change didn't come from the
/// window (menu bar, hotkey, idle), so the window should reload.
pub fn changed(app: &AppHandle, tell_ui: bool) {
    tray::refresh(app);
    app.state::<AppState>().sync.nudge();
    if tell_ui {
        let _ = app.emit("data-changed", ());
    }
}

fn current_status(app: &AppHandle) -> Option<SyncStatus> {
    let state = app.state::<AppState>();
    let syncing = state.sync.is_syncing();
    let conn = state.db.lock().ok()?;
    sync::status(&conn, syncing).ok()
}

/// One sync, start to finish, telling the UI as it goes. Never fails: a
/// failure is part of the status ("Offline — 3 changes waiting").
pub async fn run_sync(app: &AppHandle) -> SyncStatus {
    let state = app.state::<AppState>();
    let handle = state.sync.clone();
    let db = state.db.clone();
    let _one_at_a_time = handle.gate.lock().await;
    let configured = db.lock().ok().and_then(|c| sync::config(&c).ok().flatten()).is_some();
    if configured {
        handle.syncing.store(true, Ordering::Relaxed);
        if let Some(s) = current_status(app) {
            let _ = app.emit("sync-status", s);
        }
        match sync::sync_once(&db, &handle.http).await {
            Ok(outcome) if outcome.pulled_changes > 0 => {
                tray::refresh(app);
                let _ = app.emit("data-changed", ());
            }
            Ok(_) => {}
            Err(e) => eprintln!("sync: {e}"),
        }
        handle.syncing.store(false, Ordering::Relaxed);
    }
    let status = current_status(app).unwrap_or(SyncStatus {
        mode: "offline".into(),
        last_synced_at: None,
        pending: 0,
        error: Some("couldn't read the sync state".into()),
        rejected: None,
        server_url: None,
        paired: false,
        device_name: None,
    });
    let _ = app.emit("sync-status", status.clone());
    status
}

/// Start the sync loop (runs for the life of the app).
pub fn spawn_sync_loop(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        let handle = app.state::<AppState>().sync.clone();
        loop {
            run_sync(&app).await;
            tokio::select! {
                _ = tokio::time::sleep(SYNC_EVERY) => {}
                _ = handle.nudge.notified() => {
                    // Wait until there's been DEBOUNCE of quiet.
                    loop {
                        tokio::select! {
                            _ = tokio::time::sleep(DEBOUNCE) => break,
                            _ = handle.nudge.notified() => continue,
                        }
                    }
                }
            }
        }
    });
}

/// Show and focus the main window.
pub fn show_window(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

/// ⌃⌥Space: stop the running timer, or open the window ready to type.
pub fn hotkey(app: &AppHandle) {
    let state = app.state::<AppState>();
    let stopped = state.db.lock().ok().and_then(|mut c| store::stop_timer(&mut c, None, "user").ok()).flatten();
    if stopped.is_some() {
        changed(app, true);
    } else {
        show_window(app);
        let _ = app.emit("focus-quick-start", ());
    }
}

/// A click in the menu-bar menu.
pub fn on_tray_menu(app: &AppHandle, id: &str) {
    match id {
        "open" => show_window(app),
        "quit" => app.exit(0),
        "stop" => {
            let state = app.state::<AppState>();
            if let Ok(mut c) = state.db.lock() {
                let _ = store::stop_timer(&mut c, None, "user").map_err(|e| eprintln!("stop: {e}"));
            }
            changed(app, true);
        }
        _ => {
            // "start_last" = the most recent; "recent:N" = the N-th recent.
            let n = if id == "start_last" { Some(0) } else { id.strip_prefix("recent:").and_then(|n| n.parse::<usize>().ok()) };
            let Some(n) = n else { return };
            let state = app.state::<AppState>();
            if let Ok(mut c) = state.db.lock() {
                let started = store::recent(&c).and_then(|list| {
                    let Some(r) = list.into_iter().nth(n) else { return Ok(None) };
                    let input = crate::models::TimerInput {
                        description: r.description,
                        project_id: r.project_id,
                        task_id: r.task_id,
                        tag_ids: r.tag_ids,
                        billable: Some(r.billable),
                        start_at: None,
                    };
                    store::start_timer(&mut c, input, "mac_timer").map(Some)
                });
                if let Err(e) = started {
                    eprintln!("start from menu: {e}");
                }
            }
            changed(app, true);
        }
    }
}

/// The 10-second ticker thread.
pub fn spawn_ticker(app: AppHandle) {
    std::thread::spawn(move || {
        loop {
            tray::refresh(&app);
            tick_idle_and_reminder(&app);
            std::thread::sleep(TICK);
        }
    });
}

fn tick_idle_and_reminder(app: &AppHandle) {
    let state = app.state::<AppState>();
    let (running, settings) = {
        let Ok(c) = state.db.lock() else { return };
        let (Ok(r), Ok(s)) = (store::running(&c), store::get_settings(&c)) else { return };
        (r, s)
    };

    // Idle: only for timers started on this Mac (or by Ada for this Mac).
    let watching = running
        .as_ref()
        .filter(|e| matches!(e.entry.source.as_str(), "mac_timer" | "ada"))
        .and_then(|e| parse_ts(&e.entry.start_at).ok().map(|s| (e.entry.id.clone(), s)));
    let away = {
        let Ok(mut idle_state) = state.idle.lock() else { return };
        let w = watching.as_ref().map(|(id, s)| (id.as_str(), *s));
        let away = idle_state.tracker.observe(Utc::now(), idle::seconds_since_last_input(), settings.idle_minutes, w);
        if let Some(a) = &away {
            idle_state.pending = Some(a.clone());
        }
        away
    };
    if let Some(a) = away {
        show_window(app);
        let _ = app.emit("idle-away", a);
    }

    // Long-timer reminder, once per entry.
    if let Some(e) = &running {
        let limit = settings.long_timer_hours * 3600;
        if limit > 0 && e.duration_seconds >= limit {
            let Ok(mut reminded) = state.reminded.lock() else { return };
            if reminded.as_deref() != Some(e.entry.id.as_str()) {
                *reminded = Some(e.entry.id.clone());
                use tauri_plugin_notification::NotificationExt;
                let what = if e.entry.description.is_empty() { "A timer".to_string() } else { format!("\u{201C}{}\u{201D}", e.entry.description) };
                let _ = app
                    .notification()
                    .builder()
                    .title("Calm Time")
                    .body(format!("{what} has been running for {}.", tray::hmm(e.duration_seconds)))
                    .show()
                    .map_err(|err| eprintln!("notification: {err}"));
            }
        }
    }
}
