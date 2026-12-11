//! The app's operations: what the screens read, and the few writes that are
//! more than "save this patch" (templates, the daily note, new databases).
//!
//! Every write still goes through `mutation::apply`, so it lands in the outbox
//! and the search index like any other change. Simple edits (typing, renaming,
//! moving a card) arrive from the UI as row patches and go straight to
//! [`apply_patches`].
//!
//! Deleting a page here tombstones only the page row; the server cascades to its
//! blocks, placements and favourites (spec §9 rule 4) and those tombstones come
//! back with the next pull. Until then the readers below simply skip anything
//! whose page (or database) is deleted.

use std::collections::{BTreeMap, HashMap};

use chrono::NaiveDate;
use rusqlite::{Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::error::{AppError, AppResult};
use crate::mutation::{self, Mutation, Patch, Table, new_id, patch, read_one, read_rows};
use crate::positions;
use crate::search;

/// A change from the UI or the editor, shaped like a sync mutation without the
/// bookkeeping (`RowPatch` in the editor package).
#[derive(Debug, Clone, Deserialize, Serialize, PartialEq)]
pub struct RowPatch {
    pub table: String,
    pub row_id: String,
    /// "upsert" | "delete"
    pub op: String,
    #[serde(default)]
    pub fields: Patch,
}

/// Save a batch of patches (one transaction). Returns how many changed something.
pub fn apply_patches(conn: &mut Connection, patches: &[RowPatch]) -> AppResult<usize> {
    let mut muts = Vec::with_capacity(patches.len());
    for p in patches {
        let table = Table::from_name(&p.table).ok_or_else(|| AppError::Invalid(format!("unknown table {}", p.table)))?;
        if uuid_like(&p.row_id).is_none() {
            return Err(AppError::Invalid(format!("row id {} must be a lowercase UUID", p.row_id)));
        }
        muts.push(match p.op.as_str() {
            "upsert" => Mutation::upsert(table, &p.row_id, p.fields.clone()),
            "delete" => Mutation::delete(table, &p.row_id),
            other => return Err(AppError::Invalid(format!("unknown op {other}"))),
        });
    }
    let applied = mutation::apply(conn, &muts)?;
    Ok(applied.iter().filter(|a| a.changed).count())
}

/// The server only accepts lowercase hyphenated UUIDs as row ids.
fn uuid_like(s: &str) -> Option<()> {
    let ok = s.len() == 36
        && s.chars().enumerate().all(|(i, c)| if [8, 13, 18, 23].contains(&i) { c == '-' } else { c.is_ascii_digit() || ('a'..='f').contains(&c) });
    ok.then_some(())
}

// ---------------------------------------------------------------------------
// The sidebar
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Sidebar {
    /// Live pages that can appear in the tree (not database rows, not templates).
    pub pages: Vec<Patch>,
    /// Live placements of those pages.
    pub placements: Vec<Patch>,
    pub favourites: Vec<Patch>,
    /// Live rows per database id (the counts next to databases).
    pub row_counts: BTreeMap<String, i64>,
    /// Templates (global and per-database), for "New from template".
    pub templates: Vec<Patch>,
}

pub fn sidebar(conn: &Connection) -> AppResult<Sidebar> {
    let pages = read_rows(conn, Table::Pages, "deleted_at IS NULL AND database_id IS NULL AND is_template = 0", &[])?;
    let placements = read_rows(
        conn,
        Table::Placements,
        "deleted_at IS NULL AND page_id IN (SELECT id FROM pages WHERE deleted_at IS NULL AND database_id IS NULL AND is_template = 0) ORDER BY position, id",
        &[],
    )?;
    let favourites = read_rows(conn, Table::Favourites, "deleted_at IS NULL AND page_id IN (SELECT id FROM pages WHERE deleted_at IS NULL) ORDER BY position, id", &[])?;
    let templates = read_rows(conn, Table::Pages, "deleted_at IS NULL AND is_template = 1 ORDER BY title", &[])?;
    let mut row_counts = BTreeMap::new();
    let mut stmt = conn.prepare("SELECT database_id, COUNT(*) FROM pages WHERE deleted_at IS NULL AND database_id IS NOT NULL AND is_template = 0 GROUP BY database_id")?;
    for r in stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))? {
        let (k, v) = r?;
        row_counts.insert(k, v);
    }
    Ok(Sidebar { pages: strip_props(pages), placements, favourites, row_counts, templates })
}

