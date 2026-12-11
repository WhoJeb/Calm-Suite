//! Opening the SQLite database and keeping its structure up to date.
//!
//! Migrations are a simple numbered list of SQL scripts. SQLite has a built-in
//! integer called `user_version`; we store "how many migrations have run" in it.
//! On start-up we run every script after that number, in order, inside one
//! transaction. To change the schema later, ADD a new script to the end of
//! `MIGRATIONS` — never edit one that has already shipped.

use rusqlite::Connection;
use std::path::Path;

use crate::error::AppResult;

const MIGRATIONS: &[&str] = &[
    // 1: initial schema
    r#"
    CREATE TABLE calendars (
        id                TEXT PRIMARY KEY,
        name              TEXT NOT NULL,
        colour            TEXT NOT NULL,
        glyph             TEXT NOT NULL,
        sort_order        INTEGER NOT NULL DEFAULT 0,
        default_reminders TEXT NOT NULL DEFAULT '[]',   -- JSON array of minutes
        hidden            INTEGER NOT NULL DEFAULT 0,
        created_at        TEXT NOT NULL,
        updated_at        TEXT NOT NULL,
        version           INTEGER NOT NULL DEFAULT 1,
        deleted_at        TEXT
    );

    CREATE TABLE labels (
        id          TEXT PRIMARY KEY,
        name        TEXT NOT NULL,
        colour      TEXT NOT NULL,
        created_at  TEXT NOT NULL,
        updated_at  TEXT NOT NULL,
        version     INTEGER NOT NULL DEFAULT 1,
        deleted_at  TEXT
    );

    CREATE TABLE events (
        id          TEXT PRIMARY KEY,
        calendar_id TEXT NOT NULL REFERENCES calendars(id),
        title       TEXT NOT NULL,
        description TEXT NOT NULL DEFAULT '',
        location    TEXT NOT NULL DEFAULT '',
        all_day     INTEGER NOT NULL DEFAULT 0,
        start       TEXT NOT NULL,          -- local wall-clock, or a date if all_day
        "end"       TEXT NOT NULL,          -- same format; exclusive date if all_day
        timezone    TEXT,                   -- IANA zone; NULL for all-day
        rrule       TEXT,                   -- RFC 5545 rule text or NULL
        exdates     TEXT NOT NULL DEFAULT '[]',
        label_ids   TEXT NOT NULL DEFAULT '[]',
        attendees   TEXT NOT NULL DEFAULT '[]',
        reminders   TEXT NOT NULL DEFAULT '[]',
        created_at  TEXT NOT NULL,
        updated_at  TEXT NOT NULL,
        version     INTEGER NOT NULL DEFAULT 1,
        deleted_at  TEXT
    );
    CREATE INDEX events_calendar ON events(calendar_id);
    CREATE INDEX events_start ON events(start);

    CREATE TABLE event_overrides (
        id            TEXT PRIMARY KEY,
        event_id      TEXT NOT NULL REFERENCES events(id),
        recurrence_id TEXT NOT NULL,        -- original start of the occurrence
        title         TEXT,                 -- NULL = unchanged from the series
        description   TEXT,
        location      TEXT,
        start         TEXT,
        "end"         TEXT,
        cancelled     INTEGER NOT NULL DEFAULT 0,
        created_at    TEXT NOT NULL,
        updated_at    TEXT NOT NULL,
        version       INTEGER NOT NULL DEFAULT 1,
        deleted_at    TEXT,
        UNIQUE (event_id, recurrence_id)
    );

    -- Every local write also lands here, waiting to be sent to the server.
    CREATE TABLE outbox (
        mutation_id  TEXT PRIMARY KEY,
        "table"      TEXT NOT NULL,
        row_id       TEXT NOT NULL,
        op           TEXT NOT NULL,         -- insert | update | delete
        payload      TEXT NOT NULL,         -- JSON of the row after the change
        base_version INTEGER NOT NULL,      -- row version before the change (0 = new)
        created_at   TEXT NOT NULL
    );
    "#,
    // 2: overrides store only changed fields (any editable field), seeded rows
    //    are marked, and a tombstoned override no longer blocks a new one for
    //    the same occurrence (partial unique index instead of UNIQUE).
    //    From here on `outbox.payload` holds the CHANGED FIELDS of the row
    //    (a patch), not a full snapshot; rows written before this hold snapshots.
    r#"
    ALTER TABLE calendars ADD COLUMN seeded INTEGER NOT NULL DEFAULT 0;
    ALTER TABLE labels    ADD COLUMN seeded INTEGER NOT NULL DEFAULT 0;
    ALTER TABLE events    ADD COLUMN seeded INTEGER NOT NULL DEFAULT 0;

    CREATE TABLE event_overrides_v2 (
        id            TEXT PRIMARY KEY,
        event_id      TEXT NOT NULL REFERENCES events(id),
        recurrence_id TEXT NOT NULL,        -- NOMINAL original start of the occurrence
        title         TEXT,                 -- every field: NULL = same as the series
        description   TEXT,
        location      TEXT,
        start         TEXT,
        "end"         TEXT,
        calendar_id   TEXT,
        all_day       INTEGER,
        timezone      TEXT,
        label_ids     TEXT,                 -- JSON arrays
        attendees     TEXT,
        reminders     TEXT,
        cancelled     INTEGER NOT NULL DEFAULT 0,
        detached      INTEGER NOT NULL DEFAULT 0,
        created_at    TEXT NOT NULL,
        updated_at    TEXT NOT NULL,
        version       INTEGER NOT NULL DEFAULT 1,
        deleted_at    TEXT,
        seeded        INTEGER NOT NULL DEFAULT 0
    );
    INSERT INTO event_overrides_v2
        (id, event_id, recurrence_id, title, description, location, start, "end", cancelled,
         created_at, updated_at, version, deleted_at)
        SELECT id, event_id, recurrence_id, title, description, location, start, "end", cancelled,
               created_at, updated_at, version, deleted_at
        FROM event_overrides;
    DROP TABLE event_overrides;
    ALTER TABLE event_overrides_v2 RENAME TO event_overrides;
    CREATE UNIQUE INDEX event_overrides_live ON event_overrides(event_id, recurrence_id) WHERE deleted_at IS NULL;
    CREATE INDEX event_overrides_event ON event_overrides(event_id);
    "#,
    // 3: sync settings and progress (server URL, device id, pull cursor …).
    //    Local to this Mac, never synced. The device token is NOT stored here
    //    (see `sync::settings`).
    r#"
    CREATE TABLE sync_state (
        key   TEXT PRIMARY KEY,
        value TEXT NOT NULL
    );
    "#,
    // 4: local bookkeeping for reminders, .ics import and the trash. All local
    //    to this Mac and never synced.
    //    - reminders_fired: which reminder (event, occurrence, offset) fired for
    //      which fire time, so nothing fires twice.
    //    - ics_uids: iCalendar UID -> event id, per target calendar, so
    //      importing the same file again updates instead of duplicating.
    //    - trash_restored: a deleted event that was restored (as a new event,
    //      because the server treats tombstones as final) leaves the trash.
    r#"
    CREATE TABLE reminders_fired (
        key      TEXT PRIMARY KEY,       -- "event_id|recurrence_id|minutes"
        fire_at  TEXT NOT NULL,          -- UTC RFC 3339 of the fire time it fired for
        fired_at TEXT NOT NULL
    );
    CREATE TABLE ics_uids (
        uid         TEXT NOT NULL,
        calendar_id TEXT NOT NULL,
        event_id    TEXT NOT NULL,
        PRIMARY KEY (uid, calendar_id)
    );
    CREATE TABLE trash_restored (
        old_id      TEXT PRIMARY KEY,
        new_id      TEXT NOT NULL,
        restored_at TEXT NOT NULL
    );
    "#,
];

