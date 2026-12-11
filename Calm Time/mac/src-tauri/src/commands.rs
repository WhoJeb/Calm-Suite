//! Tauri commands: the functions the Svelte frontend can call with `invoke()`.
//!
//! Each one is deliberately thin: it hands the matching `store` function to a
//! blocking worker thread (so SQLite never blocks the UI thread), with the
//! database connection locked for the duration. Tauri turns camelCase
//! arguments in JavaScript (`entryId`) into snake_case here. Errors arrive in
//! JavaScript as `{ kind, message }` (see `error.rs`).
//!
//! Commands that change data call [`background::changed`] afterwards: it
//! updates the menu-bar item and schedules a sync 2 s later.

use std::sync::{Arc, Mutex};

use rusqlite::Connection;
use tauri::{AppHandle, Manager, State};

use crate::background;
use crate::error::{AppError, AppResult};
use crate::idle::{Away, IdleTracker};
use crate::models::*;
use crate::mutation::Patch;
use crate::store;
use crate::sync::{self, SyncStatus};
use crate::tray::TrayCache;

/// Shared app state.
pub struct AppState {
    /// One SQLite connection behind a lock.
    pub db: Arc<Mutex<Connection>>,
    pub sync: Arc<background::SyncHandle>,
    pub idle: Mutex<IdleState>,
    pub tray: Mutex<TrayCache>,
    /// The running entry we already sent a "long timer" reminder for.
    pub reminded: Mutex<Option<String>>,
}

#[derive(Default)]
pub struct IdleState {
    pub tracker: IdleTracker,
    /// An "Away 10:12–10:41" waiting for the user to decide.
    pub pending: Option<Away>,
}

/// Run `f` with the connection on a blocking worker thread.
async fn with_db<T, F>(state: State<'_, AppState>, f: F) -> AppResult<T>
where
    T: Send + 'static,
    F: FnOnce(&mut Connection) -> AppResult<T> + Send + 'static,
{
    let db = state.db.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let mut conn = db.lock().map_err(|_| AppError::Internal("database lock poisoned".into()))?;
        f(&mut conn)
    })
    .await
    .map_err(|e| AppError::Internal(format!("worker failed: {e}")))?
}

