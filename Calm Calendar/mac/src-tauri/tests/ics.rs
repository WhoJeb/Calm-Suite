//! .ics import and export: realistic sample files (a Proton export with
//! VTIMEZONE blocks, RRULE, EXDATE, RECURRENCE-ID and VALARMs; a mixed file
//! with Windows/Thunderbird/unknown zones, unsupported properties and broken
//! events), re-import idempotency, and a round trip through our own exporter.

use calm_calendar_lib::db;
use calm_calendar_lib::event_time;
use calm_calendar_lib::ics::{export, import};
use calm_calendar_lib::models::*;
use calm_calendar_lib::mutation::{self, Table};
use calm_calendar_lib::store;
use chrono_tz::Tz;
use rusqlite::Connection;

const PROTON: &str = include_str!("fixtures/proton-export.ics");
const MIXED: &str = include_str!("fixtures/mixed.ics");

fn london() -> Tz {
    Tz::Europe__London
}

fn events_of(conn: &Connection, cal: &str) -> Vec<Event> {
    mutation::read_typed(conn, Table::Events, "deleted_at IS NULL AND calendar_id = ?1 ORDER BY start", &[&cal]).unwrap()
}

fn overrides_of(conn: &Connection, ev: &str) -> Vec<EventOverride> {
    mutation::read_typed(conn, Table::EventOverrides, "deleted_at IS NULL AND event_id = ?1 ORDER BY recurrence_id", &[&ev]).unwrap()
}

fn by_title<'a>(evs: &'a [Event], t: &str) -> &'a Event {
    evs.iter().find(|e| e.title == t).unwrap_or_else(|| panic!("no event {t}: {:?}", evs.iter().map(|e| &e.title).collect::<Vec<_>>()))
}

fn calendar(conn: &mut Connection, name: &str) -> Calendar {
    store::create_calendar(conn, CalendarInput {
        name: name.into(), colour: "#333333".into(), glyph: "●".into(), sort_order: None, default_reminders: vec![], hidden: false,
    }).unwrap()
}

#[test]
fn proton_export_imports_with_zones_exceptions_and_alarms() {
    let mut conn = db::open_in_memory().unwrap();
    let p = import::preview(PROTON, "proton", london()).unwrap();
    assert_eq!((p.suggested_name.as_str(), p.events, p.exceptions), ("Proton personal", 5, 2));

    let s = import::import(&mut conn, PROTON, import::Target::New("Proton personal".into()), london()).unwrap();
    assert!(s.created_calendar);
    assert_eq!((s.imported, s.updated, s.unchanged), (5, 0, 0), "{s:?}");
    assert!(s.skipped.is_empty(), "{:?}", s.skipped);
    assert_eq!(s.unsupported, 1, "only ORGANIZER: {:?}", s.unsupported_names);

    let evs = events_of(&conn, &s.calendar_id);
    let standup = by_title(&evs, "Team standup");
    assert_eq!(standup.timezone.as_deref(), Some("Europe/London"));
    assert_eq!((standup.start.as_str(), standup.end.as_str()), ("2027-01-04T09:30:00", "2027-01-04T09:45:00"));
    assert_eq!(standup.rrule.as_deref(), Some("FREQ=WEEKLY;BYDAY=MO"));
    assert_eq!(standup.exdates, vec!["2027-01-18T09:30:00".to_string()]);
    assert_eq!(standup.reminders, vec![15, 60]);
    assert_eq!(standup.description, "Daily sync, keep it short.\nAgenda in the doc.");
    assert_eq!(standup.location, "Room 2; 3rd floor");

    let ovs = overrides_of(&conn, &standup.id);
    assert_eq!(ovs.len(), 2);
    assert_eq!(ovs[0].recurrence_id, "2027-01-11T09:30:00");
    assert_eq!(ovs[0].title.as_deref(), Some("Team standup (late)"));
    assert_eq!((ovs[0].start.as_deref(), ovs[0].end.as_deref()), (Some("2027-01-11T11:00:00"), None), "the end follows from the series length");
    assert_eq!((ovs[0].description.clone(), ovs[0].reminders.clone(), ovs[0].detached), (None, None, false), "only what differs is stored");
    assert!(ovs[1].cancelled);
    assert_eq!(ovs[1].recurrence_id, "2027-01-25T09:30:00");

    let occ = store::get_occurrences(&conn, "2027-01-01", "2027-02-01", "Europe/London").unwrap();
    let standups: Vec<(&str, &str)> = occ.iter().filter(|o| o.event_id == standup.id).map(|o| (o.start.as_str(), o.title.as_str())).collect();
    assert_eq!(standups, vec![("2027-01-04T09:30:00", "Team standup"), ("2027-01-11T11:00:00", "Team standup (late)")]);

    let ski = by_title(&evs, "Ski trip");
    assert!(ski.all_day);
    assert_eq!((ski.start.as_str(), ski.end.as_str(), ski.reminders.clone()), ("2027-02-12", "2027-02-15", vec![900]));

    let nyc = by_title(&evs, "Call with NYC office");
    assert_eq!((nyc.timezone.as_deref(), nyc.start.as_str()), (Some("America/New_York"), "2027-03-10T14:00:00"));
    assert_eq!(nyc.attendees, vec![
        Attendee { name: "Alex Kim".into(), email: "alex@example.com".into() },
        Attendee { name: "Doe, Jane".into(), email: "jane@example.com".into() },
    ]);
    assert_eq!(nyc.description, "Imported details:\nORGANIZER;CN=Alex Kim:mailto:alex@example.com");

    let utc = by_title(&evs, "Webinar (UTC)");
    assert_eq!((utc.timezone.as_deref(), utc.start.as_str()), (Some("Europe/London"), "2027-03-20T17:00:00"), "UTC → viewer zone");

    let bday = by_title(&evs, "Mum's birthday");
    assert_eq!((bday.rrule.as_deref(), bday.reminders.clone()), (Some("FREQ=YEARLY"), vec![-540]), "PT9H on the day = 09:00");

    // Everything went through the mutation module: it is in the outbox.
    let outbox: i64 = conn.query_row("SELECT COUNT(*) FROM outbox WHERE \"table\" = 'events'", [], |r| r.get(0)).unwrap();
    assert_eq!(outbox, 5);
}

