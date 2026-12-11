//! The mutation path: the ONLY code that writes the synced tables and the outbox.
//!
//! Two kinds of writes come through here:
//!
//! 1. **Local changes** ([`apply`]): the user did something on this Mac (typed in
//!    the editor, renamed a page, moved a card). A [`Mutation`] names a table, a
//!    row id and a change: upsert (a patch of fields) or delete. Each changed row
//!    then has exactly ONE outbox entry (spec §9, "coalesced per row"):
//!    - a new row        → `upsert`, every field, base_version 0
//!    - an edited row    → `upsert`, only the fields that really changed,
//!      base_version = the server version the edit was based on
//!    - a deleted row    → `delete` (we keep a tombstone: `deleted_at` is set)
//!    - edited again before the push → the new fields are merged into the same
//!      entry, which keeps the FIRST base_version (that is what the user's
//!      change was really based on) and gets a fresh mutation id (see [`queue`]).
//!
//! 2. **Rows from the server** ([`apply_remote`]): a pulled row (or one a push
//!    answered with) replaces ours. If we still have an unsent change to that
//!    row, its fields are laid back on top, so the screen keeps showing what the
//!    user did until the push lands. No outbox entries are written for these.
//!
//! Page properties: in SQLite a page's values live in one JSON column `props`
//! (`{"<property id>": value}`); on the wire and in patches each value is its
//! own field `prop:<property id>` (spec §4), so two devices setting different
//! properties of the same row never conflict. A `null` value removes the key.
//!
//! Why `version` isn't bumped locally: it is the server's counter. Keeping the
//! last version the server told us means `base_version` honestly says which
//! server state the user was looking at.

use std::collections::BTreeSet;

use chrono::{SecondsFormat, Utc};
use rusqlite::types::Value as SqlValue;
use rusqlite::{Connection, OptionalExtension, Transaction, params_from_iter};
use serde_json::{Map, Value, json};
use uuid::Uuid;

use crate::error::{AppError, AppResult};

/// A set of `field → value` pairs: a whole row, or just the changed fields.
pub type Patch = Map<String, Value>;

pub const PROP_PREFIX: &str = "prop:";

/// Now, as an ISO UTC string with milliseconds.
pub fn now() -> String {
    Utc::now().to_rfc3339_opts(SecondsFormat::Millis, true)
}

/// A new row id: a lowercase UUID, which is what the server insists on.
pub fn new_id() -> String {
    Uuid::new_v4().to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Table {
    Pages,
    Placements,
    Blocks,
    Properties,
    Views,
    Favourites,
    Assets,
}

/// How a column is stored in SQLite and sent as JSON.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Text,
    OptText,
    Int,
    OptInt,
    Bool,
    /// A JSON object stored as text (`attrs`, `config`), default `{}`.
    Obj,
    /// A JSON array stored as text (rich `text`), default `[]`.
    Arr,
}

use Kind::*;

impl Table {
    pub const ALL: [Table; 7] =
        [Table::Pages, Table::Placements, Table::Blocks, Table::Properties, Table::Views, Table::Favourites, Table::Assets];

