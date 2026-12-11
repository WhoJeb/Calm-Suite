//! One sync round (spec §9 "Client sync round"):
//!
//! 1. **Push** the outbox, oldest first, in batches of up to 200. Before each
//!    batch, upload every asset file a waiting change refers to (an image
//!    block, a cover, an `assets` row) that the server isn't known to have, so
//!    the server never holds a block whose picture it lacks.
//!    Every answered mutation leaves the outbox — whatever its status:
//!    `applied`, `merged`, `duplicate`, `restored`, `ignored_deleted`, or
//!    `rejected` (invalid; it would be refused forever). The row the server
//!    sends back, and any `extra_rows` (cascades, restores, conflict copies,
//!    home-placement fixes), are stored like pulled rows.
//!    A network error stops the round and keeps the outbox for next time.
//! 2. **Pull** until `has_more` is false. Each page of changes is applied in one
//!    transaction together with its cursor, so a crash never skips changes.
//!
//! Applying a server row never loses a waiting local edit: `mutation::apply_remote`
//! lays it back on top. And the block under the caret is never replaced under
//! the user: the editor holds that row back itself (spec decision "host
//! interface"), so this layer can simply store what arrives.
//!
//! The database lock is only held for short synchronous steps, never across a
//! network call, so the app keeps working during a sync.

use std::collections::BTreeSet;
use std::sync::{Arc, Mutex};

use rusqlite::Connection;
use serde_json::{Value, json};

use super::client::{Change, Client, SyncError};
use super::settings;
use crate::assets::{AssetCache, is_sha256};
use crate::error::AppError;
use crate::mutation::{self, OutboxEntry, Table};
use crate::search;

pub type Db = Arc<Mutex<Connection>>;

pub const PUSH_BATCH: usize = 200;
pub const PULL_LIMIT: usize = 500;

/// What a round did.
#[derive(Debug, Default, Clone, PartialEq)]
pub struct RoundReport {
    /// Outbox entries answered by the server (any status).
    pub pushed: usize,
    pub merged: usize,
    pub restored: usize,
    pub ignored_deleted: usize,
    pub rejected: usize,
    pub uploaded_assets: usize,
    /// Local rows that changed visibly because of the server's answers or pulls.
    pub changed_rows: usize,
    /// Pages whose content or properties changed (the UI reloads these).
    pub changed_pages: BTreeSet<String>,
    /// Tables in which something changed (placements → reload the tree …).
    pub changed_tables: BTreeSet<String>,
}

impl RoundReport {
    pub fn data_changed(&self) -> bool {
        self.changed_rows > 0
    }
}

pub fn with_db<T>(db: &Db, f: impl FnOnce(&mut Connection) -> Result<T, AppError>) -> Result<T, SyncError> {
    let mut conn = db.lock().map_err(|_| SyncError::Local(AppError::Internal("database lock poisoned".into())))?;
    Ok(f(&mut conn)?)
}

pub async fn run_round(db: &Db, client: &Client, cache: &AssetCache) -> Result<RoundReport, SyncError> {
    let mut report = RoundReport::default();
    push_all(db, client, cache, &mut report).await?;
    pull_all(db, client, &mut report).await?;
    with_db(db, |c| settings::set(c, settings::LAST_SYNCED_AT, &mutation::now()))?;
    Ok(report)
}

/// An outbox entry as a wire mutation (spec §9).
pub fn to_wire(e: &OutboxEntry) -> Value {
    if e.op == "delete" {
        return json!({"mutation_id": e.mutation_id, "table": e.table, "row_id": e.row_id, "op": "delete", "base_version": e.base_version});
    }
    json!({"mutation_id": e.mutation_id, "table": e.table, "row_id": e.row_id, "op": "upsert", "base_version": e.base_version, "fields": e.fields})
}

/// The asset hashes a waiting change refers to.
pub fn referenced_assets(e: &OutboxEntry) -> Vec<String> {
    let f = &e.fields;
    let found = match e.table.as_str() {
        "blocks" => f.get("attrs").and_then(|a| a.get("asset")).and_then(Value::as_str),
        "pages" => f.get("cover").and_then(Value::as_str),
        "assets" => f.get("sha256").and_then(Value::as_str),
        _ => None,
    };
    found.filter(|s| is_sha256(s)).map(|s| vec![s.to_string()]).unwrap_or_default()
}

/// Upload the files of `entries` that the server isn't known to have. A file
/// we don't have here came from the server in the first place: nothing to do.
async fn upload_assets(db: &Db, client: &Client, cache: &AssetCache, entries: &[OutboxEntry], report: &mut RoundReport) -> Result<(), SyncError> {
    let mut wanted: BTreeSet<String> = entries.iter().flat_map(referenced_assets).collect();
    wanted = with_db(db, |c| {
        let mut keep = BTreeSet::new();
        for sha in wanted {
            let known: bool = c.query_row("SELECT COUNT(*) FROM asset_uploads WHERE sha256 = ?1", [&sha], |r| r.get::<_, i64>(0))? > 0;
            if !known {
                keep.insert(sha);
            }
        }
        Ok(keep)
    })?;
    for sha in wanted {
        if let Some(bytes) = cache.read(&sha) {
            let mime = with_db(db, |c| Ok(crate::assets::mime_of(c, &sha, &bytes)))?;
            client.put_asset(&sha, &mime, bytes).await?;
            report.uploaded_assets += 1;
        }
        with_db(db, |c| {
            c.execute("INSERT OR IGNORE INTO asset_uploads (sha256) VALUES (?1)", [&sha])?;
            Ok(())
        })?;
    }
    Ok(())
}

const DONE_STATUSES: [&str; 6] = ["applied", "merged", "duplicate", "restored", "ignored_deleted", "rejected"];

