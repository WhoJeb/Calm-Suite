//! Sync with the Calm server (spec §4): push the outbox, then pull changes.
//!
//! The protocol in one paragraph: every local change waits in the `outbox`
//! table with its own `mutation_id`. A push sends them in order; the server
//! answers per mutation (`applied`, `duplicate` = it had already seen that id,
//! or `rejected`) with the row as it now stands. Either way the outbox row is
//! done and is removed. A pull then asks for "every row that changed since
//! cursor N" and stores those rows. Because ids make retries safe, a push that
//! timed out can simply be sent again.
//!
//! The parts here are split so they can be tested without a network:
//! - [`pending`], [`apply_push_results`], [`apply_pull`] work on the database only
//! - [`sync_once`] does the HTTP and calls them
//!
//! The background loop (every 30 s, 2 s after local changes, on demand) lives
//! in `background.rs`.
//!
//! No server configured = "local only": nothing here runs and the app works
//! the same, the outbox simply waits.

use std::sync::{Arc, Mutex};

use rusqlite::Connection;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::db;
use crate::error::{AppError, AppResult};
use crate::mutation::{self, Table};
use crate::store;

/// Where the server is and how to prove it's us.
#[derive(Debug, Clone, PartialEq)]
pub struct Config {
    /// e.g. `http://tower:8787` (no trailing slash)
    pub server_url: String,
    pub token: String,
}

/// The configured server, or None for local-only mode.
pub fn config(conn: &Connection) -> AppResult<Option<Config>> {
    let url = db::get_local(conn, "server_url")?.unwrap_or_default();
    let token = db::get_local(conn, "token")?.unwrap_or_default();
    if url.trim().is_empty() {
        return Ok(None);
    }
    Ok(Some(Config { server_url: url.trim().trim_end_matches('/').to_string(), token: token.trim().to_string() }))
}

/// Save the server address and token (empty url = local only).
pub fn set_config(conn: &Connection, server_url: &str, token: &str) -> AppResult<()> {
    let url = server_url.trim().trim_end_matches('/');
    if !url.is_empty() && !(url.starts_with("http://") || url.starts_with("https://")) {
        return Err(AppError::Invalid("the server address must start with http:// or https://".into()));
    }
    db::set_local(conn, "server_url", url)?;
    db::set_local(conn, "token", token.trim())?;
    // A different server has a different change history: start pulling from 0.
    conn.execute("UPDATE sync_state SET cursor = 0, last_error = NULL, last_rejected = NULL", [])?;
    Ok(())
}

// ---------------------------------------------------------------------------
// Push
// ---------------------------------------------------------------------------

/// One outbox row, in the shape `POST /v1/time/sync/push` wants.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct PushMutation {
    pub mutation_id: String,
    pub table: String,
    pub row_id: String,
    /// "upsert" | "delete"
    pub op: String,
    pub base_version: i64,
    pub fields: Value,
}

/// The oldest `limit` outbox rows.
pub fn pending(conn: &Connection, limit: i64) -> AppResult<Vec<PushMutation>> {
    let mut stmt = conn.prepare(r#"SELECT mutation_id, "table", row_id, op, base_version, fields FROM outbox ORDER BY seq LIMIT ?1"#)?;
    let rows = stmt.query_map([limit], |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, String>(3)?, r.get::<_, i64>(4)?, r.get::<_, String>(5)?))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (mutation_id, table, row_id, op, base_version, fields) = row?;
        let fields = serde_json::from_str(&fields).map_err(|e| AppError::Data(format!("outbox {mutation_id}: {e}")))?;
        out.push(PushMutation { mutation_id, table, row_id, op, base_version, fields });
    }
    Ok(out)
}

pub fn pending_count(conn: &Connection) -> AppResult<i64> {
    Ok(conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0))?)
}

#[derive(Debug, Clone, Deserialize)]
pub struct PushResponse {
    pub results: Vec<PushResult>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct PushResult {
    pub mutation_id: String,
    /// "applied" | "duplicate" | "rejected"
    pub status: String,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default)]
    pub row: Option<Value>,
}

/// What a push did.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct PushReport {
    pub done: usize,
    /// Messages for mutations the server refused (they are dropped).
    pub rejected: Vec<String>,
}

