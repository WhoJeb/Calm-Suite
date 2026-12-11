//! Recurrence: turns one stored series (plus its exdates and overrides) into
//! the concrete occurrences that fall inside a range, and offers the small
//! rule-text tools the series-edit module needs (UNTIL/COUNT, shifting BYDAY).
//!
//! This module is "pure": no SQLite, no Tauri. Time values and DST policy come
//! from [`crate::event_time`]; read its docs for the rules.
//!
//! **Expansion happens in wall-clock time.** We give the `rrule` crate the
//! series' nominal wall-clock start as if it were UTC (a "floating" time), so
//! every generated value is a nominal local time — exactly what a recurrence id
//! is. Only afterwards is each occurrence resolved to a real instant in the
//! event's zone. That is why an occurrence that falls in a spring-forward gap
//! keeps the id `…T01:30:00` while being shown at 02:30.

use chrono::{Datelike, Duration, NaiveDate, NaiveDateTime, TimeZone, Utc, Weekday};
use chrono_tz::Tz;
use std::collections::{HashMap, HashSet};

use crate::event_time::{self, TimeError, When};

/// Safety cap so a runaway rule (e.g. FREQ=SECONDLY) can never hang the app.
const MAX_OCCURRENCES: u16 = 5000;

#[derive(Debug, thiserror::Error)]
pub enum RecurrenceError {
    #[error(transparent)]
    Time(#[from] TimeError),
    #[error("invalid repeat rule: {0}")]
    BadRule(String),
}

/// The parts of a series that matter for recurrence.
#[derive(Debug, Clone)]
pub struct SeriesInput {
    pub start: String,
    pub end: String,
    pub timezone: Option<String>,
    pub all_day: bool,
    pub rrule: Option<String>,
    pub exdates: Vec<String>,
}

/// The time-related parts of an override ("this event only").
/// `None` means "same as the series".
#[derive(Debug, Clone, Default)]
pub struct OverrideInput {
    pub recurrence_id: String,
    pub start: Option<String>,
    pub end: Option<String>,
    pub all_day: Option<bool>,
    pub timezone: Option<String>,
    pub cancelled: bool,
    /// Drawn even if the rule no longer generates its recurrence id (imports).
    pub detached: bool,
}

/// One concrete occurrence produced by [`expand`].
#[derive(Debug, Clone)]
pub struct Instance {
    /// Nominal original start of this occurrence (None for one-off events).
    pub recurrence_id: Option<String>,
    pub start: When,
    pub end: When,
    /// True when an override changed this occurrence.
    pub overridden: bool,
}

/// The window we want occurrences for: `[from, to)` as wall-clock times in `tz`
/// (normally the viewer's zone). All-day events are compared by date directly.
#[derive(Debug, Clone, Copy)]
pub struct Range {
    pub from: NaiveDateTime,
    pub to: NaiveDateTime,
    pub tz: Tz,
}

// ---------------------------------------------------------------------------
// Rule text
// ---------------------------------------------------------------------------

/// A rule split into its `KEY=VALUE` parts, order kept, keys upper-cased.
#[derive(Debug, Clone, PartialEq)]
pub struct Rule {
    parts: Vec<(String, String)>,
}

impl Rule {
    pub fn parse(text: &str) -> Rule {
        let text = text.trim().trim_start_matches("RRULE:");
        let parts = text
            .split(';')
            .filter_map(|p| {
                let (k, v) = p.split_once('=')?;
                Some((k.trim().to_ascii_uppercase(), v.trim().to_string()))
            })
            .collect();
        Rule { parts }
    }
    pub fn get(&self, key: &str) -> Option<&str> {
        self.parts.iter().find(|(k, _)| k == key).map(|(_, v)| v.as_str())
    }
    pub fn set(&mut self, key: &str, value: String) {
        match self.parts.iter_mut().find(|(k, _)| k == key) {
            Some(p) => p.1 = value,
            None => self.parts.push((key.to_string(), value)),
        }
    }
    pub fn remove(&mut self, key: &str) {
        self.parts.retain(|(k, _)| k != key);
    }
    pub fn text(&self) -> String {
        self.parts.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join(";")
    }
}

/// A floating rrule time: the nominal wall-clock value pretending to be UTC.
fn floating(n: NaiveDateTime) -> chrono::DateTime<rrule::Tz> {
    rrule::Tz::UTC.from_utc_datetime(&n)
}

/// Build an `rrule::RRuleSet` that generates nominal wall-clock starts.
///
/// UNTIL is pulled out and turned into a wall-clock value in the event's zone:
/// a UTC UNTIL (`…Z`) is converted, a floating one is taken as is, and a bare
/// date means "through the end of that day".
fn rule_set(rule: &str, start: NaiveDateTime, tz: Tz) -> Result<rrule::RRuleSet, RecurrenceError> {
    let mut parsed_rule = Rule::parse(rule);
    let until = parsed_rule.get("UNTIL").map(str::to_string);
    parsed_rule.remove("UNTIL");
    let parsed: rrule::RRule<rrule::Unvalidated> = parsed_rule
        .text()
        .parse()
        .map_err(|e: rrule::RRuleError| RecurrenceError::BadRule(e.to_string()))?;
    let parsed = match until {
        None => parsed,
        Some(u) => parsed.until(floating(until_wall(&u, tz)?)),
    };
    parsed.build(floating(start)).map_err(|e| RecurrenceError::BadRule(e.to_string()))
}

fn until_wall(u: &str, tz: Tz) -> Result<NaiveDateTime, RecurrenceError> {
    let bad = || RecurrenceError::BadRule(format!("bad UNTIL '{u}'"));
    if let Some(stripped) = u.strip_suffix('Z') {
        let n = NaiveDateTime::parse_from_str(stripped, "%Y%m%dT%H%M%S").map_err(|_| bad())?;
        return Ok(tz.from_utc_datetime(&n).naive_local());
    }
    if u.len() == 8 {
        let d = NaiveDate::parse_from_str(u, "%Y%m%d").map_err(|_| bad())?;
        return Ok(d.and_hms_opt(23, 59, 59).unwrap());
    }
    NaiveDateTime::parse_from_str(u, "%Y%m%dT%H%M%S").map_err(|_| bad())
}

/// Validate a rule string without expanding it (used before saving).
pub fn validate_rrule(rule: &str, start: &str, timezone: Option<&str>, all_day: bool) -> Result<(), RecurrenceError> {
    let tz = event_time::event_zone(timezone, all_day)?;
    rule_set(rule, event_time::parse_local(start)?, tz).map(|_| ())
}

/// The series' rule plus everything needed to run it.
#[derive(Debug, Clone)]
pub struct Generator {
    rule: String,
    start: NaiveDateTime,
    tz: Tz,
    all_day: bool,
}

impl Generator {
    pub fn new(rule: &str, start: &str, timezone: Option<&str>, all_day: bool) -> Result<Generator, RecurrenceError> {
        let tz = event_time::event_zone(timezone, all_day)?;
        let start = event_time::parse_local(start)?;
        rule_set(rule, start, tz)?; // validate once
        Ok(Generator { rule: rule.to_string(), start, tz, all_day })
    }

