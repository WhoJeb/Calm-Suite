//! Calm Calendar — Rust side of the Mac app.
//!
//! Map of the modules:
//! - `db`          opens SQLite and runs schema migrations
//! - `models`      the data shapes (calendars, labels, events, overrides, occurrences)
//! - `event_time`  the time value (date, or wall-clock + zone) and its DST policy
//! - `recurrence`  pure: expands repeat rules into occurrences; rule-text tools
//! - `occurrence`  pure: a series' occurrences with override fields applied
//! - `series_edit` pure: what edit/delete with scope this/following/all means
//! - `mutation`    the ONLY writer of rows and the sync outbox
//! - `store`       the app's operations (reads + writes via `mutation`)
//! - `seed`        sample data on first run (not synced until adopted)
//! - `sync`        sync with calm-server: pairing, push/pull rounds, triggers
//! - `reminders`   when reminders fire; the scheduler behind the notifications
//! - `mac_notify`  macOS notifications that open their event when clicked (.app only)
//! - `tray`        the menu-bar item (today's next events, Open, Sync now, Quit);
//!                 opening one occurrence (`open-occurrence` event)
//! - `ics`         .ics import (parse + map) and export
//! - `trash`       deleted events of the last 30 days; restore-as-new; purge
//! - `undo`        undo/redo of user actions from the mutation journal
//! - `commands`    the functions the Svelte UI calls via `invoke()`
//!
//! Domain words (series, occurrence, override, scope, outbox …) are defined in
//! `Project Calm/GLOSSARY.md`.
//!
//! `run()` starts Tauri: it opens the database in the app's data folder
//! (on a Mac: ~/Library/Application Support/app.calm.calendar/), stores the
//! connection in shared state, starts sync, the reminder scheduler and the
//! menu-bar item, and registers the commands. Closing the window only hides
//! it (reminders keep firing); ⌘Q or the menu-bar item's Quit ends the app.
//! The Dock icon behaves as usual (the app stays a regular app); clicking it
//! shows the hidden window again.

