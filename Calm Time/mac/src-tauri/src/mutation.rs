//! Apply-mutation: the ONLY code that writes the synced tables and the outbox.
//!
//! Two kinds of writes come through here:
//!
//! 1. **Local changes** ([`apply`]): the user did something on this Mac. A
//!    [`Mutation`] names a table, a row id and a change: upsert (a patch of
//!    fields) or delete. Each changed row gets exactly ONE outbox row, which is
//!    what the sync client later pushes to the server (spec §4):
//!    - a new row      → op `upsert`, ALL its fields, base_version 0
//!    - an edited row  → op `upsert`, only the fields that really changed,
//!      base_version = the server version the edit was based on
//!    - a deleted row  → op `delete` (we keep a tombstone: `deleted_at` is set)
//!
//!    A no-op edit changes nothing and writes no outbox row.
//!
//! 2. **Rows from the server** ([`apply_remote`]): a pulled row (or the row a
//!    push answered with) replaces ours — "server wins". But if WE still have
//!    unsent changes to that row in the outbox, those fields are laid back on
//!    top, so the screen keeps showing what the user did until it's pushed.
//!    No outbox rows are written for remote rows.
//!
//! Why `version` isn't bumped locally: it is the server's counter (spec §2).
//! Keeping the last version the server told us means "base_version" in the
//! outbox honestly says which server state the user was looking at.

use chrono::{SecondsFormat, Utc};
use rusqlite::types::Value as SqlValue;
use rusqlite::{Connection, Transaction, params_from_iter};
use serde_json::{Map, Value, json};
use uuid::Uuid;

use crate::error::{AppError, AppResult};

/// A set of `field → value` pairs: a whole row, or just the changed fields.
pub type Patch = Map<String, Value>;

/// Now, as an ISO UTC string with milliseconds (for created_at/updated_at).
pub fn now() -> String {
    Utc::now().to_rfc3339_opts(SecondsFormat::Millis, true)
}

pub fn new_id() -> String {
    Uuid::new_v4().to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Table {
    Clients,
    Projects,
    Tasks,
    Tags,
    Entries,
    Favourites,
    Settings,
}

/// How a column is stored in SQLite and sent as JSON.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Text,
    OptText,
    Int,
    OptInt,
    Bool,
    /// JSON array stored as text, NOT NULL.
    Json,
}

use Kind::*;

impl Table {
    pub const ALL: [Table; 7] =
        [Table::Clients, Table::Projects, Table::Tasks, Table::Tags, Table::Entries, Table::Favourites, Table::Settings];