    fn set(&self) -> rrule::RRuleSet {
        rule_set(&self.rule, self.start, self.tz).expect("validated in Generator::new")
    }

    fn norm(&self, n: NaiveDateTime) -> NaiveDateTime {
        if self.all_day { n.date().and_time(chrono::NaiveTime::MIN) } else { n }
    }

    /// Nominal starts in `[from, to]` (both inclusive).
    pub fn between(&self, from: NaiveDateTime, to: NaiveDateTime) -> Vec<NaiveDateTime> {
        self.set().after(floating(from)).before(floating(to)).all(MAX_OCCURRENCES)
            .dates.into_iter().map(|d| self.norm(d.naive_utc())).collect()
    }

    /// Does the rule produce exactly this nominal start?
    pub fn generates(&self, x: NaiveDateTime) -> bool {
        self.between(x, x).first() == Some(&x)
    }

    /// The first nominal start on or after `from`.
    pub fn first_on_or_after(&self, from: NaiveDateTime) -> Option<NaiveDateTime> {
        self.set().after(floating(from)).all(1).dates.first().map(|d| self.norm(d.naive_utc()))
    }

    /// How many occurrences the rule generates strictly before `x` (exdates count,
    /// as in RFC 5545's COUNT).
    pub fn count_before(&self, x: NaiveDateTime) -> usize {
        self.set().before(floating(x - Duration::seconds(1))).all(MAX_OCCURRENCES).dates.len()
    }
}

// ---------------------------------------------------------------------------
// Rule rewriting for series edits
// ---------------------------------------------------------------------------

const DAY_CODES: [&str; 7] = ["MO", "TU", "WE", "TH", "FR", "SA", "SU"];

fn day_code(w: Weekday) -> &'static str {
    DAY_CODES[w.num_days_from_monday() as usize]
}

