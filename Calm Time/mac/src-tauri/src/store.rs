//! The "store": everything the app can do with time data.
//!
//! Reads come straight from SQLite. Every write is turned into mutations and
//! handed to [`crate::mutation`], the only code that writes rows and the sync
//! outbox. The rules themselves (R1–R7) live in [`crate::rules`]; this module
//! decides WHEN to apply them:
//!
//! - starting a timer stops the running one first (stopped_by "user"), then
//!   R1 runs as a safety net (e.g. a backdated start)
//! - stopping an entry (or creating one already stopped) fills in
//!   `rate_cents_snapshot` (R3) if it has none
//! - every list of entries comes back as [`EntryView`]s with duration,
//!   earnings, day and overlaps worked out
//!
//! Functions that change several rows do it in one transaction: either all of
//! it happens or none of it.

use std::collections::{HashMap, HashSet};

use chrono::{DateTime, Duration, NaiveDate, Utc};
use rusqlite::{Connection, Transaction};
use serde_json::{Value, json};

use crate::db;
use crate::error::{AppError, AppResult};
use crate::models::*;
use crate::mutation::{self, Mutation, Patch, Table, new_id};
use crate::rules::{self, ProjectRate, Running, fmt_ts, parse_ts};

pub const GLYPHS: [&str; 6] = ["●", "■", "▲", "◆", "○", "□"];

// ---------------------------------------------------------------------------
// Lookups used to work out rates and views
// ---------------------------------------------------------------------------

/// Settings, projects, tasks and clients loaded once, so working out a rate
/// for many entries doesn't hit the database for each.
pub struct Lookup {
    pub settings: Settings,
    pub projects: HashMap<String, Project>,
    pub tasks: HashMap<String, Task>,
    pub clients: HashMap<String, Client>,
}

impl Lookup {
    pub fn load(conn: &Connection) -> AppResult<Lookup> {
        // Deleted rows are included on purpose: an old entry may point at a
        // deleted project, and its rate should still come out the same.
        Ok(Lookup {
            settings: get_settings(conn)?,
            projects: mutation::read_typed::<Project>(conn, Table::Projects, "1", &[])?.into_iter().map(|p| (p.id.clone(), p)).collect(),
            tasks: mutation::read_typed::<Task>(conn, Table::Tasks, "1", &[])?.into_iter().map(|t| (t.id.clone(), t)).collect(),
            clients: mutation::read_typed::<Client>(conn, Table::Clients, "1", &[])?.into_iter().map(|c| (c.id.clone(), c)).collect(),
        })
    }

    /// R3 for an entry's project/task.
    pub fn rate_for(&self, project_id: Option<&str>, task_id: Option<&str>) -> Option<i64> {
        let project = project_id.and_then(|id| self.projects.get(id));
        let task = task_id.and_then(|id| self.tasks.get(id));
        let client = project.and_then(|p| p.client_id.as_deref()).and_then(|id| self.clients.get(id));
        rules::effective_rate(
            task.and_then(|t| t.rate_cents),
            project.map(|p| ProjectRate { fee_type: &p.fee_type, rate_cents: p.rate_cents }),
            client.and_then(|c| c.rate_cents),
            self.settings.default_rate_cents,
        )
    }

    /// An entry with everything the rules say about it.
    pub fn view(&self, e: Entry, now: DateTime<Utc>, overlaps: &HashMap<String, Vec<String>>) -> AppResult<EntryView> {
        let duration = rules::duration_seconds(&e.start_at, e.stop_at.as_deref(), now)?;
        let rate = e.rate_cents_snapshot.or_else(|| {
            // Only a running entry (or one stopped before snapshots existed) has no snapshot yet.
            self.rate_for(e.project_id.as_deref(), e.task_id.as_deref())
        });
        let rounded = rules::round_seconds(duration, self.settings.rounding_minutes);
        Ok(EntryView {
            running: e.stop_at.is_none(),
            duration_seconds: duration,
            rate_cents: rate,
            earnings_cents: rules::earnings_cents(duration, e.billable, rate),
            rounded_seconds: rounded,
            rounded_earnings_cents: rules::earnings_cents(rounded, e.billable, rate),
            day: rules::entry_day(&e.start_at, &e.timezone)?.format("%Y-%m-%d").to_string(),
            overlaps_with: overlaps.get(&e.id).cloned().unwrap_or_default(),
            entry: e,
        })
    }
}

fn device_id(conn: &Connection) -> AppResult<Option<String>> {
    db::get_local(conn, "device_id")
}

