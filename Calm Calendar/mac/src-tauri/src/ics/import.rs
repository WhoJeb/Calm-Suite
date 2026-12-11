//! Importing an .ics file into a calendar.
//!
//! Two steps:
//! 1. [`interpret`] (pure) turns the parsed file into series to import: what
//!    each VEVENT means in Calm's model, plus what was skipped and why.
//! 2. [`import`] writes them in ONE transaction through `mutation::apply_in`
//!    (so everything syncs and is one undo step), creating missing labels and,
//!    if asked, the target calendar.
//!
//! Mapping:
//! - SUMMARY, DESCRIPTION, LOCATION → title, description, location.
//! - DTSTART/DTEND/DURATION: `VALUE=DATE` → all-day (end exclusive). A TZID
//!   becomes the event's zone (IANA names; `/mozilla.org/…/Europe/London`
//!   style prefixes, common Windows names and VTIMEZONE `X-LIC-LOCATION` are
//!   understood; an unknown zone is read in the viewer's zone and reported).
//!   UTC (`…Z`) times are converted to the viewer's zone, except for a
//!   repeating event, which keeps zone `UTC` so its rule still means exactly
//!   what the file says. Floating times are read in the viewer's zone.
//! - RRULE as is; EXDATE (any number, comma lists, any zone) → exdates.
//! - RECURRENCE-ID → an override storing only what differs from the series
//!   (STATUS:CANCELLED → a cancelled occurrence). An override whose id the
//!   rule doesn't generate is marked `detached` so it still shows. An
//!   exception without its series in the file becomes a one-off event.
//! - VALARM TRIGGER (relative to start or end, or an absolute time) →
//!   reminders in minutes before start.
//! - ATTENDEE (CN + mailto) → attendees. CATEGORIES → labels (created when
//!   missing, matched by name ignoring case).
//! - Ignored silently: DTSTAMP, CREATED, LAST-MODIFIED, SEQUENCE, TRANSP,
//!   STATUS:CONFIRMED, CLASS:PUBLIC and vendor `X-` properties.
//! - Anything else on an event (ORGANIZER, URL, RDATE, …) is kept as raw text
//!   under an "Imported details:" line at the end of the description, and
//!   counted in the summary.
//!
//! Re-import: `ics_uids` maps (UID, calendar) → event id, so importing the
//! same file again updates those events (and their overrides) instead of
//! duplicating them. A UID `<event id>@calm` (written by our exporter) is
//! matched to that event directly. An event deleted in Calm is not brought
//! back (skipped, with the reason).

use std::collections::{BTreeMap, HashMap};

use chrono::{Duration, NaiveDate, NaiveDateTime, NaiveTime, TimeZone};
use chrono_tz::Tz;
use rusqlite::{Connection, OptionalExtension, Transaction};
use serde::Serialize;
use serde_json::{Value, json};

use super::parse::{self, Component, Prop};
use crate::error::{AppError, AppResult};
use crate::event_time;
use crate::models::{Attendee, Event, EventInput};
use crate::mutation::{self, Mutation, Origin, Patch, Table};
use crate::occurrence;
use crate::series_edit;

/// Colours given to labels and calendars created by an import.
const COLOURS: [&str; 6] = ["#3F6C8C", "#8A6A2F", "#4D7A55", "#7A5C8C", "#9A4F3F", "#5E584D"];
pub const DETAILS_HEADING: &str = "Imported details:";

// ---------------------------------------------------------------------------
// Results
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Skipped {
    pub title: String,
    pub reason: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Default)]
pub struct ImportSummary {
    pub calendar_id: String,
    pub calendar_name: String,
    pub created_calendar: bool,
    /// New events created.
    pub imported: usize,
    /// Events already imported before whose data changed.
    pub updated: usize,
    /// Events already imported before and still the same.
    pub unchanged: usize,
    pub skipped: Vec<Skipped>,
    /// How many unsupported properties were kept in descriptions, and which.
    pub unsupported: usize,
    pub unsupported_names: Vec<(String, usize)>,
    pub labels_created: Vec<String>,
    /// Things worth knowing (unknown zones, ignored components …).
    pub notes: Vec<String>,
}

/// What a file holds, before importing it.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct IcsPreview {
    /// X-WR-CALNAME, else the file name without extension.
    pub suggested_name: String,
    pub events: usize,
    pub exceptions: usize,
    pub skipped: usize,
}

// ---------------------------------------------------------------------------
// Interpretation (pure)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct ImportedOverride {
    pub recurrence_id: String,
    pub title: Option<String>,
    pub description: Option<String>,
    pub location: Option<String>,
    pub all_day: Option<bool>,
    pub start: Option<String>,
    pub end: Option<String>,
    pub timezone: Option<String>,
    pub label_names: Option<Vec<String>>,
    pub attendees: Option<Vec<Attendee>>,
    pub reminders: Option<Vec<i64>>,
    pub cancelled: bool,
}

