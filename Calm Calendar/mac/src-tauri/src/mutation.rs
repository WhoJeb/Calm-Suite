//! Apply-mutation: the ONLY code that writes synced tables and the outbox.
//!
//! A [`Mutation`] names a table, a row id, the row's version it was based on,
//! and a change: insert (all fields), update (a patch of fields) or delete.
//! [`apply`] runs a batch of them in one transaction and enforces:
//!
//! - `version` goes up by exactly 1 per changed row and `updated_at` is set;
//!   the base version must match the stored one, otherwise `conflict`.
//! - Updates keep only fields whose value really changes; a no-op changes
//!   nothing (no version bump, no outbox row).
//! - Deletes set `deleted_at` (a tombstone) and cascade: an event takes its
//!   overrides with it, a calendar its events and their overrides. Every
//!   cascaded row gets its own version bump and, if local, its own outbox row.
//! - Exactly one outbox row per changed row, for [`Origin::Local`] only. The
//!   payload is the changed-field patch (with `base_version` beside it), so the
//!   server can do field-level last-write-wins later.
//!
//! Origins:
//! - `Local`  — the user did it here; goes to the outbox.
//! - `Remote` — came from the server (sync pull, see `apply_remote_rows`); no outbox.
//! - `Seed`   — first-run sample data; no outbox, and the row is marked
//!   `seeded = 1`. A first sync can drop seeded rows instead of uploading
//!   sample data. If the user later changes a seeded row (or creates something
//!   that points at one), the row is "adopted": `seeded` is cleared and its
//!   full current state goes to the outbox as an insert, because the server has
//!   never seen it. Deleting a never-adopted seeded row needs no outbox row.

use chrono::{SecondsFormat, Utc};
use rusqlite::types::Value as SqlValue;
use rusqlite::{Connection, OptionalExtension, Transaction, params_from_iter};
use serde_json::{Map, Value, json};
use uuid::Uuid;

use crate::error::{AppError, AppResult};

pub type Patch = Map<String, Value>;

pub fn now() -> String {
    Utc::now().to_rfc3339_opts(SecondsFormat::Millis, true)
}

pub fn new_id() -> String {
    Uuid::new_v4().to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Origin {
    Local,
    Remote,
    Seed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Table {
    Calendars,
    Labels,
    Events,
    EventOverrides,
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Text,
    OptText,
    Int,
    Bool,
    OptBool,
    /// JSON array stored as text, NOT NULL.
    Json,
    /// JSON array stored as text, or NULL.
    OptJson,
}

use Kind::*;

struct Spec {
    name: &'static str,
    columns: &'static [(&'static str, Kind)],
    /// (child table, child's foreign-key column): tombstoned along with this row.
    children: &'static [(Table, &'static str)],
}

