//! Writing calendars as an RFC 5545 .ics file.
//!
//! Every live event becomes a VEVENT; every live override of a series an
//! extra VEVENT with the same UID and a RECURRENCE-ID (cancelled ones with
//! STATUS:CANCELLED). Timed values are written as wall-clock with
//! `TZID=<IANA name>` (no VTIMEZONE blocks; RFC 5545 allows that and every
//! common client knows IANA names), all-day values as `VALUE=DATE`.
//! Reminders become VALARMs (`TRIGGER:-PT<m>M`), labels CATEGORIES,
//! attendees ATTENDEE;CN=…:mailto:…. The UID is the one the event was
//! imported with, else `<event id>@calm`, so importing the file again into the
//! same calendar updates instead of duplicating.

use std::collections::HashMap;

use chrono::{DateTime, Utc};
use rusqlite::{Connection, OptionalExtension};

use super::parse::{escape, fold};
use crate::error::AppResult;
use crate::models::{Attendee, Calendar, Event, EventOverride, Label};
use crate::mutation::{self, Table};
use crate::occurrence;

/// The file text and how many events (series and one-offs) it holds.
#[derive(Debug)]
pub struct Exported {
    pub text: String,
    pub events: usize,
}

fn compact(stored: &str) -> String {
    stored.replace(['-', ':'], "")
}

fn time_line(name: &str, value: &str, all_day: bool, tz: Option<&str>) -> String {
    if all_day {
        format!("{name};VALUE=DATE:{}", compact(&value[..10.min(value.len())]))
    } else {
        format!("{name};TZID={}:{}", tz.unwrap_or("UTC"), compact(value))
    }
}

fn alarm_lines(out: &mut Vec<String>, reminders: &[i64]) {
    for m in reminders {
        out.push("BEGIN:VALARM".into());
        out.push("ACTION:DISPLAY".into());
        out.push("DESCRIPTION:Reminder".into());
        out.push(if *m >= 0 { format!("TRIGGER:-PT{m}M") } else { format!("TRIGGER:PT{}M", -m) });
        out.push("END:VALARM".into());
    }
}

fn attendee_line(a: &Attendee) -> String {
    let cn = a.name.replace('"', "'");
    if cn.trim().is_empty() { format!("ATTENDEE:mailto:{}", a.email) } else { format!("ATTENDEE;CN=\"{cn}\":mailto:{}", a.email) }
}

fn category_line(ids: &[String], labels: &HashMap<String, String>) -> Option<String> {
    let names: Vec<String> = ids.iter().filter_map(|id| labels.get(id)).map(|n| escape(n)).collect();
    (!names.is_empty()).then(|| format!("CATEGORIES:{}", names.join(",")))
}

fn text_lines(out: &mut Vec<String>, title: &str, description: &str, location: &str) {
    out.push(format!("SUMMARY:{}", escape(title)));
    if !description.is_empty() {
        out.push(format!("DESCRIPTION:{}", escape(description)));
    }
    if !location.is_empty() {
        out.push(format!("LOCATION:{}", escape(location)));
    }
}