/// Build a patch from `field: value` pairs.
fn patch(pairs: &[(&str, Value)]) -> Patch {
    pairs.iter().map(|(k, v)| ((*k).to_string(), v.clone())).collect()
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

pub fn get_settings(conn: &Connection) -> AppResult<Settings> {
    mutation::read_typed(conn, Table::Settings, "id = 'settings'", &[])?
        .pop()
        .ok_or_else(|| AppError::Data("the settings row is missing".into()))
}

pub fn update_settings(conn: &mut Connection, changes: Patch) -> AppResult<Settings> {
    for (k, v) in &changes {
        match k.as_str() {
            "currency" | "home_timezone" => {
                let s = v.as_str().ok_or_else(|| AppError::Invalid(format!("{k} must be text")))?;
                if k == "home_timezone" {
                    rules::parse_zone(s)?;
                }
            }
            "default_rate_cents" | "week_start" | "idle_minutes" | "rounding_minutes" | "long_timer_hours"
            | "daily_goal_minutes" | "weekly_goal_minutes" => {
                if v.as_i64().is_none_or(|n| n < 0) {
                    return Err(AppError::Invalid(format!("{k} must be a whole number, 0 or more")));
                }
            }
            _ => return Err(AppError::Invalid(format!("unknown setting '{k}'"))),
        }
    }
    mutation::apply(conn, &[Mutation::upsert(Table::Settings, "settings", changes)])?;
    get_settings(conn)
}

// ---------------------------------------------------------------------------
// Entries: reading
// ---------------------------------------------------------------------------

pub fn get_entry(conn: &Connection, id: &str) -> AppResult<Entry> {
    mutation::read_typed(conn, Table::Entries, "id = ?1 AND deleted_at IS NULL", &[&id])?
        .pop()
        .ok_or_else(|| AppError::NotFound(format!("entry {id}")))
}

/// Every live running entry (normally zero or one).
fn running_entries(conn: &Connection) -> AppResult<Vec<Entry>> {
    mutation::read_typed(conn, Table::Entries, "stop_at IS NULL AND deleted_at IS NULL ORDER BY start_at, id", &[])
}

/// The running entry, if any.
pub fn running(conn: &Connection) -> AppResult<Option<EntryView>> {
    let Some(e) = running_entries(conn)?.pop() else { return Ok(None) };
    let lookup = Lookup::load(conn)?;
    Ok(Some(lookup.view(e, Utc::now(), &HashMap::new())?))
}

/// Entries whose day (R5) is between `from` and `to` (inclusive), newest first.
pub fn list_entries(conn: &Connection, from: &str, to: &str) -> AppResult<Vec<EntryView>> {
    list_entries_at(conn, from, to, Utc::now())
}

pub fn list_entries_at(conn: &Connection, from: &str, to: &str, now: DateTime<Utc>) -> AppResult<Vec<EntryView>> {
    let from = parse_date(from)?;
    let to = parse_date(to)?;
    // Time zones reach ±14 h, so look a day either side in UTC, then filter by the real day.
    let lo = format!("{}T00:00:00Z", (from - Duration::days(1)).format("%Y-%m-%d"));
    let hi = format!("{}T00:00:00Z", (to + Duration::days(2)).format("%Y-%m-%d"));
    let rows: Vec<Entry> = mutation::read_typed(
        conn,
        Table::Entries,
        "deleted_at IS NULL AND start_at >= ?1 AND start_at < ?2 ORDER BY start_at DESC, id DESC",
        &[&lo, &hi],
    )?;
    let spans: Vec<(String, DateTime<Utc>, DateTime<Utc>)> = rows
        .iter()
        .filter_map(|e| {
            let s = parse_ts(&e.start_at).ok()?;
            let end = e.stop_at.as_deref().map(parse_ts).transpose().ok()?.unwrap_or(now);
            Some((e.id.clone(), s, end))
        })
        .collect();
    let overlaps = rules::overlaps(&spans);
    let lookup = Lookup::load(conn)?;
    let mut out = Vec::new();
    for e in rows {
        let v = lookup.view(e, now, &overlaps)?;
        let day = parse_date(&v.day)?;
        if day >= from && day <= to {
            out.push(v);
        }
    }
    Ok(out)
}

fn parse_date(s: &str) -> AppResult<NaiveDate> {
    NaiveDate::parse_from_str(s, "%Y-%m-%d").map_err(|_| AppError::Invalid(format!("'{s}' is not a date (YYYY-MM-DD)")))
}

/// Up to 10 distinct recent things tracked (for "click to start again").
pub fn recent(conn: &Connection) -> AppResult<Vec<Recent>> {
    let rows: Vec<Entry> = mutation::read_typed(conn, Table::Entries, "deleted_at IS NULL ORDER BY start_at DESC LIMIT 300", &[])?;
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for e in rows {
        if e.description.trim().is_empty() && e.project_id.is_none() {
            continue;
        }
        let mut tags = e.tag_ids.clone();
        tags.sort();
        let key = (e.description.trim().to_lowercase(), e.project_id.clone(), e.task_id.clone(), tags, e.billable);
        if seen.insert(key) {
            out.push(Recent {
                description: e.description,
                project_id: e.project_id,
                task_id: e.task_id,
                tag_ids: e.tag_ids,
                billable: e.billable,
                last_start_at: e.start_at,
            });
            if out.len() == 10 {
                break;
            }
        }
    }
    Ok(out)
}

// ---------------------------------------------------------------------------
// Entries: timer
// ---------------------------------------------------------------------------

/// The fields that stop an entry at `stop_at`, including the R3 snapshot.
fn stop_fields(lookup: &Lookup, e: &Entry, stop_at: DateTime<Utc>, by: &str) -> AppResult<Patch> {
    // Never before the start (R2): a timer started "in the future" by a
    // device with a fast clock stops at zero length instead.
    let stop_at = stop_at.max(parse_ts(&e.start_at)?);
    let mut p = patch(&[("stop_at", json!(fmt_ts(stop_at))), ("stopped_by", json!(by))]);
    if e.rate_cents_snapshot.is_none() {
        p.insert("rate_cents_snapshot".into(), json!(lookup.rate_for(e.project_id.as_deref(), e.task_id.as_deref())));
    }
    Ok(p)
}

/// R1 on the local database (the chain rule, see [`rules::resolve_running`]):
/// if more than one entry runs, stop all but the latest-started
/// (stopped_by "conflict"). Returns how many entries changed.
pub fn enforce_one_running(tx: &Transaction) -> AppResult<usize> {
    let running = running_entries(tx)?;
    if running.is_empty() {
        return Ok(0);
    }
    let conflict: Vec<Entry> = mutation::read_typed(tx, Table::Entries, "stopped_by = 'conflict' AND stop_at IS NOT NULL AND deleted_at IS NULL", &[])?;
    let chain: Vec<&Entry> = running
        .iter()
        .chain(conflict.iter())
        .filter(|e| rules::in_chain(e.stop_at.as_deref(), e.stopped_by.as_deref()))
        .collect();
    let mut list = Vec::new();
    for e in &chain {
        let stop_at = e.stop_at.as_deref().map(parse_ts).transpose()?;
        list.push(Running { id: e.id.clone(), start_at: parse_ts(&e.start_at)?, stop_at });
    }
    let stops = rules::resolve_running(&list);
    if stops.is_empty() {
        return Ok(0);
    }
    let lookup = Lookup::load(tx)?;
    for (id, at) in &stops {
        let e = chain.iter().find(|e| &e.id == id).expect("id came from this list");
        // Exactly the R1 stop time, even if equal to the start (zero length).
        let mut p = stop_fields(&lookup, e, *at, "conflict")?;
        p.insert("stop_at".into(), json!(fmt_ts(*at)));
        mutation::apply_in(tx, &Mutation::upsert(Table::Entries, id, p))?;
    }
    Ok(stops.len())
}

fn check_refs(conn: &Connection, project_id: Option<&str>, task_id: Option<&str>, tag_ids: &[String]) -> AppResult<()> {
    let live = |t: Table, id: &str| -> AppResult<bool> {
        Ok(!mutation::read_rows(conn, t, "id = ?1 AND deleted_at IS NULL", &[&id])?.is_empty())
    };
    if let Some(p) = project_id {
        if !live(Table::Projects, p)? {
            return Err(AppError::NotFound(format!("project {p}")));
        }
    }
    if let Some(t) = task_id {
        if !live(Table::Tasks, t)? {
            return Err(AppError::NotFound(format!("task {t}")));
        }
    }
    for t in tag_ids {
        if !live(Table::Tags, t)? {
            return Err(AppError::NotFound(format!("tag {t}")));
        }
    }
    Ok(())
}

/// A task implies its project: fill the project in from the task if missing.
fn project_of(lookup: &Lookup, project_id: Option<String>, task_id: Option<&str>) -> Option<String> {
    project_id.or_else(|| task_id.and_then(|t| lookup.tasks.get(t)).map(|t| t.project_id.clone()))
}

/// Start a timer: stop whatever runs (as the user), then start the new one.
pub fn start_timer(conn: &mut Connection, input: TimerInput, source: &str) -> AppResult<EntryView> {
    let now = Utc::now();
    let device = device_id(conn)?;
    let tz = db::mac_timezone();
    let tx = conn.transaction()?;
    let lookup = Lookup::load(&tx)?;
    check_refs(&tx, input.project_id.as_deref(), input.task_id.as_deref(), &input.tag_ids)?;
    let start_at = match &input.start_at {
        Some(s) => parse_ts(s)?,
        None => now,
    };
    for e in running_entries(&tx)? {
        let p = stop_fields(&lookup, &e, now, "user")?;
        mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, &e.id, p))?;
    }
    let project_id = project_of(&lookup, input.project_id, input.task_id.as_deref());
    let billable = input
        .billable
        .unwrap_or_else(|| project_id.as_deref().and_then(|p| lookup.projects.get(p)).is_some_and(|p| p.billable_default));
    let id = new_id();
    let fields = patch(&[
        ("start_at", json!(fmt_ts(start_at))),
        ("stop_at", Value::Null),
        ("timezone", json!(tz)),
        ("description", json!(input.description.trim())),
        ("project_id", json!(project_id)),
        ("task_id", json!(input.task_id)),
        ("tag_ids", json!(input.tag_ids)),
        ("billable", json!(billable)),
        ("rate_cents_snapshot", Value::Null),
        ("source", json!(source)),
        ("device_id", json!(device)),
        ("stopped_by", Value::Null),
    ]);
    mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, &id, fields))?;
    enforce_one_running(&tx)?;
    tx.commit()?;
    let e = get_entry(conn, &id)?;
    Lookup::load(conn)?.view(e, Utc::now(), &HashMap::new())
}

