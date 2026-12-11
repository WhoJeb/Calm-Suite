//! One sync round (protocol v1, "Sync round (client)"):
//!
//! 0. First time with this server: rebuild the outbox from the rows (the
//!    server has seen none of them; also converts pre-patch outbox rows),
//!    pull everything, and apply the seed rule (server has calendars: drop
//!    the untouched sample rows; server empty: queue the samples for upload).
//! 1. Push the outbox, oldest first, in batches of up to 200. Every answered
//!    mutation (`applied`, `merged`, `duplicate`, `ignored_deleted`,
//!    `rejected`) leaves the outbox. A network error stops the round and
//!    keeps the outbox.
//! 2. Pull until `has_more` is false. Each page is applied (with rebase of
//!    pending local fields) and its cursor stored in the same transaction.
//!
//! The database lock is only held for short, synchronous steps, never across
//! a network call, so the UI keeps working during a sync.

use std::sync::{Arc, Mutex};

use rusqlite::Connection;
use serde_json::{Value, json};

use super::client::{Client, SyncError};
use super::settings;
use super::wire;
use crate::error::AppError;
use crate::mutation::{self, OutboxEntry, Table};

pub type Db = Arc<Mutex<Connection>>;

pub const PUSH_BATCH: usize = 200;
pub const PULL_LIMIT: usize = 500;

/// What a round did.
#[derive(Debug, Default, Clone, PartialEq)]
pub struct RoundReport {
    /// Outbox entries answered by the server (any status).
    pub pushed: usize,
    pub merged: usize,
    pub ignored_deleted: usize,
    pub rejected: usize,
    /// Local rows the pulls changed (what the UI must reload for).
    pub pulled_changed: usize,
    /// Rows the seed rule touched (dropped or queued).
    pub seed_rows: usize,
    pub first_sync: bool,
}

impl RoundReport {
    /// Did anything a reader can see change locally?
    pub fn data_changed(&self) -> bool {
        self.pulled_changed > 0 || self.seed_rows > 0
    }
}

pub fn with_db<T>(db: &Db, f: impl FnOnce(&mut Connection) -> Result<T, AppError>) -> Result<T, SyncError> {
    let mut conn = db.lock().map_err(|_| SyncError::Local(AppError::Internal("database lock poisoned".into())))?;
    Ok(f(&mut conn)?)
}

pub async fn run_round(db: &Db, client: &Client) -> Result<RoundReport, SyncError> {
    let mut report = RoundReport::default();

    let (rederived, seed_resolved) = with_db(db, |c| {
        Ok((settings::get(c, settings::OUTBOX_REDERIVED)?.is_some(), settings::get(c, settings::SEED_RESOLVED)?.is_some()))
    })?;
    if !rederived {
        with_db(db, |c| {
            let n = mutation::rederive_outbox(c)?;
            eprintln!("sync: first sync with this server, queued {n} local rows");
            settings::set(c, settings::OUTBOX_REDERIVED, "1")
        })?;
    }
    if !seed_resolved {
        report.first_sync = true;
        let pulled = pull_all(db, client).await?;
        report.pulled_changed += pulled.changed;
        report.seed_rows = with_db(db, |c| {
            let n = if pulled.live_calendars > 0 { mutation::drop_unadopted_seed(c)? } else { mutation::adopt_all_seeded(c)? };
            settings::set(c, settings::SEED_RESOLVED, "1")?;
            Ok(n)
        })?;
    }

    push_all(db, client, &mut report).await?;
    report.pulled_changed += pull_all(db, client).await?.changed;
    with_db(db, |c| settings::set(c, settings::LAST_SYNCED_AT, &mutation::now()))?;
    Ok(report)
}

/// The effective all-day flag of the row an outbox entry is about (for
/// writing reminders): the entry's own value, else the stored row's, else
/// (overrides) the series'.
fn all_day_for(conn: &Connection, e: &OutboxEntry, table: Table) -> Result<bool, AppError> {
    if let Some(b) = e.payload.get("all_day").and_then(Value::as_bool) {
        return Ok(b);
    }
    let read = |t: Table, id: &str| -> Result<Option<mutation::Patch>, AppError> { Ok(mutation::read_rows(conn, t, "id = ?1", &[&id])?.pop()) };
    match table {
        Table::Events => Ok(read(Table::Events, &e.row_id)?.and_then(|r| r["all_day"].as_bool()).unwrap_or(false)),
        Table::EventOverrides => {
            let Some(o) = read(Table::EventOverrides, &e.row_id)? else { return Ok(false) };
            if let Some(b) = o["all_day"].as_bool() {
                return Ok(b);
            }
            let ev = o["event_id"].as_str().unwrap_or_default().to_string();
            Ok(read(Table::Events, &ev)?.and_then(|r| r["all_day"].as_bool()).unwrap_or(false))
        }
        _ => Ok(false),
    }
}