impl Table {
    pub fn name(self) -> &'static str {
        self.spec().name
    }

    fn spec(self) -> &'static Spec {
        match self {
            Table::Calendars => &Spec {
                name: "calendars",
                columns: &[("name", Text), ("colour", Text), ("glyph", Text), ("sort_order", Int),
                           ("default_reminders", Json), ("hidden", Bool)],
                children: &[(Table::Events, "calendar_id")],
            },
            Table::Labels => &Spec { name: "labels", columns: &[("name", Text), ("colour", Text)], children: &[] },
            Table::Events => &Spec {
                name: "events",
                columns: &[("calendar_id", Text), ("title", Text), ("description", Text), ("location", Text),
                           ("all_day", Bool), ("start", Text), ("end", Text), ("timezone", OptText),
                           ("rrule", OptText), ("exdates", Json), ("label_ids", Json), ("attendees", Json),
                           ("reminders", Json)],
                children: &[(Table::EventOverrides, "event_id")],
            },
            Table::EventOverrides => &Spec {
                name: "event_overrides",
                columns: &[("event_id", Text), ("recurrence_id", Text), ("title", OptText), ("description", OptText),
                           ("location", OptText), ("start", OptText), ("end", OptText), ("calendar_id", OptText),
                           ("all_day", OptBool), ("timezone", OptText), ("label_ids", OptJson),
                           ("attendees", OptJson), ("reminders", OptJson), ("cancelled", Bool), ("detached", Bool)],
                children: &[],
            },
        }
    }

    fn kind(self, col: &str) -> Option<Kind> {
        self.spec().columns.iter().find(|(c, _)| *c == col).map(|(_, k)| *k)
    }

    /// Rows this row points at, which must be adopted before it if seeded.
    fn parents(self, row: &Patch) -> Vec<(Table, String)> {
        let s = |k: &str| row.get(k).and_then(Value::as_str).map(str::to_string);
        let labels = |row: &Patch| -> Vec<(Table, String)> {
            row.get("label_ids").and_then(Value::as_array).into_iter().flatten()
                .filter_map(|v| v.as_str().map(|id| (Table::Labels, id.to_string()))).collect()
        };
        let mut out = Vec::new();
        match self {
            Table::Events => {
                out.extend(s("calendar_id").map(|id| (Table::Calendars, id)));
                out.extend(labels(row));
            }
            Table::EventOverrides => {
                out.extend(s("event_id").map(|id| (Table::Events, id)));
                out.extend(s("calendar_id").map(|id| (Table::Calendars, id)));
                out.extend(labels(row));
            }
            _ => {}
        }
        out
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Change {
    Insert(Patch),
    Update(Patch),
    Delete,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Mutation {
    pub table: Table,
    pub row_id: String,
    /// The row version this change is based on (0 for an insert).
    pub base_version: i64,
    pub change: Change,
}

impl Mutation {
    pub fn insert(table: Table, row_id: &str, fields: Patch) -> Mutation {
        Mutation { table, row_id: row_id.into(), base_version: 0, change: Change::Insert(fields) }
    }
    pub fn update(table: Table, row_id: &str, base_version: i64, patch: Patch) -> Mutation {
        Mutation { table, row_id: row_id.into(), base_version, change: Change::Update(patch) }
    }
    pub fn delete(table: Table, row_id: &str, base_version: i64) -> Mutation {
        Mutation { table, row_id: row_id.into(), base_version, change: Change::Delete }
    }
}

/// What happened to one row.
#[derive(Debug, Clone, PartialEq)]
pub struct Applied {
    pub table: Table,
    pub row_id: String,
    pub version: i64,
    pub changed: bool,
}

/// Turn a typed row (Event, Calendar, …) into a patch of its data columns,
/// leaving out the sync columns the mutation module owns.
pub fn fields_of<T: serde::Serialize>(table: Table, row: &T) -> AppResult<Patch> {
    let Value::Object(map) = serde_json::to_value(row)? else {
        return Err(AppError::Internal("row is not an object".into()));
    };
    Ok(map.into_iter().filter(|(k, _)| table.kind(k).is_some()).collect())
}

// ---------------------------------------------------------------------------
// Reading rows as JSON (strict: malformed JSON columns are an error)
// ---------------------------------------------------------------------------

fn sql_to_json(table: Table, id: &str, col: &str, kind: Kind, v: SqlValue) -> AppResult<Value> {
    let bad = |why: String| {
        eprintln!("malformed {}.{col} in row {id}: {why}", table.name());
        AppError::Data(format!("{}.{col} of row {id}: {why}", table.name()))
    };
    Ok(match (kind, v) {
        (_, SqlValue::Null) if matches!(kind, OptText | OptBool | OptJson) => Value::Null,
        (Text | OptText, SqlValue::Text(s)) => Value::String(s),
        (Int, SqlValue::Integer(n)) => json!(n),
        (Bool | OptBool, SqlValue::Integer(n)) => Value::Bool(n != 0),
        (Json | OptJson, SqlValue::Text(s)) => serde_json::from_str(&s).map_err(|e| bad(e.to_string()))?,
        (_, other) => return Err(bad(format!("unexpected value {other:?}"))),
    })
}

/// Read rows of `table` matching `cond` as JSON objects (data + sync columns).
pub fn read_rows(conn: &Connection, table: Table, cond: &str, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<Patch>> {
    let spec = table.spec();
    let cols: Vec<String> = spec.columns.iter().map(|(c, _)| format!("\"{c}\"")).collect();
    let sql = format!(
        "SELECT id, created_at, updated_at, version, deleted_at, seeded, {} FROM {} WHERE {cond}",
        cols.join(", "), spec.name
    );
    let mut stmt = conn.prepare(&sql)?;
    let mut rows = stmt.query(args)?;
    let mut out = Vec::new();
    while let Some(row) = rows.next()? {
        let id: String = row.get(0)?;
        let mut m = Map::new();
        m.insert("id".into(), json!(id));
        m.insert("created_at".into(), json!(row.get::<_, String>(1)?));
        m.insert("updated_at".into(), json!(row.get::<_, String>(2)?));
        m.insert("version".into(), json!(row.get::<_, i64>(3)?));
        m.insert("deleted_at".into(), json!(row.get::<_, Option<String>>(4)?));
        m.insert("seeded".into(), json!(row.get::<_, bool>(5)?));
        for (i, (c, k)) in spec.columns.iter().enumerate() {
            let v: SqlValue = row.get(6 + i)?;
            m.insert((*c).into(), sql_to_json(table, &id, c, *k, v)?);
        }
        out.push(m);
    }
    Ok(out)
}

/// Like [`read_typed`], but a malformed row is logged and skipped instead of
/// failing the whole read. Only for display (the month view): the editor reads
/// strictly, so a malformed row can never be saved over.
pub fn read_typed_skipping_bad<T: serde::de::DeserializeOwned>(conn: &Connection, table: Table, cond: &str, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<T>> {
    let spec = table.spec();
    let ids: Vec<String> = {
        let mut stmt = conn.prepare(&format!("SELECT id FROM {} WHERE {cond}", spec.name))?;
        stmt.query_map(args, |r| r.get(0))?.collect::<Result<_, _>>()?
    };
    let mut out = Vec::new();
    for id in ids {
        match read_typed::<T>(conn, table, "id = ?1", &[&id]) {
            Ok(mut rows) => out.extend(rows.pop()),
            Err(AppError::Data(why)) => eprintln!("skipping {} {id}: {why}", spec.name),
            Err(e) => return Err(e),
        }
    }
    Ok(out)
}

/// Read rows and turn them into a typed struct.
pub fn read_typed<T: serde::de::DeserializeOwned>(conn: &Connection, table: Table, cond: &str, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<T>> {
    read_rows(conn, table, cond, args)?
        .into_iter()
        .map(|m| serde_json::from_value(Value::Object(m)).map_err(|e| AppError::Data(format!("{}: {e}", table.name()))))
        .collect()
}

fn read_one(conn: &Connection, table: Table, id: &str) -> AppResult<Option<Patch>> {
    Ok(read_rows(conn, table, "id = ?1", &[&id])?.pop())
}

// ---------------------------------------------------------------------------
// Writing
// ---------------------------------------------------------------------------

fn json_to_sql(table: Table, col: &str, kind: Kind, v: &Value) -> AppResult<SqlValue> {
    let bad = || AppError::Invalid(format!("{}.{col}: unexpected value {v}", table.name()));
    Ok(match (kind, v) {
        (OptText | OptBool | OptJson, Value::Null) => SqlValue::Null,
        (Text | OptText, Value::String(s)) => SqlValue::Text(s.clone()),
        (Int, Value::Number(n)) => SqlValue::Integer(n.as_i64().ok_or_else(bad)?),
        (Bool | OptBool, Value::Bool(b)) => SqlValue::Integer(*b as i64),
        (Json | OptJson, v @ (Value::Array(_) | Value::Object(_))) => SqlValue::Text(v.to_string()),
        _ => return Err(bad()),
    })
}

fn check_columns(table: Table, patch: &Patch) -> AppResult<()> {
    for k in patch.keys() {
        if table.kind(k).is_none() {
            return Err(AppError::Invalid(format!("{} has no field '{k}'", table.name())));
        }
    }
    Ok(())
}

fn append_outbox(tx: &Transaction, table: Table, row_id: &str, op: &str, patch: &Patch, base_version: i64) -> AppResult<()> {
    tx.execute(
        r#"INSERT INTO outbox (mutation_id, "table", row_id, op, payload, base_version, created_at)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)"#,
        rusqlite::params![new_id(), table.name(), row_id, op, Value::Object(patch.clone()).to_string(), base_version, now()],
    )?;
    Ok(())
}

fn data_fields(table: Table, row: &Patch) -> Patch {
    row.iter().filter(|(k, _)| table.kind(k).is_some()).map(|(k, v)| (k.clone(), v.clone())).collect()
}

/// Clear `seeded` on a row (and, first, on the rows it points at) and send its
/// full state to the outbox as an insert: the server has never seen it.
fn adopt(tx: &Transaction, table: Table, id: &str) -> AppResult<()> {
    let Some(row) = read_one(tx, table, id)? else { return Ok(()) };
    if row.get("seeded") != Some(&Value::Bool(true)) {
        return Ok(());
    }
    tx.execute(&format!("UPDATE {} SET seeded = 0 WHERE id = ?1", table.name()), [id])?;
    adopt_parents(tx, table, &row)?;
    if row.get("deleted_at").is_some_and(|v| !v.is_null()) {
        return Ok(()); // a deleted sample row is never uploaded
    }
    append_outbox(tx, table, id, "insert", &data_fields(table, &row), 0)
}

fn adopt_parents(tx: &Transaction, table: Table, row: &Patch) -> AppResult<()> {
    for (t, id) in table.parents(row) {
        adopt(tx, t, &id)?;
    }
    Ok(())
}

fn conflict(table: Table, id: &str, base: i64, current: i64) -> AppError {
    AppError::Conflict(format!("{} {id} is at version {current}, change was based on {base}", table.name()))
}

/// Apply one mutation inside an open transaction.
pub fn apply_in(tx: &Transaction, m: &Mutation, origin: Origin) -> AppResult<Applied> {
    let table = m.table;
    let name = table.name();
    let ts = now();
    let current = read_one(tx, table, &m.row_id)?;
    let local = origin == Origin::Local;
    let was_seeded = current.as_ref().is_some_and(|r| r.get("seeded") == Some(&Value::Bool(true)));
    let live_version = |row: &Option<Patch>| -> AppResult<i64> {
        let row = row.as_ref().filter(|r| r.get("deleted_at").is_some_and(Value::is_null))
            .ok_or_else(|| AppError::NotFound(format!("{name} {}", m.row_id)))?;
        let v = row["version"].as_i64().unwrap_or(0);
        if v != m.base_version {
            return Err(conflict(table, &m.row_id, m.base_version, v));
        }
        Ok(v)
    };

    match &m.change {
        Change::Insert(fields) => {
            check_columns(table, fields)?;
            if let Some(row) = &current {
                return Err(conflict(table, &m.row_id, 0, row["version"].as_i64().unwrap_or(0)));
            }
            if m.base_version != 0 {
                return Err(AppError::Invalid("an insert must have base version 0".into()));
            }
            let mut cols = vec!["id".to_string(), "created_at".into(), "updated_at".into(), "version".into(), "seeded".into()];
            let mut vals = vec![SqlValue::Text(m.row_id.clone()), SqlValue::Text(ts.clone()), SqlValue::Text(ts),
                                SqlValue::Integer(1), SqlValue::Integer((origin == Origin::Seed) as i64)];
            for (k, v) in fields {
                cols.push(format!("\"{k}\""));
                vals.push(json_to_sql(table, k, table.kind(k).unwrap(), v)?);
            }
            let marks: Vec<String> = (1..=vals.len()).map(|i| format!("?{i}")).collect();
            tx.execute(&format!("INSERT INTO {name} ({}) VALUES ({})", cols.join(", "), marks.join(", ")), params_from_iter(vals))?;
            if local {
                let row = read_one(tx, table, &m.row_id)?.unwrap_or_default();
                adopt_parents(tx, table, &row)?;
                append_outbox(tx, table, &m.row_id, "insert", &data_fields(table, &row), 0)?;
            }
            journal(tx, table, &m.row_id, JournalOp::Insert, &Patch::new())?;
            Ok(Applied { table, row_id: m.row_id.clone(), version: 1, changed: true })
        }
        Change::Update(patch) => {
            check_columns(table, patch)?;
            let version = live_version(&current)?;
            let row = current.as_ref().unwrap();
            let diff: Patch = patch.iter().filter(|(k, v)| row.get(*k) != Some(v)).map(|(k, v)| (k.clone(), v.clone())).collect();
            if diff.is_empty() {
                return Ok(Applied { table, row_id: m.row_id.clone(), version, changed: false });
            }
            let mut sets = vec!["updated_at = ?1".to_string(), "version = ?2".into()];
            let mut vals = vec![SqlValue::Text(ts), SqlValue::Integer(version + 1)];
            for (k, v) in &diff {
                vals.push(json_to_sql(table, k, table.kind(k).unwrap(), v)?);
                sets.push(format!("\"{k}\" = ?{}", vals.len()));
            }
            vals.push(SqlValue::Text(m.row_id.clone()));
            tx.execute(&format!("UPDATE {name} SET {} WHERE id = ?{}", sets.join(", "), vals.len()), params_from_iter(vals))?;
            let before: Patch = diff.keys().map(|k| (k.clone(), row.get(k).cloned().unwrap_or(Value::Null))).collect();
            journal(tx, table, &m.row_id, JournalOp::Update, &before)?;
            if local {
                if was_seeded {
                    adopt(tx, table, &m.row_id)?; // sends the full new state as an insert
                } else {
                    let mut after = row.clone();
                    after.extend(diff.clone());
                    adopt_parents(tx, table, &after)?;
                    append_outbox(tx, table, &m.row_id, "update", &diff, version)?;
                }
            }
            Ok(Applied { table, row_id: m.row_id.clone(), version: version + 1, changed: true })
        }
        Change::Delete => {
            let version = live_version(&current)?;
            // Children first, each with its own version bump and outbox row.
            for (child, fk) in table.spec().children {
                let kids = read_rows(tx, *child, &format!("{fk} = ?1 AND deleted_at IS NULL"), &[&m.row_id])?;
                for kid in kids {
                    let kid_id = kid["id"].as_str().unwrap_or_default().to_string();
                    let kid_version = kid["version"].as_i64().unwrap_or(0);
                    apply_in(tx, &Mutation::delete(*child, &kid_id, kid_version), origin)?;
                }
            }
            tx.execute(
                &format!("UPDATE {name} SET deleted_at = ?1, updated_at = ?1, version = ?2 WHERE id = ?3"),
                rusqlite::params![ts, version + 1, m.row_id],
            )?;
            if let Some(row) = &current {
                journal(tx, table, &m.row_id, JournalOp::Delete, &data_fields(table, row))?;
            }
            if local && !was_seeded {
                let mut patch = Patch::new();
                patch.insert("deleted_at".into(), json!(ts));
                append_outbox(tx, table, &m.row_id, "delete", &patch, version)?;
            }
            Ok(Applied { table, row_id: m.row_id.clone(), version: version + 1, changed: true })
        }
    }
}

/// Apply a batch of mutations in one transaction (all or nothing).
pub fn apply(conn: &mut Connection, mutations: &[Mutation], origin: Origin) -> AppResult<Vec<Applied>> {
    let tx = conn.transaction()?;
    let mut out = Vec::with_capacity(mutations.len());
    for m in mutations {
        out.push(apply_in(&tx, m, origin)?);
    }
    tx.commit()?;
    Ok(out)
}

/// For the future sync pull: apply changes that came from the server. Same
/// rules, but nothing is written to the outbox.
pub fn apply_remote(conn: &mut Connection, mutations: &[Mutation]) -> AppResult<Vec<Applied>> {
    apply(conn, mutations, Origin::Remote)
}

// ---------------------------------------------------------------------------
// Change journal (for undo)
// ---------------------------------------------------------------------------
//
// While a capture is open (`begin_capture` .. `end_capture`), every row change
// made by `apply_in` is also written to a TEMP table of this connection, with
// what is needed to invert it: nothing for an insert, the previous values of
// the changed fields for an update, and the full data fields for a delete.
// TEMP tables live only as long as the connection (cleared on restart) and
// their rows are part of the surrounding transaction, so a rolled-back write
// leaves no journal entries either. Sync pulls never run inside a capture.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum JournalOp {
    Insert,
    Update,
    Delete,
}

/// One captured row change.
#[derive(Debug, Clone, PartialEq)]
pub struct JournalEntry {
    pub table: Table,
    pub row_id: String,
    pub op: JournalOp,
    /// Insert: empty. Update: previous values of the changed fields. Delete: all data fields.
    pub before: Patch,
}

fn capturing(conn: &Connection) -> AppResult<bool> {
    Ok(conn
        .query_row("SELECT 1 FROM temp.sqlite_master WHERE type = 'table' AND name = 'mutation_journal'", [], |_| Ok(()))
        .optional()?
        .is_some())
}

fn journal(tx: &Transaction, table: Table, row_id: &str, op: JournalOp, before: &Patch) -> AppResult<()> {
    if !capturing(tx)? {
        return Ok(());
    }
    let op = match op {
        JournalOp::Insert => "insert",
        JournalOp::Update => "update",
        JournalOp::Delete => "delete",
    };
    tx.execute(
        "INSERT INTO temp.mutation_journal (tbl, row_id, op, before) VALUES (?1, ?2, ?3, ?4)",
        rusqlite::params![table.name(), row_id, op, Value::Object(before.clone()).to_string()],
    )?;
    Ok(())
}

/// Start recording row changes on this connection (drops any open capture).
pub fn begin_capture(conn: &Connection) -> AppResult<()> {
    conn.execute_batch(
        "DROP TABLE IF EXISTS temp.mutation_journal;
         CREATE TEMP TABLE mutation_journal (seq INTEGER PRIMARY KEY AUTOINCREMENT, tbl TEXT NOT NULL,
                                             row_id TEXT NOT NULL, op TEXT NOT NULL, before TEXT NOT NULL);",
    )?;
    Ok(())
}

/// Stop recording and return the changes made since `begin_capture`, in order.
pub fn end_capture(conn: &Connection) -> AppResult<Vec<JournalEntry>> {
    if !capturing(conn)? {
        return Ok(vec![]);
    }
    let mut out = Vec::new();
    {
        let mut stmt = conn.prepare("SELECT tbl, row_id, op, before FROM temp.mutation_journal ORDER BY seq")?;
        let rows = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, String>(3)?)))?;
        for row in rows {
            let (tbl, row_id, op, before) = row?;
            let Some(table) = Table::from_name(&tbl) else { continue };
            let op = match op.as_str() {
                "insert" => JournalOp::Insert,
                "update" => JournalOp::Update,
                _ => JournalOp::Delete,
            };
            let before = match serde_json::from_str(&before) {
                Ok(Value::Object(m)) => m,
                _ => Patch::new(),
            };
            out.push(JournalEntry { table, row_id, op, before });
        }
    }
    conn.execute_batch("DROP TABLE IF EXISTS temp.mutation_journal")?;
    Ok(out)
}

/// A row with its sync columns, live or tombstoned (None if it never existed).
pub fn read_any(conn: &Connection, table: Table, id: &str) -> AppResult<Option<Patch>> {
    read_one(conn, table, id)
}

/// The data fields of a row read with [`read_rows`] (sync columns left out).
pub fn data_of(table: Table, row: &Patch) -> Patch {
    data_fields(table, row)
}

// ---------------------------------------------------------------------------
// Purging old tombstones (emptying the trash)
// ---------------------------------------------------------------------------

/// Really remove tombstones deleted before `cutoff` (RFC 3339 UTC; ISO strings
/// compare in time order). Only rows with no outbox entry are removed (their
/// deletion has been pushed, or never needs to be), children before parents,
/// and a parent only once nothing points at it any more. Returns the removed
/// (table, id) pairs.
pub fn purge_tombstones(conn: &mut Connection, cutoff: &str) -> AppResult<Vec<(Table, String)>> {
    let tx = conn.transaction()?;
    let not_pending = r#"NOT EXISTS (SELECT 1 FROM outbox o WHERE o.row_id = t.id)"#;
    let steps: [(Table, &str); 4] = [
        (Table::EventOverrides, ""),
        (Table::Events, "AND NOT EXISTS (SELECT 1 FROM event_overrides c WHERE c.event_id = t.id)"),
        (Table::Calendars, "AND NOT EXISTS (SELECT 1 FROM events c WHERE c.calendar_id = t.id)"),
        (Table::Labels, ""),
    ];
    let mut removed = Vec::new();
    for (table, extra) in steps {
        let name = table.name();
        let cond = format!("t.deleted_at IS NOT NULL AND t.deleted_at < ?1 AND {not_pending} {extra}");
        let ids: Vec<String> = {
            let mut stmt = tx.prepare(&format!("SELECT t.id FROM {name} t WHERE {cond}"))?;
            stmt.query_map([cutoff], |r| r.get(0))?.collect::<Result<_, _>>()?
        };
        for id in ids {
            tx.execute(&format!("DELETE FROM {name} WHERE id = ?1"), [&id])?;
            removed.push((table, id));
        }
    }
    tx.commit()?;
    Ok(removed)
}

// ---------------------------------------------------------------------------
// Sync support: the outbox, rows from the server, seed rows
// ---------------------------------------------------------------------------

impl Table {
    /// All synced tables, parents before children.
    pub const ALL: [Table; 4] = [Table::Calendars, Table::Labels, Table::Events, Table::EventOverrides];

    pub fn from_name(name: &str) -> Option<Table> {
        Table::ALL.into_iter().find(|t| t.name() == name)
    }

    /// Is this a data column of the table?
    pub fn has_column(self, col: &str) -> bool {
        self.kind(col).is_some()
    }

    /// The data columns, in schema order.
    pub fn columns(self) -> impl Iterator<Item = &'static str> {
        self.spec().columns.iter().map(|(c, _)| *c)
    }

    /// Can `v` be stored in column `col`? (Type check only.)
    pub fn accepts(self, col: &str, v: &Value) -> bool {
        self.kind(col).is_some_and(|k| json_to_sql(self, col, k, v).is_ok())
    }

    /// Columns that stay on this device and are never synced.
    pub fn local_only_columns(self) -> &'static [&'static str] {
        local_only(self)
    }
}