/// Stop the running timer at `at` (default now). Returns the stopped entry, or
/// None when nothing was running.
pub fn stop_timer(conn: &mut Connection, at: Option<&str>, by: &str) -> AppResult<Option<EntryView>> {
    let at = match at {
        Some(s) => parse_ts(s)?,
        None => Utc::now(),
    };
    let tx = conn.transaction()?;
    let running = running_entries(&tx)?;
    let Some(last) = running.last().cloned() else { return Ok(None) };
    let lookup = Lookup::load(&tx)?;
    for e in &running {
        let p = stop_fields(&lookup, e, at, by)?;
        mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, &e.id, p))?;
    }
    tx.commit()?;
    let e = mutation::read_typed::<Entry>(conn, Table::Entries, "id = ?1", &[&last.id])?.pop().unwrap();
    Ok(Some(Lookup::load(conn)?.view(e, Utc::now(), &HashMap::new())?))
}

/// Start again with the same details as an earlier entry.
pub fn continue_entry(conn: &mut Connection, id: &str) -> AppResult<EntryView> {
    let e = mutation::read_typed::<Entry>(conn, Table::Entries, "id = ?1", &[&id])?
        .pop()
        .ok_or_else(|| AppError::NotFound(format!("entry {id}")))?;
    start_timer(conn, timer_input_from(&e), "mac_timer")
}