#[derive(Debug, Clone)]
pub struct ImportedSeries {
    pub uid: String,
    /// `calendar_id` empty, `label_ids` empty (see `label_names`), exdates set.
    pub input: EventInput,
    pub label_names: Vec<String>,
    pub overrides: Vec<ImportedOverride>,
}

#[derive(Debug, Clone, Default)]
pub struct Interpreted {
    pub calendar_name: Option<String>,
    pub series: Vec<ImportedSeries>,
    pub skipped: Vec<Skipped>,
    pub unsupported: BTreeMap<String, usize>,
    pub notes: Vec<String>,
    pub exceptions: usize,
}

/// A time value as written in the file.
#[derive(Debug, Clone, Copy, PartialEq)]
enum IcsTime {
    Date(NaiveDate),
    Floating(NaiveDateTime),
    Utc(NaiveDateTime),
    Zoned(NaiveDateTime, Tz),
}

impl IcsTime {
    fn is_date(&self) -> bool {
        matches!(self, IcsTime::Date(_))
    }
    /// Wall-clock in `zone` (dates: midnight).
    fn wall_in(&self, zone: Tz) -> NaiveDateTime {
        match *self {
            IcsTime::Date(d) => d.and_time(NaiveTime::MIN),
            IcsTime::Floating(n) => n,
            IcsTime::Utc(n) => chrono::Utc.from_utc_datetime(&n).with_timezone(&zone).naive_local(),
            IcsTime::Zoned(n, tz) if tz == zone => n,
            IcsTime::Zoned(n, tz) => event_time::resolve(tz, n).with_timezone(&zone).naive_local(),
        }
    }
    /// The real instant (dates/floating read in `viewer`).
    fn instant(&self, viewer: Tz) -> chrono::DateTime<chrono::Utc> {
        match *self {
            IcsTime::Date(d) => event_time::resolve(viewer, d.and_time(NaiveTime::MIN)).with_timezone(&chrono::Utc),
            IcsTime::Floating(n) => event_time::resolve(viewer, n).with_timezone(&chrono::Utc),
            IcsTime::Utc(n) => chrono::Utc.from_utc_datetime(&n),
            IcsTime::Zoned(n, tz) => event_time::resolve(tz, n).with_timezone(&chrono::Utc),
        }
    }
}

/// Common Windows zone names (Outlook/Exchange exports) → IANA.
const WINDOWS_ZONES: &[(&str, &str)] = &[
    ("GMT Standard Time", "Europe/London"),
    ("Greenwich Standard Time", "Atlantic/Reykjavik"),
    ("W. Europe Standard Time", "Europe/Berlin"),
    ("Romance Standard Time", "Europe/Paris"),
    ("Central Europe Standard Time", "Europe/Budapest"),
    ("Central European Standard Time", "Europe/Warsaw"),
    ("E. Europe Standard Time", "Europe/Chisinau"),
    ("FLE Standard Time", "Europe/Kiev"),
    ("GTB Standard Time", "Europe/Bucharest"),
    ("Russian Standard Time", "Europe/Moscow"),
    ("Eastern Standard Time", "America/New_York"),
    ("Central Standard Time", "America/Chicago"),
    ("Mountain Standard Time", "America/Denver"),
    ("US Mountain Standard Time", "America/Phoenix"),
    ("Pacific Standard Time", "America/Los_Angeles"),
    ("Alaskan Standard Time", "America/Anchorage"),
    ("Hawaiian Standard Time", "Pacific/Honolulu"),
    ("Atlantic Standard Time", "America/Halifax"),
    ("Canada Central Standard Time", "America/Regina"),
    ("SA Pacific Standard Time", "America/Bogota"),
    ("E. South America Standard Time", "America/Sao_Paulo"),
    ("India Standard Time", "Asia/Kolkata"),
    ("China Standard Time", "Asia/Shanghai"),
    ("Tokyo Standard Time", "Asia/Tokyo"),
    ("Korea Standard Time", "Asia/Seoul"),
    ("Singapore Standard Time", "Asia/Singapore"),
    ("AUS Eastern Standard Time", "Australia/Sydney"),
    ("E. Australia Standard Time", "Australia/Brisbane"),
    ("Cen. Australia Standard Time", "Australia/Adelaide"),
    ("W. Australia Standard Time", "Australia/Perth"),
    ("New Zealand Standard Time", "Pacific/Auckland"),
    ("Arabian Standard Time", "Asia/Dubai"),
    ("Israel Standard Time", "Asia/Jerusalem"),
    ("South Africa Standard Time", "Africa/Johannesburg"),
    ("UTC", "UTC"),
    ("Coordinated Universal Time", "UTC"),
];

struct Zones {
    /// TZID → zone from VTIMEZONE blocks with X-LIC-LOCATION.
    from_blocks: HashMap<String, Tz>,
    viewer: Tz,
}

