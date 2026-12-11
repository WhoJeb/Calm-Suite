//! The "store": the operations the app offers on calendar data.
//!
//! Reads come straight from SQLite (strictly: malformed stored JSON is an
//! error, never silently emptied). Every write is turned into mutations and
//! handed to [`crate::mutation`], the only code that writes rows and the sync
//! outbox. Edit and delete semantics for occurrences live in
//! [`crate::series_edit`].

use std::collections::{HashMap, HashSet};

use crate::error::{AppError, AppResult};
use crate::event_time;
use crate::models::*;
use crate::mutation::{self, Mutation, Origin, Table};
use crate::occurrence;
use crate::recurrence::Range;
use crate::series_edit;
use rusqlite::Connection;
use serde_json::json;

/// The glyphs a calendar can use. Shared with the UI (`src/lib/settings.ts`).
pub fn glyphs() -> &'static [String] {
    static GLYPHS: std::sync::OnceLock<Vec<String>> = std::sync::OnceLock::new();
    GLYPHS.get_or_init(|| serde_json::from_str(include_str!("../../src/lib/glyphs.json")).expect("glyphs.json is a JSON array of strings"))
}

pub use mutation::now;

// ---------------------------------------------------------------------------
// Calendars
// ---------------------------------------------------------------------------

pub fn list_calendars(conn: &Connection) -> AppResult<Vec<Calendar>> {
    mutation::read_typed(conn, Table::Calendars, "deleted_at IS NULL ORDER BY sort_order, name", &[])
}

pub fn get_calendar(conn: &Connection, id: &str) -> AppResult<Calendar> {
    mutation::read_typed(conn, Table::Calendars, "id = ?1 AND deleted_at IS NULL", &[&id])?
        .pop()
        .ok_or_else(|| AppError::NotFound(format!("calendar {id}")))
}

fn check_calendar_input(input: &CalendarInput) -> AppResult<()> {
    if input.name.trim().is_empty() {
        return Err(AppError::Invalid("calendar name is empty".into()));
    }
    if !glyphs().iter().any(|g| g == &input.glyph) {
        return Err(AppError::Invalid(format!("glyph must be one of {}", glyphs().join(" "))));
    }
    check_colour(&input.colour)
}

/// Colours are hex: `#rgb`, `#rrggbb` or `#rrggbbaa` (what the server accepts).
fn check_colour(c: &str) -> AppResult<()> {
    let hex = c.strip_prefix('#').unwrap_or("");
    if matches!(hex.len(), 3 | 6 | 8) && hex.chars().all(|ch| ch.is_ascii_hexdigit()) {
        Ok(())
    } else {
        Err(AppError::Invalid(format!("colour '{c}' must look like #3F6C8C")))
    }
}

pub fn create_calendar(conn: &mut Connection, input: CalendarInput) -> AppResult<Calendar> {
    create_calendar_as(conn, input, Origin::Local)
}

pub fn create_calendar_as(conn: &mut Connection, input: CalendarInput, origin: Origin) -> AppResult<Calendar> {
    check_calendar_input(&input)?;
    let sort_order: i64 = match input.sort_order {
        Some(n) => n,
        None => conn.query_row("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM calendars", [], |r| r.get(0))?,
    };
    let id = mutation::new_id();
    let fields = json!({
        "name": input.name.trim(), "colour": input.colour, "glyph": input.glyph, "sort_order": sort_order,
        "default_reminders": input.default_reminders, "hidden": input.hidden,
    });
    mutation::apply(conn, &[Mutation::insert(Table::Calendars, &id, obj(fields))], origin)?;
    get_calendar(conn, &id)
}

pub fn update_calendar(conn: &mut Connection, id: &str, input: CalendarInput) -> AppResult<Calendar> {
    check_calendar_input(&input)?;
    let old = get_calendar(conn, id)?;
    let patch = json!({
        "name": input.name.trim(), "colour": input.colour, "glyph": input.glyph,
        "sort_order": input.sort_order.unwrap_or(old.sort_order),
        "default_reminders": input.default_reminders, "hidden": input.hidden,
    });
    mutation::apply(conn, &[Mutation::update(Table::Calendars, id, old.version, obj(patch))], Origin::Local)?;
    get_calendar(conn, id)
}

pub fn toggle_calendar_hidden(conn: &mut Connection, id: &str) -> AppResult<Calendar> {
    let old = get_calendar(conn, id)?;
    mutation::apply(conn, &[Mutation::update(Table::Calendars, id, old.version, obj(json!({"hidden": !old.hidden})))], Origin::Local)?;
    get_calendar(conn, id)
}