fn timer_input_from(e: &Entry) -> TimerInput {
    TimerInput {
        description: e.description.clone(),
        project_id: e.project_id.clone(),
        task_id: e.task_id.clone(),
        tag_ids: e.tag_ids.clone(),
        billable: Some(e.billable),
        start_at: None,
    }
}

// ---------------------------------------------------------------------------
// Entries: editing
// ---------------------------------------------------------------------------

/// A manual (past) entry, created already stopped.
pub fn create_entry(conn: &mut Connection, input: EntryInput) -> AppResult<EntryView> {
    let start = fmt_ts(parse_ts(&input.start_at)?);
    let stop = fmt_ts(parse_ts(&input.stop_at)?);
    rules::check_stop(&start, Some(&stop))?;
    let device = device_id(conn)?;
    let tz = db::mac_timezone();
    let tx = conn.transaction()?;
    check_refs(&tx, input.project_id.as_deref(), input.task_id.as_deref(), &input.tag_ids)?;
    let lookup = Lookup::load(&tx)?;
    let project_id = project_of(&lookup, input.project_id, input.task_id.as_deref());
    let billable = input
        .billable
        .unwrap_or_else(|| project_id.as_deref().and_then(|p| lookup.projects.get(p)).is_some_and(|p| p.billable_default));
    let rate = lookup.rate_for(project_id.as_deref(), input.task_id.as_deref());
    let id = new_id();
    mutation::apply_in(
        &tx,
        &Mutation::upsert(
            Table::Entries,
            &id,
            patch(&[
                ("start_at", json!(start)),
                ("stop_at", json!(stop)),
                ("timezone", json!(tz)),
                ("description", json!(input.description.trim())),
                ("project_id", json!(project_id)),
                ("task_id", json!(input.task_id)),
                ("tag_ids", json!(input.tag_ids)),
                ("billable", json!(billable)),
                ("rate_cents_snapshot", json!(rate)),
                ("source", json!("manual")),
                ("device_id", json!(device)),
                ("stopped_by", Value::Null),
            ]),
        ),
    )?;
    tx.commit()?;
    let e = get_entry(conn, &id)?;
    Lookup::load(conn)?.view(e, Utc::now(), &HashMap::new())
}

/// Change some fields of an entry. Allowed: description, project_id, task_id,
/// tag_ids, billable, start_at, stop_at, timezone.
pub fn update_entry(conn: &mut Connection, id: &str, changes: Patch) -> AppResult<EntryView> {
    const ALLOWED: [&str; 8] = ["description", "project_id", "task_id", "tag_ids", "billable", "start_at", "stop_at", "timezone"];
    let tx = conn.transaction()?;
    let before = get_entry(&tx, id)?;
    let lookup = Lookup::load(&tx)?;
    let mut p = Patch::new();
    for (k, v) in changes {
        if !ALLOWED.contains(&k.as_str()) {
            return Err(AppError::Invalid(format!("entries can't change '{k}' here")));
        }
        // Times are always stored in one format.
        let v = match (k.as_str(), v.as_str()) {
            ("start_at" | "stop_at", Some(s)) => json!(fmt_ts(parse_ts(s)?)),
            ("timezone", Some(s)) => {
                rules::parse_zone(s)?;
                v
            }
            ("description", Some(s)) => json!(s.trim()),
            _ => v,
        };
        p.insert(k, v);
    }
    let get = |k: &str, old: Option<String>| -> Option<String> {
        match p.get(k) {
            Some(v) => v.as_str().map(str::to_string),
            None => old,
        }
    };
    let start = get("start_at", Some(before.start_at.clone())).ok_or_else(|| AppError::Invalid("start_at can't be empty".into()))?;
    let stop = get("stop_at", before.stop_at.clone());
    let project_id = get("project_id", before.project_id.clone());
    let task_id = get("task_id", before.task_id.clone());
    let tag_ids: Vec<String> = match p.get("tag_ids") {
        Some(v) => serde_json::from_value(v.clone()).map_err(|_| AppError::Invalid("tag_ids must be a list of ids".into()))?,
        None => before.tag_ids.clone(),
    };
    rules::check_stop(&start, stop.as_deref())?;
    check_refs(&tx, project_id.as_deref(), task_id.as_deref(), &tag_ids)?;

    // Setting or editing the stop time by hand makes it the user's stop, in
    // the same change, so R1 never treats it as provisional (see rules::in_chain).
    if p.contains_key("stop_at") && stop.is_some() {
        p.insert("stopped_by".into(), json!(rules::HAND_STOP));
    }
    // R3 snapshot: set when it becomes stopped; recomputed if the project or
    // task changes on a stopped entry (the old rate would be for other work).
    let moved = p.contains_key("project_id") || p.contains_key("task_id");
    if stop.is_some() && (before.rate_cents_snapshot.is_none() || moved) {
        p.insert("rate_cents_snapshot".into(), json!(lookup.rate_for(project_id.as_deref(), task_id.as_deref())));
    }
    if stop.is_none() && before.stop_at.is_some() {
        // Made running again: it has no snapshot or stop reason while it runs.
        p.insert("stopped_by".into(), Value::Null);
    }
    mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, id, p))?;
    enforce_one_running(&tx)?;
    tx.commit()?;
    let e = get_entry(conn, id)?;
    Lookup::load(conn)?.view(e, Utc::now(), &HashMap::new())
}