/// An outbox entry as a wire mutation, or None if there is nothing to send
/// (an unknown table, or a change to local-only columns such as `hidden`).
pub fn to_wire(conn: &Connection, e: &OutboxEntry) -> Result<Option<Value>, AppError> {
    let Some(table) = e.table else {
        eprintln!("sync: outbox {} names unknown table '{}'; dropping it", e.mutation_id, e.table_name);
        return Ok(None);
    };
    let entity = wire::entity_of(table);
    if e.op == "delete" {
        return Ok(Some(json!({
            "mutation_id": e.mutation_id, "entity": entity, "id": e.row_id, "op": "delete", "base_version": e.base_version,
        })));
    }
    let needs_all_day = e.payload.contains_key("reminders");
    let all_day = if needs_all_day { all_day_for(conn, e, table)? } else { false };
    let fields = wire::fields_to_wire(table, &e.payload, all_day);
    if fields.is_empty() {
        return Ok(None);
    }
    Ok(Some(json!({
        "mutation_id": e.mutation_id, "entity": entity, "id": e.row_id, "op": "upsert",
        "base_version": e.base_version, "fields": fields,
    })))
}

const DONE_STATUSES: [&str; 5] = ["applied", "merged", "duplicate", "ignored_deleted", "rejected"];

async fn push_all(db: &Db, client: &Client, report: &mut RoundReport) -> Result<(), SyncError> {
    loop {
        let (batch, skipped) = with_db(db, |c| {
            let entries = mutation::pending_outbox(c, PUSH_BATCH)?;
            let mut batch = Vec::new();
            let mut skipped = Vec::new();
            for e in &entries {
                match to_wire(c, e)? {
                    Some(m) => batch.push(m),
                    None => skipped.push(e.mutation_id.clone()),
                }
            }
            if !skipped.is_empty() {
                mutation::remove_outbox(c, &skipped)?;
            }
            Ok((batch, skipped))
        })?;
        if batch.is_empty() {
            if skipped.is_empty() {
                return Ok(());
            }
            continue;
        }
        let results = client.push(&batch).await?;
        let mut done = Vec::new();
        for r in &results {
            if !DONE_STATUSES.contains(&r.status.as_str()) {
                eprintln!("sync: unknown push status '{}' for {}; keeping it", r.status, r.mutation_id);
                continue;
            }
            match r.status.as_str() {
                "merged" => report.merged += 1,
                "ignored_deleted" => report.ignored_deleted += 1,
                "rejected" => {
                    report.rejected += 1;
                    eprintln!("sync: server rejected mutation {}: {}", r.mutation_id, r.error.clone().unwrap_or(Value::Null));
                }
                _ => {}
            }
            done.push(r.mutation_id.clone());
        }
        report.pushed += done.len();
        with_db(db, |c| mutation::remove_outbox(c, &done))?;
        if done.len() < batch.len() {
            // The server did not answer every mutation; don't spin on it.
            return Err(SyncError::Protocol(format!("server answered {} of {} mutations", done.len(), batch.len())));
        }
    }
}

struct Pulled {
    changed: usize,
    live_calendars: usize,
}

async fn pull_all(db: &Db, client: &Client) -> Result<Pulled, SyncError> {
    let mut out = Pulled { changed: 0, live_calendars: 0 };
    loop {
        let since = with_db(db, |c| settings::get(c, settings::CURSOR))?.unwrap_or_else(|| "0".into());
        let page = client.pull(&since, PULL_LIMIT).await?;
        let mut rows = Vec::with_capacity(page.changes.len());
        for ch in &page.changes {
            match wire::row_from_wire(&ch.entity, &ch.row) {
                Ok(r) => {
                    if r.table == Table::Calendars && r.deleted_at.is_none() {
                        out.live_calendars += 1;
                    }
                    rows.push(r);
                }
                Err(why) => eprintln!("sync: skipping a pulled row: {why}"),
            }
        }
        let cursor = page.cursor_string();
        out.changed += with_db(db, |c| mutation::apply_remote_rows(c, &rows, |tx| settings::set(tx, settings::CURSOR, &cursor)))?;
        if !page.has_more {
            return Ok(out);
        }
        if cursor == since {
            return Err(SyncError::Protocol("pull said has_more but the cursor did not move".into()));
        }
    }
}