/// One local mutation waiting to be pushed.
#[derive(Debug, Clone, PartialEq)]
pub struct OutboxEntry {
    pub mutation_id: String,
    pub table: Option<Table>,
    pub table_name: String,
    pub row_id: String,
    /// insert | update | delete
    pub op: String,
    pub payload: Patch,
    pub base_version: i64,
}

fn outbox_entries(conn: &Connection, cond: &str, limit: Option<usize>, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<OutboxEntry>> {
    let limit = limit.map(|n| format!(" LIMIT {n}")).unwrap_or_default();
    let mut stmt = conn.prepare(&format!(
        r#"SELECT mutation_id, "table", row_id, op, payload, base_version FROM outbox WHERE {cond} ORDER BY rowid{limit}"#
    ))?;
    let rows = stmt.query_map(args, |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, String>(3)?,
            r.get::<_, String>(4)?, r.get::<_, i64>(5)?))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (mutation_id, table_name, row_id, op, payload, base_version) = row?;
        let payload = match serde_json::from_str::<Value>(&payload) {
            Ok(Value::Object(m)) => m,
            _ => {
                eprintln!("outbox {mutation_id}: payload is not a JSON object; sending no fields");
                Patch::new()
            }
        };
        out.push(OutboxEntry { mutation_id, table: Table::from_name(&table_name), table_name, row_id, op, payload, base_version });
    }
    Ok(out)
}