/// Delete (tombstone) an entry. Returns it, so the UI can offer Undo.
pub fn delete_entry(conn: &mut Connection, id: &str) -> AppResult<Entry> {
    let e = get_entry(conn, id)?;
    mutation::apply(conn, &[Mutation::delete(Table::Entries, id)])?;
    Ok(e)
}

/// Undo a delete: put back a copy of the entry (with a new id, because the
/// server keeps the deleted one as a tombstone).
pub fn restore_entry(conn: &mut Connection, e: Entry) -> AppResult<EntryView> {
    let id = new_id();
    let tx = conn.transaction()?;
    let fields = mutation::fields_of(Table::Entries, &e)?;
    mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, &id, fields))?;
    enforce_one_running(&tx)?;
    tx.commit()?;
    let e = get_entry(conn, &id)?;
    Lookup::load(conn)?.view(e, Utc::now(), &HashMap::new())
}

/// Split an entry at `at` into two back-to-back entries with the same details.
/// The second one is running if the original was. Returns [first, second].
pub fn split_entry(conn: &mut Connection, id: &str, at: &str) -> AppResult<Vec<EntryView>> {
    let at = parse_ts(at)?;
    let tx = conn.transaction()?;
    let e = get_entry(&tx, id)?;
    let lookup = Lookup::load(&tx)?;
    let start = parse_ts(&e.start_at)?;
    let end = e.stop_at.as_deref().map(parse_ts).transpose()?.unwrap_or_else(Utc::now);
    if at <= start || at >= end {
        return Err(AppError::Invalid("the split time must be inside the entry".into()));
    }
    let snapshot = e.rate_cents_snapshot.or_else(|| lookup.rate_for(e.project_id.as_deref(), e.task_id.as_deref()));
    // The split point is a stop set by hand.
    let first = patch(&[("stop_at", json!(fmt_ts(at))), ("rate_cents_snapshot", json!(snapshot)), ("stopped_by", json!(rules::HAND_STOP))]);
    mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, id, first))?;
    let second_id = new_id();
    let mut second = mutation::fields_of(Table::Entries, &e)?;
    second.insert("start_at".into(), json!(fmt_ts(at)));
    second.insert("source".into(), json!("split"));
    if e.stop_at.is_none() {
        second.insert("rate_cents_snapshot".into(), Value::Null);
    } else {
        second.insert("rate_cents_snapshot".into(), json!(snapshot));
    }
    mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, &second_id, second))?;
    tx.commit()?;
    let lookup = Lookup::load(conn)?;
    let now = Utc::now();
    Ok(vec![
        lookup.view(get_entry(conn, id)?, now, &HashMap::new())?,
        lookup.view(get_entry(conn, &second_id)?, now, &HashMap::new())?,
    ])
}

// ---------------------------------------------------------------------------
// Projects, tasks, clients, tags, favourites
// ---------------------------------------------------------------------------

/// Seconds tracked per project and per task, over all live entries.
fn tracked(conn: &Connection) -> AppResult<(HashMap<String, i64>, HashMap<String, i64>)> {
    let now = Utc::now();
    let mut stmt = conn.prepare("SELECT project_id, task_id, start_at, stop_at FROM entries WHERE deleted_at IS NULL")?;
    let rows = stmt.query_map([], |r| Ok((r.get::<_, Option<String>>(0)?, r.get::<_, Option<String>>(1)?, r.get::<_, String>(2)?, r.get::<_, Option<String>>(3)?)))?;
    let (mut by_project, mut by_task) = (HashMap::new(), HashMap::new());
    for row in rows {
        let (p, t, start, stop) = row?;
        let secs = rules::duration_seconds(&start, stop.as_deref(), now).unwrap_or(0);
        if let Some(p) = p {
            *by_project.entry(p).or_insert(0) += secs;
        }
        if let Some(t) = t {
            *by_task.entry(t).or_insert(0) += secs;
        }
    }
    Ok((by_project, by_task))
}

/// All live projects (archived ones too; `active` says which), by name.
pub fn list_projects(conn: &Connection) -> AppResult<Vec<ProjectView>> {
    let (by_project, _) = tracked(conn)?;
    let projects: Vec<Project> = mutation::read_typed(conn, Table::Projects, "deleted_at IS NULL ORDER BY active DESC, name COLLATE NOCASE", &[])?;
    Ok(projects
        .into_iter()
        .map(|p| ProjectView { tracked_seconds: by_project.get(&p.id).copied().unwrap_or(0), project: p })
        .collect())
}