/// Tombstones the calendar, its events and their overrides.
pub fn delete_calendar(conn: &mut Connection, id: &str) -> AppResult<()> {
    let old = get_calendar(conn, id)?;
    mutation::apply(conn, &[Mutation::delete(Table::Calendars, id, old.version)], Origin::Local)?;
    Ok(())
}

// ---------------------------------------------------------------------------
// Labels
// ---------------------------------------------------------------------------

pub fn list_labels(conn: &Connection) -> AppResult<Vec<Label>> {
    mutation::read_typed(conn, Table::Labels, "deleted_at IS NULL ORDER BY name", &[])
}

pub fn create_label(conn: &mut Connection, name: &str, colour: &str) -> AppResult<Label> {
    create_label_as(conn, name, colour, Origin::Local)
}

pub fn create_label_as(conn: &mut Connection, name: &str, colour: &str, origin: Origin) -> AppResult<Label> {
    if name.trim().is_empty() {
        return Err(AppError::Invalid("label name is empty".into()));
    }
    check_colour(colour)?;
    let id = mutation::new_id();
    mutation::apply(conn, &[Mutation::insert(Table::Labels, &id, obj(json!({"name": name.trim(), "colour": colour})))], origin)?;
    mutation::read_typed::<Label>(conn, Table::Labels, "id = ?1", &[&id])?
        .pop()
        .ok_or_else(|| AppError::Internal("label vanished".into()))
}

pub fn get_label(conn: &Connection, id: &str) -> AppResult<Label> {
    mutation::read_typed(conn, Table::Labels, "id = ?1 AND deleted_at IS NULL", &[&id])?
        .pop()
        .ok_or_else(|| AppError::NotFound(format!("label {id}")))
}

pub fn update_label(conn: &mut Connection, id: &str, name: &str, colour: &str) -> AppResult<Label> {
    if name.trim().is_empty() {
        return Err(AppError::Invalid("label name is empty".into()));
    }
    check_colour(colour)?;
    let old = get_label(conn, id)?;
    mutation::apply(conn, &[Mutation::update(Table::Labels, id, old.version, obj(json!({"name": name.trim(), "colour": colour})))], Origin::Local)?;
    get_label(conn, id)
}

/// Tombstones the label and takes it off every event and override that uses
/// it, all in one transaction. Rows that are still untouched sample data are
/// changed without being adopted (no upload just for this).
pub fn delete_label(conn: &mut Connection, id: &str) -> AppResult<()> {
    let old = get_label(conn, id)?;
    let tx = conn.transaction()?;
    let needle = format!("%\"{id}\"%");
    for table in [Table::Events, Table::EventOverrides] {
        for row in mutation::read_rows(&tx, table, "deleted_at IS NULL AND label_ids LIKE ?1", &[&needle])? {
            let Some(ids) = row["label_ids"].as_array() else { continue };
            let kept: Vec<serde_json::Value> = ids.iter().filter(|v| v.as_str() != Some(id)).cloned().collect();
            if kept.len() == ids.len() {
                continue;
            }
            let origin = if row["seeded"] == json!(true) { Origin::Seed } else { Origin::Local };
            let row_id = row["id"].as_str().unwrap_or_default();
            let version = row["version"].as_i64().unwrap_or(0);
            mutation::apply_in(&tx, &Mutation::update(table, row_id, version, obj(json!({"label_ids": kept}))), origin)?;
        }
    }
    let origin = if mutation::read_rows(&tx, Table::Labels, "id = ?1", &[&id])?.first().is_some_and(|r| r["seeded"] == json!(true)) { Origin::Seed } else { Origin::Local };
    mutation::apply_in(&tx, &Mutation::delete(Table::Labels, id, old.version), origin)?;
    tx.commit()?;
    Ok(())
}

// ---------------------------------------------------------------------------
// Events (series) and their overrides
// ---------------------------------------------------------------------------

pub fn get_event(conn: &Connection, id: &str) -> AppResult<Event> {
    mutation::read_typed(conn, Table::Events, "id = ?1 AND deleted_at IS NULL", &[&id])?
        .pop()
        .ok_or_else(|| AppError::NotFound(format!("event {id}")))
}

fn overrides_of(conn: &Connection, event_id: &str) -> AppResult<Vec<EventOverride>> {
    mutation::read_typed(conn, Table::EventOverrides, "event_id = ?1 AND deleted_at IS NULL", &[&event_id])
}

