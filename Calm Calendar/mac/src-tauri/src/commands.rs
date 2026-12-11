//! Tauri commands: the functions the Svelte frontend can call with `invoke()`.
//!
//! Each one is deliberately thin: it hands the matching `store` function to a
//! blocking worker thread (so recurrence expansion and SQLite never block the
//! UI thread), with the database connection locked for the duration. Tauri
//! turns camelCase arguments in JavaScript (`eventId`) into snake_case here.
//! Errors arrive in JavaScript as `{ kind, message }` (see `error.rs`).
//!
//! Writes the user makes are *undoable*: [`undoable`] records the row changes
//! of the whole command as one undo step (see `undo.rs`). After every write
//! the sync engine is told (debounced sync) and the reminder schedule is
//! rebuilt (which also refreshes the menu-bar item).

use rusqlite::Connection;
use std::sync::{Arc, Mutex};
use tauri::{AppHandle, Emitter, State};
use tauri_plugin_dialog::DialogExt;

use crate::error::{AppError, AppResult};
use crate::ics;
use crate::models::*;
use crate::reminders::{Fire, ReminderEngine};
use crate::store;
use crate::sync::{SyncEngine, SyncStatus};
use crate::trash::{self, EmptyTrashResult, TrashItem};
use crate::undo::{self, UndoInfo, UndoLog, UndoResult};

