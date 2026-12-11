//! First-run sample data, so the month view isn't empty the first time you open it.
//!
//! Runs only when the `calendars` table has never had a row (tombstones count,
//! so deleting everything won't bring the samples back). Dates are relative to
//! today. It goes through the normal store functions with `Origin::Seed`:
//! sample rows get NO outbox entries and are marked `seeded = 1`, so a first
//! sync with the server can drop them instead of uploading sample data. If the
//! user edits a sample row (or adds an event to a sample calendar) the row is
//! adopted and uploaded then; see `mutation.rs`.

use chrono::{Datelike, Duration, Local, NaiveDate};
use rusqlite::Connection;

use crate::error::AppResult;
use crate::models::{CalendarInput, EventInput};
use crate::mutation::Origin;
use crate::store;

pub fn seed_if_empty(conn: &mut Connection) -> AppResult<()> {
    let count: i64 = conn.query_row("SELECT COUNT(*) FROM calendars", [], |r| r.get(0))?;
    if count > 0 {
        return Ok(());
    }
    let tz = iana_time_zone::get_timezone().unwrap_or_else(|_| "Europe/London".into());
    let tz = if store_tz_ok(&tz) { tz } else { "UTC".into() };
    seed(conn, Local::now().date_naive(), &tz)
}

fn store_tz_ok(tz: &str) -> bool {
    crate::event_time::parse_zone(tz).is_ok()
}

pub fn seed(conn: &mut Connection, today: NaiveDate, tz: &str) -> AppResult<()> {
    let cal = |name: &str, colour: &str, glyph: &str, order: i64| CalendarInput {
        name: name.into(), colour: colour.into(), glyph: glyph.into(),
        sort_order: Some(order), default_reminders: vec![10], hidden: false,
    };
    let personal = store::create_calendar_as(conn, cal("Personal", "#3F6C8C", "●", 0), Origin::Seed)?;
    let work = store::create_calendar_as(conn, cal("Work", "#8A6A2F", "■", 1), Origin::Seed)?;
    let health = store::create_calendar_as(conn, cal("Health", "#4D7A55", "▲", 2), Origin::Seed)?;

    let family = store::create_label_as(conn, "Family", "#7A5C8C", Origin::Seed)?;
    let _travel = store::create_label_as(conn, "Travel", "#3F6C8C", Origin::Seed)?;
    let focus = store::create_label_as(conn, "Focus", "#5E584D", Origin::Seed)?;

    let d = |n: i64| today + Duration::days(n);
    let t = |day: NaiveDate, hm: &str| format!("{}T{}:00", day.format("%Y-%m-%d"), hm);
    let monday = today - Duration::days(today.weekday().num_days_from_monday() as i64);
    let next_friday = monday + Duration::days(4 + if today.weekday().num_days_from_monday() >= 4 { 7 } else { 0 });

    let timed = |cal: &str, title: &str, start: String, end: String, rrule: Option<&str>| EventInput {
        calendar_id: cal.into(), title: title.into(), description: String::new(), location: String::new(),
        all_day: false, start, end, timezone: Some(tz.into()), rrule: rrule.map(Into::into),
        exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![10],
    };
    let all_day = |cal: &str, title: &str, start: NaiveDate, end: NaiveDate, rrule: Option<&str>| EventInput {
        calendar_id: cal.into(), title: title.into(), description: String::new(), location: String::new(),
        all_day: true, start: start.to_string(), end: end.to_string(), timezone: None, rrule: rrule.map(Into::into),
        exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![],
    };

    // Weekly recurring
    let mut planning = timed(&work.id, "Weekly planning", t(monday, "09:30"), t(monday, "10:15"), Some("FREQ=WEEKLY"));
    planning.label_ids = vec![focus.id.clone()];
    store::create_event_as(conn, planning, Origin::Seed)?;
    let wednesday = monday + Duration::days(2);
    let mut yoga = timed(&health.id, "Yoga", t(wednesday, "18:00"), t(wednesday, "19:00"), Some("FREQ=WEEKLY"));
    yoga.location = "Studio on Mill Lane".into();
    store::create_event_as(conn, yoga, Origin::Seed)?;

    // One-off timed events
    let mut lunch = timed(&personal.id, "Lunch with Sam", t(d(2), "12:30"), t(d(2), "13:30"), None);
    lunch.attendees = vec![crate::models::Attendee { name: "Sam".into(), email: "sam@example.com".into() }];
    store::create_event_as(conn, lunch, Origin::Seed)?;
    store::create_event_as(conn, timed(&work.id, "Project review", t(today, "15:00"), t(today, "16:00"), None), Origin::Seed)?;
    store::create_event_as(conn, timed(&health.id, "Dentist", t(d(5), "08:45"), t(d(5), "09:30"), None), Origin::Seed)?;

    // All-day: a multi-day trip and a yearly birthday
    store::create_event_as(conn, all_day(&personal.id, "Weekend away", next_friday, next_friday + Duration::days(3), None), Origin::Seed)?;
    let mut birthday = all_day(&personal.id, "Mum's birthday", d(9), d(10), Some("FREQ=YEARLY"));
    birthday.label_ids = vec![family.id.clone()];
    store::create_event_as(conn, birthday, Origin::Seed)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    #[test]
    fn seeds_once() {
        let mut conn = crate::db::open_in_memory().unwrap();
        super::seed_if_empty(&mut conn).unwrap();
        super::seed_if_empty(&mut conn).unwrap();
        assert_eq!(crate::store::list_calendars(&conn).unwrap().len(), 3);
        let n: i64 = conn.query_row("SELECT COUNT(*) FROM events WHERE seeded = 1", [], |r| r.get(0)).unwrap();
        assert_eq!(n, 7);
        let outbox: i64 = conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();
        assert_eq!(outbox, 0, "sample data is not queued for sync");
    }
}