    /// The table's name — the same in SQLite, in sync JSON and in the spec.
    pub fn name(self) -> &'static str {
        match self {
            Table::Pages => "pages",
            Table::Placements => "placements",
            Table::Blocks => "blocks",
            Table::Properties => "properties",
            Table::Views => "views",
            Table::Favourites => "favourites",
            Table::Assets => "assets",
        }
    }

    pub fn from_name(name: &str) -> Option<Table> {
        Table::ALL.into_iter().find(|t| t.name() == name)
    }

    /// "Edit beats delete" (spec §9 rule 3): an edit to a deleted row brings it
    /// back. For the other tables a delete wins and edits to it are ignored.
    pub fn edit_beats_delete(self) -> bool {
        matches!(self, Table::Pages | Table::Placements | Table::Blocks)
    }

    /// The data columns with their kind and default (everything except
    /// id/version/created_at/updated_at/deleted_at, and pages' `props`).
    fn columns(self) -> &'static [(&'static str, Kind)] {
        match self {
            Table::Pages => &[
                ("title", Text), ("icon", OptText), ("cover", OptText), ("cover_position", Int),
                ("database_id", OptText), ("is_database", Bool), ("is_template", Bool), ("template_of", OptText),
                ("journal_date", OptText), ("full_width", Bool), ("source", Text), ("ada_unreviewed", Bool),
            ],
            Table::Placements => &[("page_id", Text), ("parent_page_id", OptText), ("position", Text), ("is_home", Bool)],
            Table::Blocks => &[
                ("page_id", Text), ("parent_block_id", OptText), ("position", Text), ("type", Text), ("text", Arr),
                ("attrs", Obj), ("ada_unreviewed", Bool), ("conflict_of", OptText),
            ],
            Table::Properties | Table::Views => {
                &[("database_id", Text), ("name", Text), ("type", Text), ("config", Obj), ("position", Text)]
            }
            Table::Favourites => &[("page_id", Text), ("position", Text)],
            Table::Assets => &[
                ("sha256", Text), ("mime", Text), ("bytes", Int), ("filename", Text), ("width", OptInt), ("height", OptInt),
            ],
        }
    }

    fn kind(self, col: &str) -> Option<Kind> {
        self.columns().iter().find(|(c, _)| *c == col).map(|(_, k)| *k)
    }

    /// The value a new row gets for a field nobody gave (matches the server's defaults).
    fn default_for(self, col: &str) -> Value {
        match (self, col) {
            (Table::Pages, "cover_position") => json!(50),
            (Table::Pages, "source") => json!("mac"),
            (_, "position") => json!("a0"),
            (Table::Blocks, "type") => json!("paragraph"),
            (Table::Properties, "type") => json!("text"),
            (Table::Views, "type") => json!("table"),
            (Table::Assets, "mime") => json!("application/octet-stream"),
            _ => match self.kind(col) {
                Some(Text) => json!(""),
                Some(Int) => json!(0),
                Some(Bool) => json!(false),
                Some(Obj) => json!({}),
                Some(Arr) => json!([]),
                _ => Value::Null,
            },
        }
    }

    /// Is `field` something a patch may set on this table?
    fn accepts(self, field: &str) -> bool {
        self.kind(field).is_some() || (self == Table::Pages && field.starts_with(PROP_PREFIX) && field.len() > PROP_PREFIX.len())
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Change {
    /// Create the row (missing fields get defaults) or change some fields.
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

/// Build a patch from `json!({...})`.
pub fn patch(v: Value) -> Patch {
    match v {
        Value::Object(m) => m,
        _ => Patch::new(),
    }
}

// ---------------------------------------------------------------------------
// Reading rows as JSON
// ---------------------------------------------------------------------------

fn sql_to_json(table: Table, id: &str, col: &str, kind: Kind, v: SqlValue) -> AppResult<Value> {
    let bad = |why: String| AppError::Data(format!("{}.{col} of row {id}: {why}", table.name()));
    Ok(match (kind, v) {
        (OptText | OptInt, SqlValue::Null) => Value::Null,
        (Text | OptText, SqlValue::Text(s)) => Value::String(s),
        (Int | OptInt, SqlValue::Integer(n)) => json!(n),
        (Bool, SqlValue::Integer(n)) => Value::Bool(n != 0),
        (Obj | Arr, SqlValue::Text(s)) => serde_json::from_str(&s).map_err(|e| bad(e.to_string()))?,
        (_, other) => return Err(bad(format!("unexpected value {other:?}"))),
    })
}

/// Read rows of `table` matching `cond` (a SQL WHERE clause) as JSON objects:
/// data + sync columns, and for pages a `props` object.
pub fn read_rows(conn: &Connection, table: Table, cond: &str, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<Patch>> {
    let mut cols: Vec<String> = table.columns().iter().map(|(c, _)| format!("\"{c}\"")).collect();
    if table == Table::Pages {
        cols.push("props".into());
    }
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
        let n = table.columns().len();
        for (i, (c, k)) in table.columns().iter().enumerate() {
            let v: SqlValue = row.get(5 + i)?;
            m.insert((*c).into(), sql_to_json(table, &id, c, *k, v)?);
        }
        if table == Table::Pages {
            let v: SqlValue = row.get(5 + n)?;
            m.insert("props".into(), sql_to_json(table, &id, "props", Obj, v)?);
        }
        out.push(m);
    }
    Ok(out)
}

pub fn read_one(conn: &Connection, table: Table, id: &str) -> AppResult<Option<Patch>> {
    Ok(read_rows(conn, table, "id = ?1", &[&id])?.pop())
}

pub fn is_live(row: &Patch) -> bool {
    row.get("deleted_at").is_none_or(Value::is_null)
}

/// The value a patch field has on a row (`prop:<id>` reads inside `props`).
fn field_of(row: &Patch, field: &str) -> Value {
    if let Some(pid) = field.strip_prefix(PROP_PREFIX) {
        return row.get("props").and_then(|p| p.get(pid)).cloned().unwrap_or(Value::Null);
    }
    row.get(field).cloned().unwrap_or(Value::Null)
}

/// A row as the server wants it in a new-row mutation: every data field, page
/// props flattened into `prop:<id>` fields.
pub fn wire_fields(table: Table, row: &Patch) -> Patch {
    let mut out = Patch::new();
    for (c, _) in table.columns() {
        out.insert((*c).into(), row.get(*c).cloned().unwrap_or(Value::Null));
    }
    if table == Table::Pages {
        if let Some(Value::Object(props)) = row.get("props") {
            for (k, v) in props {
                out.insert(format!("{PROP_PREFIX}{k}"), v.clone());
            }
        }
    }
    out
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
        (Bool, Value::Number(n)) => SqlValue::Integer((n.as_i64().unwrap_or(0) != 0) as i64),
        (Obj, v @ Value::Object(_)) => SqlValue::Text(v.to_string()),
        (Arr, v @ Value::Array(_)) => SqlValue::Text(v.to_string()),
        (Obj, Value::Null) => SqlValue::Text("{}".into()),
        (Arr, Value::Null) => SqlValue::Text("[]".into()),
        _ => return Err(bad()),
    })
}

