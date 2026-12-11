//! Offline full-text search for ⌘K (SQLite FTS5).
//!
//! `search_index` holds one entry per live page: its title, and a body made of
//! its blocks' plain text plus its property values (option names, numbers,
//! text). The mutation path calls [`reindex_pages`] for every page a write
//! touched, inside the same transaction, so the index is never out of step.
//!
//! Matching follows the server's rule (spec decision "search"): every word must
//! match, each as a prefix ("gard" finds "Garden"). Title hits come first, then
//! the most recently edited pages.

use std::collections::BTreeSet;

use rusqlite::Connection;
use serde::Serialize;
use serde_json::Value;

use crate::error::AppResult;

/// Plain text of rich text (spec §6): the runs' `t` joined; a mention adds the
/// title of the page it points to (via `title_of`).
pub fn plain_text(text: &Value, title_of: &dyn Fn(&str) -> String) -> String {
    let mut out = String::new();
    for run in text.as_array().into_iter().flatten() {
        if let Some(t) = run.get("t").and_then(Value::as_str) {
            out.push_str(t);
        } else if let Some(pid) = run.pointer("/mention/page_id").and_then(Value::as_str) {
            out.push_str(&title_of(pid));
        }
    }
    out
}

pub fn page_title(conn: &Connection, id: &str) -> String {
    conn.query_row("SELECT title FROM pages WHERE id = ?1", [id], |r| r.get::<_, String>(0)).unwrap_or_default()
}

/// The searchable text of one property value.
fn value_text(conn: &Connection, prop_id: &str, value: &Value) -> String {
    let options = || -> Vec<(String, String)> {
        let config: Option<String> = conn.query_row("SELECT config FROM properties WHERE id = ?1", [prop_id], |r| r.get(0)).ok();
        let config: Value = config.and_then(|c| serde_json::from_str(&c).ok()).unwrap_or(Value::Null);
        config["options"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|o| Some((o["id"].as_str()?.to_string(), o["name"].as_str().unwrap_or_default().to_string())))
            .collect()
    };
    match value {
        Value::String(s) => options().into_iter().find(|(id, _)| id == s).map(|(_, n)| n).unwrap_or_else(|| s.clone()),
        Value::Number(n) => n.to_string(),
        // A list of ids: multi-select option ids (→ option names) or, for a
        // relation, page ids (→ those pages' titles, so "Calm Notes" finds the
        // tasks related to the Calm Notes project).
        Value::Array(items) if items.iter().all(|i| i.is_string()) => {
            let opts = options();
            items
                .iter()
                .filter_map(Value::as_str)
                .map(|s| opts.iter().find(|(id, _)| id == s).map(|(_, n)| n.clone()).unwrap_or_else(|| page_title(conn, s)))
                .collect::<Vec<_>>()
                .join(" ")
        }
        // A date value: its days, so "2026-12-14" (or "2026") finds the row.
        Value::Object(o) if o.contains_key("start") => {
            [o.get("start"), o.get("end")].into_iter().flatten().filter_map(Value::as_str).collect::<Vec<_>>().join(" ")
        }
        // Rich text values (text properties).
        Value::Array(_) => plain_text(value, &|pid| page_title(conn, pid)),
        _ => String::new(),
    }
}

