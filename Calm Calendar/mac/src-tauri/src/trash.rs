//! The Trash: deleted events (tombstones) of the last 30 days.
//!
//! The server treats a tombstone as final ("delete wins, no undelete"), so a
//! deleted row can never come back to life. Restoring therefore creates a
//! **new** event (new id) with the deleted event's fields, plus new copies of
//! the overrides that were live when it was deleted (those tombstoned within
//! a few seconds of the event, i.e. by the same delete). The new event syncs
//! like any create; the old tombstone stays (and is hidden from the Trash via
//! the local `trash_restored` table). Other devices see the restored event as
//! a new one.
//!
//! If the event's calendar was deleted too, it is restored into the first
//! remaining calendar; labels that no longer exist are dropped.
//!
//! Emptying the trash removes tombstones for real, on this Mac only (see
//! `mutation::purge_tombstones`): older than 30 days on every start, or all of
//! them on request. Rows whose deletion is still waiting in the outbox are
//! kept until it has been pushed.

use chrono::{DateTime, Duration, Utc};
use rusqlite::{Connection, Transaction};
use serde::Serialize;
use serde_json::{Value, json};

use crate::error::{AppError, AppResult};
use crate::models::Event;
use crate::mutation::{self, Mutation, Origin, Patch, Table};

pub const KEEP_DAYS: i64 = 30;
/// Overrides tombstoned this close to their event count as deleted with it.
const CASCADE_WINDOW_MS: i64 = 2000;

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct TrashItem {
    /// The deleted event's id (pass to `restore_from_trash`).
    pub id: String,
    pub title: String,
    pub calendar_id: String,
    pub calendar_name: String,
    pub calendar_glyph: String,
    pub calendar_colour: String,
    /// The calendar was deleted too (restoring puts it in another calendar).
    pub calendar_deleted: bool,
    /// UTC RFC 3339.
    pub deleted_at: String,
    /// In the event's own zone (date for all-day events).
    pub start: String,
    pub all_day: bool,
    pub timezone: Option<String>,
    pub is_recurring: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct EmptyTrashResult {
    /// Events removed for good.
    pub removed: usize,
    /// Deleted events kept because their deletion has not been sent to the server yet.
    pub kept_pending: usize,
}

fn ts(days_ago: i64, now: DateTime<Utc>) -> String {
    (now - Duration::days(days_ago)).to_rfc3339_opts(chrono::SecondsFormat::Millis, true)
}

fn parse_ts(s: &str) -> Option<DateTime<Utc>> {
    DateTime::parse_from_rfc3339(s).ok().map(|d| d.with_timezone(&Utc))
}

/// Deleted events of the last 30 days, most recently deleted first.
pub fn list_trash(conn: &Connection, now: DateTime<Utc>) -> AppResult<Vec<TrashItem>> {
    let cutoff = ts(KEEP_DAYS, now);
    let events: Vec<Event> = mutation::read_typed_skipping_bad(
        conn, Table::Events,
        "deleted_at IS NOT NULL AND deleted_at >= ?1 AND id NOT IN (SELECT old_id FROM trash_restored) ORDER BY deleted_at DESC",
        &[&cutoff],
    )?;
    let mut out = Vec::new();
    for e in events {
        let cal = mutation::read_any(conn, Table::Calendars, &e.calendar_id)?;
        let s = |k: &str| cal.as_ref().and_then(|c| c.get(k)).and_then(Value::as_str).unwrap_or_default().to_string();
        out.push(TrashItem {
            id: e.id.clone(),
            title: e.title.clone(),
            calendar_id: e.calendar_id.clone(),
            calendar_name: s("name"),
            calendar_glyph: s("glyph"),
            calendar_colour: s("colour"),
            calendar_deleted: cal.as_ref().is_none_or(|c| !c["deleted_at"].is_null()),
            deleted_at: e.deleted_at.clone().unwrap_or_default(),
            start: e.start.clone(),
            all_day: e.all_day,
            timezone: e.timezone.clone(),
            is_recurring: e.rrule.is_some(),
        });
    }
    Ok(out)
}

/// The first live calendar (by sort order), for rows whose calendar is gone.
pub fn fallback_calendar(conn: &Connection) -> AppResult<String> {
    crate::store::list_calendars(conn)?
        .into_iter()
        .next()
        .map(|c| c.id)
        .ok_or_else(|| AppError::Invalid("there is no calendar to restore into; create one first".into()))
}

/// Keep only references to live rows: calendar (falls back for events, is
/// cleared for overrides) and labels.
pub fn fix_references(tx: &Transaction, table: Table, fields: &mut Patch) -> AppResult<()> {
    if let Some(cal) = fields.get("calendar_id").and_then(Value::as_str).map(str::to_string) {
        if !mutation::exists(tx, Table::Calendars, &cal)? {
            let v = if table == Table::Events { json!(fallback_calendar(tx)?) } else { Value::Null };
            fields.insert("calendar_id".into(), v);
        }
    }
    if let Some(ids) = fields.get("label_ids").and_then(Value::as_array).cloned() {
        let mut kept = Vec::new();
        for id in ids {
            if let Some(s) = id.as_str() {
                if mutation::exists(tx, Table::Labels, s)? {
                    kept.push(id);
                }
            }
        }
        fields.insert("label_ids".into(), Value::Array(kept));
    }
    Ok(())
}

/// Remember that `old` was restored as `new` (it leaves the Trash).
pub fn note_restored(tx: &Transaction, old: &str, new: &str) -> AppResult<()> {
    tx.execute(
        "INSERT INTO trash_restored (old_id, new_id, restored_at) VALUES (?1, ?2, ?3)
         ON CONFLICT (old_id) DO UPDATE SET new_id = excluded.new_id, restored_at = excluded.restored_at",
        [old, new, &mutation::now()],
    )?;
    Ok(())
}

/// Restore a deleted event as a new event; returns the new event.
pub fn restore(conn: &mut Connection, id: &str) -> AppResult<Event> {
    let tx = conn.transaction()?;
    let row = mutation::read_any(&tx, Table::Events, id)?.ok_or_else(|| AppError::NotFound(format!("event {id}")))?;
    let Some(deleted_at) = row["deleted_at"].as_str().map(str::to_string) else {
        return Err(AppError::Invalid("this event is not deleted".into()));
    };
    let new_id = mutation::new_id();
    let mut fields = mutation::data_of(Table::Events, &row);
    fix_references(&tx, Table::Events, &mut fields)?;
    mutation::apply_in(&tx, &Mutation::insert(Table::Events, &new_id, fields), Origin::Local)?;

    // Overrides deleted together with the event.
    let deleted = parse_ts(&deleted_at);
    for o in mutation::read_rows(&tx, Table::EventOverrides, "event_id = ?1 AND deleted_at IS NOT NULL", &[&id])? {
        let close = match (deleted, o["deleted_at"].as_str().and_then(parse_ts)) {
            (Some(a), Some(b)) => (a - b).num_milliseconds().abs() <= CASCADE_WINDOW_MS,
            _ => false,
        };
        if !close {
            continue;
        }
        let mut f = mutation::data_of(Table::EventOverrides, &o);
        f.insert("event_id".into(), json!(new_id));
        fix_references(&tx, Table::EventOverrides, &mut f)?;
        mutation::apply_in(&tx, &Mutation::insert(Table::EventOverrides, &mutation::new_id(), f), Origin::Local)?;
    }
    note_restored(&tx, id, &new_id)?;
    tx.commit()?;
    crate::store::get_event(conn, &new_id)
}

/// Purge deleted rows: older than 30 days, or all (`everything`). Only rows
/// whose deletion has been pushed (no outbox entry) are removed.
pub fn empty(conn: &mut Connection, everything: bool, now: DateTime<Utc>) -> AppResult<EmptyTrashResult> {
    let cutoff = if everything { "9999".to_string() } else { ts(KEEP_DAYS, now) };
    let removed = mutation::purge_tombstones(conn, &cutoff)?;
    conn.execute_batch(
        "DELETE FROM trash_restored WHERE old_id NOT IN (SELECT id FROM events);
         DELETE FROM ics_uids WHERE event_id NOT IN (SELECT id FROM events);",
    )?;
    let kept_pending: i64 = conn.query_row(
        "SELECT COUNT(*) FROM events WHERE deleted_at IS NOT NULL AND deleted_at < ?1 AND id NOT IN (SELECT old_id FROM trash_restored)",
        [&cutoff],
        |r| r.get(0),
    )?;
    Ok(EmptyTrashResult {
        removed: removed.iter().filter(|(t, _)| *t == Table::Events).count(),
        kept_pending: kept_pending as usize,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;
    use crate::models::*;
    use crate::store;

    fn cal(conn: &mut Connection, name: &str) -> Calendar {
        store::create_calendar(conn, CalendarInput {
            name: name.into(), colour: "#333333".into(), glyph: "●".into(), sort_order: None, default_reminders: vec![], hidden: false,
        }).unwrap()
    }

    fn weekly(cal: &str) -> EventInput {
        EventInput {
            calendar_id: cal.into(), title: "Gym".into(), description: "d".into(), location: "l".into(), all_day: false,
            start: "2027-01-04T18:00".into(), end: "2027-01-04T19:00".into(), timezone: Some("Europe/London".into()),
            rrule: Some("FREQ=WEEKLY".into()), exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![10],
        }
    }

    #[test]
    fn deleted_event_is_listed_and_restored_as_a_new_event_with_its_overrides() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn, "Home");
        let e = store::create_event(&mut conn, weekly(&c.id)).unwrap();
        // An override that was deleted earlier stays deleted; the live one comes back.
        store::edit_occurrence(&mut conn, &e.id, Some("2027-01-11T18:00:00"), Scope::This, EventChanges { title: Some("Late".into()), ..Default::default() }).unwrap();
        store::edit_occurrence(&mut conn, &e.id, Some("2027-01-18T18:00:00"), Scope::This, EventChanges { title: Some("Gone".into()), ..Default::default() }).unwrap();
        store::edit_occurrence(&mut conn, &e.id, Some("2027-01-18T18:00:00"), Scope::This, EventChanges { title: Some("Gym".into()), ..Default::default() }).unwrap();
        conn.execute("UPDATE event_overrides SET deleted_at = '2000-01-01T00:00:00.000Z' WHERE deleted_at IS NOT NULL", []).unwrap();
        store::delete_event(&mut conn, &e.id).unwrap();

        let now = Utc::now();
        let items = list_trash(&conn, now).unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!((items[0].id.as_str(), items[0].title.as_str(), items[0].calendar_name.as_str(), items[0].is_recurring), (e.id.as_str(), "Gym", "Home", true));

        let restored = restore(&mut conn, &e.id).unwrap();
        assert_ne!(restored.id, e.id, "tombstones are final: restore makes a new event");
        assert_eq!((restored.title.as_str(), restored.start.as_str(), restored.rrule.as_deref(), restored.reminders.clone()),
                   ("Gym", "2027-01-04T18:00:00", Some("FREQ=WEEKLY"), vec![10]));
        let ovs: Vec<EventOverride> = mutation::read_typed(&conn, Table::EventOverrides, "event_id = ?1 AND deleted_at IS NULL", &[&restored.id]).unwrap();
        assert_eq!(ovs.len(), 1);
        assert_eq!(ovs[0].title.as_deref(), Some("Late"));
        assert!(list_trash(&conn, now).unwrap().is_empty(), "restored events leave the trash");
        let inserts: i64 = conn.query_row("SELECT COUNT(*) FROM outbox WHERE row_id = ?1 AND op = 'insert'", [&restored.id], |r| r.get(0)).unwrap();
        assert_eq!(inserts, 1, "the restore syncs as a create");
        assert_eq!(restore(&mut conn, &restored.id).unwrap_err().kind(), "invalid");
    }

    #[test]
    fn restore_into_another_calendar_when_its_calendar_is_gone() {
        let mut conn = db::open_in_memory().unwrap();
        let keep = cal(&mut conn, "Keep");
        let gone = cal(&mut conn, "Gone");
        let e = store::create_event(&mut conn, weekly(&gone.id)).unwrap();
        store::delete_calendar(&mut conn, &gone.id).unwrap();
        let items = list_trash(&conn, Utc::now()).unwrap();
        assert!(items[0].calendar_deleted);
        let r = restore(&mut conn, &e.id).unwrap();
        assert_eq!(r.calendar_id, keep.id);
    }

    #[test]
    fn old_items_drop_out_and_emptying_keeps_unpushed_deletes() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn, "Home");
        let old = store::create_event(&mut conn, weekly(&c.id)).unwrap();
        let fresh = store::create_event(&mut conn, weekly(&c.id)).unwrap();
        store::delete_event(&mut conn, &old.id).unwrap();
        store::delete_event(&mut conn, &fresh.id).unwrap();
        let now = Utc::now();
        conn.execute("UPDATE events SET deleted_at = ?1 WHERE id = ?2", [ts(40, now), old.id.clone()]).unwrap();
        let items = list_trash(&conn, now).unwrap();
        assert_eq!(items.iter().map(|i| i.id.as_str()).collect::<Vec<_>>(), vec![fresh.id.as_str()]);

        // Nothing pushed yet: everything stays.
        let r = empty(&mut conn, true, now).unwrap();
        assert_eq!((r.removed, r.kept_pending), (0, 2));
        // After a push (outbox answered) the old one goes on the 30-day purge, the new one on "empty all".
        conn.execute("DELETE FROM outbox", []).unwrap();
        let r = empty(&mut conn, false, now).unwrap();
        assert_eq!(r.removed, 1);
        assert!(mutation::read_any(&conn, Table::Events, &old.id).unwrap().is_none());
        let r = empty(&mut conn, true, now).unwrap();
        assert_eq!(r.removed, 1);
        assert!(list_trash(&conn, now).unwrap().is_empty());
        assert!(store::get_calendar(&conn, &c.id).is_ok(), "live rows are untouched");
    }
}