fn days_in_month(d: NaiveDate) -> u32 {
    let (y, m) = if d.month() == 12 { (d.year() + 1, 1) } else { (d.year(), d.month() + 1) };
    (NaiveDate::from_ymd_opt(y, m, 1).unwrap() - Duration::days(1)).day()
}

/// "2TU" → (Some(2), "TU"); "WE" → (None, "WE").
fn split_byday(entry: &str) -> (Option<i32>, String) {
    let idx = entry.find(|c: char| c.is_ascii_alphabetic()).unwrap_or(entry.len());
    let (n, code) = entry.split_at(idx);
    (n.parse().ok(), code.to_ascii_uppercase())
}

/// Ordinal weekday code for a date: the nth (1-4) weekday of its month, or -1
/// ("last") if `prefer_last` and the date is in the month's last seven days.
fn ordinal_for(d: NaiveDate, prefer_last: bool) -> String {
    let nth = (d.day() as i32 - 1) / 7 + 1;
    let last = d.day() + 7 > days_in_month(d);
    let n = if (prefer_last && last) || nth == 5 { -1 } else { nth };
    format!("{n}{}", day_code(d.weekday()))
}

/// Rewrite a rule after its series start moved from `old` to `new` (both
/// nominal). Day-based parts follow the move (fixes "Every Monday" staying on
/// Monday after the series moved to Tuesday) and UNTIL shifts by the same amount.
pub fn shift_rule(rule: &str, old: NaiveDateTime, new: NaiveDateTime, timezone: Option<&str>, all_day: bool) -> Result<String, RecurrenceError> {
    let mut r = Rule::parse(rule);
    let delta = new - old;
    let days = (new.date() - old.date()).num_days();
    if days != 0 {
        if let Some(byday) = r.get("BYDAY").map(str::to_string) {
            let entries: Vec<(Option<i32>, String)> = byday.split(',').map(split_byday).collect();
            let shifted: Vec<String> = if entries.len() == 1 && entries[0].0.is_some() {
                vec![ordinal_for(new.date(), entries[0].0.unwrap_or(0) < 0)]
            } else {
                entries
                    .iter()
                    .map(|(n, code)| {
                        let i = DAY_CODES.iter().position(|c| c == code).unwrap_or(0) as i64;
                        let code = DAY_CODES[(i + days).rem_euclid(7) as usize];
                        n.map(|n| format!("{n}{code}")).unwrap_or_else(|| code.to_string())
                    })
                    .collect()
            };
            r.set("BYDAY", shifted.join(","));
        }
        if let Some(bmd) = r.get("BYMONTHDAY").map(str::to_string) {
            let values: Vec<i64> = bmd.split(',').filter_map(|v| v.trim().parse().ok()).collect();
            let shifted: Vec<String> = if values.len() == 1 {
                let last = new.date().day() == days_in_month(new.date());
                vec![if values[0] < 0 && last { values[0].to_string() } else { new.date().day().to_string() }]
            } else {
                values.iter().map(|v| if *v > 0 { (v + days).clamp(1, 31) } else { *v }).map(|v| v.to_string()).collect()
            };
            r.set("BYMONTHDAY", shifted.join(","));
        }
        if r.get("BYMONTH").is_some_and(|m| !m.contains(',')) {
            r.set("BYMONTH", new.date().month().to_string());
        }
    }
    if let Some(u) = r.get("UNTIL").map(str::to_string) {
        let tz = event_time::event_zone(timezone, all_day)?;
        let shifted = if u.len() == 8 {
            let d = NaiveDate::parse_from_str(&u, "%Y%m%d").map_err(|_| RecurrenceError::BadRule(format!("bad UNTIL '{u}'")))?;
            (d + Duration::days(days)).format("%Y%m%d").to_string()
        } else if u.ends_with('Z') {
            let wall = until_wall(&u, tz)? + delta;
            event_time::resolve(tz, wall).with_timezone(&Utc).format("%Y%m%dT%H%M%SZ").to_string()
        } else {
            (until_wall(&u, tz)? + delta).format("%Y%m%dT%H%M%S").to_string()
        };
        r.set("UNTIL", shifted);
    }
    Ok(r.text())
}

