//! Undo / redo of recent local changes.
//!
//! Each user action (one command call: create, edit, delete, import, restore …)
//! is recorded as one **step**: the row changes the mutation module made
//! while the command ran (its change journal, see `mutation::begin_capture`).
//! Undoing a step applies the inverse of its changes, newest first, through
//! `mutation::apply_in` (origin local, so the undo syncs like any edit):
//!
//! - an insert is undone by deleting the row (tombstone; cascades);
//! - an update by writing back the previous values of the changed fields;
//! - a delete by **restoring as new**: the server treats tombstones as final,
//!   so the row is recreated with a new id from the data it had when deleted
//!   (an event's cascaded overrides come back with it, pointing at the new
//!   id). The old → new id mapping is remembered, so later undo/redo steps
//!   that mention the old id act on the new row.
//!
//! The changes the undo itself made are captured the same way and become the
//! redo step, and redoing inverts those: undo and redo are the same operation.
//! A new action clears the redo stack. At most 50 steps are kept; the log
//! lives in memory and is gone after a restart. Inverses always apply to the
//! row's current version, so an undo after a sync pull changed other fields
//! of the row only touches the fields the step changed.

use std::collections::HashMap;

use rusqlite::Connection;
use serde::Serialize;
use serde_json::{Value, json};

use crate::error::AppResult;
use crate::mutation::{self, JournalEntry, JournalOp, Mutation, Origin, Patch, Table};
use crate::trash;

pub const LIMIT: usize = 50;

#[derive(Debug, Clone)]
pub struct Step {
    pub label: String,
    pub entries: Vec<JournalEntry>,
}

/// What the UI needs to show Undo/Redo.
#[derive(Debug, Clone, PartialEq, Serialize, Default)]
pub struct UndoInfo {
    pub can_undo: bool,
    pub can_redo: bool,
    /// e.g. "Delete event" (what ⌘Z would undo).
    pub undo_label: Option<String>,
    pub redo_label: Option<String>,
}

/// Result of `undo_last` / `redo_last`.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct UndoResult {
    /// False when there was nothing to undo/redo.
    pub done: bool,
    /// The step that was undone/redone.
    pub label: Option<String>,
    pub info: UndoInfo,
}

#[derive(Debug, Default)]
pub struct UndoLog {
    undo: Vec<Step>,
    redo: Vec<Step>,
    /// Row id → the id it was restored as (restore-as-new).
    aliases: HashMap<String, String>,
}

impl UndoLog {
    pub fn info(&self) -> UndoInfo {
        UndoInfo {
            can_undo: !self.undo.is_empty(),
            can_redo: !self.redo.is_empty(),
            undo_label: self.undo.last().map(|s| s.label.clone()),
            redo_label: self.redo.last().map(|s| s.label.clone()),
        }
    }

    /// Record a user action (no-op when it changed nothing).
    pub fn record(&mut self, label: &str, entries: Vec<JournalEntry>) {
        if entries.is_empty() {
            return;
        }
        self.undo.push(Step { label: label.into(), entries });
        if self.undo.len() > LIMIT {
            self.undo.remove(0);
        }
        self.redo.clear();
    }

    pub fn undo(&mut self, conn: &mut Connection) -> AppResult<UndoResult> {
        self.flip(conn, true)
    }

    pub fn redo(&mut self, conn: &mut Connection) -> AppResult<UndoResult> {
        self.flip(conn, false)
    }

    fn flip(&mut self, conn: &mut Connection, undo: bool) -> AppResult<UndoResult> {
        let from = if undo { &mut self.undo } else { &mut self.redo };
        let Some(step) = from.pop() else {
            return Ok(UndoResult { done: false, label: None, info: self.info() });
        };
        mutation::begin_capture(conn)?;
        let mut aliases = self.aliases.clone();
        let applied = (|| -> AppResult<()> {
            let tx = conn.transaction()?;
            invert(&tx, &step.entries, &mut aliases)?;
            tx.commit()?;
            Ok(())
        })();
        let journal = mutation::end_capture(conn)?;
        if let Err(e) = applied {
            // Nothing was written; the step stays where it was.
            let from = if undo { &mut self.undo } else { &mut self.redo };
            from.push(step);
            return Err(e);
        }
        self.aliases = aliases;
        let to = if undo { &mut self.redo } else { &mut self.undo };
        if !journal.is_empty() {
            to.push(Step { label: step.label.clone(), entries: journal });
            if to.len() > LIMIT {
                to.remove(0);
            }
        }
        Ok(UndoResult { done: true, label: Some(step.label), info: self.info() })
    }
}