#[test]
fn reimport_updates_instead_of_duplicating() {
    let mut conn = db::open_in_memory().unwrap();
    let cal = calendar(&mut conn, "Mine");
    let first = import::import(&mut conn, PROTON, import::Target::Existing(cal.id.clone()), london()).unwrap();
    assert_eq!(first.imported, 5);
    let outbox_before: i64 = conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();

    let again = import::import(&mut conn, PROTON, import::Target::Existing(cal.id.clone()), london()).unwrap();
    assert_eq!((again.imported, again.updated, again.unchanged), (0, 0, 5), "{again:?}");
    assert_eq!(events_of(&conn, &cal.id).len(), 5);
    let outbox_after: i64 = conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();
    assert_eq!(outbox_before, outbox_after, "an unchanged re-import writes nothing");

    // The file changed: a new title, and the moved occurrence is back to normal.
    let edited = PROTON.replace("SUMMARY:Ski trip", "SUMMARY:Ski week").replace("SUMMARY:Team standup (late)", "SUMMARY:Team standup")
        .replace("DTSTART;TZID=Europe/London:20270111T110000", "DTSTART;TZID=Europe/London:20270111T093000")
        .replace("DTEND;TZID=Europe/London:20270111T111500", "DTEND;TZID=Europe/London:20270111T094500");
    let third = import::import(&mut conn, &edited, import::Target::Existing(cal.id.clone()), london()).unwrap();
    assert_eq!((third.imported, third.updated, third.unchanged), (0, 2, 3), "{third:?}");
    let evs = events_of(&conn, &cal.id);
    assert!(evs.iter().any(|e| e.title == "Ski week"));
    let standup = by_title(&evs, "Team standup");
    let ovs = overrides_of(&conn, &standup.id);
    assert_eq!(ovs.len(), 1, "the override that no longer differs is gone; the cancellation stays");
    assert!(ovs[0].cancelled);

    // An event deleted in Calm is not brought back.
    let nyc = by_title(&evs, "Call with NYC office").id.clone();
    store::delete_event(&mut conn, &nyc).unwrap();
    let fourth = import::import(&mut conn, &edited, import::Target::Existing(cal.id.clone()), london()).unwrap();
    assert_eq!(fourth.skipped.len(), 1);
    assert!(fourth.skipped[0].reason.contains("deleted"), "{:?}", fourth.skipped);
    assert_eq!(events_of(&conn, &cal.id).len(), 4);
}