/// The calendars an event (or override) may point at must exist.
fn check_calendar_ids(conn: &Connection, plan: &[Mutation]) -> AppResult<()> {
    for m in plan {
        if let mutation::Change::Insert(f) | mutation::Change::Update(f) = &m.change {
            if let Some(cal) = f.get("calendar_id").and_then(|v| v.as_str()) {
                if !mutation::exists(conn, Table::Calendars, cal)? {
                    return Err(AppError::NotFound(format!("calendar {cal}")));
                }
            }
        }
    }
    Ok(())
}

pub fn create_event(conn: &mut Connection, input: EventInput) -> AppResult<Event> {
    create_event_as(conn, input, Origin::Local)
}

pub fn create_event_as(conn: &mut Connection, input: EventInput, origin: Origin) -> AppResult<Event> {
    let e = series_edit::prepare_new(&mutation::new_id(), input)?;
    let m = [Mutation::insert(Table::Events, &e.id, mutation::fields_of(Table::Events, &e)?)];
    check_calendar_ids(conn, &m)?;
    mutation::apply(conn, &m, origin)?;
    get_event(conn, &e.id)
}

/// Replace a whole series from a full input (scope "all", no occurrence).
/// Exdates and overrides move with the series; `input.exdates` is ignored.
pub fn update_event(conn: &mut Connection, id: &str, input: EventInput) -> AppResult<Event> {
    edit_occurrence(conn, id, None, Scope::All, series_edit::changes_from_input(input))?;
    get_event(conn, id)
}

/// Tombstones the event and its overrides.
pub fn delete_event(conn: &mut Connection, id: &str) -> AppResult<()> {
    delete_occurrence(conn, id, None, Scope::All)
}

/// The effective fields of one occurrence (or of a one-off event / the series
/// when `recurrence_id` is None), for the editor.
pub fn get_occurrence(conn: &Connection, event_id: &str, recurrence_id: Option<&str>) -> AppResult<OccurrenceDetail> {
    let e = get_event(conn, event_id)?;
    let ovs = overrides_of(conn, event_id)?;
    let rid = match recurrence_id {
        Some(r) => Some(event_time::canonical(r, e.all_day)?),
        None => None,
    };
    let ov = rid.as_deref().and_then(|r| ovs.iter().find(|o| o.recurrence_id == r));
    occurrence::detail(&e, ov, rid.as_deref())
}

/// Edit one occurrence with a scope; see `series_edit` for what each scope does.
pub fn edit_occurrence(conn: &mut Connection, event_id: &str, recurrence_id: Option<&str>, scope: Scope, changes: EventChanges) -> AppResult<EditResult> {
    let e = get_event(conn, event_id)?;
    let ovs = overrides_of(conn, event_id)?;
    let plan = series_edit::plan_edit(&e, &ovs, recurrence_id, scope, &changes)?;
    check_calendar_ids(conn, &plan.mutations)?;
    mutation::apply(conn, &plan.mutations, Origin::Local)?;
    Ok(EditResult { event_id: plan.event_id })
}

/// Delete one occurrence with a scope.
pub fn delete_occurrence(conn: &mut Connection, event_id: &str, recurrence_id: Option<&str>, scope: Scope) -> AppResult<()> {
    let e = get_event(conn, event_id)?;
    let ovs = overrides_of(conn, event_id)?;
    let plan = series_edit::plan_delete(&e, &ovs, recurrence_id, scope)?;
    mutation::apply(conn, &plan.mutations, Origin::Local)?;
    Ok(())
}

// ---------------------------------------------------------------------------
// Occurrences for a range (what the month view asks for)
// ---------------------------------------------------------------------------

