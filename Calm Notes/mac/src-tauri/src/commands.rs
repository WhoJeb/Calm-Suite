//! The functions the Svelte UI calls with `invoke()` (see `src/lib/api.ts`).
//!
//! Each one is thin: lock the database, call `store` / `search` / `assets`, and
//! after a write tell the sync engine ("something changed locally"), which
//! pushes 1.5 s later. Errors travel to the UI as `{kind, message}` (error.rs).

use std::path::PathBuf;
use std::sync::Arc;

use chrono::NaiveDate;
use serde_json::Value;
use tauri::State;
use tauri::ipc::{InvokeBody, Request};

use crate::assets::{self, Stored};
use crate::bookmark::{self, Bookmark};
use crate::error::{AppError, AppResult};
use crate::mutation::Patch;
use crate::search::{self, SearchHit};
use crate::export::{self, ExportFile};
use crate::store::{self, Backlink, DatabaseData, IncomingRelation, PageData, RowPatch, Sidebar, TemplateTarget};
use crate::sync::{Db, SyncEngine, SyncStatus};

pub struct AppState {
    pub db: Db,
    pub sync: Arc<SyncEngine>,
    pub data_dir: PathBuf,
}

impl AppState {
    fn conn(&self) -> AppResult<std::sync::MutexGuard<'_, rusqlite::Connection>> {
        self.db.lock().map_err(|_| AppError::Internal("database lock poisoned".into()))
    }

    /// Run a write, then nudge the sync engine.
    fn write<T>(&self, f: impl FnOnce(&mut rusqlite::Connection) -> AppResult<T>) -> AppResult<T> {
        let out = {
            let mut c = self.conn()?;
            f(&mut c)?
        };
        self.sync.local_write();
        Ok(out)
    }
}

// ---- reading ----

#[tauri::command]
pub fn sidebar(state: State<'_, AppState>) -> AppResult<Sidebar> {
    store::sidebar(&*state.conn()?)
}

#[tauri::command]
pub fn get_page(state: State<'_, AppState>, id: String) -> AppResult<PageData> {
    store::get_page(&*state.conn()?, &id)
}

#[tauri::command]
pub fn page_blocks_all(state: State<'_, AppState>, id: String) -> AppResult<Vec<Patch>> {
    store::page_blocks_all(&*state.conn()?, &id)
}

#[tauri::command]
pub fn get_database(state: State<'_, AppState>, id: String) -> AppResult<DatabaseData> {
    store::get_database(&*state.conn()?, &id)
}

/// Relation properties elsewhere that point at this database (reverse columns, rollups).
#[tauri::command]
pub fn relations_to(state: State<'_, AppState>, id: String) -> AppResult<Vec<IncomingRelation>> {
    store::relations_to(&*state.conn()?, &id)
}

#[tauri::command]
pub fn trash(state: State<'_, AppState>) -> AppResult<Vec<Patch>> {
    store::trash(&*state.conn()?)
}

#[tauri::command]
pub fn backlinks(state: State<'_, AppState>, id: String) -> AppResult<Vec<Backlink>> {
    store::backlinks(&*state.conn()?, &id)
}

#[tauri::command]
pub fn search(state: State<'_, AppState>, q: String, limit: Option<usize>) -> AppResult<Vec<SearchHit>> {
    search::search(&*state.conn()?, &q, limit.unwrap_or(20))
}

#[tauri::command]
pub fn recents(state: State<'_, AppState>, limit: Option<usize>) -> AppResult<Vec<Patch>> {
    store::recents(&*state.conn()?, limit.unwrap_or(8))
}

#[tauri::command]
pub fn touch_recent(state: State<'_, AppState>, id: String) -> AppResult<()> {
    store::touch_recent(&*state.conn()?, &id)
}

// ---- writing ----

/// Row patches from the editor or the UI (one transaction).
#[tauri::command]
pub fn apply_patches(state: State<'_, AppState>, patches: Vec<RowPatch>) -> AppResult<usize> {
    state.write(|c| store::apply_patches(c, &patches))
}

#[tauri::command]
pub fn create_page(state: State<'_, AppState>, parent: Option<String>, title: String, icon: Option<String>) -> AppResult<String> {
    state.write(|c| store::create_page(c, parent.as_deref(), &title, icon.as_deref()))
}

#[tauri::command]
pub fn create_database(state: State<'_, AppState>, parent: Option<String>, title: String) -> AppResult<String> {
    state.write(|c| store::create_database(c, parent.as_deref(), &title))
}

#[tauri::command]
pub fn delete_page(state: State<'_, AppState>, id: String) -> AppResult<()> {
    state.write(|c| store::delete_page(c, &id))
}

#[tauri::command]
pub fn restore_page(state: State<'_, AppState>, id: String) -> AppResult<()> {
    state.write(|c| store::restore_page(c, &id))
}