impl Zones {
    fn new(cal: &Component, viewer: Tz) -> Zones {
        let mut from_blocks = HashMap::new();
        for vt in cal.children_named("VTIMEZONE") {
            let Some(id) = vt.prop("TZID").map(|p| p.value.trim().to_string()) else { continue };
            let loc = vt.prop("X-LIC-LOCATION").map(|p| p.value.trim().to_string());
            if let Some(tz) = loc.as_deref().and_then(|l| event_time::parse_zone(l).ok()).or_else(|| lookup_zone(&id)) {
                from_blocks.insert(id, tz);
            }
        }
        Zones { from_blocks, viewer }
    }

    fn get(&self, tzid: &str) -> Option<Tz> {
        let id = tzid.trim().trim_matches('"');
        lookup_zone(id).or_else(|| self.from_blocks.get(id).copied())
    }
}

/// An IANA zone for a TZID: the name itself, a `/prefix/…/Area/City` path,
/// or a Windows name.
fn lookup_zone(id: &str) -> Option<Tz> {
    let id = id.trim().trim_matches('"');
    if let Ok(tz) = event_time::parse_zone(id) {
        return Some(tz);
    }
    let parts: Vec<&str> = id.split('/').filter(|p| !p.is_empty()).collect();
    for i in 0..parts.len() {
        if let Ok(tz) = event_time::parse_zone(&parts[i..].join("/")) {
            return Some(tz);
        }
    }
    WINDOWS_ZONES.iter().find(|(w, _)| w.eq_ignore_ascii_case(id)).and_then(|(_, z)| event_time::parse_zone(z).ok())
}

fn parse_date(v: &str) -> Option<NaiveDate> {
    NaiveDate::parse_from_str(v.trim(), "%Y%m%d").ok()
}

fn parse_datetime(v: &str) -> Option<(NaiveDateTime, bool)> {
    let v = v.trim();
    let (body, utc) = match v.strip_suffix(['Z', 'z']) {
        Some(b) => (b, true),
        None => (v, false),
    };
    NaiveDateTime::parse_from_str(body, "%Y%m%dT%H%M%S")
        .or_else(|_| NaiveDateTime::parse_from_str(body, "%Y%m%dT%H%M"))
        .ok()
        .map(|n| (n, utc))
}

/// Parse one time value (one item of a possibly comma-separated list).
fn time_value(p: &Prop, v: &str, zones: &Zones, notes: &mut Vec<String>) -> Option<IcsTime> {
    let is_date = p.param("VALUE").is_some_and(|x| x.eq_ignore_ascii_case("DATE")) || v.trim().len() == 8;
    if is_date {
        return parse_date(v).map(IcsTime::Date);
    }
    let (n, utc) = parse_datetime(v)?;
    if utc {
        return Some(IcsTime::Utc(n));
    }
    match p.param("TZID") {
        None => Some(IcsTime::Floating(n)),
        Some(id) => match zones.get(id) {
            Some(tz) => Some(IcsTime::Zoned(n, tz)),
            None => {
                let note = format!("Unknown time zone “{id}”: its times were read in your time zone ({}).", zones.viewer.name());
                if !notes.contains(&note) {
                    notes.push(note);
                }
                Some(IcsTime::Zoned(n, zones.viewer))
            }
        },
    }
}

fn time_of(c: &Component, name: &str, zones: &Zones, notes: &mut Vec<String>) -> Option<IcsTime> {
    let p = c.prop(name)?;
    time_value(p, &p.value, zones, notes)
}

/// Properties read into Calm fields (or deliberately ignored).
fn handled(p: &Prop) -> bool {
    let n = p.name.as_str();
    if n.starts_with("X-") {
        return true;
    }
    match n {
        "UID" | "SUMMARY" | "DESCRIPTION" | "LOCATION" | "DTSTART" | "DTEND" | "DURATION" | "RRULE" | "EXDATE"
        | "RECURRENCE-ID" | "ATTENDEE" | "CATEGORIES" | "DTSTAMP" | "CREATED" | "LAST-MODIFIED" | "SEQUENCE" | "TRANSP" => true,
        "STATUS" => matches!(p.value.trim().to_ascii_uppercase().as_str(), "CONFIRMED" | "CANCELLED"),
        "CLASS" => p.value.trim().eq_ignore_ascii_case("PUBLIC"),
        _ => false,
    }
}

/// What one VEVENT says, in the series' terms.
struct Parsed {
    uid: Option<String>,
    title: String,
    description: String,
    location: String,
    start: IcsTime,
    end: IcsTime,
    rrule: Option<String>,
    exdates: Vec<IcsTime>,
    recurrence_id: Option<IcsTime>,
    cancelled: bool,
    attendees: Vec<Attendee>,
    categories: Vec<String>,
    /// Trigger offsets in seconds relative to start (negative = before).
    reminders: Vec<i64>,
}