/// The oldest `limit` outbox entries, oldest first.
pub fn pending_outbox(conn: &Connection, limit: usize) -> AppResult<Vec<OutboxEntry>> {
    outbox_entries(conn, "1 = 1", Some(limit), &[])
}

pub fn outbox_len(conn: &Connection) -> AppResult<i64> {
    Ok(conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0))?)
}

/// Drop outbox entries the server has answered.
pub fn remove_outbox(conn: &mut Connection, mutation_ids: &[String]) -> AppResult<()> {
    let tx = conn.transaction()?;
    for id in mutation_ids {
        tx.execute("DELETE FROM outbox WHERE mutation_id = ?1", [id])?;
    }
    tx.commit()?;
    Ok(())
}

/// Rebuild the outbox from the rows themselves, for a device that has never
/// synced: the server has seen none of its rows, so every live, non-seeded
/// row becomes one insert of its current state (parents first). This also
/// replaces outbox rows written before migration 2, which held full row
/// snapshots instead of patches.
pub fn rederive_outbox(conn: &mut Connection) -> AppResult<usize> {
    let tx = conn.transaction()?;
    tx.execute("DELETE FROM outbox", [])?;
    let mut n = 0;
    for table in Table::ALL {
        for row in read_rows(&tx, table, "deleted_at IS NULL AND seeded = 0 ORDER BY created_at, id", &[])? {
            let id = row["id"].as_str().unwrap_or_default().to_string();
            append_outbox(&tx, table, &id, "insert", &data_fields(table, &row), 0)?;
            n += 1;
        }
    }
    tx.commit()?;
    Ok(n)
}