#[tauri::command]
pub fn create_from_template(state: State<'_, AppState>, template: String, target: Option<TemplateTarget>) -> AppResult<String> {
    state.write(|c| store::create_from_template(c, &template, &target.unwrap_or_default()))
}

#[tauri::command]
pub fn set_template(state: State<'_, AppState>, id: String, on: bool) -> AppResult<()> {
    state.write(|c| store::set_template(c, &id, on))
}

/// `day` is the Mac's local date, "YYYY-MM-DD" (the UI knows the zone).
#[tauri::command]
pub fn daily_note(state: State<'_, AppState>, day: String) -> AppResult<String> {
    let d = NaiveDate::parse_from_str(&day, "%Y-%m-%d").map_err(|_| AppError::Invalid(format!("not a date: {day}")))?;
    state.write(|c| store::daily_note(c, d))
}

/// Keep a pasted or dropped file. The bytes arrive as the raw request body
/// (no JSON number arrays for a 10 MB photo); name, type and image size come
/// in headers.
#[tauri::command]
pub fn store_asset(state: State<'_, AppState>, request: Request<'_>) -> AppResult<Stored> {
    let InvokeBody::Raw(bytes) = request.body() else {
        return Err(AppError::Invalid("store_asset wants the file's bytes as the body".into()));
    };
    let header = |k: &str| request.headers().get(k).and_then(|v| v.to_str().ok()).map(str::to_string);
    let filename = header("x-filename").map(|f| decode_header(&f)).unwrap_or_else(|| "file".into());
    let int = |k: &str| header(k).and_then(|v| v.parse::<i64>().ok());
    let out = {
        let mut c = state.conn()?;
        assets::store(&mut c, &state.sync.cache, bytes, &filename, header("x-mime").as_deref(), int("x-width"), int("x-height"))?
    };
    state.sync.local_write();
    Ok(out)
}

/// Undo `encodeURIComponent` (headers can't carry every character).
fn decode_header(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(b) = u8::from_str_radix(&s[i + 1..i + 3], 16) {
                out.push(b);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// A link preview, fetched by this Mac (never the server).
#[tauri::command]
pub async fn fetch_bookmark(url: String) -> AppResult<Bookmark> {
    bookmark::fetch(&url).await
}

// ---- sync ----

#[tauri::command]
pub fn sync_status(state: State<'_, AppState>) -> AppResult<SyncStatus> {
    state.sync.refresh_status(None, None)
}

#[tauri::command]
pub fn sync_now(state: State<'_, AppState>) -> AppResult<()> {
    state.sync.request_now();
    Ok(())
}

#[tauri::command]
pub async fn pair(state: State<'_, AppState>, server_url: String, pairing_code: String) -> AppResult<SyncStatus> {
    let engine = state.sync.clone();
    engine.pair(&server_url, &pairing_code).await
}

#[tauri::command]
pub async fn unpair(state: State<'_, AppState>) -> AppResult<SyncStatus> {
    let engine = state.sync.clone();
    engine.unpair().await
}

/// Rebuild the search index from scratch (Settings → "Rebuild search").
#[tauri::command]
pub fn reindex(state: State<'_, AppState>) -> AppResult<()> {
    search::reindex_all(&*state.conn()?)
}

// ---- export (issue #33) ----

/// Write an export into ~/Downloads (a single file, or a folder of files) and
/// show it in Finder. Returns the path written.
#[tauri::command]
pub fn export_files(state: State<'_, AppState>, name: String, folder: bool, files: Vec<ExportFile>) -> AppResult<String> {
    let into = export::downloads_dir()?;
    let path = export::export(&name, folder, &files, &state.sync.cache, &into)?;
    // `open -R` selects the result in a Finder window; failing to show it isn't an error.
    let _ = std::process::Command::new("open").arg("-R").arg(&path).spawn();
    Ok(path.display().to_string())
}

/// Open the macOS print panel for the window (its "PDF" button saves a PDF).
/// The UI first puts the page's printable HTML in place and hides the rest
/// with print CSS, so only the page is printed.
#[tauri::command]
pub fn print_page(window: tauri::WebviewWindow) -> AppResult<()> {
    window.print().map_err(|e| AppError::Internal(format!("print failed: {e}")))
}

/// For the About line in Settings.
#[tauri::command]
pub fn data_folder(state: State<'_, AppState>) -> AppResult<Value> {
    Ok(Value::String(state.data_dir.display().to_string()))
}

#[cfg(test)]
mod tests {
    #[test]
    fn header_decoding() {
        assert_eq!(super::decode_header("Caf%C3%A9%20menu.png"), "Café menu.png");
        assert_eq!(super::decode_header("100%"), "100%");
    }
}