/// Export one calendar (`Some(id)`) or all calendars (`None`).
pub fn export(conn: &Connection, calendar_id: Option<&str>, now: DateTime<Utc>) -> AppResult<Exported> {
    let calendars: Vec<Calendar> = crate::store::list_calendars(conn)?;
    let calendars: Vec<&Calendar> = calendars.iter().filter(|c| calendar_id.is_none_or(|id| c.id == id)).collect();
    if let Some(id) = calendar_id {
        if calendars.is_empty() {
            return Err(crate::error::AppError::NotFound(format!("calendar {id}")));
        }
    }
    let labels: HashMap<String, String> = mutation::read_typed::<Label>(conn, Table::Labels, "1 = 1", &[])?
        .into_iter().map(|l| (l.id, l.name)).collect();
    let stamp = now.format("%Y%m%dT%H%M%SZ").to_string();

    let mut lines: Vec<String> = vec![
        "BEGIN:VCALENDAR".into(),
        "VERSION:2.0".into(),
        "PRODID:-//Project Calm//Calm Calendar//EN".into(),
        "CALSCALE:GREGORIAN".into(),
        "METHOD:PUBLISH".into(),
    ];
    if let [one] = calendars.as_slice() {
        lines.push(format!("X-WR-CALNAME:{}", escape(&one.name)));
    }
    let mut count = 0;
    for cal in &calendars {
        let events: Vec<Event> = mutation::read_typed_skipping_bad(conn, Table::Events, "deleted_at IS NULL AND calendar_id = ?1 ORDER BY start, id", &[&cal.id])?;
        for e in events {
            let uid: String = conn
                .query_row("SELECT uid FROM ics_uids WHERE event_id = ?1 LIMIT 1", [&e.id], |r| r.get(0))
                .optional()?
                .unwrap_or_else(|| format!("{}@calm", e.id));
            count += 1;
            let tz = e.timezone.as_deref();
            lines.push("BEGIN:VEVENT".into());
            lines.push(format!("UID:{}", escape(&uid)));
            lines.push(format!("DTSTAMP:{stamp}"));
            lines.push(time_line("DTSTART", &e.start, e.all_day, tz));
            lines.push(time_line("DTEND", &e.end, e.all_day, tz));
            if let Some(r) = &e.rrule {
                lines.push(format!("RRULE:{r}"));
            }
            for x in &e.exdates {
                lines.push(time_line("EXDATE", x, e.all_day, tz));
            }
            text_lines(&mut lines, &e.title, &e.description, &e.location);
            lines.extend(category_line(&e.label_ids, &labels));
            lines.extend(e.attendees.iter().map(attendee_line));
            alarm_lines(&mut lines, &e.reminders);
            lines.push("END:VEVENT".into());

            if e.rrule.is_none() {
                continue;
            }
            let ovs: Vec<EventOverride> = mutation::read_typed(conn, Table::EventOverrides, "event_id = ?1 AND deleted_at IS NULL ORDER BY recurrence_id", &[&e.id])?;
            for o in &ovs {
                let d = match occurrence::detail(&e, Some(o), Some(&o.recurrence_id)) {
                    Ok(d) => d,
                    Err(err) => {
                        eprintln!("export: skipping override {}: {err}", o.id);
                        continue;
                    }
                };
                lines.push("BEGIN:VEVENT".into());
                lines.push(format!("UID:{}", escape(&uid)));
                lines.push(format!("DTSTAMP:{stamp}"));
                lines.push(time_line("RECURRENCE-ID", &o.recurrence_id, e.all_day, tz));
                lines.push(time_line("DTSTART", &d.start, d.all_day, d.timezone.as_deref()));
                lines.push(time_line("DTEND", &d.end, d.all_day, d.timezone.as_deref()));
                if o.cancelled {
                    lines.push("STATUS:CANCELLED".into());
                }
                text_lines(&mut lines, &d.title, &d.description, &d.location);
                lines.extend(category_line(&d.label_ids, &labels));
                lines.extend(d.attendees.iter().map(attendee_line));
                alarm_lines(&mut lines, &d.reminders);
                lines.push("END:VEVENT".into());
            }
        }
    }
    lines.push("END:VCALENDAR".into());
    let mut text = String::new();
    for l in lines {
        text.push_str(&fold(&l));
        text.push_str("\r\n");
    }
    Ok(Exported { text, events: count })
}

/// A file name for an export: the calendar's name, or "Calm Calendar".
pub fn file_name(conn: &Connection, calendar_id: Option<&str>) -> String {
    let name = calendar_id
        .and_then(|id| crate::store::get_calendar(conn, id).ok())
        .map(|c| c.name)
        .unwrap_or_else(|| "Calm Calendar".into());
    let clean: String = name.chars().map(|c| if matches!(c, '/' | ':' | '\\') { '-' } else { c }).collect();
    format!("{}.ics", clean.trim())
}