/// Handle the server's answer to a push: drop the answered outbox rows and
/// store the rows the server sent back.
pub fn apply_push_results(conn: &mut Connection, sent: &[PushMutation], results: &[PushResult]) -> AppResult<PushReport> {
    let tx = conn.transaction()?;
    let mut report = PushReport::default();
    for r in results {
        let Some(m) = sent.iter().find(|m| m.mutation_id == r.mutation_id) else { continue };
        // Answered (applied, duplicate or rejected): it must not be sent again.
        // A rejected change would be refused forever and block the queue.
        tx.execute("DELETE FROM outbox WHERE mutation_id = ?1", [&r.mutation_id])?;
        report.done += 1;
        if r.status == "rejected" {
            let why = r.error.clone().unwrap_or_else(|| "no reason given".into());
            eprintln!("sync: server rejected {} {} {}: {why}", m.op, m.table, m.row_id);
            report.rejected.push(format!("{} change refused: {why}", m.table));
        }
        if let (Some(Value::Object(row)), Some(table)) = (&r.row, Table::from_name(&m.table)) {
            mutation::apply_remote(&tx, table, row)?;
        }
    }
    tx.commit()?;
    Ok(report)
}

// ---------------------------------------------------------------------------
// Pull
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Deserialize)]
pub struct PullResponse {
    pub cursor: Value,
    pub changes: Vec<PulledChange>,
    #[serde(default)]
    pub more: bool,
}

#[derive(Debug, Clone, Deserialize)]
pub struct PulledChange {
    pub table: String,
    pub row: Value,
}

pub fn cursor(conn: &Connection) -> AppResult<i64> {
    Ok(conn.query_row("SELECT cursor FROM sync_state WHERE id = 1", [], |r| r.get(0))?)
}

/// Store a page of pulled rows (tombstones included) and move the cursor.
/// Returns how many rows changed in a way the user could see. Afterwards R1
/// runs locally, in case a timer we haven't pushed yet now runs alongside
/// one from another device.
pub fn apply_pull(conn: &mut Connection, page: &PullResponse) -> AppResult<usize> {
    let cursor = match &page.cursor {
        Value::Number(n) => n.as_i64(),
        Value::String(s) => s.parse().ok(),
        _ => None,
    }
    .ok_or_else(|| AppError::Data(format!("pull cursor {} is not a number", page.cursor)))?;
    let tx = conn.transaction()?;
    let mut changed = 0;
    for c in &page.changes {
        let (Some(table), Value::Object(row)) = (Table::from_name(&c.table), &c.row) else {
            continue; // a table this app doesn't know (yet): skip it
        };
        if mutation::apply_remote(&tx, table, row)? {
            changed += 1;
        }
    }
    changed += store::enforce_one_running(&tx)?;
    tx.execute("UPDATE sync_state SET cursor = ?1 WHERE id = 1", [cursor])?;
    tx.commit()?;
    Ok(changed)
}

// ---------------------------------------------------------------------------
// Status
// ---------------------------------------------------------------------------

/// What the UI shows: "Synced 10:42", "Offline — 3 changes waiting", "Local only".
#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct SyncStatus {
    /// "local" | "syncing" | "synced" | "offline"
    pub mode: String,
    pub last_synced_at: Option<String>,
    /// Changes waiting in the outbox.
    pub pending: i64,
    /// Why the last attempt failed (offline), if it did.
    pub error: Option<String>,
    /// Changes the server refused last time (they were dropped).
    pub rejected: Option<String>,
    pub server_url: Option<String>,
    /// True when a token is saved (the token itself never goes to the UI).
    pub has_token: bool,
}