fn resolve(aliases: &HashMap<String, String>, id: &str) -> String {
    let mut cur = id.to_string();
    for _ in 0..64 {
        match aliases.get(&cur) {
            Some(next) if *next != cur => cur = next.clone(),
            _ => break,
        }
    }
    cur
}

/// Point references (calendar, event, labels) at restored rows.
fn remap(fields: &Patch, aliases: &HashMap<String, String>) -> Patch {
    fields
        .iter()
        .map(|(k, v)| {
            let v = match (k.as_str(), v) {
                ("calendar_id" | "event_id", Value::String(s)) => json!(resolve(aliases, s)),
                ("label_ids", Value::Array(ids)) => {
                    Value::Array(ids.iter().map(|i| i.as_str().map(|s| json!(resolve(aliases, s))).unwrap_or_else(|| i.clone())).collect())
                }
                _ => v.clone(),
            };
            (k.clone(), v)
        })
        .collect()
}

fn live_version(row: &Option<Patch>) -> Option<i64> {
    row.as_ref().filter(|r| r["deleted_at"].is_null()).and_then(|r| r["version"].as_i64())
}

/// Apply the inverse of `entries` (newest first) inside `tx`.
fn invert(tx: &rusqlite::Transaction, entries: &[JournalEntry], aliases: &mut HashMap<String, String>) -> AppResult<()> {
    for e in entries.iter().rev() {
        let id = resolve(aliases, &e.row_id);
        let current = mutation::read_any(tx, e.table, &id)?;
        match e.op {
            JournalOp::Insert => {
                if let Some(v) = live_version(&current) {
                    mutation::apply_in(tx, &Mutation::delete(e.table, &id, v), Origin::Local)?;
                }
            }
            JournalOp::Update => {
                let Some(v) = live_version(&current) else { continue };
                let mut patch = remap(&e.before, aliases);
                if e.table == Table::EventOverrides || e.table == Table::Events {
                    trash::fix_references(tx, e.table, &mut patch)?;
                }
                mutation::apply_in(tx, &Mutation::update(e.table, &id, v, patch), Origin::Local)?;
            }
            JournalOp::Delete => {
                if live_version(&current).is_some() {
                    continue; // already back
                }
                let mut fields = remap(&e.before, aliases);
                if e.table == Table::EventOverrides {
                    let ev = fields.get("event_id").and_then(Value::as_str).unwrap_or_default().to_string();
                    if !mutation::exists(tx, Table::Events, &ev)? {
                        continue; // its series is gone for good
                    }
                    // Only one live override per occurrence.
                    let rid = fields.get("recurrence_id").and_then(Value::as_str).unwrap_or_default().to_string();
                    let clash = mutation::read_rows(tx, Table::EventOverrides, "event_id = ?1 AND recurrence_id = ?2 AND deleted_at IS NULL", &[&ev, &rid])?;
                    if !clash.is_empty() {
                        continue;
                    }
                }
                if matches!(e.table, Table::Events | Table::EventOverrides) {
                    trash::fix_references(tx, e.table, &mut fields)?;
                }
                let new_id = mutation::new_id();
                mutation::apply_in(tx, &Mutation::insert(e.table, &new_id, fields), Origin::Local)?;
                if e.table == Table::Events {
                    trash::note_restored(tx, &id, &new_id)?;
                }
                aliases.insert(id, new_id);
            }
        }
    }
    Ok(())
}