/// Tree pages don't need their property values (they have none).
fn strip_props(rows: Vec<Patch>) -> Vec<Patch> {
    rows.into_iter().map(|mut r| {
        r.remove("props");
        r
    }).collect()
}

// ---------------------------------------------------------------------------
// One page
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct PageData {
    pub page: Patch,
    /// Live blocks (the editor orders them itself).
    pub blocks: Vec<Patch>,
    /// For a database row: the database page and its properties.
    pub database: Option<Patch>,
    pub properties: Vec<Patch>,
}

pub fn get_page(conn: &Connection, id: &str) -> AppResult<PageData> {
    let page = read_one(conn, Table::Pages, id)?.ok_or_else(|| AppError::NotFound(format!("page {id}")))?;
    let blocks = read_rows(conn, Table::Blocks, "page_id = ?1 AND deleted_at IS NULL", &[&id])?;
    let db_id = page.get("database_id").and_then(Value::as_str).map(str::to_string)
        .or_else(|| page.get("template_of").and_then(Value::as_str).map(str::to_string));
    let (database, properties) = match db_id {
        Some(d) => (read_one(conn, Table::Pages, &d)?, live_properties(conn, &d)?),
        None => (None, vec![]),
    };
    Ok(PageData { page, blocks, database, properties })
}

/// Every block of a page, tombstones included: what `editor.applyRemote` needs
/// to notice deletions after a pull.
pub fn page_blocks_all(conn: &Connection, id: &str) -> AppResult<Vec<Patch>> {
    read_rows(conn, Table::Blocks, "page_id = ?1", &[&id])
}

fn live_properties(conn: &Connection, db: &str) -> AppResult<Vec<Patch>> {
    read_rows(conn, Table::Properties, "database_id = ?1 AND deleted_at IS NULL ORDER BY position, id", &[&db])
}

/// A relation property in some database that points AT this one, with that
/// database's rows. Spec §4 stores a relation on one side only ("the reverse
/// column is computed"): the UI turns these into the reverse column ("Tasks"
/// on a Projects row = every task whose relation lists that project) and uses
/// the rows for rollups. Self-relations (a database pointing at itself) count too.
#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct IncomingRelation {
    pub property: Patch,
    pub database: Patch,
    pub rows: Vec<Patch>,
}

pub fn relations_to(conn: &Connection, db: &str) -> AppResult<Vec<IncomingRelation>> {
    let props = read_rows(
        conn,
        Table::Properties,
        "type = 'relation' AND deleted_at IS NULL AND json_extract(config, '$.database_id') = ?1 ORDER BY position, id",
        &[&db],
    )?;
    let mut out = Vec::new();
    for property in props {
        let source = property.get("database_id").and_then(Value::as_str).unwrap_or_default().to_string();
        let Some(database) = read_one(conn, Table::Pages, &source)? else { continue };
        if database.get("deleted_at").is_some_and(|v| !v.is_null()) {
            continue;
        }
        let rows = read_rows(conn, Table::Pages, "database_id = ?1 AND deleted_at IS NULL AND is_template = 0", &[&source])?;
        out.push(IncomingRelation { property, database, rows });
    }
    Ok(out)
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct DatabaseData {
    pub page: Patch,
    pub properties: Vec<Patch>,
    pub views: Vec<Patch>,
    /// Live rows (pages with `database_id` = this database), with `props`.
    pub rows: Vec<Patch>,
    pub templates: Vec<Patch>,
}

pub fn get_database(conn: &Connection, id: &str) -> AppResult<DatabaseData> {
    let page = read_one(conn, Table::Pages, id)?.ok_or_else(|| AppError::NotFound(format!("database {id}")))?;
    Ok(DatabaseData {
        properties: live_properties(conn, id)?,
        views: read_rows(conn, Table::Views, "database_id = ?1 AND deleted_at IS NULL ORDER BY position, id", &[&id])?,
        rows: read_rows(conn, Table::Pages, "database_id = ?1 AND deleted_at IS NULL AND is_template = 0", &[&id])?,
        templates: read_rows(conn, Table::Pages, "template_of = ?1 AND deleted_at IS NULL AND is_template = 1 ORDER BY title", &[&id])?,
        page,
    })
}

// ---------------------------------------------------------------------------
// Trash
// ---------------------------------------------------------------------------

/// Pages deleted in the last 30 days, newest first — except rows deleted
/// together with their database (they come back with it), as on the server.
pub fn trash(conn: &Connection) -> AppResult<Vec<Patch>> {
    let cutoff = (chrono::Utc::now() - chrono::Duration::days(30)).to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    read_rows(
        conn,
        Table::Pages,
        "deleted_at IS NOT NULL AND deleted_at >= ?1 AND NOT EXISTS (
            SELECT 1 FROM pages d WHERE d.id = pages.database_id AND d.deleted_at = pages.deleted_at)
         ORDER BY deleted_at DESC",
        &[&cutoff],
    )
}

