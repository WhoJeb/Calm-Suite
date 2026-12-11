//! Event time: how a calendar time is stored, parsed, formatted and pinned to
//! a real instant. Every other module goes through here instead of repeating
//! format strings or DST rules.
//!
//! The stored value (shared with the server and Android):
//! - **Timed** events store a local *wall-clock* time `"YYYY-MM-DDTHH:MM:SS"`
//!   plus an IANA zone (`"Europe/London"`).
//! - **All-day** events store dates only, `"YYYY-MM-DD"`, with an *exclusive*
//!   end date (a one-day event on the 4th is `start 04, end 05`). They float:
//!   no zone, same date everywhere.
//!
//! Policies (also written in the notes of `shared/test-vectors/recurrence.json`):
//! - **Durations are wall-clock.** An event stored 22:00 → 06:00 ends at 06:00
//!   local, even if the clocks change overnight. A one-off event always shows
//!   exactly its stored end.
//! - **Occurrence end** = occurrence start (wall-clock) + wall-clock duration,
//!   then resolved in the zone.
//! - **Spring-forward gap** (a wall-clock time that does not exist): the time
//!   is read with the UTC offset in force *before* the gap, so 01:30 on the
//!   morning the UK springs forward shows at 02:30 BST. The occurrence keeps
//!   its *nominal* wall-clock time (01:30) as its recurrence id.
//!   If an occurrence's *start* falls in a gap, the whole occurrence moves
//!   with it: its end is the shifted start + the wall-clock duration (so a
//!   01:30–02:00 meeting shows 02:30–03:00, not 02:30–02:00).
//! - **Fall-back overlap** (a wall-clock time that happens twice): the earlier
//!   instant wins.
//! - **Recurrence id** = the occurrence's nominal start, in the same format as
//!   the series start (date for all-day, wall-clock for timed).

use chrono::{DateTime, Duration, LocalResult, NaiveDate, NaiveDateTime, NaiveTime, Offset, TimeZone};
use chrono_tz::Tz;

/// Stored format of a timed (wall-clock) value.
pub const WALL_FORMAT: &str = "%Y-%m-%dT%H:%M:%S";
/// Stored format of an all-day value.
pub const DATE_FORMAT: &str = "%Y-%m-%d";

#[derive(Debug, Clone, PartialEq, thiserror::Error)]
pub enum TimeError {
    #[error("invalid date/time '{0}'")]
    BadDateTime(String),
    #[error("unknown time zone '{0}'")]
    BadTimeZone(String),
}

// ---------------------------------------------------------------------------
// Parsing and formatting
// ---------------------------------------------------------------------------

/// Accepts "2027-03-22", "2027-03-22T09:00" or "2027-03-22T09:00:00".
/// A bare date means midnight.
pub fn parse_local(s: &str) -> Result<NaiveDateTime, TimeError> {
    let s = s.trim();
    if let Ok(d) = NaiveDate::parse_from_str(s, DATE_FORMAT) {
        return Ok(d.and_time(NaiveTime::MIN));
    }
    for fmt in [WALL_FORMAT, "%Y-%m-%dT%H:%M"] {
        if let Ok(dt) = NaiveDateTime::parse_from_str(s, fmt) {
            return Ok(dt);
        }
    }
    Err(TimeError::BadDateTime(s.to_string()))
}

pub fn parse_date(s: &str) -> Result<NaiveDate, TimeError> {
    NaiveDate::parse_from_str(s.trim(), DATE_FORMAT).map_err(|_| TimeError::BadDateTime(s.to_string()))
}

pub fn parse_zone(s: &str) -> Result<Tz, TimeError> {
    s.trim().parse::<Tz>().map_err(|_| TimeError::BadTimeZone(s.to_string()))
}

pub fn format_wall(n: NaiveDateTime) -> String {
    n.format(WALL_FORMAT).to_string()
}

pub fn format_date(d: NaiveDate) -> String {
    d.format(DATE_FORMAT).to_string()
}

/// The stored string for a value: a date for all-day events, wall-clock otherwise.
pub fn format_naive(n: NaiveDateTime, all_day: bool) -> String {
    if all_day { format_date(n.date()) } else { format_wall(n) }
}

/// Parse any accepted input and return the canonical stored string.
pub fn canonical(s: &str, all_day: bool) -> Result<String, TimeError> {
    Ok(format_naive(parse_local(s)?, all_day))
}

/// The zone an event's times are read in. All-day events float; we do their
/// date maths in UTC, where every day is 24 h.
pub fn event_zone(timezone: Option<&str>, all_day: bool) -> Result<Tz, TimeError> {
    if all_day { Ok(Tz::UTC) } else { parse_zone(timezone.unwrap_or("UTC")) }
}

// ---------------------------------------------------------------------------
// Durations and ends
// ---------------------------------------------------------------------------

/// Wall-clock duration from start to end (never negative).
pub fn wall_duration(start: NaiveDateTime, end: NaiveDateTime) -> Duration {
    (end - start).max(Duration::zero())
}

/// All-day ends are exclusive and at least one day after the start.
pub fn exclusive_all_day_end(start: NaiveDate, end: NaiveDate) -> NaiveDate {
    end.max(start + Duration::days(1))
}

// ---------------------------------------------------------------------------
// Resolving wall-clock times to instants
// ---------------------------------------------------------------------------