fn read_vevent(ev: &Component, zones: &Zones, out: &mut Interpreted) -> Result<Parsed, String> {
    let notes = &mut out.notes;
    let start = time_of(ev, "DTSTART", zones, notes).ok_or("it has no start (DTSTART)")?;
    let end = match time_of(ev, "DTEND", zones, notes) {
        Some(e) => e,
        None => match ev.prop("DURATION").and_then(|p| parse::parse_duration(&p.value)) {
            Some(secs) => match start {
                IcsTime::Date(d) => IcsTime::Date(d + Duration::days((secs / 86400).max(1))),
                IcsTime::Floating(n) => IcsTime::Floating(n + Duration::seconds(secs.max(0))),
                IcsTime::Utc(n) => IcsTime::Utc(n + Duration::seconds(secs.max(0))),
                IcsTime::Zoned(n, tz) => IcsTime::Zoned(n + Duration::seconds(secs.max(0)), tz),
            },
            None => match start {
                IcsTime::Date(d) => IcsTime::Date(d + Duration::days(1)),
                other => other,
            },
        },
    };

    let mut details: Vec<String> = Vec::new();
    let mut note_unsupported = |name: &str, raw: String, details: &mut Vec<String>| {
        *out.unsupported.entry(name.to_string()).or_default() += 1;
        details.push(raw);
    };
    let rrules: Vec<&Prop> = ev.all("RRULE").collect();
    for extra in rrules.iter().skip(1) {
        note_unsupported("RRULE (more than one)", extra.raw.clone(), &mut details);
    }
    for p in ev.props.iter().filter(|p| !handled(p)) {
        note_unsupported(&p.name, p.raw.clone(), &mut details);
    }
    for c in ev.children.iter().filter(|c| c.name != "VALARM") {
        note_unsupported(&format!("BEGIN:{}", c.name), format!("BEGIN:{} … END:{}", c.name, c.name), &mut details);
    }

    let mut exdates = Vec::new();
    for p in ev.all("EXDATE") {
        for v in p.value.split(',') {
            if let Some(t) = time_value(p, v, zones, &mut out.notes) {
                exdates.push(t);
            }
        }
    }
    let attendees = ev.all("ATTENDEE").filter_map(|p| {
        let email = p.value.trim();
        let email = email.strip_prefix("mailto:").or_else(|| email.strip_prefix("MAILTO:")).unwrap_or(email).to_string();
        let name = p.param("CN").map(|s| s.trim().to_string()).unwrap_or_default();
        (!email.is_empty() || !name.is_empty()).then_some(Attendee { name, email })
    }).collect();
    let mut categories: Vec<String> = Vec::new();
    for p in ev.all("CATEGORIES") {
        for c in parse::split_text_list(&p.value) {
            if !categories.iter().any(|x| x.eq_ignore_ascii_case(&c)) {
                categories.push(c);
            }
        }
    }

    // Alarms → seconds relative to start.
    let duration_secs = (end.instant(zones.viewer) - start.instant(zones.viewer)).num_seconds();
    let mut reminders = Vec::new();
    for alarm in ev.children_named("VALARM") {
        let Some(t) = alarm.prop("TRIGGER") else { continue };
        let rel = if t.param("VALUE").is_some_and(|v| v.eq_ignore_ascii_case("DATE-TIME")) || t.value.trim().ends_with('Z') {
            parse_datetime(&t.value).map(|(n, _)| (chrono::Utc.from_utc_datetime(&n) - start.instant(zones.viewer)).num_seconds())
        } else {
            parse::parse_duration(&t.value).map(|s| {
                if t.param("RELATED").is_some_and(|r| r.eq_ignore_ascii_case("END")) { s + duration_secs } else { s }
            })
        };
        match rel {
            Some(s) if start.is_date() || s <= 0 => reminders.push(s),
            Some(_) => note_unsupported("VALARM (after the start)", format!("TRIGGER:{}", t.value), &mut details),
            None => note_unsupported("VALARM", t.raw.clone(), &mut details),
        }
    }

    let mut description = ev.prop("DESCRIPTION").map(Prop::text).unwrap_or_default();
    if !details.is_empty() {
        if !description.trim().is_empty() {
            description.push_str("\n\n");
        }
        description.push_str(DETAILS_HEADING);
        for d in details {
            description.push('\n');
            description.push_str(&d);
        }
    }
    let status = ev.prop("STATUS").map(|p| p.value.trim().to_ascii_uppercase());

    Ok(Parsed {
        uid: ev.prop("UID").map(|p| p.value.trim().to_string()).filter(|u| !u.is_empty()),
        title: ev.prop("SUMMARY").map(Prop::text).unwrap_or_default(),
        description,
        location: ev.prop("LOCATION").map(Prop::text).unwrap_or_default(),
        start,
        end,
        rrule: rrules.first().map(|p| p.value.trim().to_string()).filter(|r| !r.is_empty()),
        exdates,
        recurrence_id: time_of(ev, "RECURRENCE-ID", zones, &mut out.notes),
        cancelled: status.as_deref() == Some("CANCELLED"),
        attendees,
        categories,
        reminders,
    })
}

/// Reminder minutes (before start) from trigger seconds (a trigger of
/// -900 s is 15 minutes before), deduplicated and sorted.
fn minutes(secs: &[i64]) -> Vec<i64> {
    let mut m: Vec<i64> = secs.iter().map(|s| (-s) / 60).collect();
    m.sort_unstable();
    m.dedup();
    m
}