pub fn delete_page(conn: &mut Connection, id: &str) -> AppResult<()> {
    mutation::apply(conn, &[Mutation::delete(Table::Pages, id)])?;
    Ok(())
}

/// Restore from Trash: an upsert on the tombstone (edit beats delete). If the
/// page has no live placement and is not a database row, give it its newest
/// deleted placement back (or a new top-level one), as the server does.
pub fn restore_page(conn: &mut Connection, id: &str) -> AppResult<()> {
    let page = read_one(conn, Table::Pages, id)?.ok_or_else(|| AppError::NotFound(format!("page {id}")))?;
    let mut muts = vec![Mutation::upsert(Table::Pages, id, Patch::new())];
    let is_row = !page["database_id"].is_null() || page["is_template"] == json!(true);
    if !is_row {
        let live = mutation::ids_where(conn, Table::Placements, "page_id = ?1 AND deleted_at IS NULL", &[&id])?;
        // The restore below may bring placements back with the page (same stamp);
        // only add one if none would be live afterwards.
        let stamp = page["deleted_at"].as_str().unwrap_or_default().to_string();
        let with_page = mutation::ids_where(conn, Table::Placements, "page_id = ?1 AND deleted_at = ?2", &[&id, &stamp])?;
        if live.is_empty() && with_page.is_empty() {
            let newest = mutation::ids_where(conn, Table::Placements, "page_id = ?1 ORDER BY deleted_at DESC LIMIT 1", &[&id])?;
            match newest.first() {
                Some(pl) => muts.push(Mutation::upsert(Table::Placements, pl, patch(json!({"is_home": true})))),
                None => {
                    let pos = end_position(conn, None)?;
                    muts.push(Mutation::upsert(Table::Placements, &new_id(), patch(json!({"page_id": id, "parent_page_id": null, "position": pos, "is_home": true}))));
                }
            }
        }
    }
    mutation::apply(conn, &muts)?;
    Ok(())
}

/// A position after every live placement under `parent` (None = top level).
pub fn end_position(conn: &Connection, parent: Option<&str>) -> AppResult<String> {
    let last: Option<String> = match parent {
        Some(p) => conn.query_row("SELECT MAX(position) FROM placements WHERE parent_page_id = ?1 AND deleted_at IS NULL", [p], |r| r.get(0))?,
        None => conn.query_row("SELECT MAX(position) FROM placements WHERE parent_page_id IS NULL AND deleted_at IS NULL", [], |r| r.get(0))?,
    };
    positions::key_between(last.as_deref(), None)
}

// ---------------------------------------------------------------------------
// Backlinks
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Backlink {
    pub page_id: String,
    pub title: String,
    pub icon: Option<String>,
    pub block_id: String,
    /// The linking block's text, the mention shown as the page's title.
    pub snippet: String,
}