fn check_fields(table: Table, patch: &Patch) -> AppResult<()> {
    for k in patch.keys() {
        if !table.accepts(k) {
            return Err(AppError::Invalid(format!("{} has no field '{k}'", table.name())));
        }
    }
    Ok(())
}

/// Write `fields` onto row `id` (which exists). `prop:*` fields go into `props`.
fn write_fields(tx: &Connection, table: Table, id: &str, fields: &Patch, extra_sets: &[(&str, SqlValue)]) -> AppResult<()> {
    let mut sets = Vec::new();
    let mut vals = Vec::new();
    for (k, v) in extra_sets {
        vals.push(v.clone());
        sets.push(format!("\"{k}\" = ?{}", vals.len()));
    }
    let mut props: Option<Map<String, Value>> = None;
    for (k, v) in fields {
        if let Some(pid) = k.strip_prefix(PROP_PREFIX) {
            if props.is_none() {
                let current: String = tx.query_row("SELECT props FROM pages WHERE id = ?1", [id], |r| r.get(0))?;
                props = Some(serde_json::from_str(&current).unwrap_or_default());
            }
            let p = props.as_mut().unwrap();
            if v.is_null() {
                p.remove(pid);
            } else {
                p.insert(pid.to_string(), v.clone());
            }
            continue;
        }
        let Some(kind) = table.kind(k) else { continue };
        vals.push(json_to_sql(table, k, kind, v)?);
        sets.push(format!("\"{k}\" = ?{}", vals.len()));
    }
    if let Some(p) = props {
        vals.push(SqlValue::Text(Value::Object(p).to_string()));
        sets.push(format!("props = ?{}", vals.len()));
    }
    if sets.is_empty() {
        return Ok(());
    }
    vals.push(SqlValue::Text(id.to_string()));
    tx.execute(&format!("UPDATE {} SET {} WHERE id = ?{}", table.name(), sets.join(", "), vals.len()), params_from_iter(vals))?;
    Ok(())
}

/// One outbox entry, as stored.
#[derive(Debug, Clone, PartialEq)]
pub struct OutboxEntry {
    pub seq: i64,
    pub mutation_id: String,
    pub table: String,
    pub row_id: String,
    pub op: String,
    pub fields: Patch,
    pub base_version: i64,
}