/// The zone a series' times are stored in, and whether it is all-day.
fn series_zone(p: &Parsed, viewer: Tz) -> (bool, Option<Tz>) {
    match p.start {
        IcsTime::Date(_) => (true, None),
        IcsTime::Zoned(_, tz) => (false, Some(tz)),
        IcsTime::Utc(_) if p.rrule.is_some() => (false, Some(Tz::UTC)),
        IcsTime::Utc(_) | IcsTime::Floating(_) => (false, Some(viewer)),
    }
}

fn stored(t: &IcsTime, all_day: bool, zone: Option<Tz>) -> String {
    let n = t.wall_in(zone.unwrap_or(Tz::UTC));
    event_time::format_naive(n, all_day)
}

fn series_input(p: &Parsed, viewer: Tz) -> EventInput {
    let (all_day, zone) = series_zone(p, viewer);
    let mut end = p.end;
    if all_day && !end.is_date() {
        end = IcsTime::Date(end.wall_in(viewer).date());
    }
    let exdates = p.exdates.iter().map(|x| {
        let x = match (all_day, x) {
            // A date exdate on a timed series names that day at the series' time.
            (false, IcsTime::Date(d)) => IcsTime::Floating(d.and_time(p.start.wall_in(zone.unwrap_or(Tz::UTC)).time())),
            _ => *x,
        };
        // Floating exdates are in the series' own wall-clock.
        let x = match (x, zone) {
            (IcsTime::Floating(n), Some(z)) => IcsTime::Zoned(n, z),
            (other, _) => other,
        };
        stored(&x, all_day, zone)
    }).collect();
    EventInput {
        calendar_id: String::new(),
        title: p.title.clone(),
        description: p.description.clone(),
        location: p.location.clone(),
        all_day,
        start: stored(&p.start, all_day, zone),
        end: stored(&end, all_day, zone),
        timezone: zone.map(|z| z.name().to_string()),
        rrule: p.rrule.clone(),
        exdates,
        label_ids: vec![],
        attendees: p.attendees.clone(),
        reminders: minutes(&p.reminders),
    }
}

/// The override an exception means (None when it changes nothing).
fn override_of(series: &ImportedSeries, sp: &Parsed, p: &Parsed, rid: &IcsTime, viewer: Tz) -> Option<ImportedOverride> {
    let s = &series.input;
    let (all_day, zone) = series_zone(sp, viewer);
    let rid_s = stored(&match (rid, zone) {
        (IcsTime::Floating(n), Some(z)) => IcsTime::Zoned(*n, z),
        (IcsTime::Date(d), Some(z)) if !all_day => IcsTime::Zoned(d.and_time(sp.start.wall_in(z).time()), z),
        (other, _) => *other,
    }, all_day, zone);
    let own = series_input(p, viewer);
    // Default times of this occurrence: its id plus the series' duration.
    let dur = event_time::parse_local(&s.end).ok().zip(event_time::parse_local(&s.start).ok()).map(|(e, b)| e - b).unwrap_or_default();
    let default_start = rid_s.clone();
    // The end an occurrence starting at `own.start` has by default.
    let default_end = event_time::parse_local(&own.start).map(|n| event_time::format_naive(n + dur, all_day)).unwrap_or_default();
    let (start, end, tz, o_all_day) = if own.all_day != all_day {
        (Some(own.start.clone()), Some(own.end.clone()), None, Some(own.all_day))
    } else if !all_day && own.timezone != s.timezone {
        (Some(own.start.clone()), Some(own.end.clone()), own.timezone.clone(), None)
    } else {
        // Same kind and zone: keep explicit times only when they differ.
        let st = (own.start != default_start).then(|| own.start.clone());
        let en = (own.end != default_end).then(|| own.end.clone());
        (st, en, None, None)
    };
    let diff = |a: &str, b: &str| (a != b).then(|| a.to_string());
    let labels = (!p.categories.is_empty() || !series.label_names.is_empty())
        .then(|| p.categories.clone())
        .filter(|c| !same_names(c, &series.label_names));
    let o = ImportedOverride {
        recurrence_id: rid_s,
        title: diff(&own.title, &s.title),
        description: diff(&own.description, &s.description),
        location: diff(&own.location, &s.location),
        all_day: o_all_day,
        start,
        end,
        timezone: tz,
        label_names: labels,
        attendees: (own.attendees != s.attendees).then(|| own.attendees.clone()),
        reminders: (own.reminders != s.reminders).then(|| own.reminders.clone()),
        cancelled: p.cancelled,
    };
    let empty = o.title.is_none() && o.description.is_none() && o.location.is_none() && o.all_day.is_none()
        && o.start.is_none() && o.end.is_none() && o.timezone.is_none() && o.label_names.is_none()
        && o.attendees.is_none() && o.reminders.is_none() && !o.cancelled;
    (!empty).then_some(o)
}

fn same_names(a: &[String], b: &[String]) -> bool {
    a.len() == b.len() && a.iter().all(|x| b.iter().any(|y| y.eq_ignore_ascii_case(x)))
}