/// Blocks on other live pages that mention this page or link to it.
pub fn backlinks(conn: &Connection, id: &str) -> AppResult<Vec<Backlink>> {
    // Rich text and attrs are stored as compact JSON, so a mention of page X
    // always contains exactly `"page_id":"X"`.
    let needle = format!("%\"page_id\":\"{id}\"%");
    let mut stmt = conn.prepare(
        "SELECT p.id, p.title, p.icon, b.id, b.text FROM blocks b JOIN pages p ON p.id = b.page_id
         WHERE b.deleted_at IS NULL AND p.deleted_at IS NULL AND p.id != ?1 AND (b.text LIKE ?2 OR b.attrs LIKE ?2)
         ORDER BY p.updated_at DESC, b.position",
    )?;
    let rows = stmt.query_map(rusqlite::params![id, needle], |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, Option<String>>(2)?, r.get::<_, String>(3)?, r.get::<_, String>(4)?))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (page_id, title, icon, block_id, text) = row?;
        let text: Value = serde_json::from_str(&text).unwrap_or(Value::Null);
        let snippet = search::plain_text(&text, &|pid| search::page_title(conn, pid));
        out.push(Backlink { page_id, title, icon, block_id, snippet: snippet.chars().take(160).collect() });
    }
    Ok(out)
}

// ---------------------------------------------------------------------------
// Recents (for ⌘K)
// ---------------------------------------------------------------------------

pub fn touch_recent(conn: &Connection, page_id: &str) -> AppResult<()> {
    conn.execute(
        "INSERT INTO recents (page_id, opened_at) VALUES (?1, ?2) ON CONFLICT(page_id) DO UPDATE SET opened_at = excluded.opened_at",
        [page_id, &mutation::now()],
    )?;
    conn.execute("DELETE FROM recents WHERE page_id NOT IN (SELECT page_id FROM recents ORDER BY opened_at DESC LIMIT 50)", [])?;
    Ok(())
}

pub fn recents(conn: &Connection, limit: usize) -> AppResult<Vec<Patch>> {
    let ids = mutation::ids_where(conn, Table::Pages, "deleted_at IS NULL AND id IN (SELECT page_id FROM recents)", &[])?;
    let mut order: HashMap<String, String> = HashMap::new();
    let mut stmt = conn.prepare("SELECT page_id, opened_at FROM recents")?;
    for r in stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))? {
        let (k, v) = r?;
        order.insert(k, v);
    }
    let mut rows: Vec<Patch> = ids.iter().filter_map(|id| read_one(conn, Table::Pages, id).ok().flatten()).collect();
    rows.sort_by(|a, b| order.get(b["id"].as_str().unwrap_or("")).cmp(&order.get(a["id"].as_str().unwrap_or(""))));
    rows.truncate(limit);
    Ok(strip_props(rows))
}

// ---------------------------------------------------------------------------
// New pages, databases, templates, the daily note
// ---------------------------------------------------------------------------

/// A new page placed under `parent` (None = top level), at the end. Returns its id.
pub fn create_page(conn: &mut Connection, parent: Option<&str>, title: &str, icon: Option<&str>) -> AppResult<String> {
    let id = new_id();
    let pos = end_position(conn, parent)?;
    mutation::apply(conn, &[
        Mutation::upsert(Table::Pages, &id, patch(json!({"title": title, "icon": icon, "source": "mac"}))),
        Mutation::upsert(Table::Placements, &new_id(), patch(json!({"page_id": id, "parent_page_id": parent, "position": pos, "is_home": true}))),
    ])?;
    Ok(id)
}

/// A new database: the page, its title column "Name" and a "Table" view (the
/// same shape the server's REST API makes).
pub fn create_database(conn: &mut Connection, parent: Option<&str>, title: &str) -> AppResult<String> {
    let id = new_id();
    let pos = end_position(conn, parent)?;
    let title_prop = new_id();
    mutation::apply(conn, &[
        Mutation::upsert(Table::Pages, &id, patch(json!({"title": title, "is_database": true, "source": "mac"}))),
        Mutation::upsert(Table::Placements, &new_id(), patch(json!({"page_id": id, "parent_page_id": parent, "position": pos, "is_home": true}))),
        Mutation::upsert(Table::Properties, &title_prop, patch(json!({"database_id": id, "name": "Name", "type": "title", "config": {}, "position": "a0"}))),
        Mutation::upsert(Table::Views, &new_id(), patch(json!({"database_id": id, "name": "Table", "type": "table", "config": {"filter": {"and": []}, "sorts": []}, "position": "a0"}))),
    ])?;
    Ok(id)
}

/// Where a new page from a template goes.
#[derive(Debug, Clone, Default, Deserialize)]
pub struct TemplateTarget {
    /// Put it in the tree under this page (None = top level). Ignored for database templates.
    #[serde(default)]
    pub parent_page_id: Option<String>,
    #[serde(default)]
    pub title: Option<String>,
}