#[test]
fn mixed_file_maps_zones_labels_and_reports_what_it_skipped() {
    let mut conn = db::open_in_memory().unwrap();
    let cal = calendar(&mut conn, "Mine");
    store::create_label(&mut conn, "focus", "#111111").unwrap();
    let s = import::import(&mut conn, MIXED, import::Target::Existing(cal.id.clone()), london()).unwrap();
    assert_eq!(s.imported, 6, "{s:?}");
    let reasons: Vec<(&str, &str)> = s.skipped.iter().map(|k| (k.title.as_str(), k.reason.as_str())).collect();
    assert_eq!(reasons.len(), 3, "{reasons:?}");
    assert!(reasons.iter().any(|(t, r)| *t == "Broken" && r.contains("no start")));
    assert!(reasons.iter().any(|(t, r)| *t == "Bad rule" && r.contains("repeat rule")));
    assert!(reasons.iter().any(|(t, r)| *t == "Buy milk" && r.contains("to-dos")));
    assert_eq!(s.labels_created, vec!["Work".to_string()], "Focus matched the existing label ignoring case");
    assert!(s.notes.iter().any(|n| n.contains("Mars/Olympus_Mons")), "{:?}", s.notes);
    assert!(s.notes.iter().any(|n| n.contains("Lone exception")));
    assert_eq!(s.unsupported, 2, "URL and RDATE: {:?}", s.unsupported_names);

    let evs = events_of(&conn, &cal.id);
    let planning = by_title(&evs, "Planning");
    assert_eq!((planning.timezone.as_deref(), planning.end.as_str()), (Some("Europe/Berlin"), "2027-02-01T11:30:00"));
    assert_eq!(planning.label_ids.len(), 2);
    assert!(planning.description.ends_with("Imported details:\nURL:https://example.com/planning"));
    assert_eq!(by_title(&evs, "Paris breakfast").timezone.as_deref(), Some("Europe/Paris"));
    assert!(by_title(&evs, "Paris breakfast").description.contains("RDATE;TZID=Custom Zone Name:20270210T090000"));
    assert_eq!(by_title(&evs, "Floating yoga").timezone.as_deref(), Some("Europe/London"));
    assert_eq!(by_title(&evs, "Old Thunderbird zone").timezone.as_deref(), Some("Europe/Berlin"));
    assert_eq!(by_title(&evs, "Unknown zone").timezone.as_deref(), Some("Europe/London"));
    let lone = by_title(&evs, "Lone exception");
    assert_eq!((lone.rrule.clone(), lone.start.as_str()), (None, "2027-03-01T10:00:00"));
}

#[test]
fn not_an_icalendar_file_is_an_error() {
    let mut conn = db::open_in_memory().unwrap();
    let cal = calendar(&mut conn, "Mine");
    let err = import::import(&mut conn, "hello, world", import::Target::Existing(cal.id), london()).unwrap_err();
    assert_eq!(err.kind(), "invalid");
}

fn rich_calendar(conn: &mut Connection) -> Calendar {
    let cal = calendar(conn, "Round, trip; cal");
    let focus = store::create_label(conn, "Focus, deep", "#111111").unwrap();
    let base = |title: &str, start: &str, end: &str, tz: Option<&str>, all_day: bool, rrule: Option<&str>| EventInput {
        calendar_id: cal.id.clone(), title: title.into(), description: String::new(), location: String::new(), all_day,
        start: start.into(), end: end.into(), timezone: tz.map(Into::into), rrule: rrule.map(Into::into),
        exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![],
    };
    let mut weekly = base("Weekly sync", "2027-03-22T09:00", "2027-03-22T09:30", Some("Europe/London"), false, Some("FREQ=WEEKLY;BYDAY=MO;COUNT=8"));
    weekly.description = "Line one\nLine two, with comma; and semicolon \\ backslash".into();
    weekly.location = "Café Ümlaut".into();
    weekly.label_ids = vec![focus.id.clone()];
    weekly.attendees = vec![Attendee { name: "Doe, Jane".into(), email: "jane@example.com".into() }];
    weekly.reminders = vec![10, 60];
    let w = store::create_event(conn, weekly).unwrap();
    store::edit_occurrence(conn, &w.id, Some("2027-03-29T09:00:00"), Scope::This, EventChanges {
        title: Some("Weekly sync (moved)".into()), start: Some("2027-03-29T14:00".into()), end: Some("2027-03-29T14:30".into()),
        ..Default::default()
    }).unwrap();
    store::delete_occurrence(conn, &w.id, Some("2027-04-05T09:00:00"), Scope::This).unwrap();
    let mut holiday = base("Holiday", "2027-05-01", "2027-05-04", None, true, None);
    holiday.reminders = vec![900, -540];
    store::create_event(conn, holiday).unwrap();
    store::create_event(conn, base(&"A very long title that will certainly need folding ".repeat(3), "2027-06-01T22:00", "2027-06-02T01:00", Some("America/Los_Angeles"), false, None)).unwrap();
    store::create_event(conn, base("UTC daily", "2027-07-01T23:30", "2027-07-02T00:15", Some("UTC"), false, Some("FREQ=DAILY;UNTIL=20270705T233000Z"))).unwrap();
    // A cancelled occurrence via an override (as other apps export it).
    let y = store::create_event(conn, base("Yearly", "2027-01-10", "2027-01-11", None, true, Some("FREQ=YEARLY"))).unwrap();
    store::edit_occurrence(conn, &y.id, Some("2028-01-10"), Scope::This, EventChanges { location: Some("Elsewhere".into()), ..Default::default() }).unwrap();
    cal
}