/// Read a whole file into series to import (pure; `viewer` is this Mac's zone).
pub fn interpret(text: &str, viewer: Tz) -> AppResult<Interpreted> {
    let cals = parse::parse(text).map_err(|e| AppError::Invalid(e.to_string()))?;
    let mut out = Interpreted::default();
    // (uid, parsed master), exceptions grouped by uid.
    let mut masters: Vec<(String, Parsed)> = Vec::new();
    let mut exceptions: Vec<(String, Parsed)> = Vec::new();
    for cal in &cals {
        if out.calendar_name.is_none() {
            out.calendar_name = cal.prop("X-WR-CALNAME").map(Prop::text).filter(|n| !n.trim().is_empty());
        }
        let zones = Zones::new(cal, viewer);
        for c in &cal.children {
            match c.name.as_str() {
                "VEVENT" => {}
                "VTIMEZONE" => continue,
                "VTODO" => {
                    out.skipped.push(Skipped { title: summary(c), reason: "to-dos are not supported".into() });
                    continue;
                }
                "VJOURNAL" => {
                    out.skipped.push(Skipped { title: summary(c), reason: "journal entries are not supported".into() });
                    continue;
                }
                other => {
                    out.skipped.push(Skipped { title: summary(c), reason: format!("{other} is not supported") });
                    continue;
                }
            }
            let p = match read_vevent(c, &zones, &mut out) {
                Ok(p) => p,
                Err(why) => {
                    out.skipped.push(Skipped { title: summary(c), reason: why });
                    continue;
                }
            };
            let uid = p.uid.clone().unwrap_or_else(|| {
                // No UID: identify it by its content so a re-import still matches.
                format!("calm-no-uid:{}|{}", p.title, stored(&p.start, p.start.is_date(), None))
            });
            if p.recurrence_id.is_some() {
                exceptions.push((uid, p));
            } else if p.cancelled {
                out.skipped.push(Skipped { title: p.title.clone(), reason: "it is cancelled in the file".into() });
            } else if masters.iter().any(|(u, _)| *u == uid) {
                out.skipped.push(Skipped { title: p.title.clone(), reason: "another event in the file has the same UID".into() });
            } else {
                masters.push((uid, p));
            }
        }
    }
    out.exceptions = exceptions.len();

    for (uid, p) in &masters {
        let mut input = series_input(p, viewer);
        if p.rrule.is_none() && exceptions.iter().any(|(u, _)| u == uid) {
            out.notes.push(format!("“{}” has exceptions but does not repeat; the exceptions were ignored.", p.title));
        }
        input.title = p.title.clone();
        let mut s = ImportedSeries { uid: uid.clone(), input, label_names: p.categories.clone(), overrides: vec![] };
        if p.rrule.is_some() {
            for (_, x) in exceptions.iter().filter(|(u, _)| u == uid) {
                let rid = x.recurrence_id.expect("exceptions have one");
                let Some(o) = override_of(&s, p, x, &rid, viewer) else { continue };
                if !s.overrides.iter().any(|y| y.recurrence_id == o.recurrence_id) {
                    s.overrides.push(o);
                }
            }
        }
        out.series.push(s);
    }
    // Exceptions whose series is not in the file: import them as one-off events.
    for (uid, x) in &exceptions {
        if masters.iter().any(|(u, _)| u == uid) {
            continue;
        }
        if x.cancelled {
            out.skipped.push(Skipped { title: x.title.clone(), reason: "a cancelled occurrence of an event not in the file".into() });
            continue;
        }
        let rid = x.recurrence_id.expect("exceptions have one");
        let key = format!("{uid}|{}", stored(&rid, rid.is_date(), None));
        let mut one = Parsed { rrule: None, exdates: vec![], recurrence_id: None, ..clone_parsed(x) };
        one.uid = Some(key.clone());
        out.series.push(ImportedSeries { uid: key, input: series_input(&one, viewer), label_names: x.categories.clone(), overrides: vec![] });
        out.notes.push(format!("“{}” is a changed occurrence of an event not in the file; it was imported on its own.", x.title));
    }
    Ok(out)
}

fn clone_parsed(p: &Parsed) -> Parsed {
    Parsed {
        uid: p.uid.clone(), title: p.title.clone(), description: p.description.clone(), location: p.location.clone(),
        start: p.start, end: p.end, rrule: p.rrule.clone(), exdates: p.exdates.clone(), recurrence_id: p.recurrence_id,
        cancelled: p.cancelled, attendees: p.attendees.clone(), categories: p.categories.clone(), reminders: p.reminders.clone(),
    }
}

fn summary(c: &Component) -> String {
    c.prop("SUMMARY").map(Prop::text).filter(|s| !s.trim().is_empty()).unwrap_or_else(|| "(untitled)".into())
}

/// Count what a file holds (for the "Import N events?" step).
pub fn preview(text: &str, file_stem: &str, viewer: Tz) -> AppResult<IcsPreview> {
    let i = interpret(text, viewer)?;
    Ok(IcsPreview {
        suggested_name: i.calendar_name.clone().unwrap_or_else(|| file_stem.trim().to_string()).chars().take(60).collect(),
        events: i.series.len(),
        exceptions: i.exceptions,
        skipped: i.skipped.len(),
    })
}