/// First sync, server already has calendars: drop the sample rows nobody
/// edited (still `seeded`), so this device takes the server's data instead.
pub fn drop_unadopted_seed(conn: &mut Connection) -> AppResult<usize> {
    let tx = conn.transaction()?;
    let mut n = 0;
    for table in Table::ALL.into_iter().rev() {
        for row in read_rows(&tx, table, "deleted_at IS NULL AND seeded = 1", &[])? {
            let id = row["id"].as_str().unwrap_or_default().to_string();
            // It may already have been tombstoned by a cascade in this loop.
            if let Some(cur) = read_one(&tx, table, &id)? {
                if cur["deleted_at"].is_null() {
                    apply_in(&tx, &Mutation::delete(table, &id, cur["version"].as_i64().unwrap_or(0)), Origin::Seed)?;
                    n += 1;
                }
            }
        }
    }
    tx.commit()?;
    Ok(n)
}

/// First sync, server is empty: the sample rows become this user's real
/// data and are queued for upload like any local create.
pub fn adopt_all_seeded(conn: &mut Connection) -> AppResult<usize> {
    let tx = conn.transaction()?;
    let mut n = 0;
    for table in Table::ALL {
        for row in read_rows(&tx, table, "deleted_at IS NULL AND seeded = 1 ORDER BY created_at, id", &[])? {
            adopt(&tx, table, row["id"].as_str().unwrap_or_default())?;
            n += 1;
        }
    }
    tx.commit()?;
    Ok(n)
}