/// New page from a template (spec: deep copy with fresh ids). A per-database
/// template (`template_of` set) makes a row of that database, with the
/// template's property values; a global one makes a page in the tree.
pub fn create_from_template(conn: &mut Connection, template_id: &str, target: &TemplateTarget) -> AppResult<String> {
    let tpl = read_one(conn, Table::Pages, template_id)?.ok_or_else(|| AppError::NotFound(format!("template {template_id}")))?;
    if tpl["is_template"] != json!(true) {
        return Err(AppError::Invalid("that page is not a template".into()));
    }
    let database = tpl["template_of"].as_str().map(str::to_string);
    let id = new_id();
    let mut muts = Vec::new();
    let mut fields = mutation::wire_fields(Table::Pages, &tpl);
    fields.insert("title".into(), json!(target.title.clone().unwrap_or_else(|| tpl["title"].as_str().unwrap_or_default().to_string())));
    fields.insert("is_template".into(), json!(false));
    fields.insert("template_of".into(), Value::Null);
    fields.insert("database_id".into(), json!(database));
    fields.insert("journal_date".into(), Value::Null);
    fields.insert("source".into(), json!("mac"));
    fields.insert("ada_unreviewed".into(), json!(false));
    muts.push(Mutation::upsert(Table::Pages, &id, fields));
    if database.is_none() {
        let parent = target.parent_page_id.as_deref();
        let pos = end_position(conn, parent)?;
        muts.push(Mutation::upsert(Table::Placements, &new_id(), patch(json!({"page_id": id, "parent_page_id": parent, "position": pos, "is_home": true}))));
    }
    muts.extend(copy_blocks(conn, template_id, &id)?);
    mutation::apply(conn, &muts)?;
    Ok(id)
}

/// Mutations that copy every live block of `from` onto page `to`, with fresh
/// ids and nesting kept (positions can stay: they only order siblings).
fn copy_blocks(conn: &Connection, from: &str, to: &str) -> AppResult<Vec<Mutation>> {
    let blocks = read_rows(conn, Table::Blocks, "page_id = ?1 AND deleted_at IS NULL ORDER BY position, id", &[&from])?;
    let fresh: HashMap<String, String> = blocks.iter().map(|b| (b["id"].as_str().unwrap_or_default().to_string(), new_id())).collect();
    let mut out = Vec::new();
    for b in &blocks {
        let parent = b["parent_block_id"].as_str().and_then(|p| fresh.get(p)).cloned();
        if b["parent_block_id"].is_string() && parent.is_none() {
            continue; // its parent is deleted: so is it, as far as the page shows
        }
        let mut f = mutation::wire_fields(Table::Blocks, b);
        f.insert("page_id".into(), json!(to));
        f.insert("parent_block_id".into(), json!(parent));
        f.insert("ada_unreviewed".into(), json!(false));
        f.insert("conflict_of".into(), Value::Null);
        out.push(Mutation::upsert(Table::Blocks, &fresh[b["id"].as_str().unwrap_or_default()], f));
    }
    Ok(out)
}

/// Make a page into a template (or back). Templates leave the tree; a
/// database row becomes a template of its database.
pub fn set_template(conn: &mut Connection, page_id: &str, on: bool) -> AppResult<()> {
    let page = read_one(conn, Table::Pages, page_id)?.ok_or_else(|| AppError::NotFound(format!("page {page_id}")))?;
    let mut f = patch(json!({"is_template": on}));
    if on {
        if let Some(db) = page["database_id"].as_str() {
            f.insert("template_of".into(), json!(db));
            f.insert("database_id".into(), Value::Null);
        }
    } else if let Some(db) = page["template_of"].as_str() {
        f.insert("database_id".into(), json!(db));
        f.insert("template_of".into(), Value::Null);
    }
    let mut muts = vec![Mutation::upsert(Table::Pages, page_id, f)];
    if !on && page["template_of"].is_null() && mutation::ids_where(conn, Table::Placements, "page_id = ?1 AND deleted_at IS NULL", &[&page_id])?.is_empty() {
        let pos = end_position(conn, None)?;
        muts.push(Mutation::upsert(Table::Placements, &new_id(), patch(json!({"page_id": page_id, "parent_page_id": null, "position": pos, "is_home": true}))));
    }
    mutation::apply(conn, &muts)?;
    Ok(())
}