pub mod commands;
pub mod db;
pub mod error;
pub mod event_time;
pub mod ics;
#[cfg(target_os = "macos")]
pub mod mac_notify;
pub mod models;
pub mod mutation;
pub mod occurrence;
pub mod recurrence;
pub mod reminders;
pub mod seed;
pub mod series_edit;
pub mod store;
pub mod sync;
pub mod trash;
pub mod tray;
pub mod undo;

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use tauri::{Emitter, Manager, RunEvent, WindowEvent};

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let app = tauri::Builder::default()
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            let mut conn = db::open(&dir.join("calm-calendar.sqlite3"))?;
            seed::seed_if_empty(&mut conn)?;
            // Deleted events stay in the Trash for 30 days.
            if let Err(e) = trash::empty(&mut conn, false, chrono::Utc::now()) {
                eprintln!("trash: could not purge old deletions: {e}");
            }
            let db = Arc::new(Mutex::new(conn));

            // Reminders: macOS notifications, and the menu-bar item refreshed
            // whenever the schedule is rebuilt. Inside the .app, notifications go
            // through `mac_notify` (UNUserNotificationCenter) and clicking one
            // opens its occurrence; elsewhere through the notification plugin
            // (shown, but a click only brings the app forward at best).
            #[cfg(target_os = "macos")]
            let native = {
                let handle = app.handle().clone();
                mac_notify::init(move |id| {
                    let Some(target) = tray::parse_item_id(id) else { return };
                    let h = handle.clone();
                    let _ = handle.run_on_main_thread(move || tray::open_occurrence(&h, &target));
                })
            };
            #[cfg(not(target_os = "macos"))]
            let native = false;
            let handle = app.handle().clone();
            let asked = Arc::new(AtomicBool::new(false));
            // Through the notification plugin (no click handling).
            let plugin_show = Arc::new(move |title: String, body: String| {
                use tauri_plugin_notification::{NotificationExt, PermissionState};
                let n = handle.notification();
                // Ask once, at the first reminder (macOS shows its own prompt
                // the first time an app posts a notification).
                if !asked.swap(true, Ordering::SeqCst) && !matches!(n.permission_state(), Ok(PermissionState::Granted)) {
                    let _ = n.request_permission();
                }
                if let Err(e) = n.builder().title(title).body(body).show() {
                    eprintln!("reminders: could not show a notification: {e}");
                }
            });
            let notify: reminders::Notifier = Arc::new(move |f: &reminders::Fire| {
                let tz = store::local_zone();
                let now = chrono::Utc::now().with_timezone(&tz).naive_local();
                let (title, body) = reminders::notification_text(f, now);
                #[cfg(target_os = "macos")]
                if native {
                    let target = tray::OpenTarget {
                        event_id: f.event_id.clone(),
                        recurrence_id: f.recurrence_id.clone(),
                        date: f.start.get(..10).unwrap_or_default().to_string(),
                    };
                    let show = plugin_show.clone();
                    let (t, b) = (title.clone(), body.clone());
                    mac_notify::post(&tray::item_id(f.minutes_before, &target), &title, &body, move || show(t.clone(), b.clone()));
                    return;
                }
                let _ = native;
                plugin_show(title, body);
            });
            let handle = app.handle().clone();
            let tray_db = db.clone();
            let on_refresh: reminders::OnRefresh = Arc::new(move || {
                if let Ok(conn) = tray_db.lock() {
                    tray::refresh(&handle, &conn);
                }
            });
            let reminder_engine = reminders::ReminderEngine::new(db.clone(), notify, on_refresh);

            // Sync: a pull that changed rows also rebuilds the reminder schedule.
            let handle = app.handle().clone();
            let poke = reminder_engine.clone();
            let emit: sync::Emitter = Arc::new(move |name: &str, payload: serde_json::Value| {
                if name == "data-changed" {
                    poke.poke();
                }
                let _ = handle.emit(name, payload);
            });
            let engine = sync::SyncEngine::new(db.clone(), &dir, emit);
            engine.start();

            let tray_sync = engine.clone();
            tray::create(app.handle(), move || tray_sync.request_now())?;
            reminder_engine.start();

            app.manage(commands::AppState { db, sync: engine, reminders: reminder_engine, undo: Arc::new(Mutex::new(undo::UndoLog::default())) });
            Ok(())
        })
        // Closing the window hides it, so reminders and the menu-bar item keep
        // working; the app quits from the menu (⌘Q) or the menu-bar item.
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                if window.label() == "main" {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            commands::list_calendars,
            commands::list_labels,
            commands::create_calendar,
            commands::update_calendar,
            commands::delete_calendar,
            commands::toggle_calendar_hidden,
            commands::get_event,
            commands::create_event,
            commands::update_event,
            commands::delete_event,
            commands::get_occurrence,
            commands::edit_occurrence,
            commands::delete_occurrence,
            commands::get_occurrences,
            commands::search_events,
            commands::create_label,
            commands::update_label,
            commands::delete_label,
            commands::get_sync_status,
            commands::pair_device,
            commands::unpair_device,
            commands::set_server_url,
            commands::sync_now,
            commands::undo_last,
            commands::redo_last,
            commands::undo_status,
            commands::list_trash,
            commands::restore_from_trash,
            commands::empty_trash,
            commands::upcoming_reminders,
            commands::pick_ics_file,
            commands::import_ics,
            commands::export_ics,
        ])
        .build(tauri::generate_context!())
        .expect("error while building Calm Calendar");
    app.run(|app, event| {
        // Clicking the Dock icon while the window is hidden brings it back.
        #[cfg(target_os = "macos")]
        if let RunEvent::Reopen { has_visible_windows: false, .. } = event {
            tray::open_main(app);
        }
        let _ = (app, &event);
    });
}