/// Shared app state: one SQLite connection behind a lock, the sync engine,
/// the reminder scheduler and the undo log.
pub struct AppState {
    pub db: Arc<Mutex<Connection>>,
    pub sync: Arc<SyncEngine>,
    pub reminders: Arc<ReminderEngine>,
    pub undo: Arc<Mutex<UndoLog>>,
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

/// Like [`with_db`] for writes that are not undoable (show/hide): afterwards,
/// schedule a sync (debounced) and rebuild the reminder schedule.
async fn write_db<T, F>(state: State<'_, AppState>, f: F) -> AppResult<T>
where
    T: Send + 'static,
    F: FnOnce(&mut Connection) -> AppResult<T> + Send + 'static,
{
    let sync = state.sync.clone();
    let reminders = state.reminders.clone();
    let out = with_db(state, f).await?;
    sync.local_write();
    reminders.poke();
    Ok(out)
}

/// A user action: like [`write_db`], and recorded as one undo step named `label`.
async fn undoable<T, F>(state: State<'_, AppState>, label: &'static str, f: F) -> AppResult<T>
where
    T: Send + 'static,
    F: FnOnce(&mut Connection) -> AppResult<T> + Send + 'static,
{
    let log = state.undo.clone();
    write_db(state, move |c| {
        let mut log = log.lock().map_err(|_| AppError::Internal("undo log lock poisoned".into()))?;
        undo::capture(c, &mut log, label, f)
    })
    .await
}

#[tauri::command]
pub async fn list_calendars(state: State<'_, AppState>) -> AppResult<Vec<Calendar>> {
    with_db(state, |c| store::list_calendars(c)).await
}

#[tauri::command]
pub async fn list_labels(state: State<'_, AppState>) -> AppResult<Vec<Label>> {
    with_db(state, |c| store::list_labels(c)).await
}

#[tauri::command]
pub async fn create_calendar(state: State<'_, AppState>, input: CalendarInput) -> AppResult<Calendar> {
    undoable(state, "Create calendar", move |c| store::create_calendar(c, input)).await
}

#[tauri::command]
pub async fn update_calendar(state: State<'_, AppState>, id: String, input: CalendarInput) -> AppResult<Calendar> {
    undoable(state, "Edit calendar", move |c| store::update_calendar(c, &id, input)).await
}

#[tauri::command]
pub async fn delete_calendar(state: State<'_, AppState>, id: String) -> AppResult<()> {
    undoable(state, "Delete calendar", move |c| store::delete_calendar(c, &id)).await
}

#[tauri::command]
pub async fn toggle_calendar_hidden(state: State<'_, AppState>, id: String) -> AppResult<Calendar> {
    write_db(state, move |c| store::toggle_calendar_hidden(c, &id)).await
}

#[tauri::command]
pub async fn get_event(state: State<'_, AppState>, id: String) -> AppResult<Event> {
    with_db(state, move |c| store::get_event(c, &id)).await
}

#[tauri::command]
pub async fn create_event(state: State<'_, AppState>, input: EventInput) -> AppResult<Event> {
    undoable(state, "Create event", move |c| store::create_event(c, input)).await
}

/// Replace a whole series (scope "all"). Prefer `edit_occurrence`.
#[tauri::command]
pub async fn update_event(state: State<'_, AppState>, id: String, input: EventInput) -> AppResult<Event> {
    undoable(state, "Edit event", move |c| store::update_event(c, &id, input)).await
}

#[tauri::command]
pub async fn delete_event(state: State<'_, AppState>, id: String) -> AppResult<()> {
    undoable(state, "Delete event", move |c| store::delete_event(c, &id)).await
}

/// Effective fields of one occurrence (`recurrence_id` null for a one-off event).
#[tauri::command]
pub async fn get_occurrence(state: State<'_, AppState>, event_id: String, recurrence_id: Option<String>) -> AppResult<OccurrenceDetail> {
    with_db(state, move |c| store::get_occurrence(c, &event_id, recurrence_id.as_deref())).await
}

/// Edit an occurrence: scope "this" | "following" | "all", plus the changed fields.
#[tauri::command]
pub async fn edit_occurrence(state: State<'_, AppState>, event_id: String, recurrence_id: Option<String>, scope: Scope, changes: EventChanges) -> AppResult<EditResult> {
    undoable(state, "Edit event", move |c| store::edit_occurrence(c, &event_id, recurrence_id.as_deref(), scope, changes)).await
}

/// Delete an occurrence: scope "this" | "following" | "all".
#[tauri::command]
pub async fn delete_occurrence(state: State<'_, AppState>, event_id: String, recurrence_id: Option<String>, scope: Scope) -> AppResult<()> {
    undoable(state, "Delete event", move |c| store::delete_occurrence(c, &event_id, recurrence_id.as_deref(), scope)).await
}

/// `from`/`to` are dates or wall-clock times in the viewer's `timezone`; `to` is exclusive.
#[tauri::command]
pub async fn get_occurrences(state: State<'_, AppState>, from: String, to: String, timezone: String) -> AppResult<Vec<Occurrence>> {
    with_db(state, move |c| store::get_occurrences(c, &from, &to, &timezone)).await
}

/// Events matching `query` in title/location/description; upcoming first.
#[tauri::command]
pub async fn search_events(state: State<'_, AppState>, query: String, limit: Option<usize>) -> AppResult<Vec<SearchResult>> {
    with_db(state, move |c| store::search_events(c, &query, limit.unwrap_or(50).min(500))).await
}

#[tauri::command]
pub async fn create_label(state: State<'_, AppState>, name: String, colour: String) -> AppResult<Label> {
    undoable(state, "Create label", move |c| store::create_label(c, &name, &colour)).await
}

#[tauri::command]
pub async fn update_label(state: State<'_, AppState>, id: String, name: String, colour: String) -> AppResult<Label> {
    undoable(state, "Edit label", move |c| store::update_label(c, &id, &name, &colour)).await
}

/// Tombstones the label and removes it from every event and override using it.
#[tauri::command]
pub async fn delete_label(state: State<'_, AppState>, id: String) -> AppResult<()> {
    undoable(state, "Delete label", move |c| store::delete_label(c, &id)).await
}

// ---------------------------------------------------------------------------
// Undo / redo
// ---------------------------------------------------------------------------

async fn flip(state: State<'_, AppState>, app: AppHandle, redo: bool) -> AppResult<UndoResult> {
    let log = state.undo.clone();
    let r = write_db(state, move |c| {
        let mut log = log.lock().map_err(|_| AppError::Internal("undo log lock poisoned".into()))?;
        if redo { log.redo(c) } else { log.undo(c) }
    })
    .await?;
    if r.done {
        let _ = app.emit("data-changed", serde_json::json!({ "reason": if redo { "redo" } else { "undo" } }));
    }
    Ok(r)
}

/// Undo the last user action (emits `data-changed` when something changed).
#[tauri::command]
pub async fn undo_last(state: State<'_, AppState>, app: AppHandle) -> AppResult<UndoResult> {
    flip(state, app, false).await
}

/// Redo the last undone action (emits `data-changed` when something changed).
#[tauri::command]
pub async fn redo_last(state: State<'_, AppState>, app: AppHandle) -> AppResult<UndoResult> {
    flip(state, app, true).await
}

/// Whether there is something to undo/redo, and what.
#[tauri::command]
pub async fn undo_status(state: State<'_, AppState>) -> AppResult<UndoInfo> {
    Ok(state.undo.lock().map_err(|_| AppError::Internal("undo log lock poisoned".into()))?.info())
}

// ---------------------------------------------------------------------------
// Trash
// ---------------------------------------------------------------------------

/// Deleted events of the last 30 days, most recently deleted first.
#[tauri::command]
pub async fn list_trash(state: State<'_, AppState>) -> AppResult<Vec<TrashItem>> {
    with_db(state, |c| trash::list_trash(c, chrono::Utc::now())).await
}

/// Restore a deleted event as a new event (tombstones are final on the server).
#[tauri::command]
pub async fn restore_from_trash(state: State<'_, AppState>, app: AppHandle, id: String) -> AppResult<Event> {
    let e = undoable(state, "Restore event", move |c| trash::restore(c, &id)).await?;
    let _ = app.emit("data-changed", serde_json::json!({ "reason": "restore" }));
    Ok(e)
}

/// Remove deleted events for good on this Mac: those older than 30 days, or
/// all with `all: true`. Deletions not yet sent to the server are kept.
#[tauri::command]
pub async fn empty_trash(state: State<'_, AppState>, all: Option<bool>) -> AppResult<EmptyTrashResult> {
    with_db(state, move |c| trash::empty(c, all.unwrap_or(false), chrono::Utc::now())).await
}

// ---------------------------------------------------------------------------
// Reminders
// ---------------------------------------------------------------------------

/// Reminders firing in the next `days` days (default 14), soonest first.
#[tauri::command]
pub async fn upcoming_reminders(state: State<'_, AppState>, days: Option<i64>) -> AppResult<Vec<Fire>> {
    let days = days.unwrap_or(14).clamp(1, 60);
    with_db(state, move |c| {
        let now = chrono::Utc::now();
        crate::reminders::fires_between(c, now, now + chrono::Duration::days(days), store::local_zone())
    })
    .await
}

// ---------------------------------------------------------------------------
// .ics import / export (the dialogs are opened from Rust)
// ---------------------------------------------------------------------------

/// Largest .ics file we read.
const MAX_ICS_BYTES: u64 = 50 * 1024 * 1024;

fn read_ics(path: &str) -> AppResult<String> {
    let meta = std::fs::metadata(path).map_err(|e| AppError::Invalid(format!("can't read {path}: {e}")))?;
    if meta.len() > MAX_ICS_BYTES {
        return Err(AppError::Invalid("the file is larger than 50 MB".into()));
    }
    let bytes = std::fs::read(path).map_err(|e| AppError::Invalid(format!("can't read {path}: {e}")))?;
    Ok(String::from_utf8_lossy(&bytes).into_owned())
}

/// A chosen .ics file and what it holds.
#[derive(Debug, Clone, serde::Serialize)]
pub struct IcsFile {
    pub path: String,
    pub file_name: String,
    pub preview: ics::import::IcsPreview,
}

/// Show the open dialog; None if cancelled.
#[tauri::command]
pub async fn pick_ics_file(app: AppHandle) -> AppResult<Option<IcsFile>> {
    tauri::async_runtime::spawn_blocking(move || {
        let Some(picked) = app.dialog().file().set_title("Import .ics").add_filter("iCalendar", &["ics", "ical", "ifb", "icalendar"]).blocking_pick_file() else {
            return Ok(None);
        };
        let path = picked.into_path().map_err(|e| AppError::Invalid(e.to_string()))?;
        let text = read_ics(&path.to_string_lossy())?;
        let stem = path.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
        let preview = ics::import::preview(&text, &stem, store::local_zone())?;
        Ok(Some(IcsFile {
            path: path.to_string_lossy().into_owned(),
            file_name: path.file_name().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default(),
            preview,
        }))
    })
    .await
    .map_err(|e| AppError::Internal(format!("worker failed: {e}")))?
}

/// Import a file into `calendarId`, or into a new calendar named `newCalendarName`.
/// One undo step; emits `data-changed`.
#[tauri::command]
pub async fn import_ics(state: State<'_, AppState>, app: AppHandle, path: String, calendar_id: Option<String>, new_calendar_name: Option<String>) -> AppResult<ics::import::ImportSummary> {
    let target = match (calendar_id, new_calendar_name) {
        (Some(id), _) => ics::import::Target::Existing(id),
        (None, Some(name)) => ics::import::Target::New(name),
        (None, None) => return Err(AppError::Invalid("choose a calendar to import into".into())),
    };
    let text = read_ics(&path)?;
    let s = undoable(state, "Import .ics", move |c| ics::import::import(c, &text, target, store::local_zone())).await?;
    let _ = app.emit("data-changed", serde_json::json!({ "reason": "import" }));
    Ok(s)
}

/// Where an export was written.
#[derive(Debug, Clone, serde::Serialize)]
pub struct ExportResult {
    pub path: String,
    pub events: usize,
}

/// Export one calendar (`calendarId`) or all (null) via the save dialog; None if cancelled.
#[tauri::command]
pub async fn export_ics(state: State<'_, AppState>, app: AppHandle, calendar_id: Option<String>) -> AppResult<Option<ExportResult>> {
    let cal = calendar_id.clone();
    let (text, events, name) = with_db(state, move |c| {
        let out = ics::export::export(c, cal.as_deref(), chrono::Utc::now())?;
        Ok((out.text, out.events, ics::export::file_name(c, cal.as_deref())))
    })
    .await?;
    tauri::async_runtime::spawn_blocking(move || {
        let Some(picked) = app.dialog().file().set_title("Export calendar").set_file_name(name).add_filter("iCalendar", &["ics"]).blocking_save_file() else {
            return Ok(None);
        };
        let path = picked.into_path().map_err(|e| AppError::Invalid(e.to_string()))?;
        std::fs::write(&path, text).map_err(|e| AppError::Invalid(format!("can't write {}: {e}", path.display())))?;
        Ok(Some(ExportResult { path: path.to_string_lossy().into_owned(), events }))
    })
    .await
    .map_err(|e| AppError::Internal(format!("worker failed: {e}")))?
}

// ---------------------------------------------------------------------------
// Sync
// ---------------------------------------------------------------------------

#[tauri::command]
pub async fn get_sync_status(state: State<'_, AppState>) -> AppResult<SyncStatus> {
    Ok(state.sync.status())
}

/// Register this Mac with the server (`serverUrl`, `pairingCode`) and start syncing.
#[tauri::command]
pub async fn pair_device(state: State<'_, AppState>, server_url: String, pairing_code: String) -> AppResult<SyncStatus> {
    let sync = state.sync.clone();
    sync.pair(&server_url, &pairing_code).await
}

/// Revoke this Mac on the server (best effort), then forget the device token
/// (local data stays).
#[tauri::command]
pub async fn unpair_device(state: State<'_, AppState>) -> AppResult<SyncStatus> {
    state.sync.unpair().await
}

/// Change the server address (only while unpaired).
#[tauri::command]
pub async fn set_server_url(state: State<'_, AppState>, server_url: String) -> AppResult<SyncStatus> {
    state.sync.set_server_url(&server_url)
}

/// Sync now, ignoring any backoff. Returns at once; watch `sync-status`.
#[tauri::command]
pub async fn sync_now(state: State<'_, AppState>) -> AppResult<SyncStatus> {
    state.sync.request_now();
    Ok(state.sync.status())
}