pub const JOURNAL: &str = "Journal";

/// "Fri 11 Dec 2026", the daily note's title (as the server makes it).
pub fn journal_title(day: NaiveDate) -> String {
    day.format("%a %-d %b %Y").to_string()
}

/// The Journal database, made on first use: a database titled "Journal" with a
/// "Date" date property and a table view sorted newest first.
pub fn journal_database(conn: &mut Connection) -> AppResult<String> {
    let found: Option<String> = conn
        .query_row(
            "SELECT id FROM pages WHERE is_database = 1 AND deleted_at IS NULL AND lower(title) = lower(?1) ORDER BY created_at, id LIMIT 1",
            [JOURNAL],
            |r| r.get(0),
        )
        .optional()?;
    if let Some(id) = found {
        return Ok(id);
    }
    let id = create_database(conn, None, JOURNAL)?;
    let date_prop = new_id();
    let view = mutation::ids_where(conn, Table::Views, "database_id = ?1", &[&id])?.remove(0);
    mutation::apply(conn, &[
        Mutation::upsert(Table::Pages, &id, patch(json!({"icon": "◇"}))),
        Mutation::upsert(Table::Properties, &date_prop, patch(json!({"database_id": id, "name": "Date", "type": "date", "config": {}, "position": "a1"}))),
        Mutation::upsert(Table::Views, &view, patch(json!({"config": {"filter": {"and": []}, "sorts": [{"property": date_prop, "direction": "desc"}], "visible": [date_prop]}}))),
    ])?;
    Ok(id)
}