/// Rebuild the index entries of these pages (a deleted page loses its entry).
pub fn reindex_pages(conn: &Connection, pages: &BTreeSet<String>) -> AppResult<()> {
    for page_id in pages {
        conn.execute("DELETE FROM search_index WHERE page_id = ?1", [page_id])?;
        let row: Option<(String, String, Option<String>)> = conn
            .query_row("SELECT title, props, deleted_at FROM pages WHERE id = ?1", [page_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
            .ok();
        let Some((title, props, None)) = row else { continue };
        let mut body = Vec::new();
        let mut stmt = conn.prepare("SELECT text FROM blocks WHERE page_id = ?1 AND deleted_at IS NULL ORDER BY position, id")?;
        for text in stmt.query_map([page_id], |r| r.get::<_, String>(0))? {
            let text: Value = serde_json::from_str(&text?).unwrap_or(Value::Null);
            let t = plain_text(&text, &|pid| page_title(conn, pid));
            if !t.is_empty() {
                body.push(t);
            }
        }
        if let Ok(Value::Object(props)) = serde_json::from_str::<Value>(&props) {
            for (pid, v) in &props {
                let t = value_text(conn, pid, v);
                if !t.is_empty() {
                    body.push(t);
                }
            }
        }
        conn.execute("INSERT INTO search_index (page_id, title, body) VALUES (?1, ?2, ?3)", rusqlite::params![page_id, title, body.join("\n")])?;
    }
    Ok(())
}

/// Rebuild the whole index (after a big pull, or to repair it).
pub fn reindex_all(conn: &Connection) -> AppResult<()> {
    conn.execute("DELETE FROM search_index", [])?;
    let ids: BTreeSet<String> = crate::mutation::ids_where(conn, crate::mutation::Table::Pages, "deleted_at IS NULL", &[])?.into_iter().collect();
    reindex_pages(conn, &ids)
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct SearchHit {
    pub page_id: String,
    pub title: String,
    pub icon: Option<String>,
    /// A few words around the match, with the matched words in «guillemets».
    pub snippet: String,
    /// The database this page is a row of, if any.
    pub database: Option<String>,
    pub is_database: bool,
}

/// Turn what the user typed into an FTS5 query: every word as a quoted prefix.
pub fn fts_query(q: &str) -> Option<String> {
    let words: Vec<String> = q
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| !w.is_empty())
        .map(|w| format!("\"{}\"*", w.replace('"', "")))
        .collect();
    if words.is_empty() { None } else { Some(words.join(" ")) }
}

pub fn search(conn: &Connection, q: &str, limit: usize) -> AppResult<Vec<SearchHit>> {
    let Some(query) = fts_query(q) else { return Ok(vec![]) };
    let title_query = format!("title : ({query})");
    let sql = r#"
        SELECT p.id, p.title, p.icon, snippet(search_index, 2, '«', '»', '…', 10),
               d.title, p.is_database,
               (SELECT COUNT(*) FROM search_index t WHERE t.rowid = s.rowid AND t.search_index MATCH ?2) AS title_hit
        FROM search_index s
        JOIN pages p ON p.id = s.page_id
        LEFT JOIN pages d ON d.id = p.database_id
        WHERE search_index MATCH ?1 AND p.deleted_at IS NULL
              AND (p.database_id IS NULL OR d.deleted_at IS NULL) AND p.is_template = 0
        ORDER BY title_hit DESC, p.updated_at DESC
        LIMIT ?3"#;
    let mut stmt = conn.prepare(sql)?;
    let rows = stmt.query_map(rusqlite::params![query, title_query, limit as i64], |r| {
        Ok(SearchHit {
            page_id: r.get(0)?,
            title: r.get(1)?,
            icon: r.get(2)?,
            snippet: r.get(3)?,
            database: r.get(4)?,
            is_database: r.get::<_, i64>(5)? != 0,
        })
    })?;
    Ok(rows.collect::<Result<Vec<_>, _>>()?)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;
    use crate::mutation::{Mutation, Table, apply, patch};
    use serde_json::json;

    const P1: &str = "11111111-1111-4111-8111-111111111111";
    const P2: &str = "11111111-1111-4111-8111-111111111112";

    #[test]
    fn finds_pages_by_word_prefix_title_hits_first_and_forgets_deleted_ones() {
        let mut conn = db::open_in_memory().unwrap();
        apply(&mut conn, &[
            Mutation::upsert(Table::Pages, P1, patch(json!({"title": "Weekly plan"}))),
            Mutation::upsert(Table::Blocks, "b1", patch(json!({"page_id": P1, "text": [{"t": "prune the "}, {"mention": {"page_id": P2}}]}))),
            Mutation::upsert(Table::Pages, P2, patch(json!({"title": "Garden roses"}))),
        ]).unwrap();
        // The mention was indexed before P2 existed; edit to reindex.
        apply(&mut conn, &[Mutation::upsert(Table::Blocks, "b1", patch(json!({"text": [{"t": "prune the  "}, {"mention": {"page_id": P2}}]})))]).unwrap();

        let hits = search(&conn, "gard", 10).unwrap();
        assert_eq!(hits.iter().map(|h| h.page_id.as_str()).collect::<Vec<_>>(), vec![P2, P1], "title hit first, then the mention");
        assert!(hits[1].snippet.contains("«Garden»"), "{}", hits[1].snippet);
        assert_eq!(search(&conn, "prune gard", 10).unwrap().len(), 1, "every word must match");
        assert!(search(&conn, "  ", 10).unwrap().is_empty());

        apply(&mut conn, &[Mutation::delete(Table::Pages, P2)]).unwrap();
        let after: Vec<String> = search(&conn, "roses", 10).unwrap().into_iter().map(|h| h.page_id).collect();
        assert_eq!(after, vec![P1.to_string()], "the deleted page is gone; the page mentioning it stays");
    }

    #[test]
    fn property_values_are_searchable_by_option_name() {
        let mut conn = db::open_in_memory().unwrap();
        let prop = "33333333-3333-4333-8333-333333333333";
        apply(&mut conn, &[
            Mutation::upsert(Table::Properties, prop, patch(json!({"database_id": "db", "name": "Status", "type": "select",
                "config": {"options": [{"id": "o1", "name": "Blocked"}]}}))),
            Mutation::upsert(Table::Pages, P1, patch(json!({"title": "Row", "database_id": "db", format!("prop:{prop}"): "o1"}))),
        ]).unwrap();
        assert_eq!(search(&conn, "block", 5).unwrap().len(), 1);
    }

    #[test]
    fn dates_and_related_page_titles_are_searchable() {
        let mut conn = db::open_in_memory().unwrap();
        let due = "33333333-3333-4333-8333-333333333334";
        let rel = "33333333-3333-4333-8333-333333333335";
        apply(&mut conn, &[
            Mutation::upsert(Table::Properties, due, patch(json!({"database_id": "db", "name": "Due", "type": "date"}))),
            Mutation::upsert(Table::Properties, rel, patch(json!({"database_id": "db", "name": "Project", "type": "relation", "config": {"database_id": "db2"}}))),
            Mutation::upsert(Table::Pages, P2, patch(json!({"title": "Lighthouse", "database_id": "db2"}))),
            Mutation::upsert(Table::Pages, P1, patch(json!({"title": "Row", "database_id": "db",
                format!("prop:{due}"): {"start": "2026-12-14", "end": null, "tz": null}, format!("prop:{rel}"): [P2]}))),
        ]).unwrap();
        let ids = |q: &str| search(&conn, q, 5).unwrap().into_iter().map(|h| h.page_id).collect::<Vec<_>>();
        assert_eq!(ids("2026 12 14"), vec![P1.to_string()]);
        assert!(ids("lighthouse").contains(&P1.to_string()), "the row is found by its related page's title");
    }
}
