//! Calm Notes — Rust side of the Mac app.
//!
//! Map of the modules:
//! - `db`         opens SQLite (with FTS5) and runs schema migrations
//! - `positions`  fractional position keys (spec §3), tested on the shared vectors
//! - `mutation`   the ONLY writer of synced rows and the outbox (coalesced per row)
//! - `search`     the full-text index behind ⌘K
//! - `store`      the app's operations: sidebar, pages, databases, Trash,
//!                backlinks, templates, the daily note
//! - `assets`     image/file cache named by SHA-256
//! - `bookmark`   link previews, fetched on the Mac (never on the server)
//! - `sync`       pairing, push/pull rounds, asset uploads, the event stream
//! - `commands`   the functions the Svelte UI calls via `invoke()`
//!
//! `run()` opens the database in the app's data folder (on a Mac:
//! ~/Library/Application Support/app.calm.notes/), starts the sync engine and
//! registers `calm-asset://`, the address images are loaded from.
//!
//! Works fully offline: every change is saved locally first and waits in the
//! outbox; pairing with a server is optional.

pub mod assets;
pub mod bookmark;
pub mod commands;
pub mod db;
pub mod error;
pub mod export;
pub mod mutation;
pub mod positions;
pub mod search;
pub mod store;
pub mod sync;

use std::sync::{Arc, Mutex};

use tauri::{Emitter, Manager};

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        // Images in pages: `calm-asset://localhost/<sha256>`. Served from the
        // local cache, fetched from the server first when another device added it.
        .register_asynchronous_uri_scheme_protocol("calm-asset", |ctx, request, responder| {
            let app = ctx.app_handle().clone();
            let sha = request.uri().path().trim_start_matches('/').to_string();
            tauri::async_runtime::spawn(async move {
                let not_found = || tauri::http::Response::builder().status(404).body(Vec::new()).unwrap();
                if !assets::is_sha256(&sha) {
                    return responder.respond(not_found());
                }
                let state = app.state::<commands::AppState>();
                match state.sync.asset_bytes(&sha).await {
                    Ok(Some(bytes)) => {
                        let mime = state.db.lock().map(|c| assets::mime_of(&c, &sha, &bytes)).unwrap_or_else(|_| "application/octet-stream".into());
                        let resp = tauri::http::Response::builder()
                            .header("Content-Type", mime)
                            // Named by their hash: the bytes behind an address never change.
                            .header("Cache-Control", "max-age=31536000, immutable")
                            .body(bytes)
                            .unwrap();
                        responder.respond(resp)
                    }
                    _ => responder.respond(not_found()),
                }
            });
        })
        .setup(|app| {
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            let conn = db::open(&dir.join("calm-notes.sqlite3"))?;
            let db = Arc::new(Mutex::new(conn));
            let handle = app.handle().clone();
            let emit: sync::Emitter = Arc::new(move |name: &str, payload: serde_json::Value| {
                let _ = handle.emit(name, payload);
            });
            let engine = sync::SyncEngine::new(db.clone(), &dir, emit);
            app.manage(commands::AppState { db, sync: engine.clone(), data_dir: dir });
            engine.start();
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commands::sidebar,
            commands::get_page,
            commands::page_blocks_all,
            commands::get_database,
            commands::trash,
            commands::backlinks,
            commands::search,
            commands::recents,
            commands::touch_recent,
            commands::apply_patches,
            commands::create_page,
            commands::create_database,
            commands::delete_page,
            commands::restore_page,
            commands::create_from_template,
            commands::set_template,
            commands::daily_note,
            commands::store_asset,
            commands::fetch_bookmark,
            commands::sync_status,
            commands::sync_now,
            commands::pair,
            commands::unpair,
            commands::reindex,
            commands::data_folder,
            commands::relations_to,
            commands::export_files,
            commands::print_page,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Calm Notes");
}
