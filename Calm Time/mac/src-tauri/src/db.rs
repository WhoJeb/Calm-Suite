//! Opening the SQLite database and keeping its structure up to date.
//!
//! Migrations are a simple numbered list of SQL scripts. SQLite has a built-in
//! integer called `user_version`; we store "how many migrations have run" in it.
//! On start-up we run every script after that number, in order, inside one
//! transaction. To change the schema later, ADD a new script to the end of
//! `MIGRATIONS` — never edit one that has already shipped.
//!
//! The synced tables mirror the server's (spec §2) column for column, so a row
//! from `GET /v1/time/sync/pull` can be stored as-is. Three columns are about sync:
//! - `version`    the SERVER's version of the row (0 = the server has never seen it).
//!   Local edits don't change it; it is what a change is "based on" when pushed.
//! - `updated_at` when the row last changed anywhere.
//! - `deleted_at` a tombstone: the row is gone but kept so the deletion can sync.
//!
//! There are no foreign keys between synced tables on purpose: rows can arrive
//! from the server in any order (an entry before its project).

use rusqlite::{Connection, OptionalExtension};
use std::path::Path;

use crate::error::AppResult;

const MIGRATIONS: &[&str] = &[
    // 1: initial schema
    r#"
    CREATE TABLE clients (
        id          TEXT PRIMARY KEY,
        name        TEXT NOT NULL,
        rate_cents  INTEGER,
        archived    INTEGER NOT NULL DEFAULT 0,
        version     INTEGER NOT NULL DEFAULT 0,
        created_at  TEXT NOT NULL,
        updated_at  TEXT NOT NULL,
        deleted_at  TEXT
    );

    CREATE TABLE projects (
        id                TEXT PRIMARY KEY,
        name              TEXT NOT NULL,
        glyph             TEXT NOT NULL,
        colour            TEXT NOT NULL,
        client_id         TEXT,
        billable_default  INTEGER NOT NULL DEFAULT 0,
        fee_type          TEXT NOT NULL DEFAULT 'hourly',   -- hourly | fixed
        rate_cents        INTEGER,
        fixed_fee_cents   INTEGER,
        estimate_minutes  INTEGER,
        active            INTEGER NOT NULL DEFAULT 1,
        version           INTEGER NOT NULL DEFAULT 0,
        created_at        TEXT NOT NULL,
        updated_at        TEXT NOT NULL,
        deleted_at        TEXT
    );

    CREATE TABLE tasks (
        id                TEXT PRIMARY KEY,
        project_id        TEXT NOT NULL,
        name              TEXT NOT NULL,
        rate_cents        INTEGER,
        estimate_minutes  INTEGER,
        done              INTEGER NOT NULL DEFAULT 0,
        version           INTEGER NOT NULL DEFAULT 0,
        created_at        TEXT NOT NULL,
        updated_at        TEXT NOT NULL,
        deleted_at        TEXT
    );
    CREATE INDEX tasks_project ON tasks(project_id);

    CREATE TABLE tags (
        id          TEXT PRIMARY KEY,
        name        TEXT NOT NULL,
        colour      TEXT,
        version     INTEGER NOT NULL DEFAULT 0,
        created_at  TEXT NOT NULL,
        updated_at  TEXT NOT NULL,
        deleted_at  TEXT
    );

    CREATE TABLE entries (
        id                   TEXT PRIMARY KEY,
        start_at             TEXT NOT NULL,           -- ISO UTC, e.g. 2026-12-11T09:00:00Z
        stop_at              TEXT,                    -- NULL = running
        timezone             TEXT NOT NULL,           -- IANA zone where it was tracked
        description          TEXT NOT NULL DEFAULT '',
        project_id           TEXT,
        task_id              TEXT,
        tag_ids              TEXT NOT NULL DEFAULT '[]',  -- JSON array of tag ids
        billable             INTEGER NOT NULL DEFAULT 0,
        rate_cents_snapshot  INTEGER,
        source               TEXT NOT NULL DEFAULT 'mac_timer',
        device_id            TEXT,
        stopped_by           TEXT,                    -- NULL | user | conflict | idle
        version              INTEGER NOT NULL DEFAULT 0,
        created_at           TEXT NOT NULL,
        updated_at           TEXT NOT NULL,
        deleted_at           TEXT
    );
    CREATE INDEX entries_start ON entries(start_at);

    CREATE TABLE favourites (
        id           TEXT PRIMARY KEY,
        description  TEXT NOT NULL DEFAULT '',
        project_id   TEXT,
        task_id      TEXT,
        tag_ids      TEXT NOT NULL DEFAULT '[]',
        billable     INTEGER NOT NULL DEFAULT 0,
        sort_order   INTEGER NOT NULL DEFAULT 0,
        version      INTEGER NOT NULL DEFAULT 0,
        created_at   TEXT NOT NULL,
        updated_at   TEXT NOT NULL,
        deleted_at   TEXT
    );

    -- One row, id 'settings'.
    CREATE TABLE settings (
        id                   TEXT PRIMARY KEY,
        currency             TEXT NOT NULL DEFAULT 'AUD',
        default_rate_cents   INTEGER NOT NULL DEFAULT 10000,
        week_start           INTEGER NOT NULL DEFAULT 1,
        home_timezone        TEXT NOT NULL DEFAULT 'UTC',
        idle_minutes         INTEGER NOT NULL DEFAULT 5,
        rounding_minutes     INTEGER NOT NULL DEFAULT 0,
        long_timer_hours     INTEGER NOT NULL DEFAULT 3,
        daily_goal_minutes   INTEGER NOT NULL DEFAULT 480,
        weekly_goal_minutes  INTEGER NOT NULL DEFAULT 2400,
        version              INTEGER NOT NULL DEFAULT 0,
        created_at           TEXT NOT NULL,
        updated_at           TEXT NOT NULL,
        deleted_at           TEXT
    );

    -- Every local change also lands here, waiting to be pushed to the server.
    -- `seq` keeps them in the order they happened.
    CREATE TABLE outbox (
        seq           INTEGER PRIMARY KEY AUTOINCREMENT,
        mutation_id   TEXT NOT NULL UNIQUE,
        "table"       TEXT NOT NULL,
        row_id        TEXT NOT NULL,
        op            TEXT NOT NULL,         -- upsert | delete
        fields        TEXT NOT NULL,         -- JSON: changed fields (all fields for a new row)
        base_version  INTEGER NOT NULL,      -- server version the change was based on (0 = new)
        created_at    TEXT NOT NULL
    );
    CREATE INDEX outbox_row ON outbox("table", row_id);

    -- Where the last pull got to, and how the last sync went.
    CREATE TABLE sync_state (
        id              INTEGER PRIMARY KEY CHECK (id = 1),
        cursor          INTEGER NOT NULL DEFAULT 0,
        last_synced_at  TEXT,
        last_error      TEXT,                -- why the last attempt failed (NULL = it worked)
        last_rejected   TEXT                 -- changes the server refused last time
    );
    INSERT INTO sync_state (id, cursor) VALUES (1, 0);

    -- This Mac only, never synced: server_url, token, device_id.
    CREATE TABLE local_settings (
        key    TEXT PRIMARY KEY,
        value  TEXT NOT NULL
    );
    "#,
];