/// All occurrences overlapping `[from, to)`, where from/to are wall-clock
/// times (or dates) in the viewer's `timezone`. Occurrences whose effective
/// calendar is hidden are left out.
pub fn get_occurrences(conn: &Connection, from: &str, to: &str, timezone: &str) -> AppResult<Vec<Occurrence>> {
    let viewer = event_time::parse_zone(timezone)
        .map_err(|_| AppError::Invalid(format!("unknown viewer time zone '{timezone}'")))?;
    let range = Range { from: event_time::parse_local(from)?, to: event_time::parse_local(to)?, tz: viewer };

    // Cheap pre-filter on the stored text (ISO strings sort correctly), widened
    // by two days because stored times are in each event's own zone.
    let lo = event_time::format_date(range.from.date() - chrono::Duration::days(2));
    let hi = event_time::format_date(range.to.date() + chrono::Duration::days(2));
    let events: Vec<Event> = mutation::read_typed_skipping_bad(
        conn,
        Table::Events,
        r#"deleted_at IS NULL AND start < ?2 AND (rrule IS NOT NULL OR "end" >= ?1)"#,
        &[&lo, &hi],
    )?;
    let visible: HashSet<String> = list_calendars(conn)?.into_iter().filter(|c| !c.hidden).map(|c| c.id).collect();

    let mut overrides: HashMap<String, Vec<EventOverride>> = HashMap::new();
    for o in mutation::read_typed_skipping_bad::<EventOverride>(conn, Table::EventOverrides, "deleted_at IS NULL", &[])? {
        overrides.entry(o.event_id.clone()).or_default().push(o);
    }

    let mut out = Vec::new();
    for e in events {
        let ovs = overrides.get(&e.id).map(|v| v.as_slice()).unwrap_or(&[]);
        // One broken event should not blank the whole month: skip it and log.
        match occurrence::materialize(&e, ovs, &range, viewer) {
            Ok(occs) => out.extend(occs.into_iter().filter(|o| visible.contains(&o.calendar_id))),
            Err(err) => eprintln!("skipping event {}: {err}", e.id),
        }
    }
    out.sort_by(|a, b| (!a.all_day, &a.start, &a.title).cmp(&(!b.all_day, &b.start, &b.title)));
    Ok(out)
}

// ---------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------

/// The viewer's (this Mac's) time zone, falling back to UTC.
pub fn local_zone() -> chrono_tz::Tz {
    iana_time_zone::get_timezone().ok().and_then(|z| event_time::parse_zone(&z).ok()).unwrap_or(chrono_tz::UTC)
}

/// Events whose title, location or description contains `query`
/// (case-insensitive). Upcoming hits first (soonest first), then past ones
/// (most recent first). A series is represented by its next occurrence (or,
/// if it has ended, its last one), with any override applied.
pub fn search_events(conn: &Connection, query: &str, limit: usize) -> AppResult<Vec<SearchResult>> {
    let viewer = local_zone();
    let now = chrono::Utc::now().with_timezone(&viewer).naive_local();
    search_events_at(conn, query, limit, now, viewer)
}