pub fn outbox_entry(conn: &Connection, table: Table, row_id: &str) -> AppResult<Option<OutboxEntry>> {
    Ok(pending_where(conn, r#""table" = ?1 AND row_id = ?2"#, &[&table.name(), &row_id], 1)?.pop())
}

fn pending_where(conn: &Connection, cond: &str, args: &[&dyn rusqlite::ToSql], limit: i64) -> AppResult<Vec<OutboxEntry>> {
    let sql = format!(r#"SELECT seq, mutation_id, "table", row_id, op, fields, base_version FROM outbox WHERE {cond} ORDER BY seq LIMIT {limit}"#);
    let mut stmt = conn.prepare(&sql)?;
    let rows = stmt.query_map(args, |r| {
        Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, String>(3)?, r.get::<_, String>(4)?, r.get::<_, String>(5)?, r.get::<_, i64>(6)?))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (seq, mutation_id, table, row_id, op, fields, base_version) = row?;
        let fields = match serde_json::from_str::<Value>(&fields) {
            Ok(Value::Object(m)) => m,
            _ => return Err(AppError::Data(format!("outbox {mutation_id}: fields are not an object"))),
        };
        out.push(OutboxEntry { seq, mutation_id, table, row_id, op, fields, base_version });
    }
    Ok(out)
}

/// The oldest `limit` outbox entries.
pub fn pending_outbox(conn: &Connection, limit: usize) -> AppResult<Vec<OutboxEntry>> {
    pending_where(conn, "1 = 1", &[], limit as i64)
}

pub fn outbox_len(conn: &Connection) -> AppResult<i64> {
    Ok(conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0))?)
}

/// Remove an answered entry — but only if it is still the one that was sent.
/// If the user edited the row while the push was in flight, the entry has a
/// new mutation id (see [`queue`]) and must stay to be sent next time.
pub fn remove_outbox(conn: &Connection, mutation_id: &str) -> AppResult<bool> {
    Ok(conn.execute("DELETE FROM outbox WHERE mutation_id = ?1", [mutation_id])? > 0)
}