/// Make the parts of a rule that normally come from the series start explicit,
/// using `pattern` (the date the user picked the repeat option on). Used when a
/// new rule is anchored to a different series start.
pub fn explicit_rule(rule: &str, pattern: NaiveDate) -> String {
    let mut r = Rule::parse(rule);
    let has = |r: &Rule, k: &str| r.get(k).is_some();
    match r.get("FREQ").unwrap_or("") {
        "WEEKLY" if !has(&r, "BYDAY") => r.set("BYDAY", day_code(pattern.weekday()).into()),
        "MONTHLY" if !has(&r, "BYDAY") && !has(&r, "BYMONTHDAY") => r.set("BYMONTHDAY", pattern.day().to_string()),
        "YEARLY" if !["BYMONTH", "BYDAY", "BYMONTHDAY", "BYYEARDAY", "BYWEEKNO"].iter().any(|k| has(&r, k)) => {
            r.set("BYMONTH", pattern.month().to_string());
            r.set("BYMONTHDAY", pattern.day().to_string());
        }
        _ => {}
    }
    r.text()
}

/// Replace COUNT/UNTIL so the series stops just before `x` (nominal).
/// `count_before` is how many occurrences come before `x`.
pub fn end_before(rule: &str, x: NaiveDateTime, count_before: usize, all_day: bool) -> String {
    let mut r = Rule::parse(rule);
    if r.get("COUNT").is_some() {
        r.set("COUNT", count_before.to_string());
    } else if all_day {
        r.set("UNTIL", (x.date() - Duration::days(1)).format("%Y%m%d").to_string());
    } else {
        r.set("UNTIL", (x - Duration::seconds(1)).format("%Y%m%dT%H%M%S").to_string());
    }
    r.text()
}

/// The rule for the part of a series from `x` on (COUNT reduced by what came before).
pub fn rest_from(rule: &str, count_before: usize) -> String {
    let mut r = Rule::parse(rule);
    if let Some(n) = r.get("COUNT").and_then(|c| c.parse::<usize>().ok()) {
        r.set("COUNT", n.saturating_sub(count_before).max(1).to_string());
    }
    r.text()
}

// ---------------------------------------------------------------------------
// Expansion
// ---------------------------------------------------------------------------