/// Like `with_db`, then tell the menu bar and the sync loop that data changed.
async fn changing<T, F>(app: AppHandle, state: State<'_, AppState>, f: F) -> AppResult<T>
where
    T: Send + 'static,
    F: FnOnce(&mut Connection) -> AppResult<T> + Send + 'static,
{
    let out = with_db(state, f).await?;
    background::changed(&app, false);
    Ok(out)
}

// ---- entries ---------------------------------------------------------------

#[tauri::command]
pub async fn get_running(state: State<'_, AppState>) -> AppResult<Option<EntryView>> {
    with_db(state, |c| store::running(c)).await
}

/// Entries whose day is between `from` and `to` (YYYY-MM-DD, inclusive), newest first.
#[tauri::command]
pub async fn list_entries(state: State<'_, AppState>, from: String, to: String) -> AppResult<Vec<EntryView>> {
    with_db(state, move |c| store::list_entries(c, &from, &to)).await
}

#[tauri::command]
pub async fn list_recent(state: State<'_, AppState>) -> AppResult<Vec<Recent>> {
    with_db(state, |c| store::recent(c)).await
}

#[tauri::command]
pub async fn start_timer(app: AppHandle, state: State<'_, AppState>, input: TimerInput) -> AppResult<EntryView> {
    changing(app, state, move |c| store::start_timer(c, input, "mac_timer")).await
}

#[tauri::command]
pub async fn stop_timer(app: AppHandle, state: State<'_, AppState>, at: Option<String>) -> AppResult<Option<EntryView>> {
    changing(app, state, move |c| store::stop_timer(c, at.as_deref(), "user")).await
}

#[tauri::command]
pub async fn continue_entry(app: AppHandle, state: State<'_, AppState>, id: String) -> AppResult<EntryView> {
    changing(app, state, move |c| store::continue_entry(c, &id)).await
}

#[tauri::command]
pub async fn create_entry(app: AppHandle, state: State<'_, AppState>, input: EntryInput) -> AppResult<EntryView> {
    changing(app, state, move |c| store::create_entry(c, input)).await
}

#[tauri::command]
pub async fn update_entry(app: AppHandle, state: State<'_, AppState>, id: String, changes: Patch) -> AppResult<EntryView> {
    changing(app, state, move |c| store::update_entry(c, &id, changes)).await
}

/// Returns the deleted entry so the UI can offer Undo (`restore_entry`).
#[tauri::command]
pub async fn delete_entry(app: AppHandle, state: State<'_, AppState>, id: String) -> AppResult<Entry> {
    changing(app, state, move |c| store::delete_entry(c, &id)).await
}

#[tauri::command]
pub async fn restore_entry(app: AppHandle, state: State<'_, AppState>, entry: Entry) -> AppResult<EntryView> {
    changing(app, state, move |c| store::restore_entry(c, entry)).await
}

#[tauri::command]
pub async fn split_entry(app: AppHandle, state: State<'_, AppState>, id: String, at: String) -> AppResult<Vec<EntryView>> {
    changing(app, state, move |c| store::split_entry(c, &id, &at)).await
}

// ---- projects, tasks, clients, tags, favourites -----------------------------

#[tauri::command]
pub async fn list_projects(state: State<'_, AppState>) -> AppResult<Vec<ProjectView>> {
    with_db(state, |c| store::list_projects(c)).await
}

#[tauri::command]
pub async fn create_project(app: AppHandle, state: State<'_, AppState>, input: ProjectInput) -> AppResult<ProjectView> {
    changing(app, state, move |c| store::create_project(c, input)).await
}

#[tauri::command]
pub async fn update_project(app: AppHandle, state: State<'_, AppState>, id: String, changes: Patch) -> AppResult<ProjectView> {
    changing(app, state, move |c| store::update_project(c, &id, changes)).await
}

#[tauri::command]
pub async fn delete_project(app: AppHandle, state: State<'_, AppState>, id: String) -> AppResult<()> {
    changing(app, state, move |c| store::delete_project(c, &id)).await
}

#[tauri::command]
pub async fn list_tasks(state: State<'_, AppState>) -> AppResult<Vec<TaskView>> {
    with_db(state, |c| store::list_tasks(c)).await
}

#[tauri::command]
pub async fn create_task(app: AppHandle, state: State<'_, AppState>, input: TaskInput) -> AppResult<Task> {
    changing(app, state, move |c| store::create_task(c, input)).await
}

#[tauri::command]
pub async fn update_task(app: AppHandle, state: State<'_, AppState>, id: String, changes: Patch) -> AppResult<Task> {
    changing(app, state, move |c| store::update_task(c, &id, changes)).await
}

#[tauri::command]
pub async fn delete_task(app: AppHandle, state: State<'_, AppState>, id: String) -> AppResult<()> {
    changing(app, state, move |c| store::delete_task(c, &id)).await
}

#[tauri::command]
pub async fn list_clients(state: State<'_, AppState>) -> AppResult<Vec<Client>> {
    with_db(state, |c| store::list_clients(c)).await
}

#[tauri::command]
pub async fn create_client(app: AppHandle, state: State<'_, AppState>, input: ClientInput) -> AppResult<Client> {
    changing(app, state, move |c| store::create_client(c, input)).await
}

#[tauri::command]
pub async fn update_client(app: AppHandle, state: State<'_, AppState>, id: String, changes: Patch) -> AppResult<Client> {
    changing(app, state, move |c| store::update_client(c, &id, changes)).await
}

#[tauri::command]
pub async fn list_tags(state: State<'_, AppState>) -> AppResult<Vec<Tag>> {
    with_db(state, |c| store::list_tags(c)).await
}

#[tauri::command]
pub async fn create_tag(app: AppHandle, state: State<'_, AppState>, input: TagInput) -> AppResult<Tag> {
    changing(app, state, move |c| store::create_tag(c, input)).await
}

#[tauri::command]
pub async fn update_tag(app: AppHandle, state: State<'_, AppState>, id: String, changes: Patch) -> AppResult<Tag> {
    changing(app, state, move |c| store::update_tag(c, &id, changes)).await
}

#[tauri::command]
pub async fn delete_tag(app: AppHandle, state: State<'_, AppState>, id: String) -> AppResult<()> {
    changing(app, state, move |c| store::delete_tag(c, &id)).await
}

#[tauri::command]
pub async fn list_favourites(state: State<'_, AppState>) -> AppResult<Vec<Favourite>> {
    with_db(state, |c| store::list_favourites(c)).await
}

#[tauri::command]
pub async fn create_favourite(app: AppHandle, state: State<'_, AppState>, input: FavouriteInput) -> AppResult<Favourite> {
    changing(app, state, move |c| store::create_favourite(c, input)).await
}

#[tauri::command]
pub async fn delete_favourite(app: AppHandle, state: State<'_, AppState>, id: String) -> AppResult<()> {
    changing(app, state, move |c| store::delete_favourite(c, &id)).await
}

// ---- settings and sync -------------------------------------------------------

#[tauri::command]
pub async fn get_settings(state: State<'_, AppState>) -> AppResult<Settings> {
    with_db(state, |c| store::get_settings(c)).await
}

#[tauri::command]
pub async fn update_settings(app: AppHandle, state: State<'_, AppState>, changes: Patch) -> AppResult<Settings> {
    changing(app, state, move |c| store::update_settings(c, changes)).await
}

#[tauri::command]
pub async fn sync_status(state: State<'_, AppState>) -> AppResult<SyncStatus> {
    let syncing = state.sync.is_syncing();
    with_db(state, move |c| sync::status(c, syncing)).await
}

/// Sync right now and return the resulting status (also emitted as an event).
#[tauri::command]
pub async fn sync_now(app: AppHandle) -> AppResult<SyncStatus> {
    Ok(background::run_sync(&app).await)
}

/// Pair this Mac with the server using its pairing code, then sync.
#[tauri::command]
pub async fn pair_device(app: AppHandle, state: State<'_, AppState>, server_url: String, pairing_code: String) -> AppResult<SyncStatus> {
    sync::pair(&state.db, &sync::http_client(), &server_url, &pairing_code).await?;
    Ok(background::run_sync(&app).await)
}

/// Unpair this Mac (revoking its token on the server when it can). Returns
/// the new status and, if the server couldn't be told, a note saying so.
#[tauri::command]
pub async fn unpair_device(app: AppHandle, state: State<'_, AppState>) -> AppResult<(SyncStatus, Option<String>)> {
    let note = sync::unpair(&state.db, &sync::http_client()).await?;
    Ok((background::run_sync(&app).await, note))
}

// ---- idle ------------------------------------------------------------------

/// An "Away" stretch waiting for a decision, if any (also sent as the
/// `idle-away` event the moment it happens).
#[tauri::command]
pub async fn get_pending_away(state: State<'_, AppState>) -> AppResult<Option<Away>> {
    Ok(state.idle.lock().map_err(|_| AppError::Internal("idle lock".into()))?.pending.clone())
}

/// What to do with the time away: "keep", "discard" (stop at the start of
/// the idle time and start the same thing again now) or "stop" (stop at the
/// start of the idle time).
#[tauri::command]
pub async fn resolve_away(app: AppHandle, state: State<'_, AppState>, action: String) -> AppResult<()> {
    let away = state.idle.lock().map_err(|_| AppError::Internal("idle lock".into()))?.pending.take();
    let Some(away) = away else { return Ok(()) };
    if action == "keep" {
        return Ok(());
    }
    if action != "discard" && action != "stop" {
        return Err(AppError::Invalid(format!("unknown idle action '{action}'")));
    }
    changing(app, state, move |c| {
        // Only if that same entry is still the running one.
        let Some(run) = store::running(c)? else { return Ok(()) };
        if run.entry.id != away.entry_id {
            return Ok(());
        }
        store::stop_timer(c, Some(&away.from), "idle")?;
        if action == "discard" {
            store::continue_entry(c, &away.entry_id)?;
        }
        Ok(())
    })
    .await
}

// ---- files -----------------------------------------------------------------

/// Write a CSV export into the Downloads folder. Returns the full path.
#[tauri::command]
pub async fn save_csv(app: AppHandle, filename: String, contents: String) -> AppResult<String> {
    let safe: String = filename.chars().filter(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.')).collect();
    if safe.is_empty() || !safe.ends_with(".csv") {
        return Err(AppError::Invalid("the file name must end in .csv".into()));
    }
    let dir = app.path().download_dir().map_err(|e| AppError::Internal(format!("no Downloads folder: {e}")))?;
    let path = dir.join(safe);
    std::fs::write(&path, contents).map_err(|e| AppError::Internal(format!("couldn't write {}: {e}", path.display())))?;
    Ok(path.display().to_string())
}