    /// The table's name — the same in SQLite, in sync JSON and on the server.
    pub fn name(self) -> &'static str {
        match self {
            Table::Clients => "clients",
            Table::Projects => "projects",
            Table::Tasks => "tasks",
            Table::Tags => "tags",
            Table::Entries => "entries",
            Table::Favourites => "favourites",
            Table::Settings => "settings",
        }
    }

    pub fn from_name(name: &str) -> Option<Table> {
        Table::ALL.into_iter().find(|t| t.name() == name)
    }

    /// The data columns (everything except id/version/created_at/updated_at/deleted_at).
    fn columns(self) -> &'static [(&'static str, Kind)] {
        match self {
            Table::Clients => &[("name", Text), ("rate_cents", OptInt), ("archived", Bool)],
            Table::Projects => &[
                ("name", Text), ("glyph", Text), ("colour", Text), ("client_id", OptText),
                ("billable_default", Bool), ("fee_type", Text), ("rate_cents", OptInt),
                ("fixed_fee_cents", OptInt), ("estimate_minutes", OptInt), ("active", Bool),
            ],
            Table::Tasks => &[
                ("project_id", Text), ("name", Text), ("rate_cents", OptInt), ("estimate_minutes", OptInt), ("done", Bool),
            ],
            Table::Tags => &[("name", Text), ("colour", OptText)],
            Table::Entries => &[
                ("start_at", Text), ("stop_at", OptText), ("timezone", Text), ("description", Text),
                ("project_id", OptText), ("task_id", OptText), ("tag_ids", Json), ("billable", Bool),
                ("rate_cents_snapshot", OptInt), ("source", Text), ("device_id", OptText), ("stopped_by", OptText),
            ],
            Table::Favourites => &[
                ("description", Text), ("project_id", OptText), ("task_id", OptText), ("tag_ids", Json),
                ("billable", Bool), ("sort_order", Int),
            ],
            Table::Settings => &[
                ("currency", Text), ("default_rate_cents", Int), ("week_start", Int), ("home_timezone", Text),
                ("idle_minutes", Int), ("rounding_minutes", Int), ("long_timer_hours", Int),
                ("daily_goal_minutes", Int), ("weekly_goal_minutes", Int),
            ],
        }
    }

    fn kind(self, col: &str) -> Option<Kind> {
        self.columns().iter().find(|(c, _)| *c == col).map(|(_, k)| *k)
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Change {
    /// Create the row (the patch must hold every field) or change some fields.
    Upsert(Patch),
    /// Tombstone the row.
    Delete,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Mutation {
    pub table: Table,
    pub row_id: String,
    pub change: Change,
}

impl Mutation {
    pub fn upsert(table: Table, row_id: &str, fields: Patch) -> Mutation {
        Mutation { table, row_id: row_id.into(), change: Change::Upsert(fields) }
    }
    pub fn delete(table: Table, row_id: &str) -> Mutation {
        Mutation { table, row_id: row_id.into(), change: Change::Delete }
    }
}

/// Turn a typed value (an input struct) into a patch of this table's data
/// columns, ignoring anything else it has.
pub fn fields_of<T: serde::Serialize>(table: Table, row: &T) -> AppResult<Patch> {
    let Value::Object(map) = serde_json::to_value(row)? else {
        return Err(AppError::Internal("row is not an object".into()));
    };
    Ok(map.into_iter().filter(|(k, _)| table.kind(k).is_some()).collect())
}

// ---------------------------------------------------------------------------
// Reading rows as JSON (strict: a malformed JSON column is an error)
// ---------------------------------------------------------------------------

fn sql_to_json(table: Table, id: &str, col: &str, kind: Kind, v: SqlValue) -> AppResult<Value> {
    let bad = |why: String| AppError::Data(format!("{}.{col} of row {id}: {why}", table.name()));
    Ok(match (kind, v) {
        (OptText | OptInt, SqlValue::Null) => Value::Null,
        (Text | OptText, SqlValue::Text(s)) => Value::String(s),
        (Int | OptInt, SqlValue::Integer(n)) => json!(n),
        (Bool, SqlValue::Integer(n)) => Value::Bool(n != 0),
        (Json, SqlValue::Text(s)) => serde_json::from_str(&s).map_err(|e| bad(e.to_string()))?,
        (_, other) => return Err(bad(format!("unexpected value {other:?}"))),
    })
}

/// Read rows of `table` matching `cond` as JSON objects (data + sync columns).
pub fn read_rows(conn: &Connection, table: Table, cond: &str, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<Patch>> {
    let cols: Vec<String> = table.columns().iter().map(|(c, _)| format!("\"{c}\"")).collect();
    let sql = format!(
        "SELECT id, version, created_at, updated_at, deleted_at, {} FROM {} WHERE {cond}",
        cols.join(", "),
        table.name()
    );
    let mut stmt = conn.prepare(&sql)?;
    let mut rows = stmt.query(args)?;
    let mut out = Vec::new();
    while let Some(row) = rows.next()? {
        let id: String = row.get(0)?;
        let mut m = Map::new();
        m.insert("id".into(), json!(id));
        m.insert("version".into(), json!(row.get::<_, i64>(1)?));
        m.insert("created_at".into(), json!(row.get::<_, String>(2)?));
        m.insert("updated_at".into(), json!(row.get::<_, String>(3)?));
        m.insert("deleted_at".into(), json!(row.get::<_, Option<String>>(4)?));
        for (i, (c, k)) in table.columns().iter().enumerate() {
            let v: SqlValue = row.get(5 + i)?;
            m.insert((*c).into(), sql_to_json(table, &id, c, *k, v)?);
        }
        out.push(m);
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

pub fn read_one(conn: &Connection, table: Table, id: &str) -> AppResult<Option<Patch>> {
    Ok(read_rows(conn, table, "id = ?1", &[&id])?.pop())
}

fn is_live(row: &Patch) -> bool {
    row.get("deleted_at").is_none_or(Value::is_null)
}

// ---------------------------------------------------------------------------
// Writing
// ---------------------------------------------------------------------------

fn json_to_sql(table: Table, col: &str, kind: Kind, v: &Value) -> AppResult<SqlValue> {
    let bad = || AppError::Invalid(format!("{}.{col}: unexpected value {v}", table.name()));
    Ok(match (kind, v) {
        (OptText | OptInt, Value::Null) => SqlValue::Null,
        (Text | OptText, Value::String(s)) => SqlValue::Text(s.clone()),
        (Int | OptInt, Value::Number(n)) => SqlValue::Integer(n.as_i64().or_else(|| n.as_f64().map(|f| f.round() as i64)).ok_or_else(bad)?),
        (Bool, Value::Bool(b)) => SqlValue::Integer(*b as i64),
        // Some databases hand booleans back as 0/1.
        (Bool, Value::Number(n)) => SqlValue::Integer((n.as_i64().unwrap_or(0) != 0) as i64),
        (Json, v @ (Value::Array(_) | Value::Object(_))) => SqlValue::Text(v.to_string()),
        // …and some send JSON columns as a string holding JSON.
        (Json, Value::String(s)) if serde_json::from_str::<Value>(s).is_ok() => SqlValue::Text(s.clone()),
        (Json, Value::Null) => SqlValue::Text("[]".into()),
        _ => return Err(bad()),
    })
}

/// The value a column gets when a row from the server doesn't mention it.
fn default_for(kind: Kind) -> Value {
    match kind {
        Text => json!(""),
        OptText | OptInt => Value::Null,
        Int => json!(0),
        Bool => json!(false),
        Json => json!([]),
    }
}

fn check_columns(table: Table, patch: &Patch) -> AppResult<()> {
    for k in patch.keys() {
        if table.kind(k).is_none() {
            return Err(AppError::Invalid(format!("{} has no field '{k}'", table.name())));
        }
    }
    Ok(())
}

fn append_outbox(tx: &Transaction, table: Table, row_id: &str, op: &str, fields: &Patch, base_version: i64) -> AppResult<()> {
    tx.execute(
        r#"INSERT INTO outbox (mutation_id, "table", row_id, op, fields, base_version, created_at)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)"#,
        rusqlite::params![new_id(), table.name(), row_id, op, Value::Object(fields.clone()).to_string(), base_version, now()],
    )?;
    Ok(())
}

/// What one local mutation did.
#[derive(Debug, Clone, PartialEq)]
pub struct Applied {
    pub table: Table,
    pub row_id: String,
    pub changed: bool,
}

/// Apply one LOCAL mutation inside an open transaction (writes the outbox).
pub fn apply_in(tx: &Transaction, m: &Mutation) -> AppResult<Applied> {
    let table = m.table;
    let name = table.name();
    let ts = now();
    let current = read_one(tx, table, &m.row_id)?;
    let unchanged = || Ok(Applied { table, row_id: m.row_id.clone(), changed: false });

    match (&m.change, current) {
        // New row: every field must be given.
        (Change::Upsert(fields), None) => {
            check_columns(table, fields)?;
            let mut cols = vec!["id".to_string(), "version".into(), "created_at".into(), "updated_at".into()];
            let mut vals = vec![SqlValue::Text(m.row_id.clone()), SqlValue::Integer(0), SqlValue::Text(ts.clone()), SqlValue::Text(ts)];
            let mut all = Patch::new();
            for (col, kind) in table.columns() {
                let v = fields.get(*col).ok_or_else(|| AppError::Invalid(format!("new {name} row is missing '{col}'")))?;
                cols.push(format!("\"{col}\""));
                vals.push(json_to_sql(table, col, *kind, v)?);
                all.insert((*col).into(), v.clone());
            }
            let marks: Vec<String> = (1..=vals.len()).map(|i| format!("?{i}")).collect();
            tx.execute(&format!("INSERT INTO {name} ({}) VALUES ({})", cols.join(", "), marks.join(", ")), params_from_iter(vals))?;
            append_outbox(tx, table, &m.row_id, "upsert", &all, 0)?;
            Ok(Applied { table, row_id: m.row_id.clone(), changed: true })
        }
        // Existing row: keep only the fields whose value really changes.
        (Change::Upsert(patch), Some(row)) => {
            check_columns(table, patch)?;
            if !is_live(&row) {
                return Err(AppError::NotFound(format!("{name} {} was deleted", m.row_id)));
            }
            let diff: Patch = patch.iter().filter(|(k, v)| row.get(*k) != Some(v)).map(|(k, v)| (k.clone(), v.clone())).collect();
            if diff.is_empty() {
                return unchanged();
            }
            let mut sets = vec!["updated_at = ?1".to_string()];
            let mut vals = vec![SqlValue::Text(ts)];
            for (k, v) in &diff {
                vals.push(json_to_sql(table, k, table.kind(k).unwrap(), v)?);
                sets.push(format!("\"{k}\" = ?{}", vals.len()));
            }
            vals.push(SqlValue::Text(m.row_id.clone()));
            tx.execute(&format!("UPDATE {name} SET {} WHERE id = ?{}", sets.join(", "), vals.len()), params_from_iter(vals))?;
            let base = row["version"].as_i64().unwrap_or(0);
            append_outbox(tx, table, &m.row_id, "upsert", &diff, base)?;
            Ok(Applied { table, row_id: m.row_id.clone(), changed: true })
        }
        (Change::Delete, None) => Err(AppError::NotFound(format!("{name} {}", m.row_id))),
        (Change::Delete, Some(row)) => {
            if !is_live(&row) {
                return unchanged(); // already gone: deleting twice is fine
            }
            tx.execute(&format!("UPDATE {name} SET deleted_at = ?1, updated_at = ?1 WHERE id = ?2"), rusqlite::params![ts, m.row_id])?;
            let base = row["version"].as_i64().unwrap_or(0);
            append_outbox(tx, table, &m.row_id, "delete", &Patch::new(), base)?;
            Ok(Applied { table, row_id: m.row_id.clone(), changed: true })
        }
    }
}

/// Apply a batch of local mutations in one transaction (all or nothing).
pub fn apply(conn: &mut Connection, mutations: &[Mutation]) -> AppResult<Vec<Applied>> {
    let tx = conn.transaction()?;
    let mut out = Vec::with_capacity(mutations.len());
    for m in mutations {
        out.push(apply_in(&tx, m)?);
    }
    tx.commit()?;
    Ok(out)
}

// ---------------------------------------------------------------------------
// Rows from the server
// ---------------------------------------------------------------------------

/// Store a full row from the server ("server wins"), then lay any of our own
/// still-unsent changes to it back on top. Returns true if what the user sees
/// changed. Unknown fields (`change_seq`, `owner_id` …) are ignored; missing
/// ones get a default. Timestamps are normalised to one format.
pub fn apply_remote(tx: &Transaction, table: Table, row: &Patch) -> AppResult<bool> {
    let name = table.name();
    let id = row.get("id").and_then(Value::as_str).ok_or_else(|| AppError::Data(format!("{name} row from server has no id")))?.to_string();
    let before = read_one(tx, table, &id)?;

    let text = |k: &str| row.get(k).and_then(Value::as_str).map(str::to_string);
    let stamp = |k: &str| -> Option<String> { text(k).map(|s| normalise_stamp(&s)) };
    let ts = now();
    let mut cols = vec!["id".to_string(), "version".into(), "created_at".into(), "updated_at".into(), "deleted_at".into()];
    let mut vals = vec![
        SqlValue::Text(id.clone()),
        SqlValue::Integer(row.get("version").and_then(Value::as_i64).unwrap_or(0)),
        SqlValue::Text(stamp("created_at").unwrap_or_else(|| ts.clone())),
        SqlValue::Text(stamp("updated_at").unwrap_or(ts)),
        stamp("deleted_at").map(SqlValue::Text).unwrap_or(SqlValue::Null),
    ];
    for (col, kind) in table.columns() {
        let mut v = row.get(*col).cloned().unwrap_or_else(|| default_for(*kind));
        if matches!(*col, "start_at" | "stop_at") {
            if let Some(s) = v.as_str() {
                v = json!(crate::rules::parse_ts(s).map(crate::rules::fmt_ts).unwrap_or_else(|_| s.to_string()));
            }
        }
        if v.is_null() && !matches!(kind, OptText | OptInt) {
            v = default_for(*kind);
        }
        cols.push(format!("\"{col}\""));
        vals.push(json_to_sql(table, col, *kind, &v)?);
    }
    let marks: Vec<String> = (1..=vals.len()).map(|i| format!("?{i}")).collect();
    let updates: Vec<String> = cols[1..].iter().map(|c| format!("{c} = excluded.{c}")).collect();
    tx.execute(
        &format!("INSERT INTO {name} ({}) VALUES ({}) ON CONFLICT(id) DO UPDATE SET {}", cols.join(", "), marks.join(", "), updates.join(", ")),
        params_from_iter(vals),
    )?;

    overlay_pending(tx, table, &id)?;
    let after = read_one(tx, table, &id)?;
    Ok(strip_sync(before) != strip_sync(after))
}

/// Re-apply this row's unsent outbox changes on top of what the server sent.
fn overlay_pending(tx: &Transaction, table: Table, id: &str) -> AppResult<()> {
    let mut stmt = tx.prepare(r#"SELECT op, fields FROM outbox WHERE "table" = ?1 AND row_id = ?2 ORDER BY seq"#)?;
    let pending: Vec<(String, String)> = stmt.query_map([table.name(), id], |r| Ok((r.get(0)?, r.get(1)?)))?.collect::<Result<_, _>>()?;
    for (op, fields) in pending {
        if op == "delete" {
            tx.execute(&format!("UPDATE {} SET deleted_at = COALESCE(deleted_at, ?1) WHERE id = ?2", table.name()), rusqlite::params![now(), id])?;
            continue;
        }
        let Ok(Value::Object(patch)) = serde_json::from_str::<Value>(&fields) else { continue };
        let mut sets = Vec::new();
        let mut vals = Vec::new();
        for (k, v) in &patch {
            if let Some(kind) = table.kind(k) {
                vals.push(json_to_sql(table, k, kind, v)?);
                sets.push(format!("\"{k}\" = ?{}", vals.len()));
            }
        }
        if !sets.is_empty() {
            vals.push(SqlValue::Text(id.to_string()));
            tx.execute(&format!("UPDATE {} SET {} WHERE id = ?{}", table.name(), sets.join(", "), vals.len()), params_from_iter(vals))?;
        }
    }
    Ok(())
}

/// A row without the bookkeeping columns, to tell if anything visible changed.
fn strip_sync(row: Option<Patch>) -> Option<Patch> {
    row.map(|mut r| {
        r.remove("version");
        r.remove("updated_at");
        r.remove("created_at");
        r
    })
}

fn normalise_stamp(s: &str) -> String {
    crate::rules::parse_ts(s).map(|t| t.to_rfc3339_opts(SecondsFormat::Millis, true)).unwrap_or_else(|_| s.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;

    fn tag(name: &str) -> Patch {
        let mut p = Patch::new();
        p.insert("name".into(), json!(name));
        p.insert("colour".into(), Value::Null);
        p
    }

    fn outbox(conn: &Connection) -> Vec<(String, String, String, i64)> {
        let mut stmt = conn.prepare(r#"SELECT row_id, op, fields, base_version FROM outbox ORDER BY seq"#).unwrap();
        stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))).unwrap().map(Result::unwrap).collect()
    }

    #[test]
    fn insert_edit_delete_each_write_one_outbox_row() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Tags, "t1", tag("dev"))]).unwrap();
        let mut rename = Patch::new();
        rename.insert("name".into(), json!("development"));
        rename.insert("colour".into(), Value::Null); // unchanged: left out of the outbox
        apply(&mut conn, &[Mutation::upsert(Table::Tags, "t1", rename.clone())]).unwrap();
        // The same edit again is a no-op.
        let again = apply(&mut conn, &[Mutation::upsert(Table::Tags, "t1", rename)]).unwrap();
        assert!(!again[0].changed);
        apply(&mut conn, &[Mutation::delete(Table::Tags, "t1")]).unwrap();

        let ob = outbox(&conn);
        assert_eq!(ob.len(), 3);
        assert_eq!((ob[0].1.as_str(), ob[0].3), ("upsert", 0));
        assert_eq!(serde_json::from_str::<Value>(&ob[0].2).unwrap(), json!({"name": "dev", "colour": null}));
        assert_eq!(serde_json::from_str::<Value>(&ob[1].2).unwrap(), json!({"name": "development"}));
        assert_eq!(ob[2].1, "delete");
        let row = read_one(&conn, Table::Tags, "t1").unwrap().unwrap();
        assert!(!row["deleted_at"].is_null());
        assert_eq!(row["version"], json!(0), "local edits don't bump the server version");
    }

    #[test]
    fn a_new_row_needs_every_field_and_known_fields_only() {
        let mut conn = db::open_in_memory().unwrap();
        let mut p = Patch::new();
        p.insert("name".into(), json!("x"));
        assert!(matches!(apply(&mut conn, &[Mutation::upsert(Table::Tags, "t", p.clone())]), Err(AppError::Invalid(_))));
        p.insert("colour".into(), Value::Null);
        p.insert("bogus".into(), json!(1));
        assert!(matches!(apply(&mut conn, &[Mutation::upsert(Table::Tags, "t", p)]), Err(AppError::Invalid(_))));
        assert!(outbox(&conn).is_empty(), "a failed batch leaves nothing behind");
    }

    #[test]
    fn remote_row_wins_but_unsent_local_fields_stay_on_top() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Tags, "t1", tag("dev"))]).unwrap();
        // Pretend the insert was pushed already (its outbox row is gone).
        conn.execute("DELETE FROM outbox", []).unwrap();
        let mut colour = Patch::new();
        colour.insert("colour".into(), json!("#112233"));
        apply(&mut conn, &[Mutation::upsert(Table::Tags, "t1", colour)]).unwrap();

        // The server renamed it meanwhile and knows nothing of our colour yet.
        let remote = json!({"id": "t1", "version": 4, "name": "Dev", "colour": null, "created_at": "2026-12-11T09:00:00Z",
                            "updated_at": "2026-12-11T09:05:00+00:00", "deleted_at": null, "change_seq": 17, "owner_id": "me"});
        let tx = conn.transaction().unwrap();
        assert!(apply_remote(&tx, Table::Tags, remote.as_object().unwrap()).unwrap());
        tx.commit().unwrap();
        let row = read_one(&conn, Table::Tags, "t1").unwrap().unwrap();
        assert_eq!(row["name"], json!("Dev"));
        assert_eq!(row["colour"], json!("#112233"));
        assert_eq!(row["version"], json!(4));
        assert_eq!(row["updated_at"], json!("2026-12-11T09:05:00.000Z"));
    }
}
