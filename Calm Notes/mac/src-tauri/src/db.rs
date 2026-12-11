//! Opening the SQLite database and keeping its structure up to date.
//!
//! Migrations are a numbered list of SQL scripts. SQLite keeps an integer called
//! `user_version` in the file; we store "how many migrations have run" in it and
//! run every later script, in order, in one transaction. To change the schema
//! later, ADD a script at the end — never edit one that has shipped.
//!
//! The seven synced tables mirror spec §2 column for column, under the same
//! names the sync JSON uses (`pages`, `blocks` …; only the server prefixes its
//! own tables with `notes_`). Three columns are about sync:
//! - `version`    the SERVER's version of the row (0 = the server has never seen it).
//!   Local edits don't change it; it is what an outbox entry is "based on".
//! - `updated_at` when the row last changed anywhere.
//! - `deleted_at` a tombstone: the row is gone but kept so the deletion can sync,
//!   and so Trash can show deleted pages.
//!
//! `pages.props` holds the row's property values as ONE JSON object here; on the
//! wire each value travels as its own field `prop:<property id>` (spec §4).
//! `mutation.rs` does that translation.
//!
//! There are no foreign keys between synced tables on purpose: rows arrive from
//! the server in any order (a block before its page).
//!
//! Local-only tables:
//! - `outbox`        one entry per changed row, waiting to be pushed (spec §9)
//! - `local_settings` key/value: server URL, device id, pull cursor, theme …
//! - `asset_uploads` which asset files the server is known to have
//! - `recents`       pages opened lately (for ⌘K)
//! - `search_index`  the FTS5 full-text index behind ⌘K (see `search.rs`)

use rusqlite::{Connection, OptionalExtension};
use std::path::Path;

use crate::error::AppResult;

const MIGRATIONS: &[&str] = &[
    // 1: initial schema
    r#"
    CREATE TABLE pages (
        id              TEXT PRIMARY KEY,
        title           TEXT NOT NULL DEFAULT '',
        icon            TEXT,
        cover           TEXT,                       -- asset sha256
        cover_position  INTEGER NOT NULL DEFAULT 50,
        database_id     TEXT,                       -- set = this page is a row of that database
        is_database     INTEGER NOT NULL DEFAULT 0,
        is_template     INTEGER NOT NULL DEFAULT 0,
        template_of     TEXT,
        journal_date    TEXT,
        props           TEXT NOT NULL DEFAULT '{}', -- JSON {property_id: value}
        full_width      INTEGER NOT NULL DEFAULT 0,
        source          TEXT NOT NULL DEFAULT 'mac',
        ada_unreviewed  INTEGER NOT NULL DEFAULT 0,
        version         INTEGER NOT NULL DEFAULT 0,
        created_at      TEXT NOT NULL,
        updated_at      TEXT NOT NULL,
        deleted_at      TEXT
    );
    CREATE INDEX pages_database ON pages(database_id);

    CREATE TABLE placements (
        id              TEXT PRIMARY KEY,
        page_id         TEXT NOT NULL,
        parent_page_id  TEXT,                       -- NULL = top of the tree
        position        TEXT NOT NULL DEFAULT 'a0',
        is_home         INTEGER NOT NULL DEFAULT 0,
        version         INTEGER NOT NULL DEFAULT 0,
        created_at      TEXT NOT NULL,
        updated_at      TEXT NOT NULL,
        deleted_at      TEXT
    );
    CREATE INDEX placements_page ON placements(page_id);
    CREATE INDEX placements_parent ON placements(parent_page_id);

    CREATE TABLE blocks (
        id               TEXT PRIMARY KEY,
        page_id          TEXT NOT NULL,
        parent_block_id  TEXT,
        position         TEXT NOT NULL DEFAULT 'a0',
        type             TEXT NOT NULL DEFAULT 'paragraph',
        text             TEXT NOT NULL DEFAULT '[]', -- JSON rich text (spec §6)
        attrs            TEXT NOT NULL DEFAULT '{}', -- JSON object (spec §5)
        ada_unreviewed   INTEGER NOT NULL DEFAULT 0,
        conflict_of      TEXT,
        version          INTEGER NOT NULL DEFAULT 0,
        created_at       TEXT NOT NULL,
        updated_at       TEXT NOT NULL,
        deleted_at       TEXT
    );
    CREATE INDEX blocks_page ON blocks(page_id);

    CREATE TABLE properties (
        id           TEXT PRIMARY KEY,
        database_id  TEXT NOT NULL,
        name         TEXT NOT NULL DEFAULT '',
        type         TEXT NOT NULL DEFAULT 'text',
        config       TEXT NOT NULL DEFAULT '{}',
        position     TEXT NOT NULL DEFAULT 'a0',
        version      INTEGER NOT NULL DEFAULT 0,
        created_at   TEXT NOT NULL,
        updated_at   TEXT NOT NULL,
        deleted_at   TEXT
    );
    CREATE INDEX properties_database ON properties(database_id);

    CREATE TABLE views (
        id           TEXT PRIMARY KEY,
        database_id  TEXT NOT NULL,
        name         TEXT NOT NULL DEFAULT '',
        type         TEXT NOT NULL DEFAULT 'table',
        config       TEXT NOT NULL DEFAULT '{}',
        position     TEXT NOT NULL DEFAULT 'a0',
        version      INTEGER NOT NULL DEFAULT 0,
        created_at   TEXT NOT NULL,
        updated_at   TEXT NOT NULL,
        deleted_at   TEXT
    );
    CREATE INDEX views_database ON views(database_id);

    CREATE TABLE favourites (
        id          TEXT PRIMARY KEY,
        page_id     TEXT NOT NULL,
        position    TEXT NOT NULL DEFAULT 'a0',
        version     INTEGER NOT NULL DEFAULT 0,
        created_at  TEXT NOT NULL,
        updated_at  TEXT NOT NULL,
        deleted_at  TEXT
    );

    CREATE TABLE assets (
        id          TEXT PRIMARY KEY,
        sha256      TEXT NOT NULL,
        mime        TEXT NOT NULL DEFAULT 'application/octet-stream',
        bytes       INTEGER NOT NULL DEFAULT 0,
        filename    TEXT NOT NULL DEFAULT '',
        width       INTEGER,
        height      INTEGER,
        version     INTEGER NOT NULL DEFAULT 0,
        created_at  TEXT NOT NULL,
        updated_at  TEXT NOT NULL,
        deleted_at  TEXT
    );
    CREATE INDEX assets_sha ON assets(sha256);

    -- The outbox: ONE entry per changed row (spec §9). Later edits to the same
    -- row are merged into its entry ("coalesced"), keeping the base_version of
    -- the first unsent change. `seq` keeps first-change order, so a page is
    -- pushed before the blocks created on it.
    CREATE TABLE outbox (
        seq           INTEGER PRIMARY KEY AUTOINCREMENT,
        mutation_id   TEXT NOT NULL UNIQUE,
        "table"       TEXT NOT NULL,
        row_id        TEXT NOT NULL,
        op            TEXT NOT NULL,          -- upsert | delete
        fields        TEXT NOT NULL,          -- JSON: the changed fields, wire names (prop:<id>)
        base_version  INTEGER NOT NULL,       -- server version the first unsent change was based on
        created_at    TEXT NOT NULL,
        UNIQUE ("table", row_id)
    );

    CREATE TABLE local_settings (
        key    TEXT PRIMARY KEY,
        value  TEXT NOT NULL
    );

    CREATE TABLE asset_uploads (
        sha256  TEXT PRIMARY KEY              -- the server has this file
    );

    CREATE TABLE recents (
        page_id    TEXT PRIMARY KEY,
        opened_at  TEXT NOT NULL
    );

    -- Full-text search over every live page: its title and its body (block
    -- text plus property values). `page_id` is stored, not searched.
    CREATE VIRTUAL TABLE search_index USING fts5(
        page_id UNINDEXED, title, body,
        tokenize = 'unicode61 remove_diacritics 2'
    );
    "#,
];