/// Open (or create) the database file and bring it up to date.
pub fn open(path: &Path) -> AppResult<Connection> {
    let mut conn = Connection::open(path)?;
    conn.pragma_update(None, "journal_mode", "WAL")?;
    migrate(&mut conn)?;
    Ok(conn)
}

/// An in-memory database, handy for tests.
pub fn open_in_memory() -> AppResult<Connection> {
    let mut conn = Connection::open_in_memory()?;
    migrate(&mut conn)?;
    Ok(conn)
}

pub fn migrate(conn: &mut Connection) -> AppResult<()> {
    conn.pragma_update(None, "foreign_keys", "ON")?;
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn migrates_a_version_1_database_keeping_overrides() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch(MIGRATIONS[0]).unwrap();
        conn.pragma_update(None, "user_version", 1).unwrap();
        conn.execute_batch(r#"
            INSERT INTO calendars (id, name, colour, glyph, created_at, updated_at) VALUES ('c', 'C', '#000', '●', 't', 't');
            INSERT INTO events (id, calendar_id, title, start, "end", created_at, updated_at) VALUES ('e', 'c', 'E', '2027-01-04T10:00:00', '2027-01-04T11:00:00', 't', 't');
            INSERT INTO event_overrides (id, event_id, recurrence_id, title, created_at, updated_at) VALUES ('o', 'e', '2027-01-11T10:00:00', 'X', 't', 't');
        "#).unwrap();
        migrate(&mut conn).unwrap();
        let (title, seeded): (String, bool) = conn.query_row("SELECT title, seeded FROM event_overrides WHERE id = 'o'", [], |r| Ok((r.get(0)?, r.get(1)?))).unwrap();
        assert_eq!((title.as_str(), seeded), ("X", false));
        // A tombstone no longer blocks a new override for the same occurrence.
        conn.execute("UPDATE event_overrides SET deleted_at = 't' WHERE id = 'o'", []).unwrap();
        conn.execute("INSERT INTO event_overrides (id, event_id, recurrence_id, created_at, updated_at) VALUES ('o2', 'e', '2027-01-11T10:00:00', 't', 't')", []).unwrap();
    }
}