// ---------------------------------------------------------------------------
// Writing
// ---------------------------------------------------------------------------

/// Where the events go.
#[derive(Debug, Clone)]
pub enum Target {
    Existing(String),
    /// A new calendar with this name.
    New(String),
}

fn obj(v: Value) -> Patch {
    match v {
        Value::Object(m) => m,
        _ => Patch::new(),
    }
}

fn create_calendar(tx: &Transaction, name: &str) -> AppResult<String> {
    let used: Vec<String> = {
        let mut stmt = tx.prepare("SELECT glyph FROM calendars WHERE deleted_at IS NULL")?;
        stmt.query_map([], |r| r.get(0))?.collect::<Result<_, _>>()?
    };
    let glyphs = crate::store::glyphs();
    let glyph = glyphs.iter().find(|g| !used.contains(g)).unwrap_or(&glyphs[0]).clone();
    let sort_order: i64 = tx.query_row("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM calendars", [], |r| r.get(0))?;
    let name = name.trim();
    let name = if name.is_empty() { "Imported" } else { name };
    let id = mutation::new_id();
    mutation::apply_in(tx, &Mutation::insert(Table::Calendars, &id, obj(json!({
        "name": name, "colour": COLOURS[(sort_order as usize) % COLOURS.len()], "glyph": glyph,
        "sort_order": sort_order, "default_reminders": [], "hidden": false,
    }))), Origin::Local)?;
    Ok(id)
}

/// Label ids for names, creating missing labels.
struct LabelBook {
    by_name: HashMap<String, String>,
    created: Vec<String>,
}

impl LabelBook {
    fn load(tx: &Transaction) -> AppResult<LabelBook> {
        let mut by_name = HashMap::new();
        for l in crate::store::list_labels(tx)? {
            by_name.entry(l.name.to_lowercase()).or_insert(l.id);
        }
        Ok(LabelBook { by_name, created: vec![] })
    }
    fn ids(&mut self, tx: &Transaction, names: &[String]) -> AppResult<Vec<String>> {
        let mut out = Vec::new();
        for n in names {
            let key = n.to_lowercase();
            let id = match self.by_name.get(&key) {
                Some(id) => id.clone(),
                None => {
                    let id = mutation::new_id();
                    let colour = COLOURS[(self.by_name.len()) % COLOURS.len()];
                    mutation::apply_in(tx, &Mutation::insert(Table::Labels, &id, obj(json!({"name": n.trim(), "colour": colour}))), Origin::Local)?;
                    self.by_name.insert(key, id.clone());
                    self.created.push(n.trim().to_string());
                    id
                }
            };
            if !out.contains(&id) {
                out.push(id);
            }
        }
        Ok(out)
    }
}

/// The event an earlier import of `uid` into `calendar_id` made: Some(Ok(id))
/// if live, Some(Err(id)) if deleted since, None if never imported.
fn mapped(tx: &Transaction, uid: &str, calendar_id: &str) -> AppResult<Option<Result<String, String>>> {
    let id: Option<String> = tx
        .query_row("SELECT event_id FROM ics_uids WHERE uid = ?1 AND calendar_id = ?2", [uid, calendar_id], |r| r.get(0))
        .optional()?;
    let id = id.or_else(|| {
        // Our own export: "<event id>@calm".
        uid.strip_suffix("@calm").map(str::to_string)
    });
    let Some(id) = id else { return Ok(None) };
    let row = mutation::read_any(tx, Table::Events, &id)?;
    Ok(match row {
        Some(r) if r["calendar_id"].as_str() != Some(calendar_id) && !uid.ends_with("@calm") => Some(Err(id)),
        Some(r) if r["calendar_id"].as_str() != Some(calendar_id) => None,
        Some(r) if r["deleted_at"].is_null() => Some(Ok(id)),
        Some(_) => Some(Err(id)),
        None => None,
    })
}

/// Import `text` into the target calendar (one transaction).
pub fn import(conn: &mut Connection, text: &str, target: Target, viewer: Tz) -> AppResult<ImportSummary> {
    let interpreted = interpret(text, viewer)?;
    let tx = conn.transaction()?;
    let (calendar_id, created_calendar) = match &target {
        Target::Existing(id) => {
            if !mutation::exists(&tx, Table::Calendars, id)? {
                return Err(AppError::NotFound(format!("calendar {id}")));
            }
            (id.clone(), false)
        }
        Target::New(name) => (create_calendar(&tx, name)?, true),
    };
    let calendar_name = crate::store::get_calendar(&tx, &calendar_id)?.name;
    let mut summary = ImportSummary {
        calendar_id: calendar_id.clone(), calendar_name, created_calendar,
        skipped: interpreted.skipped.clone(), notes: interpreted.notes.clone(),
        unsupported: interpreted.unsupported.values().sum(),
        unsupported_names: interpreted.unsupported.iter().map(|(k, v)| (k.clone(), *v)).collect(),
        ..Default::default()
    };
    let mut labels = LabelBook::load(&tx)?;

    for s in &interpreted.series {
        // A series Calm can't store (bad rule, end before start …) is skipped
        // before anything of it is written; a database error aborts it all.
        match write_series(&tx, s, &calendar_id, &mut labels) {
            Ok(WriteOutcome::Created) => summary.imported += 1,
            Ok(WriteOutcome::Updated) => summary.updated += 1,
            Ok(WriteOutcome::Unchanged) => summary.unchanged += 1,
            Ok(WriteOutcome::Skipped(reason)) => summary.skipped.push(Skipped { title: s.input.title.clone(), reason }),
            Err(e @ (AppError::Invalid(_) | AppError::NotFound(_))) => {
                summary.skipped.push(Skipped { title: s.input.title.clone(), reason: e.to_string() });
            }
            Err(e) => return Err(e),
        }
    }
    summary.labels_created = labels.created.clone();
    tx.commit()?;
    Ok(summary)
}