fn check_project_fields(p: &Patch) -> AppResult<()> {
    if let Some(name) = p.get("name") {
        if name.as_str().is_none_or(|s| s.trim().is_empty()) {
            return Err(AppError::Invalid("a project needs a name".into()));
        }
    }
    if let Some(g) = p.get("glyph") {
        if !g.as_str().is_some_and(|g| GLYPHS.contains(&g)) {
            return Err(AppError::Invalid(format!("glyph must be one of {}", GLYPHS.join(" "))));
        }
    }
    if let Some(f) = p.get("fee_type") {
        if !matches!(f.as_str(), Some("hourly" | "fixed")) {
            return Err(AppError::Invalid("fee_type must be hourly or fixed".into()));
        }
    }
    Ok(())
}

pub fn create_project(conn: &mut Connection, input: ProjectInput) -> AppResult<ProjectView> {
    let fields = mutation::fields_of(Table::Projects, &input)?;
    check_project_fields(&fields)?;
    let id = new_id();
    mutation::apply(conn, &[Mutation::upsert(Table::Projects, &id, fields)])?;
    get_project(conn, &id)
}

pub fn get_project(conn: &Connection, id: &str) -> AppResult<ProjectView> {
    list_projects(conn)?.into_iter().find(|p| p.project.id == id).ok_or_else(|| AppError::NotFound(format!("project {id}")))
}

pub fn update_project(conn: &mut Connection, id: &str, changes: Patch) -> AppResult<ProjectView> {
    check_project_fields(&changes)?;
    mutation::apply(conn, &[Mutation::upsert(Table::Projects, id, changes)])?;
    get_project(conn, id)
}

/// Delete a project and its tasks. Entries keep pointing at it (their history stays).
pub fn delete_project(conn: &mut Connection, id: &str) -> AppResult<()> {
    let tx = conn.transaction()?;
    for t in mutation::read_typed::<Task>(&tx, Table::Tasks, "project_id = ?1 AND deleted_at IS NULL", &[&id])? {
        mutation::apply_in(&tx, &Mutation::delete(Table::Tasks, &t.id))?;
    }
    mutation::apply_in(&tx, &Mutation::delete(Table::Projects, id))?;
    tx.commit()?;
    Ok(())
}

pub fn list_tasks(conn: &Connection) -> AppResult<Vec<TaskView>> {
    let (_, by_task) = tracked(conn)?;
    let tasks: Vec<Task> = mutation::read_typed(conn, Table::Tasks, "deleted_at IS NULL ORDER BY done, name COLLATE NOCASE", &[])?;
    Ok(tasks.into_iter().map(|t| TaskView { tracked_seconds: by_task.get(&t.id).copied().unwrap_or(0), task: t }).collect())
}

pub fn create_task(conn: &mut Connection, input: TaskInput) -> AppResult<Task> {
    if input.name.trim().is_empty() {
        return Err(AppError::Invalid("a task needs a name".into()));
    }
    check_refs(conn, Some(&input.project_id), None, &[])?;
    let id = new_id();
    mutation::apply(conn, &[Mutation::upsert(Table::Tasks, &id, mutation::fields_of(Table::Tasks, &input)?)])?;
    Ok(mutation::read_typed(conn, Table::Tasks, "id = ?1", &[&id])?.pop().unwrap())
}

pub fn update_task(conn: &mut Connection, id: &str, changes: Patch) -> AppResult<Task> {
    mutation::apply(conn, &[Mutation::upsert(Table::Tasks, id, changes)])?;
    mutation::read_typed(conn, Table::Tasks, "id = ?1", &[&id])?.pop().ok_or_else(|| AppError::NotFound(format!("task {id}")))
}

pub fn delete_task(conn: &mut Connection, id: &str) -> AppResult<()> {
    mutation::apply(conn, &[Mutation::delete(Table::Tasks, id)])?;
    Ok(())
}

pub fn list_clients(conn: &Connection) -> AppResult<Vec<Client>> {
    mutation::read_typed(conn, Table::Clients, "deleted_at IS NULL ORDER BY name COLLATE NOCASE", &[])
}

pub fn create_client(conn: &mut Connection, input: ClientInput) -> AppResult<Client> {
    if input.name.trim().is_empty() {
        return Err(AppError::Invalid("a client needs a name".into()));
    }
    let id = new_id();
    mutation::apply(conn, &[Mutation::upsert(Table::Clients, &id, mutation::fields_of(Table::Clients, &input)?)])?;
    Ok(mutation::read_typed(conn, Table::Clients, "id = ?1", &[&id])?.pop().unwrap())
}

pub fn update_client(conn: &mut Connection, id: &str, changes: Patch) -> AppResult<Client> {
    mutation::apply(conn, &[Mutation::upsert(Table::Clients, id, changes)])?;
    mutation::read_typed(conn, Table::Clients, "id = ?1", &[&id])?.pop().ok_or_else(|| AppError::NotFound(format!("client {id}")))
}

pub fn list_tags(conn: &Connection) -> AppResult<Vec<Tag>> {
    mutation::read_typed(conn, Table::Tags, "deleted_at IS NULL ORDER BY name COLLATE NOCASE", &[])
}

pub fn create_tag(conn: &mut Connection, input: TagInput) -> AppResult<Tag> {
    let name = input.name.trim().trim_start_matches('#').to_string();
    if name.is_empty() {
        return Err(AppError::Invalid("a tag needs a name".into()));
    }
    if list_tags(conn)?.iter().any(|t| t.name.eq_ignore_ascii_case(&name)) {
        return Err(AppError::Invalid(format!("there is already a tag #{name}")));
    }
    let id = new_id();
    mutation::apply(conn, &[Mutation::upsert(Table::Tags, &id, patch(&[("name", json!(name)), ("colour", json!(input.colour))]))])?;
    Ok(mutation::read_typed(conn, Table::Tags, "id = ?1", &[&id])?.pop().unwrap())
}