/// The day's note (spec §2: the Journal row whose `journal_date` is that day),
/// made if missing — from the Journal's template if it has one.
pub fn daily_note(conn: &mut Connection, day: NaiveDate) -> AppResult<String> {
    let db = journal_database(conn)?;
    let iso = day.format("%Y-%m-%d").to_string();
    let found: Option<String> = conn
        .query_row(
            "SELECT id FROM pages WHERE database_id = ?1 AND journal_date = ?2 AND deleted_at IS NULL ORDER BY created_at, id LIMIT 1",
            [&db, &iso],
            |r| r.get(0),
        )
        .optional()?;
    if let Some(id) = found {
        return Ok(id);
    }
    let date_prop: Option<String> = conn
        .query_row("SELECT id FROM properties WHERE database_id = ?1 AND type = 'date' AND deleted_at IS NULL ORDER BY position, id LIMIT 1", [&db], |r| r.get(0))
        .optional()?;
    let template: Option<String> = conn
        .query_row("SELECT id FROM pages WHERE template_of = ?1 AND is_template = 1 AND deleted_at IS NULL ORDER BY title, id LIMIT 1", [&db], |r| r.get(0))
        .optional()?;
    let title = journal_title(day);
    let id = match template {
        Some(t) => create_from_template(conn, &t, &TemplateTarget { parent_page_id: None, title: Some(title) })?,
        None => {
            let id = new_id();
            mutation::apply(conn, &[Mutation::upsert(Table::Pages, &id, patch(json!({"title": title, "database_id": db, "source": "mac"})))])?;
            id
        }
    };
    let mut f = patch(json!({"journal_date": iso}));
    if let Some(p) = date_prop {
        f.insert(format!("{}{p}", mutation::PROP_PREFIX), json!({"start": iso, "end": null, "tz": null}));
    }
    mutation::apply(conn, &[Mutation::upsert(Table::Pages, &id, f)])?;
    Ok(id)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;

    fn blocks_of(conn: &Connection, page: &str) -> Vec<Patch> {
        read_rows(conn, Table::Blocks, "page_id = ?1 AND deleted_at IS NULL ORDER BY position", &[&page]).unwrap()
    }

    #[test]
    fn new_pages_go_to_the_end_of_their_parent() {
        let mut conn = db::open_in_memory().unwrap();
        let a = create_page(&mut conn, None, "A", None).unwrap();
        let b = create_page(&mut conn, None, "B", Some("■")).unwrap();
        let c = create_page(&mut conn, Some(&a), "C", None).unwrap();
        let s = sidebar(&conn).unwrap();
        assert_eq!(s.pages.len(), 3);
        let pos = |page: &str| s.placements.iter().find(|p| p["page_id"] == json!(page)).unwrap()["position"].clone();
        assert_eq!((pos(&a), pos(&b), pos(&c)), (json!("a0"), json!("a1"), json!("a0")));
    }

    #[test]
    fn template_copies_blocks_with_fresh_ids_and_nesting() {
        let mut conn = db::open_in_memory().unwrap();
        let tpl = create_page(&mut conn, None, "Weekly review", Some("◆")).unwrap();
        let (b1, b2) = (new_id(), new_id());
        apply_patches(&mut conn, &[
            RowPatch { table: "blocks".into(), row_id: b1.clone(), op: "upsert".into(), fields: patch(json!({"page_id": tpl, "position": "a0", "type": "toggle", "text": [{"t": "Wins"}]})) },
            RowPatch { table: "blocks".into(), row_id: b2.clone(), op: "upsert".into(), fields: patch(json!({"page_id": tpl, "parent_block_id": b1, "position": "a0", "type": "to_do", "text": [{"t": "one"}], "attrs": {"checked": false}})) },
        ]).unwrap();
        set_template(&mut conn, &tpl, true).unwrap();
        assert!(sidebar(&conn).unwrap().pages.is_empty(), "templates leave the tree");
        assert_eq!(sidebar(&conn).unwrap().templates.len(), 1);

        let new = create_from_template(&mut conn, &tpl, &TemplateTarget::default()).unwrap();
        let copied = blocks_of(&conn, &new);
        assert_eq!(copied.len(), 2);
        assert!(copied.iter().all(|b| b["id"] != json!(b1) && b["id"] != json!(b2)), "fresh ids");
        let toggle = copied.iter().find(|b| b["type"] == json!("toggle")).unwrap();
        let todo = copied.iter().find(|b| b["type"] == json!("to_do")).unwrap();
        assert_eq!(todo["parent_block_id"], toggle["id"], "nesting kept");
        let page = read_one(&conn, Table::Pages, &new).unwrap().unwrap();
        assert_eq!((page["title"].clone(), page["icon"].clone(), page["is_template"].clone()), (json!("Weekly review"), json!("◆"), json!(false)));
        assert_eq!(blocks_of(&conn, &tpl).len(), 2, "the template is untouched");
    }

    #[test]
    fn database_templates_make_rows_with_their_values() {
        let mut conn = db::open_in_memory().unwrap();
        let db_id = create_database(&mut conn, None, "Tasks").unwrap();
        let prop = new_id();
        let row = new_id();
        apply_patches(&mut conn, &[
            RowPatch { table: "properties".into(), row_id: prop.clone(), op: "upsert".into(), fields: patch(json!({"database_id": db_id, "name": "Effort", "type": "number", "position": "a1"})) },
            RowPatch { table: "pages".into(), row_id: row.clone(), op: "upsert".into(), fields: patch(json!({"title": "Bug", "database_id": db_id, format!("prop:{prop}"): 2})) },
        ]).unwrap();
        set_template(&mut conn, &row, true).unwrap();
        let d = get_database(&conn, &db_id).unwrap();
        assert_eq!((d.rows.len(), d.templates.len()), (0, 1));
        let made = create_from_template(&mut conn, &row, &TemplateTarget { parent_page_id: None, title: Some("Crash on save".into()) }).unwrap();
        let p = read_one(&conn, Table::Pages, &made).unwrap().unwrap();
        assert_eq!(p["database_id"], json!(db_id));
        assert_eq!(p["props"][&prop], json!(2));
        assert_eq!(p["title"], json!("Crash on save"));
        assert_eq!(get_database(&conn, &db_id).unwrap().rows.len(), 1);
    }

    #[test]
    fn daily_note_makes_the_journal_once_and_one_row_per_day() {
        let mut conn = db::open_in_memory().unwrap();
        let day = NaiveDate::from_ymd_opt(2026, 12, 11).unwrap();
        let a = daily_note(&mut conn, day).unwrap();
        let b = daily_note(&mut conn, day).unwrap();
        assert_eq!(a, b);
        let other = daily_note(&mut conn, day.succ_opt().unwrap()).unwrap();
        assert_ne!(a, other);
        let page = read_one(&conn, Table::Pages, &a).unwrap().unwrap();
        assert_eq!(page["title"], json!("Fri 11 Dec 2026"));
        assert_eq!(page["journal_date"], json!("2026-12-11"));
        let journal = page["database_id"].as_str().unwrap().to_string();
        let d = get_database(&conn, &journal).unwrap();
        assert_eq!(d.page["title"], json!("Journal"));
        let date = d.properties.iter().find(|p| p["type"] == json!("date")).unwrap();
        assert_eq!(page["props"][date["id"].as_str().unwrap()], json!({"start": "2026-12-11", "end": null, "tz": null}));
        assert_eq!(d.rows.len(), 2);
        let journals: i64 = conn.query_row("SELECT COUNT(*) FROM pages WHERE is_database = 1", [], |r| r.get(0)).unwrap();
        assert_eq!(journals, 1);
    }

    #[test]
    fn relations_to_lists_relation_properties_pointing_here() {
        let mut conn = db::open_in_memory().unwrap();
        let projects = create_database(&mut conn, None, "Projects").unwrap();
        let tasks = create_database(&mut conn, None, "Tasks").unwrap();
        let rel = "44444444-4444-4444-8444-444444444444";
        mutation::apply(&mut conn, &[
            Mutation::upsert(Table::Properties, rel, patch(json!({"database_id": tasks, "name": "Project", "type": "relation",
                "config": {"database_id": projects, "reverse_name": "Tasks"}, "position": "a5"}))),
        ]).unwrap();
        let p = new_id();
        let t = new_id();
        mutation::apply(&mut conn, &[
            Mutation::upsert(Table::Pages, &p, patch(json!({"title": "Calm", "database_id": projects}))),
            Mutation::upsert(Table::Pages, &t, patch(json!({"title": "Ship", "database_id": tasks, format!("prop:{rel}"): [p]}))),
        ]).unwrap();
        let incoming = relations_to(&conn, &projects).unwrap();
        assert_eq!(incoming.len(), 1);
        assert_eq!(incoming[0].property["id"], json!(rel));
        assert_eq!(incoming[0].database["id"], json!(tasks));
        assert_eq!(incoming[0].rows.len(), 1);
        assert!(relations_to(&conn, &tasks).unwrap().is_empty());
    }

    #[test]
    fn trash_restore_and_backlinks() {
        let mut conn = db::open_in_memory().unwrap();
        let target = create_page(&mut conn, None, "Design review", None).unwrap();
        let other = create_page(&mut conn, None, "Weekly plan", None).unwrap();
        apply_patches(&mut conn, &[RowPatch { table: "blocks".into(), row_id: new_id(), op: "upsert".into(),
            fields: patch(json!({"page_id": other, "text": [{"t": "finish the "}, {"mention": {"page_id": target}}, {"t": " by Monday"}]})) }]).unwrap();
        let links = backlinks(&conn, &target).unwrap();
        assert_eq!(links.len(), 1);
        assert_eq!(links[0].snippet, "finish the Design review by Monday");

        delete_page(&mut conn, &other).unwrap();
        assert!(backlinks(&conn, &target).unwrap().is_empty(), "deleted pages don't link");
        assert_eq!(trash(&conn).unwrap().len(), 1);
        assert_eq!(sidebar(&conn).unwrap().pages.len(), 1);
        restore_page(&mut conn, &other).unwrap();
        assert!(trash(&conn).unwrap().is_empty());
        assert_eq!(sidebar(&conn).unwrap().pages.len(), 2, "back in the tree with its placement");
    }

    #[test]
    fn patches_need_known_tables_and_uuid_ids() {
        let mut conn = db::open_in_memory().unwrap();
        let bad = RowPatch { table: "pages".into(), row_id: "nope".into(), op: "upsert".into(), fields: Patch::new() };
        assert!(apply_patches(&mut conn, &[bad]).is_err());
        let bad = RowPatch { table: "notes".into(), row_id: new_id(), op: "upsert".into(), fields: Patch::new() };
        assert!(apply_patches(&mut conn, &[bad]).is_err());
    }
}