/// A row as the server has it, already mapped to local column names.
#[derive(Debug, Clone, PartialEq)]
pub struct RemoteRow {
    pub table: Table,
    pub id: String,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
    /// Data columns (only known ones; local-only columns are never here).
    pub fields: Patch,
}

/// Local-only columns, kept as they are when a server row replaces a local one.
fn local_only(table: Table) -> &'static [&'static str] {
    match table {
        Table::Calendars => &["hidden"],
        Table::EventOverrides => &["detached"],
        _ => &[],
    }
}

/// Defaults for NOT NULL columns a server row might lack.
fn default_for(kind: Kind) -> Value {
    match kind {
        Text => json!(""),
        Int => json!(0),
        Bool => json!(false),
        Json => json!([]),
        OptText | OptBool | OptJson => Value::Null,
    }
}

/// The pending local changes of one row: the merged changed fields of its
/// outbox entries (oldest first), and whether one of them deletes it.
fn pending_of(tx: &Transaction, table: Table, id: &str) -> AppResult<Option<(Patch, bool)>> {
    let entries = outbox_entries(tx, r#""table" = ?1 AND row_id = ?2"#, None, &[&table.name(), &id])?;
    if entries.is_empty() {
        return Ok(None);
    }
    let mut fields = Patch::new();
    let mut deleted = false;
    for e in entries {
        if e.op == "delete" {
            deleted = true;
        } else {
            fields.extend(e.payload.into_iter().filter(|(k, _)| table.kind(k).is_some()));
        }
    }
    Ok(Some((fields, deleted)))
}

/// Write one server row (origin remote: no outbox). A row without pending
/// local changes is replaced by the server row; a row with pending changes
/// takes the server row and gets its pending fields re-applied on top
/// (rebase), so they are still pushed next. Local-only columns (`hidden`,
/// `detached`) are kept. A server tombstone always wins. Returns true when
/// the local row changed.
///
/// No cascades: the server sends every tombstone itself. Call with foreign
/// keys off (see [`apply_remote_rows`]); rows can arrive before their parents.
pub fn apply_remote_row(tx: &Transaction, r: &RemoteRow) -> AppResult<bool> {
    let table = r.table;
    let spec = table.spec();
    let current = read_one(tx, table, &r.id)?;
    let pending = pending_of(tx, table, &r.id)?;

    let mut data = Patch::new();
    for (col, kind) in spec.columns {
        let v = if local_only(table).contains(col) {
            current.as_ref().and_then(|c| c.get(*col).cloned()).unwrap_or_else(|| default_for(*kind))
        } else {
            r.fields.get(*col).cloned().unwrap_or_else(|| default_for(*kind))
        };
        data.insert((*col).to_string(), v);
    }
    let mut deleted_at = r.deleted_at.clone();
    if let Some((fields, pending_delete)) = &pending {
        if deleted_at.is_none() {
            data.extend(fields.clone());
            if *pending_delete {
                deleted_at = current.as_ref().and_then(|c| c["deleted_at"].as_str().map(str::to_string)).or_else(|| Some(now()));
            }
        }
    }
    // Two devices may have overridden the same occurrence. Keep one (the
    // smaller id, on every device) and delete the other through the outbox.
    if table == Table::EventOverrides && deleted_at.is_none() {
        let others = read_rows(tx, table, "event_id = ?1 AND recurrence_id = ?2 AND deleted_at IS NULL AND id <> ?3",
                               &[&data["event_id"].as_str().unwrap_or_default(), &data["recurrence_id"].as_str().unwrap_or_default(), &r.id])?;
        for other in others {
            let other_id = other["id"].as_str().unwrap_or_default().to_string();
            if other_id < r.id {
                eprintln!("override {} duplicates {other_id} for the same occurrence; deleting it", r.id);
                deleted_at = Some(now());
                append_outbox(tx, table, &r.id, "delete", &Patch::from_iter([("deleted_at".to_string(), json!(deleted_at))]), r.version)?;
            } else {
                eprintln!("override {other_id} duplicates {} for the same occurrence; deleting it", r.id);
                apply_in(tx, &Mutation::delete(table, &other_id, other["version"].as_i64().unwrap_or(0)), Origin::Local)?;
            }
        }
    }

    let mut cols = vec!["id".to_string(), "created_at".into(), "updated_at".into(), "version".into(), "deleted_at".into(), "seeded".into()];
    let mut vals = vec![SqlValue::Text(r.id.clone()), SqlValue::Text(r.created_at.clone()), SqlValue::Text(r.updated_at.clone()),
                        SqlValue::Integer(r.version), deleted_at.clone().map(SqlValue::Text).unwrap_or(SqlValue::Null), SqlValue::Integer(0)];
    for (col, kind) in spec.columns {
        cols.push(format!("\"{col}\""));
        vals.push(json_to_sql(table, col, *kind, &data[*col])?);
    }

    // Did anything a reader sees change?
    let changed = match &current {
        None => true,
        Some(c) => {
            c["deleted_at"].is_null() != deleted_at.is_none()
                || spec.columns.iter().any(|(col, _)| c.get(*col) != data.get(*col))
        }
    };
    if current.is_some() {
        let sets: Vec<String> = cols.iter().enumerate().skip(1).map(|(i, c)| format!("{c} = ?{}", i + 1)).collect();
        tx.execute(&format!("UPDATE {} SET {} WHERE id = ?1", spec.name, sets.join(", ")), params_from_iter(vals))?;
    } else {
        let marks: Vec<String> = (1..=vals.len()).map(|i| format!("?{i}")).collect();
        tx.execute(&format!("INSERT INTO {} ({}) VALUES ({})", spec.name, cols.join(", "), marks.join(", ")), params_from_iter(vals))?;
    }
    Ok(changed)
}

/// Apply rows from the server in one transaction, then run `finish` (e.g. to
/// store the pull cursor) in the same transaction. Foreign keys are off while
/// this runs, because the server sends rows in change order, which can put an
/// event before its calendar. Returns how many rows changed.
pub fn apply_remote_rows(conn: &mut Connection, rows: &[RemoteRow], finish: impl FnOnce(&Transaction) -> AppResult<()>) -> AppResult<usize> {
    conn.pragma_update(None, "foreign_keys", "OFF")?;
    let result = (|| {
        let tx = conn.transaction()?;
        let mut changed = 0;
        for r in rows {
            if apply_remote_row(&tx, r)? {
                changed += 1;
            }
        }
        finish(&tx)?;
        tx.commit()?;
        Ok(changed)
    })();
    conn.pragma_update(None, "foreign_keys", "ON")?;
    result
}

/// Does a live row exist?
pub fn exists(conn: &Connection, table: Table, id: &str) -> AppResult<bool> {
    Ok(conn
        .query_row(&format!("SELECT 1 FROM {} WHERE id = ?1 AND deleted_at IS NULL", table.name()), [id], |_| Ok(()))
        .optional()?
        .is_some())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;

    fn outbox(conn: &Connection) -> Vec<(String, String, String, Value, i64)> {
        let mut stmt = conn.prepare(r#"SELECT "table", row_id, op, payload, base_version FROM outbox ORDER BY rowid"#).unwrap();
        stmt.query_map([], |r| {
            let p: String = r.get(3)?;
            Ok((r.get(0)?, r.get(1)?, r.get(2)?, serde_json::from_str(&p).unwrap(), r.get(4)?))
        }).unwrap().collect::<Result<_, _>>().unwrap()
    }

    fn obj(v: Value) -> Patch {
        v.as_object().unwrap().clone()
    }

    fn calendar(id: &str) -> Mutation {
        Mutation::insert(Table::Calendars, id, obj(json!({
            "name": "Work", "colour": "#333", "glyph": "●", "sort_order": 0, "default_reminders": [], "hidden": false
        })))
    }

    fn event(id: &str, cal: &str) -> Mutation {
        Mutation::insert(Table::Events, id, obj(json!({
            "calendar_id": cal, "title": "T", "description": "", "location": "", "all_day": false,
            "start": "2027-01-04T10:00:00", "end": "2027-01-04T11:00:00", "timezone": "UTC", "rrule": "FREQ=WEEKLY",
            "exdates": [], "label_ids": [], "attendees": [], "reminders": []
        })))
    }

    fn override_(id: &str, ev: &str) -> Mutation {
        Mutation::insert(Table::EventOverrides, id, obj(json!({
            "event_id": ev, "recurrence_id": "2027-01-11T10:00:00", "title": "Moved", "cancelled": false, "detached": false
        })))
    }

    fn version(conn: &Connection, table: Table, id: &str) -> i64 {
        read_one(conn, table, id).unwrap().unwrap()["version"].as_i64().unwrap()
    }

    #[test]
    fn update_bumps_version_and_records_only_changed_fields() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c")], Origin::Local).unwrap();
        let r = apply(&mut conn, &[Mutation::update(Table::Events, "e", 1, obj(json!({"title": "New", "location": ""})))], Origin::Local).unwrap();
        assert_eq!(r[0].version, 2);
        let ob = outbox(&conn);
        assert_eq!(ob.len(), 3, "one outbox row per changed row");
        assert_eq!(ob[2].2, "update");
        assert_eq!(ob[2].3, json!({"title": "New"}), "unchanged fields are not in the patch");
        assert_eq!(ob[2].4, 1, "base version recorded");
        assert_eq!(ob[1].3["start"], json!("2027-01-04T10:00:00"), "insert carries every field");
    }

    #[test]
    fn noop_update_changes_nothing() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c")], Origin::Local).unwrap();
        let r = apply(&mut conn, &[Mutation::update(Table::Events, "e", 1, obj(json!({"title": "T"})))], Origin::Local).unwrap();
        assert!(!r[0].changed);
        assert_eq!(version(&conn, Table::Events, "e"), 1);
        assert_eq!(outbox(&conn).len(), 2);
    }

    #[test]
    fn stale_base_version_is_a_conflict() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c")], Origin::Local).unwrap();
        let err = apply(&mut conn, &[Mutation::update(Table::Calendars, "c", 7, obj(json!({"name": "X"})))], Origin::Local).unwrap_err();
        assert_eq!(err.kind(), "conflict");
    }

    #[test]
    fn unknown_field_is_rejected_and_nothing_is_written() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c")], Origin::Local).unwrap();
        let err = apply(&mut conn, &[
            Mutation::update(Table::Calendars, "c", 1, obj(json!({"name": "X"}))),
            Mutation::update(Table::Calendars, "c", 2, obj(json!({"bogus": 1}))),
        ], Origin::Local).unwrap_err();
        assert_eq!(err.kind(), "invalid");
        assert_eq!(version(&conn, Table::Calendars, "c"), 1, "the whole batch rolled back");
    }

    #[test]
    fn deleting_a_calendar_cascades_to_events_and_overrides() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c"), override_("o", "e")], Origin::Local).unwrap();
        apply(&mut conn, &[Mutation::delete(Table::Calendars, "c", 1)], Origin::Local).unwrap();
        for (t, id) in [(Table::Calendars, "c"), (Table::Events, "e"), (Table::EventOverrides, "o")] {
            let row = read_one(&conn, t, id).unwrap().unwrap();
            assert!(!row["deleted_at"].is_null(), "{id} tombstoned");
            assert_eq!(row["version"], json!(2), "{id} version bumped");
        }
        let deletes: Vec<_> = outbox(&conn).into_iter().filter(|r| r.2 == "delete").map(|r| r.1).collect();
        assert_eq!(deletes, vec!["o", "e", "c"], "one outbox row per cascaded row, children first");
    }

    #[test]
    fn deleting_an_event_tombstones_its_overrides() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c"), override_("o", "e")], Origin::Local).unwrap();
        apply(&mut conn, &[Mutation::delete(Table::Events, "e", 1)], Origin::Local).unwrap();
        assert!(!read_one(&conn, Table::EventOverrides, "o").unwrap().unwrap()["deleted_at"].is_null());
    }

    #[test]
    fn remote_and_seed_write_no_outbox() {
        let mut conn = db::open_in_memory().unwrap();
        apply_remote(&mut conn, &[calendar("c"), event("e", "c")]).unwrap();
        apply_remote(&mut conn, &[Mutation::update(Table::Events, "e", 1, obj(json!({"title": "R"})))]).unwrap();
        apply(&mut conn, &[calendar("s")], Origin::Seed).unwrap();
        assert!(outbox(&conn).is_empty());
        assert_eq!(version(&conn, Table::Events, "e"), 2);
        assert_eq!(read_one(&conn, Table::Calendars, "s").unwrap().unwrap()["seeded"], json!(true));
        assert_eq!(read_one(&conn, Table::Calendars, "c").unwrap().unwrap()["seeded"], json!(false));
    }

    #[test]
    fn local_change_adopts_seeded_rows() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c")], Origin::Seed).unwrap();
        // A new local event in a seeded calendar: the calendar is uploaded first.
        apply(&mut conn, &[event("mine", "c")], Origin::Local).unwrap();
        let ob = outbox(&conn);
        assert_eq!(ob.iter().map(|r| (r.1.as_str(), r.2.as_str())).collect::<Vec<_>>(), vec![("c", "insert"), ("mine", "insert")]);
        // Editing a seeded event uploads its full state once, as an insert.
        apply(&mut conn, &[Mutation::update(Table::Events, "e", 1, obj(json!({"title": "Mine now"})))], Origin::Local).unwrap();
        let last = outbox(&conn).pop().unwrap();
        assert_eq!((last.1.as_str(), last.2.as_str(), last.4), ("e", "insert", 0));
        assert_eq!(last.3["title"], json!("Mine now"));
        assert_eq!(read_one(&conn, Table::Events, "e").unwrap().unwrap()["seeded"], json!(false));
    }

    #[test]
    fn deleting_a_seeded_row_needs_no_outbox() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c")], Origin::Seed).unwrap();
        apply(&mut conn, &[Mutation::delete(Table::Calendars, "c", 1)], Origin::Local).unwrap();
        assert!(outbox(&conn).is_empty());
    }

    #[test]
    fn malformed_json_column_is_an_error_not_empty() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[calendar("c"), event("e", "c")], Origin::Local).unwrap();
        conn.execute("UPDATE events SET exdates = 'not json' WHERE id = 'e'", []).unwrap();
        let err = read_rows(&conn, Table::Events, "id = ?1", &[&"e"]).unwrap_err();
        assert_eq!(err.kind(), "data");
        let err = apply(&mut conn, &[Mutation::update(Table::Events, "e", 1, obj(json!({"title": "x"})))], Origin::Local).unwrap_err();
        assert_eq!(err.kind(), "data", "a save cannot overwrite the unreadable value");
    }
}