/// Expand one series into its occurrences that overlap `range`.
///
/// 1. Work out the wall-clock duration from start/end.
/// 2. No rule: a single occurrence, ending exactly at the stored end.
/// 3. Otherwise generate nominal starts in a widened window, drop exdates and
///    overridden ones, resolve each start and end in the event's zone,
/// 4. then add overrides at their (possibly moved) times. An override whose
///    recurrence id the rule no longer generates is an orphan and is not drawn
///    unless it is `detached`.
pub fn expand(series: &SeriesInput, overrides: &[OverrideInput], range: &Range) -> Result<Vec<Instance>, RecurrenceError> {
    let all_day = series.all_day;
    let tz = event_time::event_zone(series.timezone.as_deref(), all_day)?;
    let start_n = event_time::parse_local(&series.start)?;
    let end_n = event_time::parse_local(&series.end)?;
    let duration = if all_day {
        event_time::wall_duration(start_n, end_n).max(Duration::days(1))
    } else {
        event_time::wall_duration(start_n, end_n)
    };
    let span = |s: NaiveDateTime| event_time::span(s, s + duration, all_day, tz);

    let Some(rule) = series.rrule.as_deref().filter(|r| !r.trim().is_empty()) else {
        let (s, e) = span(start_n);
        return Ok(if overlaps(s, e, range) {
            vec![Instance { recurrence_id: None, start: s, end: e, overridden: false }]
        } else {
            vec![]
        });
    };

    let exdates: HashSet<String> = series
        .exdates
        .iter()
        .filter_map(|x| event_time::canonical(x, all_day).ok())
        .collect();
    let mut by_id: HashMap<String, &OverrideInput> = HashMap::new();
    for o in overrides {
        by_id.insert(event_time::canonical(&o.recurrence_id, all_day)?, o);
    }

    // Window in the event's wall-clock, widened backwards by the duration (an
    // occurrence that started earlier may still be running) and by a day each
    // side for zone offsets; `overlaps` does the exact check afterwards.
    let (win_from, win_to) = if all_day {
        (range.from - duration - Duration::days(1), range.to + Duration::days(1))
    } else {
        let wall = |n| event_time::resolve(range.tz, n).with_timezone(&tz).naive_local();
        (wall(range.from) - duration - Duration::days(1), wall(range.to) + Duration::days(1))
    };

    let generator = Generator::new(rule, &series.start, series.timezone.as_deref(), all_day)?;
    let starts = generator.between(win_from, win_to);
    let generated: HashSet<String> = starts.iter().map(|n| event_time::format_naive(*n, all_day)).collect();

    let mut out = Vec::new();
    for local in starts {
        let (s, e) = span(local);
        let id = s.local_string();
        if exdates.contains(&id) || by_id.contains_key(&id) {
            continue;
        }
        if overlaps(s, e, range) {
            out.push(Instance { recurrence_id: Some(id), start: s, end: e, overridden: false });
        }
    }

    for (id, o) in by_id {
        if o.cancelled || exdates.contains(&id) {
            continue;
        }
        let id_n = event_time::parse_local(&id)?;
        let in_window = id_n >= win_from && id_n <= win_to;
        let belongs = if in_window { generated.contains(&id) } else { generator.generates(id_n) };
        if !belongs && !o.detached {
            continue; // orphan: the rule no longer produces this occurrence
        }
        let o_all_day = o.all_day.unwrap_or(all_day);
        let o_tz = match (&o.timezone, o_all_day) {
            (_, true) => Tz::UTC,
            (Some(z), false) => event_time::parse_zone(z)?,
            (None, false) => tz,
        };
        let s_n = match &o.start { Some(s) => event_time::parse_local(s)?, None => id_n };
        let e_n = match &o.end { Some(e) => event_time::parse_local(e)?, None => s_n + duration };
        let (s, e) = event_time::span(s_n, e_n, o_all_day, o_tz);
        if overlaps(s, e, range) {
            out.push(Instance { recurrence_id: Some(id), start: s, end: e, overridden: true });
        }
    }

    out.sort_by_key(|i| i.start.sort_key());
    Ok(out)
}