fn comparable(conn: &Connection, e: &Event) -> (Event, Vec<(String, Option<String>, Option<String>, Option<String>, Option<String>, bool)>) {
    let mut e = e.clone();
    let ovs = overrides_of(conn, &e.id).into_iter()
        .map(|o| (o.recurrence_id, o.title, o.location, o.start, o.end, o.cancelled)).collect();
    e.id.clear();
    e.calendar_id.clear();
    e.created_at.clear();
    e.updated_at.clear();
    e.version = 0;
    e.exdates.sort();
    (e, ovs)
}

#[test]
fn export_round_trips_through_the_importer() {
    let mut conn = db::open_in_memory().unwrap();
    let cal = rich_calendar(&mut conn);
    let now = event_time::parse_local("2026-12-11T10:00:00").unwrap().and_utc();
    let out = export::export(&conn, Some(&cal.id), now).unwrap();
    assert_eq!(out.events, 5);
    assert!(out.text.starts_with("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n"));
    assert!(out.text.ends_with("END:VCALENDAR\r\n"));
    for line in out.text.split("\r\n") {
        assert!(line.len() <= 75, "line too long: {line}");
    }
    assert!(out.text.contains("DTSTART;TZID=Europe/London:20270322T090000"));
    assert!(out.text.contains("DTSTART;VALUE=DATE:20270501"));
    assert!(out.text.contains("RECURRENCE-ID;TZID=Europe/London:20270329T090000"));
    assert!(out.text.contains("EXDATE;TZID=Europe/London:20270405T090000"));
    assert!(out.text.contains("TRIGGER:-PT900M") && out.text.contains("TRIGGER:PT540M"));
    assert!(out.text.contains("X-WR-CALNAME:Round\\, trip\\; cal"));

    // Into a new calendar: same events, same overrides.
    let s = import::import(&mut conn, &out.text, import::Target::New("Copy".into()), london()).unwrap();
    assert_eq!((s.imported, s.skipped.len(), s.unsupported), (5, 0, 0), "{s:?}");
    let a: Vec<_> = events_of(&conn, &cal.id).iter().map(|e| comparable(&conn, e)).collect();
    let mut b: Vec<_> = events_of(&conn, &s.calendar_id).iter().map(|e| comparable(&conn, e)).collect();
    // Labels resolve to the same label (matched by name).
    for (x, y) in a.iter().zip(b.iter_mut()) {
        assert_eq!(x, y);
    }
    assert_eq!(a.len(), b.len());

    // Back into the original calendar: matched by "<id>@calm", nothing changes.
    let again = import::import(&mut conn, &out.text, import::Target::Existing(cal.id.clone()), london()).unwrap();
    assert_eq!((again.imported, again.updated, again.unchanged), (0, 0, 5), "{again:?}");
    // The copy, exported and imported again, keeps its imported UIDs.
    let copy = export::export(&conn, Some(&s.calendar_id), now).unwrap();
    let back = import::import(&mut conn, &copy.text, import::Target::Existing(s.calendar_id.clone()), london()).unwrap();
    assert_eq!((back.imported, back.unchanged), (0, 5), "{back:?}");
}

#[test]
fn export_all_calendars_and_unknown_calendar() {
    let mut conn = db::open_in_memory().unwrap();
    rich_calendar(&mut conn);
    let other = calendar(&mut conn, "Other");
    store::create_event(&mut conn, EventInput {
        calendar_id: other.id.clone(), title: "Other thing".into(), description: String::new(), location: String::new(), all_day: false,
        start: "2027-01-01T10:00".into(), end: "2027-01-01T11:00".into(), timezone: Some("Europe/London".into()), rrule: None,
        exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![],
    }).unwrap();
    let now = chrono::Utc::now();
    let all = export::export(&conn, None, now).unwrap();
    assert_eq!(all.events, 6);
    assert!(!all.text.contains("X-WR-CALNAME"));
    assert_eq!(export::export(&conn, Some("nope"), now).unwrap_err().kind(), "not_found");
    assert_eq!(export::file_name(&conn, Some(&other.id)), "Other.ics");
}