/// Pin a wall-clock time to a real instant in `tz` (see the module docs for
/// the gap and overlap policy).
pub fn resolve(tz: Tz, wall: NaiveDateTime) -> DateTime<Tz> {
    match tz.from_local_datetime(&wall) {
        LocalResult::Single(dt) => dt,
        LocalResult::Ambiguous(a, b) => a.min(b),
        LocalResult::None => {
            // In a gap: use the offset in force just before it (a day earlier is
            // safely before any transition), as RFC 5545 prescribes.
            let before = tz.offset_from_utc_datetime(&(wall - Duration::days(1))).fix();
            let utc = wall - Duration::seconds(before.local_minus_utc() as i64);
            tz.from_utc_datetime(&utc)
        }
    }
}

/// Start and end of one occurrence from their nominal wall-clock values,
/// applying the gap/overlap policy. The end is never before the start.
pub fn span(start: NaiveDateTime, end: NaiveDateTime, all_day: bool, tz: Tz) -> (When, When) {
    if all_day {
        return (When::Date(start.date()), When::Date(exclusive_all_day_end(start.date(), end.date())));
    }
    let s_at = resolve(tz, start);
    let e_at = if s_at.naive_local() != start {
        s_at + wall_duration(start, end) // start was shifted by a gap: keep the length
    } else {
        resolve(tz, end).max(s_at)
    };
    (When::Moment { wall: start, at: s_at }, When::Moment { wall: end.max(start), at: e_at })
}

/// One end of an occurrence: a date (all-day) or a moment that remembers both
/// its nominal wall-clock time and the instant it resolved to.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum When {
    Date(NaiveDate),
    Moment { wall: NaiveDateTime, at: DateTime<Tz> },
}

impl When {
    /// Build from a nominal wall-clock value (dates use only the date part).
    pub fn new(wall: NaiveDateTime, all_day: bool, tz: Tz) -> When {
        if all_day { When::Date(wall.date()) } else { When::Moment { wall, at: resolve(tz, wall) } }
    }

    pub fn is_date(&self) -> bool {
        matches!(self, When::Date(_))
    }

    /// The nominal wall-clock / date value, as naive time (dates at midnight).
    pub fn naive(&self) -> NaiveDateTime {
        match self {
            When::Date(d) => d.and_time(NaiveTime::MIN),
            When::Moment { wall, .. } => *wall,
        }
    }

    /// Nominal stored string in the event's own zone, e.g. "2027-03-28T01:30:00".
    pub fn local_string(&self) -> String {
        match self {
            When::Date(d) => format_date(*d),
            When::Moment { wall, .. } => format_wall(*wall),
        }
    }

    /// RFC 3339 with offset for moments ("2027-03-29T09:00:00+01:00"), plain date for dates.
    /// This is the format of the shared test vectors' `expected` lists.
    pub fn vector_string(&self) -> String {
        match self {
            When::Date(d) => format_date(*d),
            When::Moment { at, .. } => at.format("%Y-%m-%dT%H:%M:%S%:z").to_string(),
        }
    }

    /// Wall-clock string in another (viewer's) zone; dates are unchanged.
    pub fn in_zone_string(&self, viewer: Tz) -> String {
        match self {
            When::Date(d) => format_date(*d),
            When::Moment { at, .. } => format_wall(at.with_timezone(&viewer).naive_local()),
        }
    }

    /// A key that orders occurrences by real time (dates at UTC midnight).
    pub fn sort_key(&self) -> NaiveDateTime {
        match self {
            When::Date(d) => d.and_time(NaiveTime::MIN),
            When::Moment { at, .. } => at.naive_utc(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn n(s: &str) -> NaiveDateTime {
        parse_local(s).unwrap()
    }

    #[test]
    fn gap_uses_offset_before_the_change() {
        let at = resolve(Tz::Europe__London, n("2027-03-28T01:30"));
        assert_eq!(at.format("%H:%M%:z").to_string(), "02:30+01:00");
    }

    #[test]
    fn overlap_takes_the_earlier_instant() {
        let at = resolve(Tz::Europe__London, n("2027-10-31T01:30"));
        assert_eq!(at.format("%H:%M%:z").to_string(), "01:30+01:00");
    }

    #[test]
    fn occurrence_starting_in_a_gap_keeps_its_length() {
        let (s, e) = span(n("2027-03-28T01:30"), n("2027-03-28T02:00"), false, Tz::Europe__London);
        assert_eq!((s.vector_string(), e.vector_string()), ("2027-03-28T02:30:00+01:00".into(), "2027-03-28T03:00:00+01:00".into()));
        assert_eq!(e.local_string(), "2027-03-28T02:00:00", "the nominal end is kept for editing");
    }

    #[test]
    fn canonical_forms() {
        assert_eq!(canonical("2027-01-04T10:00", false).unwrap(), "2027-01-04T10:00:00");
        assert_eq!(canonical("2027-01-04T10:00", true).unwrap(), "2027-01-04");
        assert!(canonical("tomorrow", false).is_err());
        assert!(parse_zone("Mars/Olympus").is_err());
    }

    #[test]
    fn moment_keeps_nominal_wall_time() {
        let w = When::new(n("2027-03-28T01:30"), false, Tz::Europe__London);
        assert_eq!(w.local_string(), "2027-03-28T01:30:00");
        assert_eq!(w.vector_string(), "2027-03-28T02:30:00+01:00");
    }
}