/// Record a local change in the outbox, coalescing with the row's waiting entry.
///
/// - No entry yet: a new one.
/// - An entry waits: merge into it. Later fields win; a delete replaces an
///   upsert (nothing else to say about a deleted row); an upsert after a delete
///   is a restore (edit beats delete). The FIRST base_version is kept. The entry
///   gets a fresh mutation id: if the old one is already on its way to the
///   server, its answer must not remove this newer change (see [`remove_outbox`]).
///   Resending fields the server already has is harmless: a device never
///   conflicts with itself (spec §9 rule 1).
/// - A row the server has never seen (base_version 0) always carries every
///   field, so a create that was deleted and restored before any push still
///   reaches the server whole.
pub fn queue(tx: &Connection, table: Table, row_id: &str, op: &str, fields: &Patch, base_version: i64) -> AppResult<()> {
    let existing = outbox_entry(tx, table, row_id)?;
    let (op, mut fields, base) = match existing {
        None => (op.to_string(), fields.clone(), base_version),
        Some(e) => {
            let merged = if op == "delete" {
                Patch::new()
            } else if e.op == "delete" {
                fields.clone()
            } else {
                let mut m = e.fields.clone();
                for (k, v) in fields {
                    m.insert(k.clone(), v.clone());
                }
                m
            };
            (op.to_string(), merged, e.base_version)
        }
    };
    if op == "upsert" && base == 0 {
        if let Some(row) = read_one(tx, table, row_id)? {
            fields = wire_fields(table, &row);
        }
    }
    tx.execute(
        r#"INSERT INTO outbox (mutation_id, "table", row_id, op, fields, base_version, created_at)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
           ON CONFLICT ("table", row_id) DO UPDATE SET
             mutation_id = excluded.mutation_id, op = excluded.op, fields = excluded.fields"#,
        rusqlite::params![new_id(), table.name(), row_id, op, Value::Object(fields).to_string(), base, now()],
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

/// The page whose search entry a write to this row affects.
fn page_of(table: Table, row_id: &str, row: Option<&Patch>) -> Option<String> {
    match table {
        Table::Pages => Some(row_id.to_string()),
        Table::Blocks => row.and_then(|r| r.get("page_id")).and_then(Value::as_str).map(str::to_string),
        _ => None,
    }
}

/// Apply one LOCAL mutation inside an open transaction (writes the outbox).
/// Pages whose search entry must be rebuilt are added to `touched`.
pub fn apply_in(tx: &Transaction, m: &Mutation, touched: &mut BTreeSet<String>) -> AppResult<Applied> {
    let table = m.table;
    let name = table.name();
    let ts = now();
    let current = read_one(tx, table, &m.row_id)?;
    let unchanged = || Ok(Applied { table, row_id: m.row_id.clone(), changed: false });

    let result = match (&m.change, &current) {
        // New row: defaults for anything not given.
        (Change::Upsert(fields), None) => {
            check_fields(table, fields)?;
            let mut cols = vec!["id".to_string(), "version".into(), "created_at".into(), "updated_at".into()];
            let mut vals = vec![SqlValue::Text(m.row_id.clone()), SqlValue::Integer(0), SqlValue::Text(ts.clone()), SqlValue::Text(ts)];
            for (col, kind) in table.columns() {
                let v = fields.get(*col).cloned().unwrap_or_else(|| table.default_for(col));
                cols.push(format!("\"{col}\""));
                vals.push(json_to_sql(table, col, *kind, &v)?);
            }
            let marks: Vec<String> = (1..=vals.len()).map(|i| format!("?{i}")).collect();
            tx.execute(&format!("INSERT INTO {name} ({}) VALUES ({})", cols.join(", "), marks.join(", ")), params_from_iter(vals))?;
            let props: Patch = fields.iter().filter(|(k, _)| k.starts_with(PROP_PREFIX)).map(|(k, v)| (k.clone(), v.clone())).collect();
            write_fields(tx, table, &m.row_id, &props, &[])?;
            queue(tx, table, &m.row_id, "upsert", &Patch::new(), 0)?;
            Applied { table, row_id: m.row_id.clone(), changed: true }
        }
        // Existing row: keep only the fields whose value really changes.
        (Change::Upsert(patch), Some(row)) => {
            check_fields(table, patch)?;
            let restoring = !is_live(row);
            if restoring && !table.edit_beats_delete() {
                return Err(AppError::NotFound(format!("{name} {} was deleted", m.row_id)));
            }
            let diff: Patch = patch.iter().filter(|(k, v)| field_of(row, k) != **v).map(|(k, v)| (k.clone(), v.clone())).collect();
            if diff.is_empty() && !restoring {
                return unchanged();
            }
            let mut sets: Vec<(&str, SqlValue)> = vec![("updated_at", SqlValue::Text(ts.clone()))];
            if restoring {
                sets.push(("deleted_at", SqlValue::Null));
                if table == Table::Pages {
                    restore_page_group(tx, &m.row_id, row["deleted_at"].as_str().unwrap_or_default(), touched)?;
                }
            }
            write_fields(tx, table, &m.row_id, &diff, &sets)?;
            let base = row["version"].as_i64().unwrap_or(0);
            queue(tx, table, &m.row_id, "upsert", &diff, base)?;
            Applied { table, row_id: m.row_id.clone(), changed: true }
        }
        (Change::Delete, None) => return Err(AppError::NotFound(format!("{name} {}", m.row_id))),
        (Change::Delete, Some(row)) => {
            if !is_live(row) {
                return unchanged(); // already gone: deleting twice is fine
            }
            tx.execute(&format!("UPDATE {name} SET deleted_at = ?1, updated_at = ?1 WHERE id = ?2"), rusqlite::params![ts, m.row_id])?;
            let base = row["version"].as_i64().unwrap_or(0);
            queue(tx, table, &m.row_id, "delete", &Patch::new(), base)?;
            Applied { table, row_id: m.row_id.clone(), changed: true }
        }
    };
    let after = read_one(tx, table, &m.row_id)?;
    if let Some(p) = page_of(table, &m.row_id, after.as_ref().or(current.as_ref())) {
        touched.insert(p);
    }
    Ok(result)
}

/// Restoring a page locally also brings back what was deleted WITH it (the same
/// `deleted_at` stamp: its blocks, placements, favourites; for a database its
/// rows, properties and views) — the same rule the server applies, so Trash →
/// Restore shows the whole page at once even offline. No outbox entries: the
/// server restores the group itself when the page's upsert arrives.
fn restore_page_group(tx: &Connection, page_id: &str, stamp: &str, touched: &mut BTreeSet<String>) -> AppResult<()> {
    if stamp.is_empty() {
        return Ok(());
    }
    for (table, col) in [("blocks", "page_id"), ("placements", "page_id"), ("favourites", "page_id"), ("pages", "database_id"), ("properties", "database_id"), ("views", "database_id")] {
        tx.execute(&format!("UPDATE {table} SET deleted_at = NULL WHERE {col} = ?1 AND deleted_at = ?2"), [page_id, stamp])?;
    }
    let mut stmt = tx.prepare("SELECT id FROM pages WHERE database_id = ?1 AND deleted_at IS NULL")?;
    for id in stmt.query_map([page_id], |r| r.get::<_, String>(0))? {
        touched.insert(id?);
    }
    Ok(())
}

/// Apply a batch of local mutations in one transaction (all or nothing), and
/// refresh the search index of the pages they touched.
pub fn apply(conn: &mut Connection, mutations: &[Mutation]) -> AppResult<Vec<Applied>> {
    let tx = conn.transaction()?;
    let mut touched = BTreeSet::new();
    let mut out = Vec::with_capacity(mutations.len());
    for m in mutations {
        out.push(apply_in(&tx, m, &mut touched)?);
    }
    crate::search::reindex_pages(&tx, &touched)?;
    tx.commit()?;
    Ok(out)
}

// ---------------------------------------------------------------------------
// Rows from the server
// ---------------------------------------------------------------------------

/// Store a full row from the server ("server wins"), then lay our own unsent
/// change to it (if any) back on top. Returns true if anything a reader can see
/// changed. Unknown fields (`change_seq` …) are ignored; missing ones get the
/// default. `prop:<id>` fields become the page's `props`.
pub fn apply_remote(tx: &Connection, table: Table, row: &Patch, touched: &mut BTreeSet<String>) -> AppResult<bool> {
    let name = table.name();
    let id = row.get("id").and_then(Value::as_str).ok_or_else(|| AppError::Data(format!("{name} row from the server has no id")))?.to_string();
    let before = read_one(tx, table, &id)?;

    let text = |k: &str| row.get(k).and_then(Value::as_str).map(str::to_string);
    let ts = now();
    let mut cols = vec!["id".to_string(), "version".into(), "created_at".into(), "updated_at".into(), "deleted_at".into()];
    let mut vals = vec![
        SqlValue::Text(id.clone()),
        SqlValue::Integer(row.get("version").and_then(Value::as_i64).unwrap_or(0)),
        SqlValue::Text(text("created_at").unwrap_or_else(|| ts.clone())),
        SqlValue::Text(text("updated_at").unwrap_or(ts)),
        text("deleted_at").map(SqlValue::Text).unwrap_or(SqlValue::Null),
    ];
    for (col, kind) in table.columns() {
        let mut v = row.get(*col).cloned().unwrap_or_else(|| table.default_for(col));
        if v.is_null() && !matches!(kind, OptText | OptInt) {
            v = table.default_for(col);
        }
        cols.push(format!("\"{col}\""));
        vals.push(json_to_sql(table, col, *kind, &v)?);
    }
    if table == Table::Pages {
        let props: Map<String, Value> = row
            .iter()
            .filter_map(|(k, v)| k.strip_prefix(PROP_PREFIX).filter(|_| !v.is_null()).map(|pid| (pid.to_string(), v.clone())))
            .collect();
        cols.push("props".into());
        vals.push(SqlValue::Text(Value::Object(props).to_string()));
    }
    let marks: Vec<String> = (1..=vals.len()).map(|i| format!("?{i}")).collect();
    let updates: Vec<String> = cols[1..].iter().map(|c| format!("{c} = excluded.{c}")).collect();
    tx.execute(
        &format!("INSERT INTO {name} ({}) VALUES ({}) ON CONFLICT(id) DO UPDATE SET {}", cols.join(", "), marks.join(", "), updates.join(", ")),
        params_from_iter(vals),
    )?;

    overlay_pending(tx, table, &id)?;
    let after = read_one(tx, table, &id)?;
    let changed = strip_sync(before.clone()) != strip_sync(after.clone());
    if changed {
        for r in [before.as_ref(), after.as_ref()].into_iter().flatten() {
            if let Some(p) = page_of(table, &id, Some(r)) {
                touched.insert(p);
            }
        }
    }
    Ok(changed)
}

/// Re-apply this row's unsent outbox entry on top of what the server sent.
fn overlay_pending(tx: &Connection, table: Table, id: &str) -> AppResult<()> {
    let Some(e) = outbox_entry(tx, table, id)? else { return Ok(()) };
    if e.op == "delete" {
        tx.execute(&format!("UPDATE {} SET deleted_at = COALESCE(deleted_at, ?1) WHERE id = ?2", table.name()), rusqlite::params![now(), id])?;
        return Ok(());
    }
    // A waiting upsert on a row the server deleted: for pages/placements/blocks
    // our edit will bring it back (edit beats delete), so show it live already.
    let extra: Vec<(&str, SqlValue)> = if table.edit_beats_delete() { vec![("deleted_at", SqlValue::Null)] } else { vec![] };
    write_fields(tx, table, id, &e.fields, &extra)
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

/// Ids of rows in `table` matching `cond` (for small helper queries).
pub fn ids_where(conn: &Connection, table: Table, cond: &str, args: &[&dyn rusqlite::ToSql]) -> AppResult<Vec<String>> {
    let mut stmt = conn.prepare(&format!("SELECT id FROM {} WHERE {cond}", table.name()))?;
    let ids = stmt.query_map(args, |r| r.get::<_, String>(0))?.collect::<Result<Vec<_>, _>>()?;
    Ok(ids)
}

pub fn exists(conn: &Connection, table: Table, id: &str) -> AppResult<bool> {
    Ok(conn.query_row(&format!("SELECT 1 FROM {} WHERE id = ?1", table.name()), [id], |_| Ok(())).optional()?.is_some())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;

    fn outbox(conn: &Connection) -> Vec<OutboxEntry> {
        pending_outbox(conn, 100).unwrap()
    }

    fn block(page: &str, text: &str) -> Patch {
        patch(json!({"page_id": page, "position": "a0", "type": "paragraph", "text": [{"t": text}]}))
    }

    const P: &str = "11111111-1111-4111-8111-111111111111";
    const B: &str = "22222222-2222-4222-8222-222222222222";

    #[test]
    fn a_new_row_is_one_upsert_with_every_field() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Pages, P, patch(json!({"title": "Garden"})))]).unwrap();
        let ob = outbox(&conn);
        assert_eq!(ob.len(), 1);
        assert_eq!((ob[0].op.as_str(), ob[0].base_version), ("upsert", 0));
        assert_eq!(ob[0].fields["title"], json!("Garden"));
        assert_eq!(ob[0].fields["source"], json!("mac"), "defaults are sent too");
        assert_eq!(ob[0].fields["cover_position"], json!(50));
    }

    #[test]
    fn edits_to_one_row_coalesce_into_one_entry_keeping_the_first_base_version() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, block(P, "a"))]).unwrap();
        // Pretend it was pushed: the server now has version 3.
        conn.execute("DELETE FROM outbox", []).unwrap();
        conn.execute("UPDATE blocks SET version = 3", []).unwrap();

        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, patch(json!({"text": [{"t": "ab"}]})))]).unwrap();
        let first_id = outbox(&conn)[0].mutation_id.clone();
        conn.execute("UPDATE blocks SET version = 4", []).unwrap(); // a pull meanwhile
        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, patch(json!({"text": [{"t": "abc"}], "type": "quote"})))]).unwrap();

        let ob = outbox(&conn);
        assert_eq!(ob.len(), 1, "one entry per row");
        assert_eq!(ob[0].base_version, 3, "the first unsent change's base");
        assert_eq!(ob[0].fields, patch(json!({"text": [{"t": "abc"}], "type": "quote"})));
        assert_ne!(ob[0].mutation_id, first_id, "a coalesced entry gets a fresh mutation id");
    }

    #[test]
    fn no_op_edits_write_nothing_and_delete_replaces_a_waiting_upsert() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, block(P, "a"))]).unwrap();
        conn.execute("DELETE FROM outbox", []).unwrap();
        conn.execute("UPDATE blocks SET version = 2", []).unwrap();
        let same = apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, patch(json!({"text": [{"t": "a"}]})))]).unwrap();
        assert!(!same[0].changed);
        assert!(outbox(&conn).is_empty());

        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, patch(json!({"text": [{"t": "b"}]})))]).unwrap();
        apply(&mut conn, &[Mutation::delete(Table::Blocks, B)]).unwrap();
        let ob = outbox(&conn);
        assert_eq!(ob.len(), 1);
        assert_eq!((ob[0].op.as_str(), ob[0].base_version, ob[0].fields.len()), ("delete", 2, 0));
    }

    #[test]
    fn create_delete_restore_before_any_push_still_sends_the_whole_row() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Pages, P, patch(json!({"title": "Draft"})))]).unwrap();
        apply(&mut conn, &[Mutation::delete(Table::Pages, P)]).unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Pages, P, Patch::new())]).unwrap();
        let ob = outbox(&conn);
        assert_eq!(ob.len(), 1);
        assert_eq!(ob[0].op, "upsert");
        assert_eq!(ob[0].fields["title"], json!("Draft"));
        assert!(is_live(&read_one(&conn, Table::Pages, P).unwrap().unwrap()));
    }

    #[test]
    fn page_props_are_stored_as_one_object_and_sent_as_prop_fields() {
        let mut conn = db::open_in_memory().unwrap();
        let prop = "33333333-3333-4333-8333-333333333333";
        apply(&mut conn, &[Mutation::upsert(Table::Pages, P, patch(json!({"title": "Row", format!("prop:{prop}"): 3})))]).unwrap();
        let row = read_one(&conn, Table::Pages, P).unwrap().unwrap();
        assert_eq!(row["props"], json!({prop: 3}));
        assert_eq!(outbox(&conn)[0].fields[&format!("prop:{prop}")], json!(3));

        conn.execute("DELETE FROM outbox", []).unwrap(); // pushed: the server has version 1
        conn.execute("UPDATE pages SET version = 1", []).unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Pages, P, patch(json!({format!("prop:{prop}"): null})))]).unwrap();
        assert_eq!(read_one(&conn, Table::Pages, P).unwrap().unwrap()["props"], json!({}));
        assert_eq!(outbox(&conn)[0].fields, patch(json!({format!("prop:{prop}"): null})));
    }

    #[test]
    fn remote_rows_win_but_unsent_local_fields_stay_on_top() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, block(P, "mine"))]).unwrap();
        conn.execute("DELETE FROM outbox", []).unwrap(); // pushed: the server has version 1
        conn.execute("UPDATE blocks SET version = 1", []).unwrap();
        apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, patch(json!({"type": "quote"})))]).unwrap();

        let remote = json!({"id": B, "version": 5, "page_id": P, "parent_block_id": null, "position": "a1", "type": "paragraph",
            "text": [{"t": "theirs"}], "attrs": {}, "ada_unreviewed": false, "conflict_of": null,
            "created_at": "2026-12-11T09:00:00.000000Z", "updated_at": "2026-12-11T09:05:00.000000Z", "deleted_at": null, "change_seq": 9});
        let tx = conn.transaction().unwrap();
        let mut touched = BTreeSet::new();
        assert!(apply_remote(&tx, Table::Blocks, remote.as_object().unwrap(), &mut touched).unwrap());
        tx.commit().unwrap();
        let row = read_one(&conn, Table::Blocks, B).unwrap().unwrap();
        assert_eq!(row["text"], json!([{"t": "theirs"}]));
        assert_eq!(row["position"], json!("a1"));
        assert_eq!(row["type"], json!("quote"), "our unsent change stays on top");
        assert_eq!(row["version"], json!(5));
        assert!(touched.contains(P));
    }

    #[test]
    fn remote_page_rows_unflatten_props_and_a_restored_page_brings_back_its_blocks() {
        let mut conn = db::open_in_memory().unwrap();
        let prop = "33333333-3333-4333-8333-333333333333";
        let remote = json!({"id": P, "version": 2, "title": "T", format!("prop:{prop}"): "x", "deleted_at": "2026-12-11T10:00:00.000000Z"});
        let tx = conn.transaction().unwrap();
        let mut t = BTreeSet::new();
        apply_remote(&tx, Table::Pages, remote.as_object().unwrap(), &mut t).unwrap();
        let blk = json!({"id": B, "version": 2, "page_id": P, "text": [{"t": "hi"}], "deleted_at": "2026-12-11T10:00:00.000000Z"});
        apply_remote(&tx, Table::Blocks, blk.as_object().unwrap(), &mut t).unwrap();
        tx.commit().unwrap();
        assert_eq!(read_one(&conn, Table::Pages, P).unwrap().unwrap()["props"], json!({prop: "x"}));

        apply(&mut conn, &[Mutation::upsert(Table::Pages, P, Patch::new())]).unwrap();
        assert!(is_live(&read_one(&conn, Table::Blocks, B).unwrap().unwrap()), "deleted with the page, restored with it");
        let ob = outbox(&conn);
        assert_eq!((ob.len(), ob[0].op.as_str(), ob[0].base_version), (1, "upsert", 2));
        assert!(ob[0].fields.is_empty(), "an empty upsert is enough for the server to restore");
    }

    #[test]
    fn unknown_fields_are_refused() {
        let mut conn = db::open_in_memory().unwrap();
        let r = apply(&mut conn, &[Mutation::upsert(Table::Blocks, B, patch(json!({"page_id": P, "bogus": 1})))]);
        assert!(matches!(r, Err(AppError::Invalid(_))));
        assert!(outbox(&conn).is_empty(), "a failed batch leaves nothing behind");
    }
}
