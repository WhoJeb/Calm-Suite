//! Calm Time — Rust side of the Mac app.
//!
//! Map of the modules:
//! - `db`          opens SQLite and runs schema migrations
//! - `models`      the data shapes (entries, projects, tasks, tags …)
//! - `rules`       pure: the time rules R1–R7 (tested against shared vectors)
//! - `mutation`    the ONLY writer of rows and the sync outbox
//! - `store`       the app's operations (reads + writes via `mutation`)
//! - `sync`        push the outbox / pull changes from the Calm server
//! - `idle`        "were you away?" — reads macOS idle time via CoreGraphics
//! - `tray`        the menu-bar item
//! - `background`  sync loop, 10-second ticker, hotkey and menu-bar clicks
//! - `commands`    the functions the Svelte UI calls via `invoke()`
//!
//! `run()` starts Tauri: it opens the database in the app's data folder
//! (on a Mac: ~/Library/Application Support/app.calm.time/), seeds sample
//! projects on the very first run, creates the menu-bar item, registers
//! ⌃⌥Space, and starts the background work. Closing the window only hides it:
//! Calm Time keeps running in the menu bar until you choose Quit.

pub mod background;
pub mod commands;
pub mod db;
pub mod error;
pub mod idle;
pub mod models;
pub mod mutation;
pub mod rules;
pub mod store;
pub mod sync;
pub mod tray;

use std::sync::{Arc, Mutex};
use tauri::{Manager, WindowEvent};
use tauri_plugin_global_shortcut::{Code, Modifiers, Shortcut, ShortcutState};

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    // ⌃⌥Space ("ctrl+alt+space").
    let hotkey = Shortcut::new(Some(Modifiers::CONTROL | Modifiers::ALT), Code::Space);

    let app = tauri::Builder::default()
        .plugin(tauri_plugin_notification::init())
        .plugin(
            tauri_plugin_global_shortcut::Builder::new()
                .with_shortcuts([hotkey])
                .expect("valid shortcut")
                .with_handler(move |app, shortcut, event| {
                    if shortcut == &hotkey && event.state() == ShortcutState::Pressed {
                        background::hotkey(app);
                    }
                })
                .build(),
        )
        .setup(|app| {
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            let mut conn = db::open(&dir.join("calm-time.sqlite3"))?;
            store::seed_if_empty(&mut conn)?;
            app.manage(commands::AppState {
                db: Arc::new(Mutex::new(conn)),
                sync: Arc::new(background::SyncHandle::new()),
                idle: Mutex::new(commands::IdleState::default()),
                tray: Mutex::new(tray::TrayCache::default()),
                reminded: Mutex::new(None),
            });
            let handle = app.handle().clone();
            tray::create(&handle, background::on_tray_menu)?;
            tray::refresh(&handle);
            background::spawn_sync_loop(handle.clone());
            background::spawn_ticker(handle);
            Ok(())
        })
        // Closing the window keeps the app alive in the menu bar.
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .invoke_handler(tauri::generate_handler![
            commands::get_running,
            commands::list_entries,
            commands::list_recent,
            commands::start_timer,
            commands::stop_timer,
            commands::continue_entry,
            commands::create_entry,
            commands::update_entry,
            commands::delete_entry,
            commands::restore_entry,
            commands::split_entry,
            commands::list_projects,
            commands::create_project,
            commands::update_project,
            commands::delete_project,
            commands::list_tasks,
            commands::create_task,
            commands::update_task,
            commands::delete_task,
            commands::list_clients,
            commands::create_client,
            commands::update_client,
            commands::list_tags,
            commands::create_tag,
            commands::update_tag,
            commands::delete_tag,
            commands::list_favourites,
            commands::create_favourite,
            commands::delete_favourite,
            commands::get_settings,
            commands::update_settings,
            commands::sync_status,
            commands::sync_now,
            commands::pair_device,
            commands::unpair_device,
            commands::get_pending_away,
            commands::resolve_away,
            commands::save_csv,
        ])
        .build(tauri::generate_context!())
        .expect("error while building Calm Time");

    app.run(|app, event| {
        // Clicking the Dock icon while the window is hidden brings it back.
        #[cfg(target_os = "macos")]
        if let tauri::RunEvent::Reopen { .. } = event {
            background::show_window(app);
        }
        let _ = (app, event);
    });
}