/// [`search_events`] with an explicit "now" (wall clock in `viewer`), for tests.
pub fn search_events_at(conn: &Connection, query: &str, limit: usize, now: chrono::NaiveDateTime, viewer: chrono_tz::Tz) -> AppResult<Vec<SearchResult>> {
    let q = query.trim().to_lowercase();
    if q.is_empty() || limit == 0 {
        return Ok(vec![]);
    }
    let needle = format!("%{}%", q.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_"));
    let events: Vec<Event> = mutation::read_typed_skipping_bad(
        conn,
        Table::Events,
        r"deleted_at IS NULL AND (lower(title) LIKE ?1 ESCAPE '\' OR lower(location) LIKE ?1 ESCAPE '\' OR lower(description) LIKE ?1 ESCAPE '\')",
        &[&needle],
    )?;
    let live_calendars: HashSet<String> = list_calendars(conn)?.into_iter().map(|c| c.id).collect();
    let now_s = event_time::format_wall(now);
    // (is_past, sort key in viewer wall-clock, result)
    let mut hits: Vec<(bool, String, SearchResult)> = Vec::new();
    for e in events.into_iter().filter(|e| live_calendars.contains(&e.calendar_id)) {
        let ovs = overrides_of(conn, &e.id)?;
        match representative(&e, &ovs, now, viewer) {
            Ok(Some(o)) => {
                let past = o.end.as_str() <= now_s.as_str() && o.start.as_str() < now_s.as_str();
                let key = o.start.clone();
                hits.push((past, key, SearchResult {
                    event_id: o.event_id, recurrence_id: o.recurrence_id, title: o.title, location: o.location,
                    start: o.event_start, end: o.event_end, all_day: o.all_day, calendar_id: o.calendar_id,
                    timezone: o.timezone,
                }));
            }
            Ok(None) => {}
            Err(err) => eprintln!("search: skipping event {}: {err}", e.id),
        }
    }
    hits.sort_by(|a, b| match (a.0, b.0) {
        (false, false) => a.1.cmp(&b.1),
        (true, true) => b.1.cmp(&a.1),
        (x, y) => x.cmp(&y),
    });
    Ok(hits.into_iter().take(limit).map(|h| h.2).collect())
}

/// The occurrence that stands for an event in search: the first one not yet
/// over, else the latest one before now.
fn representative(e: &Event, ovs: &[EventOverride], now: chrono::NaiveDateTime, viewer: chrono_tz::Tz) -> AppResult<Option<Occurrence>> {
    let now_s = event_time::format_wall(now);
    let day = chrono::Duration::days(1);
    if e.rrule.is_none() {
        let (s, en) = (event_time::parse_local(&e.start)?, event_time::parse_local(&e.end)?);
        let wide = Range { from: s - day * 2, to: en.max(s) + day * 2, tz: viewer };
        return Ok(occurrence::materialize(e, ovs, &wide, viewer)?.into_iter().next());
    }
    // Look ahead in growing windows (a yearly series needs more than a month).
    for years in [1i32, 5, 30] {
        let ahead = Range { from: now, to: now + day * (366 * years), tz: viewer };
        if let Some(o) = occurrence::materialize(e, ovs, &ahead, viewer)?.into_iter().find(|o| o.end.as_str() > now_s.as_str()) {
            return Ok(Some(o));
        }
    }
    let start = event_time::parse_local(&e.start)?;
    for years in [1i32, 5, 30, 200] {
        let from = (now - day * (366 * years)).max(start - day * 2);
        let back = Range { from, to: now, tz: viewer };
        if let Some(o) = occurrence::materialize(e, ovs, &back, viewer)?.into_iter().last() {
            return Ok(Some(o));
        }
        if from <= start {
            break;
        }
    }
    Ok(None)
}

fn obj(v: serde_json::Value) -> mutation::Patch {
    match v {
        serde_json::Value::Object(m) => m,
        _ => mutation::Patch::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;

    fn outbox_count(conn: &Connection) -> i64 {
        conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap()
    }

    fn sample_calendar(conn: &mut Connection) -> Calendar {
        create_calendar(conn, CalendarInput {
            name: "Test".into(), colour: "#333333".into(), glyph: "●".into(),
            sort_order: None, default_reminders: vec![], hidden: false,
        }).unwrap()
    }

    fn timed(cal: &str, start: &str, end: &str, rrule: Option<&str>) -> EventInput {
        EventInput {
            calendar_id: cal.into(), title: "Thing".into(), description: String::new(), location: String::new(),
            all_day: false, start: start.into(), end: end.into(), timezone: Some("Europe/London".into()),
            rrule: rrule.map(Into::into), exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![10],
        }
    }

    fn changes(start: &str, end: &str) -> EventChanges {
        EventChanges { start: Some(start.into()), end: Some(end.into()), ..Default::default() }
    }

    #[test]
    fn writes_bump_version_and_append_outbox() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        assert_eq!(outbox_count(&conn), 1);

        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", None)).unwrap();
        assert_eq!(e.version, 1);
        let e2 = update_event(&mut conn, &e.id, timed(&cal.id, "2027-01-04T12:00", "2027-01-04T13:00", None)).unwrap();
        assert_eq!(e2.version, 2);
        assert_eq!(e2.start, "2027-01-04T12:00:00");
        delete_event(&mut conn, &e.id).unwrap();
        assert!(get_event(&conn, &e.id).is_err(), "tombstoned events are hidden from reads");
        let tomb: Option<String> = conn.query_row("SELECT deleted_at FROM events WHERE id = ?1", [&e.id], |r| r.get(0)).unwrap();
        assert!(tomb.is_some(), "delete keeps a tombstone row");
        assert_eq!(outbox_count(&conn), 4);
        let base: i64 = conn.query_row(
            "SELECT base_version FROM outbox WHERE op = 'delete' AND row_id = ?1", [&e.id], |r| r.get(0)).unwrap();
        assert_eq!(base, 2);
    }

    #[test]
    fn rejects_bad_rrule_and_end_before_start() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        assert!(create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=SOMETIMES"))).is_err());
        assert!(create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T09:00", None)).is_err());
    }

    #[test]
    fn occurrence_override_and_delete() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();

        edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, EventChanges {
            title: Some("Moved".into()), ..changes("2027-01-12T15:00", "2027-01-12T16:00")
        }).unwrap();
        delete_occurrence(&mut conn, &e.id, Some("2027-01-18T10:00:00"), Scope::This).unwrap();

        let occ = get_occurrences(&conn, "2027-01-01", "2027-02-01", "Europe/London").unwrap();
        let starts: Vec<_> = occ.iter().map(|o| (o.start.as_str(), o.title.as_str())).collect();
        assert_eq!(starts, vec![
            ("2027-01-04T10:00:00", "Thing"),
            ("2027-01-12T15:00:00", "Moved"),
            ("2027-01-25T10:00:00", "Thing"),
        ]);
    }

    #[test]
    fn override_stores_only_changed_fields_and_inherits_later_series_edits() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();
        // The editor sends every field it shows; only the changed ones are stored.
        let d = get_occurrence(&conn, &e.id, Some("2027-01-11T10:00:00")).unwrap();
        edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, EventChanges {
            title: Some(d.title.clone()), description: Some("Bring cake".into()), location: Some(d.location.clone()),
            ..changes(&d.start, &d.end)
        }).unwrap();
        let o = &overrides_of(&conn, &e.id).unwrap()[0];
        assert_eq!((o.title.as_deref(), o.description.as_deref(), o.start.as_deref()), (None, Some("Bring cake"), None));
        // A later "all events" title change reaches the overridden occurrence.
        edit_occurrence(&mut conn, &e.id, Some("2027-01-04T10:00:00"), Scope::All, EventChanges { title: Some("Renamed".into()), ..Default::default() }).unwrap();
        let d = get_occurrence(&conn, &e.id, Some("2027-01-11T10:00:00")).unwrap();
        assert_eq!((d.title.as_str(), d.description.as_str()), ("Renamed", "Bring cake"));
    }

    #[test]
    fn this_event_supports_calendar_labels_reminders_attendees_all_day_and_zone() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let other = create_calendar(&mut conn, CalendarInput {
            name: "Other".into(), colour: "#111".into(), glyph: "■".into(), sort_order: None, default_reminders: vec![], hidden: false,
        }).unwrap();
        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();
        edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, EventChanges {
            calendar_id: Some(other.id.clone()), label_ids: Some(vec!["l".into()]), reminders: Some(vec![60]),
            attendees: Some(vec![Attendee { name: "Sam".into(), email: "s@example.com".into() }]),
            timezone: Some("Europe/Paris".into()), ..Default::default()
        }).unwrap();
        let d = get_occurrence(&conn, &e.id, Some("2027-01-11T10:00:00")).unwrap();
        assert_eq!(d.calendar_id, other.id);
        assert_eq!((d.reminders.clone(), d.label_ids.clone(), d.timezone.as_deref()), (vec![60], vec!["l".to_string()], Some("Europe/Paris")));
        assert_eq!(d.attendees.len(), 1);
        edit_occurrence(&mut conn, &e.id, Some("2027-01-18T10:00:00"), Scope::This, EventChanges {
            all_day: Some(true), ..changes("2027-01-18", "2027-01-19")
        }).unwrap();
        let occ = get_occurrences(&conn, "2027-01-18", "2027-01-19", "Europe/London").unwrap();
        assert_eq!((occ[0].all_day, occ[0].start.as_str()), (true, "2027-01-18"));
        // Paris 10:00 = London 09:00
        let occ = get_occurrences(&conn, "2027-01-11", "2027-01-12", "Europe/London").unwrap();
        assert_eq!((occ[0].start.as_str(), occ[0].calendar_id.as_str()), ("2027-01-11T09:00:00", other.id.as_str()));
    }

    #[test]
    fn this_event_cannot_change_the_rule() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();
        let err = edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, EventChanges {
            rrule: Some(Some("FREQ=DAILY".into())), ..Default::default()
        }).unwrap_err();
        assert_eq!(err.kind(), "invalid");
    }

    #[test]
    fn delete_occurrence_validates_its_target() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let one_off = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", None)).unwrap();
        let weekly = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();
        let before = outbox_count(&conn);
        assert_eq!(delete_occurrence(&mut conn, &one_off.id, Some("2027-01-04T10:00:00"), Scope::This).unwrap_err().kind(), "invalid");
        assert_eq!(delete_occurrence(&mut conn, &weekly.id, Some("garbage"), Scope::This).unwrap_err().kind(), "invalid");
        assert_eq!(delete_occurrence(&mut conn, &weekly.id, Some("2027-01-05T10:00:00"), Scope::This).unwrap_err().kind(), "not_found");
        assert_eq!(delete_occurrence(&mut conn, &weekly.id, None, Scope::This).unwrap_err().kind(), "invalid");
        assert_eq!(get_event(&conn, &weekly.id).unwrap().version, 1, "nothing bumped");
        assert_eq!(outbox_count(&conn), before);
    }

    #[test]
    fn update_occurrence_rejects_end_before_start() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();
        let err = edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, changes("2027-01-11T10:00", "2027-01-11T09:00")).unwrap_err();
        assert_eq!(err.kind(), "invalid");
    }

    #[test]
    fn saving_a_dst_crossing_one_off_unchanged_does_not_drift() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let e = create_event(&mut conn, timed(&cal.id, "2027-03-27T22:00", "2027-03-28T06:00", None)).unwrap();
        let occ = get_occurrences(&conn, "2027-03-27", "2027-03-29", "Europe/London").unwrap();
        assert_eq!((occ[0].event_end.as_str(), occ[0].end.as_str()), ("2027-03-28T06:00:00", "2027-03-28T06:00:00"));
        // What the editor does on Save: read the occurrence and send its values back.
        for _ in 0..3 {
            let d = get_occurrence(&conn, &e.id, None).unwrap();
            edit_occurrence(&mut conn, &e.id, None, Scope::All, changes(&d.start, &d.end)).unwrap();
        }
        let e2 = get_event(&conn, &e.id).unwrap();
        assert_eq!((e2.end.as_str(), e2.version), ("2027-03-28T06:00:00", 1));
    }

    #[test]
    fn invalid_viewer_zone_is_an_error() {
        let conn = db::open_in_memory().unwrap();
        assert_eq!(get_occurrences(&conn, "2027-01-01", "2027-02-01", "Not/AZone").unwrap_err().kind(), "invalid");
    }

    #[test]
    fn hidden_calendars_are_left_out() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", None)).unwrap();
        toggle_calendar_hidden(&mut conn, &cal.id).unwrap();
        assert!(get_occurrences(&conn, "2027-01-01", "2027-02-01", "Europe/London").unwrap().is_empty());
    }

    #[test]
    fn all_day_events_store_dates_only() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let mut input = timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", None);
        input.all_day = true;
        let e = create_event(&mut conn, input).unwrap();
        assert_eq!((e.start.as_str(), e.end.as_str(), e.timezone), ("2027-01-04", "2027-01-05", None));
    }

    #[test]
    fn deleting_a_calendar_tombstones_overrides_too() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let e = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"))).unwrap();
        edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, EventChanges { title: Some("x".into()), ..Default::default() }).unwrap();
        delete_calendar(&mut conn, &cal.id).unwrap();
        let live: i64 = conn.query_row("SELECT COUNT(*) FROM event_overrides WHERE deleted_at IS NULL", [], |r| r.get(0)).unwrap();
        assert_eq!(live, 0);
    }

    #[test]
    fn malformed_row_is_skipped_in_the_month_but_cannot_be_edited() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let bad = create_event(&mut conn, timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", None)).unwrap();
        create_event(&mut conn, timed(&cal.id, "2027-01-05T10:00", "2027-01-05T11:00", None)).unwrap();
        conn.execute("UPDATE events SET label_ids = '[oops' WHERE id = ?1", [&bad.id]).unwrap();
        assert_eq!(get_occurrences(&conn, "2027-01-01", "2027-02-01", "Europe/London").unwrap().len(), 1);
        assert_eq!(get_occurrence(&conn, &bad.id, None).unwrap_err().kind(), "data");
        let err = edit_occurrence(&mut conn, &bad.id, None, Scope::All, EventChanges { title: Some("x".into()), ..Default::default() }).unwrap_err();
        assert_eq!(err.kind(), "data");
        let raw: String = conn.query_row("SELECT label_ids FROM events WHERE id = ?1", [&bad.id], |r| r.get(0)).unwrap();
        assert_eq!(raw, "[oops", "the stored value was not overwritten");
    }

    #[test]
    fn search_finds_upcoming_first_then_past_and_series_by_next_occurrence() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let mk = |conn: &mut Connection, title: &str, start: &str, end: &str, rrule: Option<&str>| {
            let mut i = timed(&cal.id, start, end, rrule);
            i.title = title.into();
            create_event(conn, i).unwrap()
        };
        let past_old = mk(&mut conn, "Dentist old", "2026-01-05T10:00", "2026-01-05T11:00", None);
        let past_new = mk(&mut conn, "dentist recent", "2027-01-01T10:00", "2027-01-01T11:00", None);
        let soon = mk(&mut conn, "DENTIST soon", "2027-01-20T10:00", "2027-01-20T11:00", None);
        let weekly = mk(&mut conn, "Weekly dentist", "2026-06-01T09:00", "2026-06-01T09:30", Some("FREQ=WEEKLY"));
        let mut loc = timed(&cal.id, "2027-03-01T10:00", "2027-03-01T11:00", None);
        loc.title = "Checkup".into();
        loc.location = "Dentist on Mill Lane".into();
        let by_location = create_event(&mut conn, loc).unwrap();
        mk(&mut conn, "Unrelated", "2027-01-21T10:00", "2027-01-21T11:00", None);
        // Override on the next weekly occurrence: the hit shows the override.
        edit_occurrence(&mut conn, &weekly.id, Some("2027-01-11T09:00:00"), Scope::This, EventChanges { title: Some("Moved dentist".into()), ..Default::default() }).unwrap();

        let now = event_time::parse_local("2027-01-10T12:00:00").unwrap();
        let tz = event_time::parse_zone("Europe/London").unwrap();
        let hits = search_events_at(&conn, "dentist", 10, now, tz).unwrap();
        let ids: Vec<&str> = hits.iter().map(|h| h.event_id.as_str()).collect();
        assert_eq!(ids, vec![weekly.id.as_str(), soon.id.as_str(), by_location.id.as_str(), past_new.id.as_str(), past_old.id.as_str()]);
        assert_eq!(hits[0].recurrence_id.as_deref(), Some("2027-01-11T09:00:00"));
        assert_eq!((hits[0].title.as_str(), hits[0].start.as_str()), ("Moved dentist", "2027-01-11T09:00:00"));
        assert_eq!(hits[1].recurrence_id, None);
        assert_eq!(search_events_at(&conn, "dentist", 2, now, tz).unwrap().len(), 2);
        assert!(search_events_at(&conn, "  ", 10, now, tz).unwrap().is_empty());
        assert!(search_events_at(&conn, "100%", 10, now, tz).unwrap().is_empty(), "LIKE wildcards are escaped");
        delete_event(&mut conn, &soon.id).unwrap();
        assert_eq!(search_events_at(&conn, "dentist", 10, now, tz).unwrap().len(), 4, "deleted events are not found");
    }

    #[test]
    fn search_shows_an_ended_series_by_its_last_occurrence() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let mut i = timed(&cal.id, "2026-01-05T10:00", "2026-01-05T11:00", Some("FREQ=WEEKLY;COUNT=3"));
        i.title = "Course".into();
        create_event(&mut conn, i).unwrap();
        let now = event_time::parse_local("2027-01-10T12:00:00").unwrap();
        let hits = search_events_at(&conn, "course", 10, now, event_time::parse_zone("Europe/London").unwrap()).unwrap();
        assert_eq!(hits[0].recurrence_id.as_deref(), Some("2026-01-19T10:00:00"));
    }

    #[test]
    fn labels_can_be_renamed_recoloured_and_deleted_everywhere() {
        let mut conn = db::open_in_memory().unwrap();
        let cal = sample_calendar(&mut conn);
        let keep = create_label(&mut conn, "Keep", "#111").unwrap();
        let gone = create_label(&mut conn, "Gone", "#222222").unwrap();
        assert_eq!(create_label(&mut conn, "Bad", "red").unwrap_err().kind(), "invalid");
        let l = update_label(&mut conn, &gone.id, " Old ", "#333333").unwrap();
        assert_eq!((l.name.as_str(), l.colour.as_str(), l.version), ("Old", "#333333", 2));
        let mut i = timed(&cal.id, "2027-01-04T10:00", "2027-01-04T11:00", Some("FREQ=WEEKLY"));
        i.label_ids = vec![keep.id.clone(), gone.id.clone()];
        let e = create_event(&mut conn, i).unwrap();
        edit_occurrence(&mut conn, &e.id, Some("2027-01-11T10:00:00"), Scope::This, EventChanges { label_ids: Some(vec![gone.id.clone()]), ..Default::default() }).unwrap();
        delete_label(&mut conn, &gone.id).unwrap();
        assert!(list_labels(&conn).unwrap().iter().all(|l| l.id != gone.id));
        assert_eq!(get_event(&conn, &e.id).unwrap().label_ids, vec![keep.id.clone()]);
        let d = get_occurrence(&conn, &e.id, Some("2027-01-11T10:00:00")).unwrap();
        assert!(d.label_ids.is_empty());
        assert_eq!(delete_label(&mut conn, &gone.id).unwrap_err().kind(), "not_found");
    }

    #[test]
    fn deleting_a_seeded_label_does_not_adopt_sample_events() {
        let mut conn = db::open_in_memory().unwrap();
        crate::seed::seed(&mut conn, chrono::NaiveDate::from_ymd_opt(2027, 1, 6).unwrap(), "Europe/London").unwrap();
        let focus = list_labels(&conn).unwrap().into_iter().find(|l| l.name == "Focus").unwrap();
        delete_label(&mut conn, &focus.id).unwrap();
        assert_eq!(outbox_count(&conn), 0);
        let still: i64 = conn.query_row("SELECT COUNT(*) FROM events WHERE label_ids LIKE ?1", [format!("%{}%", focus.id)], |r| r.get(0)).unwrap();
        assert_eq!(still, 0);
    }

    #[test]
    fn glyph_list_is_shared() {
        assert_eq!(glyphs().len(), 6);
    }
}