/// Open (or create) the database file and bring it up to date.
pub fn open(path: &Path) -> AppResult<Connection> {
    let mut conn = Connection::open(path)?;
    conn.pragma_update(None, "journal_mode", "WAL")?;
    migrate(&mut conn)?;
    ensure_defaults(&conn)?;
    Ok(conn)
}

/// An in-memory database, handy for tests.
pub fn open_in_memory() -> AppResult<Connection> {
    let mut conn = Connection::open_in_memory()?;
    migrate(&mut conn)?;
    ensure_defaults(&conn)?;
    Ok(conn)
}

pub fn migrate(conn: &mut Connection) -> AppResult<()> {
    let current: usize = conn.pragma_query_value(None, "user_version", |r| r.get::<_, i64>(0))? as usize;
    if current >= MIGRATIONS.len() {
        return Ok(());
    }
    let tx = conn.transaction()?;
    for sql in &MIGRATIONS[current..] {
        tx.execute_batch(sql)?;
    }
    tx.pragma_update(None, "user_version", MIGRATIONS.len() as i64)?;
    tx.commit()?;
    Ok(())
}

/// This Mac's own id, made once (it is not the server's device id).
fn ensure_defaults(conn: &Connection) -> AppResult<()> {
    if get_local(conn, "install_id")?.is_none() {
        set_local(conn, "install_id", &crate::mutation::new_id())?;
    }
    Ok(())
}

/// Read a this-Mac-only setting.
pub fn get_local(conn: &Connection, key: &str) -> AppResult<Option<String>> {
    Ok(conn.query_row("SELECT value FROM local_settings WHERE key = ?1", [key], |r| r.get(0)).optional()?)
}

pub fn set_local(conn: &Connection, key: &str, value: &str) -> AppResult<()> {
    conn.execute(
        "INSERT INTO local_settings (key, value) VALUES (?1, ?2) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
        [key, value],
    )?;
    Ok(())
}

pub fn remove_local(conn: &Connection, key: &str) -> AppResult<()> {
    conn.execute("DELETE FROM local_settings WHERE key = ?1", [key])?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn migrating_twice_is_harmless_and_fts5_is_there() {
        let mut conn = open_in_memory().unwrap();
        migrate(&mut conn).unwrap();
        conn.execute("INSERT INTO search_index (page_id, title, body) VALUES ('p', 'Garden plan', 'roses')", []).unwrap();
        let n: i64 = conn.query_row("SELECT COUNT(*) FROM search_index WHERE search_index MATCH 'gard*'", [], |r| r.get(0)).unwrap();
        assert_eq!(n, 1);
    }
}