/// Open (or create) the database file and bring it up to date.
pub fn open(path: &Path) -> AppResult<Connection> {
    let mut conn = Connection::open(path)?;
    conn.pragma_update(None, "journal_mode", "WAL")?;
    migrate(&mut conn)?;
    ensure_defaults(&conn, &mac_timezone())?;
    Ok(conn)
}

/// An in-memory database, handy for tests.
pub fn open_in_memory() -> AppResult<Connection> {
    let mut conn = Connection::open_in_memory()?;
    migrate(&mut conn)?;
    ensure_defaults(&conn, "Australia/Sydney")?;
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

/// The Mac's current IANA time zone (falls back to UTC if it can't be read
/// or isn't a zone chrono-tz knows).
pub fn mac_timezone() -> String {
    iana_time_zone::get_timezone()
        .ok()
        .filter(|z| z.parse::<chrono_tz::Tz>().is_ok())
        .unwrap_or_else(|| "UTC".into())
}

/// Make sure the one settings row and this Mac's device id exist.
///
/// The settings row is created WITHOUT an outbox entry and with version 0: it
/// holds defaults, and pushing defaults could overwrite the real settings on
/// the server. Only fields the user actually changes are pushed.
pub fn ensure_defaults(conn: &Connection, home_timezone: &str) -> AppResult<()> {
    let ts = crate::mutation::now();
    conn.execute(
        "INSERT OR IGNORE INTO settings (id, home_timezone, created_at, updated_at) VALUES ('settings', ?1, ?2, ?2)",
        rusqlite::params![home_timezone, ts],
    )?;
    if get_local(conn, "device_id")?.is_none() {
        set_local(conn, "device_id", &format!("mac-{}", &crate::mutation::new_id()[..8]))?;
    }
    Ok(())
}

/// Read a this-Mac-only setting (server_url, token, device_id).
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fresh_database_has_settings_and_a_device_id() {
        let conn = open_in_memory().unwrap();
        let (tz, rate): (String, i64) = conn
            .query_row("SELECT home_timezone, default_rate_cents FROM settings WHERE id = 'settings'", [], |r| Ok((r.get(0)?, r.get(1)?)))
            .unwrap();
        assert_eq!((tz.as_str(), rate), ("Australia/Sydney", 10000));
        assert!(get_local(&conn, "device_id").unwrap().unwrap().starts_with("mac-"));
        let outbox: i64 = conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();
        assert_eq!(outbox, 0, "defaults are not pushed");
    }

    #[test]
    fn migrating_twice_is_harmless() {
        let mut conn = open_in_memory().unwrap();
        migrate(&mut conn).unwrap();
    }
}