pub fn status(conn: &Connection, syncing: bool) -> AppResult<SyncStatus> {
    let cfg = config(conn)?;
    let (last_synced_at, error, rejected): (Option<String>, Option<String>, Option<String>) =
        conn.query_row("SELECT last_synced_at, last_error, last_rejected FROM sync_state WHERE id = 1", [], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?;
    let mode = match (&cfg, syncing, &error) {
        (None, _, _) => "local",
        (Some(_), true, _) => "syncing",
        (Some(_), false, Some(_)) => "offline",
        (Some(_), false, None) => if last_synced_at.is_some() { "synced" } else { "offline" },
    };
    Ok(SyncStatus {
        mode: mode.into(),
        last_synced_at,
        pending: pending_count(conn)?,
        error: if cfg.is_some() { error } else { None },
        rejected,
        has_token: cfg.as_ref().is_some_and(|c| !c.token.is_empty()),
        server_url: cfg.map(|c| c.server_url),
    })
}

fn record(conn: &Connection, result: &AppResult<SyncOutcome>) -> AppResult<()> {
    match result {
        Ok(o) => conn.execute(
            "UPDATE sync_state SET last_synced_at = ?1, last_error = NULL, last_rejected = ?2 WHERE id = 1",
            rusqlite::params![mutation::now(), if o.rejected.is_empty() { None } else { Some(o.rejected.join("; ")) }],
        )?,
        Err(e) => conn.execute("UPDATE sync_state SET last_error = ?1 WHERE id = 1", [e.to_string()])?,
    };
    Ok(())
}

// ---------------------------------------------------------------------------
// One full sync over HTTP
// ---------------------------------------------------------------------------

/// What one sync did.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct SyncOutcome {
    pub pushed: usize,
    /// Rows that changed visibly because of the pull (the UI should reload).
    pub pulled_changes: usize,
    pub rejected: Vec<String>,
}

const PUSH_BATCH: i64 = 200;

/// An HTTP client with short timeouts (a sleeping server shouldn't hang us).
pub fn http_client() -> reqwest::Client {
    reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(15))
        .connect_timeout(std::time::Duration::from_secs(5))
        .build()
        .expect("HTTP client")
}

fn lock(db: &Arc<Mutex<Connection>>) -> AppResult<std::sync::MutexGuard<'_, Connection>> {
    db.lock().map_err(|_| AppError::Internal("database lock poisoned".into()))
}

async fn check(resp: reqwest::Response) -> AppResult<reqwest::Response> {
    let status = resp.status();
    if status == reqwest::StatusCode::UNAUTHORIZED || status == reqwest::StatusCode::FORBIDDEN {
        return Err(AppError::Network("the server didn't accept the token".into()));
    }
    if !status.is_success() {
        let body = resp.text().await.unwrap_or_default();
        return Err(AppError::Network(format!("the server answered {status}: {}", body.chars().take(200).collect::<String>())));
    }
    Ok(resp)
}

/// Push everything waiting, then pull until up to date. Records the result
/// (for the status line) whether it worked or not. Does nothing in local-only mode.
pub async fn sync_once(db: &Arc<Mutex<Connection>>, http: &reqwest::Client) -> AppResult<SyncOutcome> {
    let Some(cfg) = config(&*lock(db)?)? else { return Ok(SyncOutcome::default()) };
    let result = sync_with(db, http, &cfg).await;
    record(&*lock(db)?, &result)?;
    result
}

async fn sync_with(db: &Arc<Mutex<Connection>>, http: &reqwest::Client, cfg: &Config) -> AppResult<SyncOutcome> {
    let mut outcome = SyncOutcome::default();

    // 1. Push, oldest first, in batches, until the outbox is empty.
    for _ in 0..100 {
        let batch = pending(&*lock(db)?, PUSH_BATCH)?;
        if batch.is_empty() {
            break;
        }
        let resp = http
            .post(format!("{}/v1/time/sync/push", cfg.server_url))
            .bearer_auth(&cfg.token)
            .json(&serde_json::json!({ "mutations": batch }))
            .send()
            .await?;
        let body: PushResponse = check(resp).await?.json().await?;
        let report = apply_push_results(&mut *lock(db)?, &batch, &body.results)?;
        if report.done == 0 {
            return Err(AppError::Network("the server answered a push without results".into()));
        }
        outcome.pushed += report.done;
        outcome.rejected.extend(report.rejected);
    }

    // 2. Pull every change since our cursor, page by page.
    for _ in 0..1000 {
        let since = cursor(&*lock(db)?)?;
        let resp = http
            .get(format!("{}/v1/time/sync/pull", cfg.server_url))
            .query(&[("since", since)])
            .bearer_auth(&cfg.token)
            .send()
            .await?;
        let page: PullResponse = check(resp).await?.json().await?;
        outcome.pulled_changes += apply_pull(&mut *lock(db)?, &page)?;
        if !page.more || page.changes.is_empty() {
            break;
        }
    }
    Ok(outcome)
}