/// Does the occurrence `[s, e)` touch the range `[from, to)`?
/// Zero-length events count if they start inside the range.
fn overlaps(s: When, e: When, range: &Range) -> bool {
    match (s, e) {
        (When::Date(sd), When::Date(ed)) => {
            let from = range.from.date();
            let to = if range.to.time() == chrono::NaiveTime::MIN { range.to.date() } else { range.to.date() + Duration::days(1) };
            let ed = ed.max(sd + Duration::days(1)); // an all-day event lasts at least one day
            sd < to && ed > from
        }
        (When::Moment { at: sm, .. }, When::Moment { at: em, .. }) => {
            let from = event_time::resolve(range.tz, range.from).with_timezone(&Utc);
            let to = event_time::resolve(range.tz, range.to).with_timezone(&Utc);
            let (sm, em) = (sm.with_timezone(&Utc), em.with_timezone(&Utc));
            sm < to && (em > from || (sm >= from && sm == em))
        }
        _ => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn n(s: &str) -> NaiveDateTime {
        event_time::parse_local(s).unwrap()
    }

    fn range(from: &str, to: &str, tz: &str) -> Range {
        Range { from: n(from), to: n(to), tz: event_time::parse_zone(tz).unwrap() }
    }

    fn timed(start: &str, end: &str, rrule: Option<&str>) -> SeriesInput {
        SeriesInput {
            start: start.into(), end: end.into(), timezone: Some("Europe/London".into()),
            all_day: false, rrule: rrule.map(Into::into), exdates: vec![],
        }
    }

    #[test]
    fn single_event_in_range() {
        let got = expand(&timed("2027-01-05T10:00:00", "2027-01-05T11:00:00", None), &[], &range("2027-01-01", "2027-02-01", "Europe/London")).unwrap();
        assert_eq!(got.len(), 1);
        assert_eq!(got[0].start.local_string(), "2027-01-05T10:00:00");
    }

    #[test]
    fn viewer_in_other_zone_sees_converted_time() {
        let got = expand(&timed("2027-01-05T10:00:00", "2027-01-05T11:00:00", None), &[], &range("2027-01-01", "2027-02-01", "America/New_York")).unwrap();
        assert_eq!(got[0].start.in_zone_string(Tz::America__New_York), "2027-01-05T05:00:00");
    }

    #[test]
    fn overnight_one_off_across_dst_ends_at_stored_end() {
        let got = expand(&timed("2027-03-27T22:00:00", "2027-03-28T06:00:00", None), &[], &range("2027-03-27", "2027-03-29", "Europe/London")).unwrap();
        assert_eq!(got[0].end.local_string(), "2027-03-28T06:00:00");
        assert_eq!(got[0].end.vector_string(), "2027-03-28T06:00:00+01:00");
    }

    #[test]
    fn gap_occurrence_keeps_nominal_id() {
        let got = expand(&timed("2027-03-27T01:30:00", "2027-03-27T02:00:00", Some("FREQ=DAILY;COUNT=2")), &[], &range("2027-03-27", "2027-03-29", "Europe/London")).unwrap();
        assert_eq!(got[1].recurrence_id.as_deref(), Some("2027-03-28T01:30:00"));
        assert_eq!(got[1].start.vector_string(), "2027-03-28T02:30:00+01:00");
    }

    #[test]
    fn rejects_garbage_rule() {
        assert!(validate_rrule("FREQ=NOPE", "2027-01-01T09:00", Some("UTC"), false).is_err());
    }

    #[test]
    fn shifting_moves_byday_and_until() {
        let r = shift_rule("FREQ=WEEKLY;BYDAY=MO,WE;UNTIL=20270301", n("2027-01-04T10:00"), n("2027-01-05T10:00"), Some("UTC"), false).unwrap();
        assert_eq!(r, "FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20270302");
        let r = shift_rule("FREQ=MONTHLY;BYDAY=2TU", n("2027-01-12T10:00"), n("2027-01-13T10:00"), Some("UTC"), false).unwrap();
        assert_eq!(r, "FREQ=MONTHLY;BYDAY=2WE");
        let r = shift_rule("FREQ=MONTHLY;BYDAY=-1FR", n("2027-01-29T10:00"), n("2027-01-28T10:00"), Some("UTC"), false).unwrap();
        assert_eq!(r, "FREQ=MONTHLY;BYDAY=-1TH");
    }

    #[test]
    fn split_helpers() {
        assert_eq!(end_before("FREQ=DAILY", n("2027-01-10T09:00"), 6, false), "FREQ=DAILY;UNTIL=20270110T085959");
        assert_eq!(end_before("FREQ=DAILY;COUNT=10", n("2027-01-10T09:00"), 6, false), "FREQ=DAILY;COUNT=6");
        assert_eq!(rest_from("FREQ=DAILY;COUNT=10", 6), "FREQ=DAILY;COUNT=4");
        let g = Generator::new("FREQ=DAILY", "2027-01-04T09:00:00", Some("UTC"), false).unwrap();
        assert_eq!(g.count_before(n("2027-01-10T09:00")), 6);
    }
}