/// Store rows the server sent (a pushed row, its extra rows, or a pull page).
/// Returns how many changed visibly; fills the report's changed pages/tables.
fn store_rows(tx: &Connection, rows: &[(Table, mutation::Patch)], report: &mut RoundReport) -> Result<usize, AppError> {
    let mut touched = BTreeSet::new();
    let mut changed = 0;
    for (table, row) in rows {
        if mutation::apply_remote(tx, *table, row, &mut touched)? {
            changed += 1;
            report.changed_tables.insert(table.name().to_string());
            if *table == Table::Pages {
                // A database row's database view must refresh too.
                if let Some(db) = row.get("database_id").and_then(Value::as_str) {
                    report.changed_pages.insert(db.to_string());
                }
            }
            if matches!(table, Table::Properties | Table::Views) {
                if let Some(db) = row.get("database_id").and_then(Value::as_str) {
                    report.changed_pages.insert(db.to_string());
                }
            }
        }
    }
    search::reindex_pages(tx, &touched)?;
    report.changed_pages.extend(touched);
    Ok(changed)
}

fn parse_change(c: &Change) -> Option<(Table, mutation::Patch)> {
    match (Table::from_name(&c.table), &c.row) {
        (Some(t), Value::Object(row)) => Some((t, row.clone())),
        _ => {
            eprintln!("sync: skipping a row of unknown table '{}'", c.table);
            None
        }
    }
}

async fn push_all(db: &Db, client: &Client, cache: &AssetCache, report: &mut RoundReport) -> Result<(), SyncError> {
    // Bounded: if the user keeps editing during the round, the rest waits for the next one.
    for _ in 0..50 {
        let entries = with_db(db, |c| mutation::pending_outbox(c, PUSH_BATCH))?;
        if entries.is_empty() {
            return Ok(());
        }
        upload_assets(db, client, cache, &entries, report).await?;
        let batch: Vec<Value> = entries.iter().map(to_wire).collect();
        let results = client.push(&batch).await?;

        let answered = with_db(db, |c| {
            let tx = c.transaction()?;
            let mut answered = 0;
            for r in &results {
                let Some(sent) = entries.iter().find(|e| e.mutation_id == r.mutation_id) else { continue };
                if !DONE_STATUSES.contains(&r.status.as_str()) {
                    eprintln!("sync: unknown push status '{}' for {}; keeping it", r.status, r.mutation_id);
                    continue;
                }
                answered += 1;
                match r.status.as_str() {
                    "merged" => report.merged += 1,
                    "restored" => report.restored += 1,
                    "ignored_deleted" => report.ignored_deleted += 1,
                    "rejected" => {
                        report.rejected += 1;
                        eprintln!("sync: server rejected {} {} {}: {}", sent.op, sent.table, sent.row_id, r.error.clone().unwrap_or(Value::Null));
                    }
                    _ => {}
                }
                // Removed only if unchanged since it was sent (see mutation::remove_outbox).
                mutation::remove_outbox(&tx, &r.mutation_id)?;
                let mut rows = Vec::new();
                if let (Some(Value::Object(row)), Some(t)) = (&r.row, Table::from_name(&sent.table)) {
                    rows.push((t, row.clone()));
                }
                rows.extend(r.extra_rows.iter().filter_map(parse_change));
                let n = store_rows(&tx, &rows, report)?;
                report.changed_rows += n;
            }
            tx.commit()?;
            Ok(answered)
        })?;
        report.pushed += answered;
        if answered < entries.len() {
            // The server did not answer every mutation; don't spin on it.
            return Err(SyncError::Protocol(format!("server answered {answered} of {} mutations", entries.len())));
        }
    }
    Ok(())
}

async fn pull_all(db: &Db, client: &Client, report: &mut RoundReport) -> Result<(), SyncError> {
    loop {
        let since = with_db(db, |c| settings::get(c, settings::CURSOR))?.unwrap_or_else(|| "0".into());
        let page = client.pull(&since, PULL_LIMIT).await?;
        let rows: Vec<(Table, mutation::Patch)> = page.changes.iter().filter_map(parse_change).collect();
        let cursor = page.cursor_string();
        let n = with_db(db, |c| {
            let tx = c.transaction()?;
            let n = store_rows(&tx, &rows, report)?;
            settings::set(&tx, settings::CURSOR, &cursor)?;
            tx.commit()?;
            Ok(n)
        })?;
        report.changed_rows += n;
        if !page.has_more {
            return Ok(());
        }
        if cursor == since {
            return Err(SyncError::Protocol("pull said has_more but the cursor did not move".into()));
        }
    }
}

/// Fetch an asset this Mac doesn't have yet (an image another device added).
pub async fn fetch_asset(client: &Client, cache: &AssetCache, sha: &str) -> Result<Vec<u8>, SyncError> {
    let bytes = client.get_asset(sha).await?;
    cache.write_checked(sha, &bytes)?;
    Ok(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::mutation::patch;

    #[test]
    fn wire_shape_and_asset_references() {
        let e = OutboxEntry {
            seq: 1, mutation_id: "m".into(), table: "blocks".into(), row_id: "r".into(), op: "upsert".into(),
            fields: patch(json!({"attrs": {"asset": "a".repeat(64)}})), base_version: 3,
        };
        assert_eq!(to_wire(&e)["fields"]["attrs"]["asset"], json!("a".repeat(64)));
        assert_eq!(referenced_assets(&e), vec!["a".repeat(64)]);
        let d = OutboxEntry { op: "delete".into(), fields: patch(json!({})), ..e };
        assert!(to_wire(&d).get("fields").is_none(), "a delete carries no fields");
        assert!(referenced_assets(&d).is_empty());
    }
}