pub fn update_tag(conn: &mut Connection, id: &str, changes: Patch) -> AppResult<Tag> {
    mutation::apply(conn, &[Mutation::upsert(Table::Tags, id, changes)])?;
    mutation::read_typed(conn, Table::Tags, "id = ?1", &[&id])?.pop().ok_or_else(|| AppError::NotFound(format!("tag {id}")))
}

/// Delete a tag. Entries that had it simply stop showing it.
pub fn delete_tag(conn: &mut Connection, id: &str) -> AppResult<()> {
    mutation::apply(conn, &[Mutation::delete(Table::Tags, id)])?;
    Ok(())
}

pub fn list_favourites(conn: &Connection) -> AppResult<Vec<Favourite>> {
    mutation::read_typed(conn, Table::Favourites, "deleted_at IS NULL ORDER BY sort_order, created_at", &[])
}

pub fn create_favourite(conn: &mut Connection, input: FavouriteInput) -> AppResult<Favourite> {
    let order = list_favourites(conn)?.iter().map(|f| f.sort_order + 1).max().unwrap_or(0);
    let mut fields = mutation::fields_of(Table::Favourites, &input)?;
    fields.insert("sort_order".into(), json!(order));
    let id = new_id();
    mutation::apply(conn, &[Mutation::upsert(Table::Favourites, &id, fields)])?;
    Ok(mutation::read_typed(conn, Table::Favourites, "id = ?1", &[&id])?.pop().unwrap())
}

pub fn delete_favourite(conn: &mut Connection, id: &str) -> AppResult<()> {
    mutation::apply(conn, &[Mutation::delete(Table::Favourites, id)])?;
    Ok(())
}

// ---------------------------------------------------------------------------
// First run
// ---------------------------------------------------------------------------