enum WriteOutcome {
    Created,
    Updated,
    Unchanged,
    Skipped(String),
}

fn write_series(tx: &Transaction, s: &ImportedSeries, calendar_id: &str, labels: &mut LabelBook) -> AppResult<WriteOutcome> {
    let existing = match mapped(tx, &s.uid, calendar_id)? {
        Some(Err(_)) => return Ok(WriteOutcome::Skipped("it was deleted in Calm since the last import (restore it from the Trash to update it)".into())),
        Some(Ok(id)) => Some(id),
        None => None,
    };
    let id = existing.clone().unwrap_or_else(mutation::new_id);
    let mut input = s.input.clone();
    input.calendar_id = calendar_id.to_string();
    let exdates = input.exdates.clone();
    let mut e: Event = series_edit::prepare_new(&id, input)?; // validates; nothing written yet
    e.label_ids = labels.ids(tx, &s.label_names)?;
    e.exdates = exdates;
    e.exdates.sort();
    e.exdates.dedup();
    let fields = mutation::fields_of(Table::Events, &e)?;
    let mut changed = false;
    match &existing {
        None => {
            mutation::apply_in(tx, &Mutation::insert(Table::Events, &id, fields), Origin::Local)?;
        }
        Some(_) => {
            let version = mutation::read_any(tx, Table::Events, &id)?.and_then(|r| r["version"].as_i64()).unwrap_or(0);
            changed |= mutation::apply_in(tx, &Mutation::update(Table::Events, &id, version, fields), Origin::Local)?.changed;
        }
    }
    tx.execute(
        "INSERT INTO ics_uids (uid, calendar_id, event_id) VALUES (?1, ?2, ?3)
         ON CONFLICT (uid, calendar_id) DO UPDATE SET event_id = excluded.event_id",
        [&s.uid, calendar_id, &id],
    )?;

    // Overrides: make the live ones match the file.
    let rule = occurrence::generator(&e)?;
    let current = mutation::read_rows(tx, Table::EventOverrides, "event_id = ?1 AND deleted_at IS NULL", &[&id])?;
    for o in &s.overrides {
        let detached = !rule.as_ref().is_some_and(|g| event_time::parse_local(&o.recurrence_id).is_ok_and(|x| g.generates(x)));
        let label_ids = match &o.label_names {
            Some(n) => Some(labels.ids(tx, n)?),
            None => None,
        };
        let fields = obj(json!({
            "event_id": id, "recurrence_id": o.recurrence_id, "title": o.title, "description": o.description,
            "location": o.location, "start": o.start, "end": o.end, "calendar_id": null, "all_day": o.all_day,
            "timezone": o.timezone, "label_ids": label_ids, "attendees": o.attendees, "reminders": o.reminders,
            "cancelled": o.cancelled, "detached": detached,
        }));
        match current.iter().find(|r| r["recurrence_id"].as_str() == Some(&o.recurrence_id)) {
            Some(r) => {
                let oid = r["id"].as_str().unwrap_or_default();
                let v = r["version"].as_i64().unwrap_or(0);
                changed |= mutation::apply_in(tx, &Mutation::update(Table::EventOverrides, oid, v, fields), Origin::Local)?.changed;
            }
            None => {
                mutation::apply_in(tx, &Mutation::insert(Table::EventOverrides, &mutation::new_id(), fields), Origin::Local)?;
                changed = true;
            }
        }
    }
    for r in &current {
        let rid = r["recurrence_id"].as_str().unwrap_or_default();
        if !s.overrides.iter().any(|o| o.recurrence_id == rid) {
            let oid = r["id"].as_str().unwrap_or_default();
            mutation::apply_in(tx, &Mutation::delete(Table::EventOverrides, oid, r["version"].as_i64().unwrap_or(0)), Origin::Local)?;
            changed = true;
        }
    }
    Ok(match (existing.is_some(), changed) {
        (false, _) => WriteOutcome::Created,
        (true, true) => WriteOutcome::Updated,
        (true, false) => WriteOutcome::Unchanged,
    })
}