/// Run `f` as one undoable user action: capture its row changes and record
/// them as a step named `label`.
pub fn capture<T>(conn: &mut Connection, log: &mut UndoLog, label: &str, f: impl FnOnce(&mut Connection) -> AppResult<T>) -> AppResult<T> {
    mutation::begin_capture(conn)?;
    let out = f(conn);
    let journal = mutation::end_capture(conn)?;
    let out = out?;
    log.record(label, journal);
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;
    use crate::models::*;
    use crate::store;

    fn setup() -> (Connection, UndoLog, Calendar) {
        let mut conn = db::open_in_memory().unwrap();
        let cal = store::create_calendar(&mut conn, CalendarInput {
            name: "Home".into(), colour: "#333333".into(), glyph: "●".into(), sort_order: None, default_reminders: vec![], hidden: false,
        }).unwrap();
        (conn, UndoLog::default(), cal)
    }

    fn input(cal: &str, rrule: Option<&str>) -> EventInput {
        EventInput {
            calendar_id: cal.into(), title: "Gym".into(), description: String::new(), location: String::new(), all_day: false,
            start: "2027-01-04T18:00".into(), end: "2027-01-04T19:00".into(), timezone: Some("Europe/London".into()),
            rrule: rrule.map(Into::into), exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![],
        }
    }

    fn live_titles(conn: &Connection) -> Vec<String> {
        let mut t: Vec<String> = mutation::read_typed::<Event>(conn, Table::Events, "deleted_at IS NULL", &[]).unwrap().into_iter().map(|e| e.title).collect();
        t.sort();
        t
    }

    fn starts(conn: &Connection) -> Vec<(String, String)> {
        store::get_occurrences(conn, "2027-01-01", "2027-02-01", "Europe/London").unwrap()
            .into_iter().map(|o| (o.start, o.title)).collect()
    }

    #[test]
    fn undo_redo_create() {
        let (mut conn, mut log, cal) = setup();
        let c = cal.id.clone();
        capture(&mut conn, &mut log, "Create event", |c2| store::create_event(c2, input(&c, None))).unwrap();
        assert_eq!(log.info().undo_label.as_deref(), Some("Create event"));
        let r = log.undo(&mut conn).unwrap();
        assert!(r.done && r.info.can_redo && !r.info.can_undo);
        assert!(live_titles(&conn).is_empty());
        log.redo(&mut conn).unwrap();
        assert_eq!(live_titles(&conn), vec!["Gym"]);
        log.undo(&mut conn).unwrap();
        assert!(live_titles(&conn).is_empty());
        assert!(!log.undo(&mut conn).unwrap().done, "nothing left");
    }

    #[test]
    fn undo_redo_update_and_later_steps_follow_restored_ids() {
        let (mut conn, mut log, cal) = setup();
        let c = cal.id.clone();
        let e = capture(&mut conn, &mut log, "Create event", |c2| store::create_event(c2, input(&c, None))).unwrap();
        let id = e.id.clone();
        capture(&mut conn, &mut log, "Edit event", |c2| store::edit_occurrence(c2, &id, None, Scope::All, EventChanges { title: Some("Swim".into()), ..Default::default() })).unwrap();
        log.undo(&mut conn).unwrap();
        assert_eq!(live_titles(&conn), vec!["Gym"]);
        log.undo(&mut conn).unwrap(); // the create: event deleted
        log.redo(&mut conn).unwrap(); // recreated with a new id
        log.redo(&mut conn).unwrap(); // the edit applies to the new row
        assert_eq!(live_titles(&conn), vec!["Swim"]);
        // A new action clears redo.
        log.undo(&mut conn).unwrap();
        let c3 = cal.id.clone();
        capture(&mut conn, &mut log, "Create event", |c2| store::create_event(c2, input(&c3, None))).unwrap();
        assert!(!log.info().can_redo);
    }

    #[test]
    fn undo_delete_restores_series_with_overrides_as_new() {
        let (mut conn, mut log, cal) = setup();
        let e = store::create_event(&mut conn, input(&cal.id, Some("FREQ=WEEKLY;COUNT=4"))).unwrap();
        store::edit_occurrence(&mut conn, &e.id, Some("2027-01-11T18:00:00"), Scope::This, EventChanges { title: Some("Late gym".into()), start: Some("2027-01-11T20:00".into()), end: Some("2027-01-11T21:00".into()), ..Default::default() }).unwrap();
        let before = starts(&conn);
        let id = e.id.clone();
        capture(&mut conn, &mut log, "Delete event", |c| store::delete_event(c, &id)).unwrap();
        assert!(starts(&conn).is_empty());
        log.undo(&mut conn).unwrap();
        assert_eq!(starts(&conn), before);
        let now_ids: Vec<Event> = mutation::read_typed(&conn, Table::Events, "deleted_at IS NULL", &[]).unwrap();
        assert_ne!(now_ids[0].id, e.id, "restored as a new event");
        assert!(crate::trash::list_trash(&conn, chrono::Utc::now()).unwrap().is_empty(), "and it left the trash");
        log.redo(&mut conn).unwrap();
        assert!(starts(&conn).is_empty());
        log.undo(&mut conn).unwrap();
        assert_eq!(starts(&conn), before);
    }

    #[test]
    fn undo_this_and_following_edits_rejoin_the_series() {
        let (mut conn, mut log, cal) = setup();
        let e = store::create_event(&mut conn, input(&cal.id, Some("FREQ=WEEKLY;COUNT=4"))).unwrap();
        let before = starts(&conn);
        // Drag "this and following" from the 3rd occurrence one hour later: splits the series.
        let id = e.id.clone();
        capture(&mut conn, &mut log, "Move event", |c| store::edit_occurrence(c, &id, Some("2027-01-18T18:00:00"), Scope::Following, EventChanges {
            start: Some("2027-01-18T19:00".into()), end: Some("2027-01-18T20:00".into()), ..Default::default()
        })).unwrap();
        assert_eq!(mutation::read_typed::<Event>(&conn, Table::Events, "deleted_at IS NULL", &[]).unwrap().len(), 2);
        log.undo(&mut conn).unwrap();
        let live: Vec<Event> = mutation::read_typed(&conn, Table::Events, "deleted_at IS NULL", &[]).unwrap();
        assert_eq!(live.len(), 1, "the split is undone, not just the times");
        assert_eq!(live[0].rrule.as_deref(), Some("FREQ=WEEKLY;COUNT=4"));
        assert_eq!(starts(&conn), before);
        log.redo(&mut conn).unwrap();
        assert_eq!(starts(&conn)[2].0, "2027-01-18T19:00:00");

        // "This" delete (exdate + override removal) undone.
        let id = e.id.clone();
        log.undo(&mut conn).unwrap();
        capture(&mut conn, &mut log, "Delete occurrence", |c| store::delete_occurrence(c, &id, Some("2027-01-11T18:00:00"), Scope::This)).unwrap();
        assert_eq!(starts(&conn).len(), 3);
        log.undo(&mut conn).unwrap();
        assert_eq!(starts(&conn), before);
    }

    #[test]
    fn undo_label_delete_brings_the_label_back_on_its_events() {
        let (mut conn, mut log, cal) = setup();
        let l = store::create_label(&mut conn, "Focus", "#111111").unwrap();
        let mut i = input(&cal.id, None);
        i.label_ids = vec![l.id.clone()];
        let e = store::create_event(&mut conn, i).unwrap();
        let lid = l.id.clone();
        capture(&mut conn, &mut log, "Delete label", |c| store::delete_label(c, &lid)).unwrap();
        assert!(store::get_event(&conn, &e.id).unwrap().label_ids.is_empty());
        log.undo(&mut conn).unwrap();
        let labels = store::list_labels(&conn).unwrap();
        assert_eq!(labels.len(), 1);
        assert_eq!(store::get_event(&conn, &e.id).unwrap().label_ids, vec![labels[0].id.clone()], "points at the restored label");
    }

    #[test]
    fn failed_actions_record_nothing_and_the_log_is_capped() {
        let (mut conn, mut log, cal) = setup();
        let mut bad = input(&cal.id, None);
        bad.end = "2027-01-04T17:00".into();
        assert!(capture(&mut conn, &mut log, "Create event", |c| store::create_event(c, bad)).is_err());
        assert!(!log.info().can_undo);
        for _ in 0..(LIMIT + 5) {
            let c = cal.id.clone();
            capture(&mut conn, &mut log, "Create event", |c2| store::create_event(c2, input(&c, None))).unwrap();
        }
        let mut n = 0;
        while log.undo(&mut conn).unwrap().done {
            n += 1;
        }
        assert_eq!(n, LIMIT);
        assert_eq!(live_titles(&conn).len(), 5);
    }
}