/// Sample projects and tags, only on a brand-new database with no server set.
/// They are normal rows (they go to the outbox and sync once a server is set).
pub fn seed_if_empty(conn: &mut Connection) -> AppResult<bool> {
    let ever: i64 = conn.query_row(
        "SELECT (SELECT COUNT(*) FROM projects) + (SELECT COUNT(*) FROM tags) + (SELECT COUNT(*) FROM entries)",
        [],
        |r| r.get(0),
    )?;
    let has_server = db::get_local(conn, "server_url")?.is_some_and(|s| !s.trim().is_empty());
    if ever > 0 || has_server {
        return Ok(false);
    }
    let project = |name: &str, glyph: &str, colour: &str, billable: bool| ProjectInput {
        name: name.into(), glyph: glyph.into(), colour: colour.into(), client_id: None, billable_default: billable,
        fee_type: "hourly".into(), rate_cents: None, fixed_fee_cents: None, estimate_minutes: None, active: true,
    };
    create_project(conn, project("Calm Time", "■", "#5E6B7A", true))?;
    create_project(conn, project("Work", "▲", "#8A6A2F", true))?;
    create_project(conn, project("Personal", "●", "#4D7A55", false))?;
    for t in ["dev", "design", "admin"] {
        create_tag(conn, TagInput { name: t.into(), colour: None })?;
    }
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn setup() -> Connection {
        let mut c = db::open_in_memory().unwrap();
        seed_if_empty(&mut c).unwrap();
        c
    }

    fn project_id(c: &Connection, name: &str) -> String {
        list_projects(c).unwrap().into_iter().find(|p| p.project.name == name).unwrap().project.id
    }

    #[test]
    fn starting_a_timer_stops_the_running_one_and_snapshots_its_rate() {
        let mut c = setup();
        let ct = project_id(&c, "Calm Time");
        let a = start_timer(&mut c, TimerInput { description: "API".into(), project_id: Some(ct.clone()), ..Default::default() }, "mac_timer").unwrap();
        assert!(a.running && a.entry.billable, "Calm Time is billable by default");
        let b = start_timer(&mut c, TimerInput { description: "Standup".into(), ..Default::default() }, "mac_timer").unwrap();
        let a = get_entry(&c, &a.entry.id).unwrap();
        assert_eq!(a.stopped_by.as_deref(), Some("user"));
        assert_eq!(a.rate_cents_snapshot, Some(10000));
        assert_eq!(running(&c).unwrap().unwrap().entry.id, b.entry.id);
        let stopped = stop_timer(&mut c, None, "user").unwrap().unwrap();
        assert!(!stopped.running);
        assert!(running(&c).unwrap().is_none());
        assert!(stop_timer(&mut c, None, "user").unwrap().is_none());
    }

    #[test]
    fn a_backdated_start_is_put_in_order_by_r1() {
        let mut c = setup();
        let now = Utc::now();
        let late = start_timer(&mut c, TimerInput { description: "late".into(), ..Default::default() }, "mac_timer").unwrap();
        // Start one an hour ago: the running "late" one is stopped as the user's
        // stop first, so R1 has nothing left to fix — exactly one runs.
        let early = start_timer(&mut c, TimerInput { start_at: Some(fmt_ts(now - Duration::hours(1))), ..Default::default() }, "mac_timer").unwrap();
        assert!(early.running);
        assert!(!get_entry(&c, &late.entry.id).unwrap().stop_at.is_none());
    }

    #[test]
    fn manual_entries_split_and_delete_restore() {
        let mut c = setup();
        let work = project_id(&c, "Work");
        let e = create_entry(&mut c, EntryInput {
            description: "Review".into(), project_id: Some(work), task_id: None, tag_ids: vec![], billable: None,
            start_at: "2026-12-10T09:00:00Z".into(), stop_at: "2026-12-10T10:30:00Z".into(),
        }).unwrap();
        assert_eq!(e.duration_seconds, 5400);
        assert_eq!(e.earnings_cents, 15000);
        assert!(create_entry(&mut c, EntryInput {
            description: "".into(), project_id: None, task_id: None, tag_ids: vec![], billable: None,
            start_at: "2026-12-10T09:00:00Z".into(), stop_at: "2026-12-10T08:00:00Z".into(),
        }).is_err(), "R2");

        let parts = split_entry(&mut c, &e.entry.id, "2026-12-10T10:00:00Z").unwrap();
        assert_eq!((parts[0].duration_seconds, parts[1].duration_seconds), (3600, 1800));
        assert_eq!(parts[1].entry.source, "split");

        let gone = delete_entry(&mut c, &parts[1].entry.id).unwrap();
        assert_eq!(list_entries(&c, "2026-12-01", "2026-12-31").unwrap().len(), 1);
        restore_entry(&mut c, gone).unwrap();
        assert_eq!(list_entries(&c, "2026-12-01", "2026-12-31").unwrap().len(), 2);
    }

    #[test]
    fn list_marks_overlaps_and_uses_the_entry_zone_for_the_day() {
        let mut c = setup();
        let mk = |c: &mut Connection, a: &str, b: &str| create_entry(c, EntryInput {
            description: "x".into(), project_id: None, task_id: None, tag_ids: vec![], billable: Some(false),
            start_at: a.into(), stop_at: b.into(),
        }).unwrap().entry.id;
        let a = mk(&mut c, "2026-12-10T01:00:00Z", "2026-12-10T02:00:00Z");
        let b = mk(&mut c, "2026-12-10T01:30:00Z", "2026-12-10T03:00:00Z");
        let list = list_entries(&c, "2026-12-10", "2026-12-10").unwrap();
        let find = |id: &str| list.iter().find(|e| e.entry.id == id).unwrap();
        assert_eq!(find(&a).overlaps_with, vec![b.clone()]);
        assert_eq!(find(&b).overlaps_with, vec![a.clone()]);
        // In-memory DB entries use the Mac's zone; whatever it is, both start the same local day.
        assert_eq!(find(&a).day, find(&b).day);
    }

    #[test]
    fn editing_a_conflict_stop_by_hand_makes_it_the_users() {
        let mut c = setup();
        let a = start_timer(&mut c, TimerInput { start_at: Some(fmt_ts(Utc::now() - Duration::hours(3))), ..Default::default() }, "mac_timer").unwrap();
        // Simulate R1 having stopped it at "2 hours ago" (as a pull would).
        let two_ago = fmt_ts(Utc::now() - Duration::hours(2));
        let tx = c.transaction().unwrap();
        mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, &a.entry.id, patch(&[("stop_at", json!(two_ago)), ("stopped_by", json!("conflict"))]))).unwrap();
        tx.commit().unwrap();
        let b = start_timer(&mut c, TimerInput { start_at: Some(fmt_ts(Utc::now() - Duration::hours(1))), ..Default::default() }, "mac_timer").unwrap();
        // The user extends A past B's start by hand.
        let later = fmt_ts(Utc::now() - Duration::minutes(30));
        let edited = update_entry(&mut c, &a.entry.id, patch(&[("stop_at", json!(later))])).unwrap();
        assert_eq!(edited.entry.stopped_by.as_deref(), Some("user"));
        assert_eq!(edited.entry.stop_at.as_deref(), Some(later.as_str()), "R1 did not pull it back");
        assert!(get_entry(&c, &b.entry.id).unwrap().stop_at.is_none());
        let fields: String = c.query_row("SELECT fields FROM outbox ORDER BY seq DESC LIMIT 1", [], |r| r.get(0)).unwrap();
        assert!(fields.contains(r#""stopped_by":"user""#), "sent in the same mutation: {fields}");
    }

    #[test]
    fn seeds_once_and_sends_seeds_to_the_outbox() {
        let mut c = setup();
        assert!(!seed_if_empty(&mut c).unwrap());
        assert_eq!(list_projects(&c).unwrap().len(), 3);
        assert_eq!(list_tags(&c).unwrap().len(), 3);
        let n: i64 = c.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();
        assert_eq!(n, 6);
    }

    #[test]
    fn settings_changes_are_checked_and_pushed_as_a_patch() {
        let mut c = setup();
        let s = update_settings(&mut c, patch(&[("idle_minutes", json!(10))])).unwrap();
        assert_eq!(s.idle_minutes, 10);
        assert!(update_settings(&mut c, patch(&[("idle_minutes", json!(-1))])).is_err());
        assert!(update_settings(&mut c, patch(&[("home_timezone", json!("Mars/Base"))])).is_err());
        let fields: String = c.query_row(r#"SELECT fields FROM outbox WHERE "table" = 'settings'"#, [], |r| r.get(0)).unwrap();
        assert_eq!(fields, r#"{"idle_minutes":10}"#);
    }
}
