//! The time rules R1–R7 (spec §3), as plain functions with no database.
//!
//! The server has the same rules in Python (`calm-server/app/time/rules.py`).
//! Both sides are checked against the SAME cases in
//! `Calm Time/shared/test-vectors/timer.json` (see `tests/timer_vectors.rs`),
//! so a Mac that was offline and the server always agree on the outcome.
//!
//! - R1 one running timer  → [`resolve_running`] (the chain rule)
//! - R2 stop not before start → [`check_stop`]
//! - R3 effective rate      → [`effective_rate`]
//! - R4 earnings            → [`earnings_cents`]
//! - R5 day of an entry     → [`entry_day`], weeks → [`week_start`]
//! - R6 report rounding     → [`round_seconds`]
//! - R7 overlaps            → [`overlaps`]

use std::collections::HashMap;

use chrono::{DateTime, Datelike, Duration, NaiveDate, NaiveDateTime, SecondsFormat, Utc};
use chrono_tz::Tz;

use crate::error::{AppError, AppResult};

// ---------------------------------------------------------------------------
// Timestamps
// ---------------------------------------------------------------------------

/// Parse an ISO 8601 timestamp. Accepts `Z` or an offset (`+10:00`) and any
/// number of fraction digits; a timestamp with no zone at all is read as UTC
/// (some databases drop the zone when storing).
pub fn parse_ts(s: &str) -> AppResult<DateTime<Utc>> {
    if let Ok(t) = DateTime::parse_from_rfc3339(s) {
        return Ok(t.with_timezone(&Utc));
    }
    for fmt in ["%Y-%m-%dT%H:%M:%S%.f", "%Y-%m-%d %H:%M:%S%.f", "%Y-%m-%d %H:%M:%S%.f%:z"] {
        if let Ok(t) = NaiveDateTime::parse_from_str(s, fmt) {
            return Ok(t.and_utc());
        }
    }
    if let Ok(t) = DateTime::parse_from_str(s, "%Y-%m-%d %H:%M:%S%.f%:z") {
        return Ok(t.with_timezone(&Utc));
    }
    Err(AppError::Invalid(format!("'{s}' is not an ISO 8601 time")))
}

/// The one way entry times are written: whole seconds, UTC, with `Z`.
pub fn fmt_ts(t: DateTime<Utc>) -> String {
    t.to_rfc3339_opts(SecondsFormat::Secs, true)
}

pub fn parse_zone(tz: &str) -> AppResult<Tz> {
    tz.parse::<Tz>().map_err(|_| AppError::Invalid(format!("'{tz}' is not a known time zone")))
}

// ---------------------------------------------------------------------------
// R1 One running timer
// ---------------------------------------------------------------------------

/// A live (not deleted) entry that R1 looks at: one that is running, or one
/// that R1 itself stopped earlier (`stopped_by = "conflict"`).
#[derive(Debug, Clone, PartialEq)]
pub struct Running {
    pub id: String,
    pub start_at: DateTime<Utc>,
    /// None = running; Some = a conflict stop from an earlier R1 run.
    pub stop_at: Option<DateTime<Utc>>,
}

/// Is this live entry part of the R1 chain? Running entries are, and so are
/// entries R1 stopped (`stopped_by = "conflict"`): those stops are provisional.
/// Once a person sets a stop time by hand it says "user" (or "idle") and is final.
pub fn in_chain(stop_at: Option<&str>, stopped_by: Option<&str>) -> bool {
    stop_at.is_none() || stopped_by == Some("conflict")
}

/// The `stopped_by` to write whenever a person sets or edits `stop_at` by
/// hand (editor, Stop button, undoing a conflict stop). Writing it in the
/// same change takes the entry out of the chain, so R1 can't pull it back.
pub const HAND_STOP: &str = "user";

/// R1 (the "chain" rule): which entries must stop, and when.
///
/// The chain is every live running entry plus every live entry R1 stopped
/// before (`stopped_by = "conflict"`), sorted by (start_at, id) and cut after
/// the last RUNNING one. Every entry in the chain except the last stops at the
/// start of the next one, with `stopped_by = "conflict"`. A conflict stop only
/// ever moves earlier, never later. Entries the user (or idle) stopped are not
/// in the chain, so they are never touched.
///
/// Why the conflict-stopped ones are included: with three timers arriving in
/// separate syncs (10:00, then 09:00, then 09:30), the 09:00 one was first
/// stopped at 10:00; when 09:30 arrives it must move back to 09:30. So the
/// end state depends only on WHICH entries exist, never on arrival order.
pub fn resolve_running(chain: &[Running]) -> Vec<(String, DateTime<Utc>)> {
    let mut sorted: Vec<&Running> = chain.iter().collect();
    sorted.sort_by(|a, b| (a.start_at, &a.id).cmp(&(b.start_at, &b.id)));
    let Some(last_running) = sorted.iter().rposition(|r| r.stop_at.is_none()) else {
        return Vec::new(); // nothing runs: nothing to resolve
    };
    sorted.truncate(last_running + 1);
    sorted
        .windows(2)
        .filter(|w| w[0].stop_at.is_none_or(|old| w[1].start_at < old))
        .map(|w| (w[0].id.clone(), w[1].start_at))
        .collect()
}

// ---------------------------------------------------------------------------
// R2 Stop time
// ---------------------------------------------------------------------------

/// R2: a stop time earlier than the start is rejected (equal is allowed:
/// R1 can make zero-length entries when two timers started at the same second).
pub fn check_stop(start_at: &str, stop_at: Option<&str>) -> AppResult<()> {
    let start = parse_ts(start_at)?;
    if let Some(stop) = stop_at {
        if parse_ts(stop)? < start {
            return Err(AppError::Invalid("the stop time is before the start time".into()));
        }
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// R3 Rate, R4 Earnings
// ---------------------------------------------------------------------------

/// The parts of a project that matter for its rate.
#[derive(Debug, Clone, Copy)]
pub struct ProjectRate<'a> {
    pub fee_type: &'a str,
    pub rate_cents: Option<i64>,
}

/// R3: the effective hourly rate (cents) of an entry.
///
/// Task rate → project rate (hourly projects only) → client rate → default.
/// The first one that is set wins. A fixed-fee project has NO per-entry rate
/// (`None`): its money comes from the fee, not from hours.
pub fn effective_rate(task_rate: Option<i64>, project: Option<ProjectRate>, client_rate: Option<i64>, default_rate: i64) -> Option<i64> {
    if project.is_some_and(|p| p.fee_type == "fixed") {
        return None;
    }
    task_rate
        .or(project.and_then(|p| p.rate_cents))
        .or(client_rate)
        .or(Some(default_rate))
}

/// R4: billable ? round(seconds × rate / 3600) : 0, in cents, half rounds up.
pub fn earnings_cents(duration_seconds: i64, billable: bool, rate_cents: Option<i64>) -> i64 {
    match (billable, rate_cents) {
        (true, Some(rate)) if duration_seconds > 0 && rate > 0 => {
            // Integer maths, no floats: (2·s·r + 3600) / 7200 is s·r/3600 rounded half up.
            (2 * duration_seconds * rate + 3600) / 7200
        }
        _ => 0,
    }
}

/// Length of an entry in whole seconds; a running entry runs until `now`.
pub fn duration_seconds(start_at: &str, stop_at: Option<&str>, now: DateTime<Utc>) -> AppResult<i64> {
    let start = parse_ts(start_at)?;
    let end = match stop_at {
        Some(s) => parse_ts(s)?,
        None => now,
    };
    Ok((end - start).num_seconds().max(0))
}

// ---------------------------------------------------------------------------
// R5 Days and weeks
// ---------------------------------------------------------------------------

/// R5: the day an entry belongs to = the local date of its start, in the
/// time zone it was tracked in (not the zone you're viewing from).
pub fn entry_day(start_at: &str, timezone: &str) -> AppResult<NaiveDate> {
    let start = parse_ts(start_at)?;
    let tz = parse_zone(timezone).unwrap_or(Tz::UTC);
    Ok(start.with_timezone(&tz).date_naive())
}

/// The first day of the week containing `date`. `week_start` is 1 = Monday …
/// 7 = Sunday (0 is also read as Sunday).
pub fn week_start(date: NaiveDate, week_start: u32) -> NaiveDate {
    let first = if week_start == 0 { 7 } else { week_start.min(7) };
    let today = date.weekday().number_from_monday(); // 1..=7
    let back = (today + 7 - first) % 7;
    date - Duration::days(back as i64)
}

// ---------------------------------------------------------------------------
// R6 Rounding (reports only)
// ---------------------------------------------------------------------------

/// R6: round one duration to the nearest multiple of `rounding_minutes`
/// (half up). 0 = off. Applied per entry, before summing; never stored.
pub fn round_seconds(seconds: i64, rounding_minutes: i64) -> i64 {
    if rounding_minutes <= 0 {
        return seconds;
    }
    let step = rounding_minutes * 60;
    (seconds + step / 2) / step * step
}

// ---------------------------------------------------------------------------
// R7 Overlaps
// ---------------------------------------------------------------------------

/// R7: for each entry, the ids of the other entries whose time overlaps it.
/// Touching (one stops exactly when the next starts) is not an overlap.
/// Input: (id, start, end) with `end` = now for a running entry.
pub fn overlaps(spans: &[(String, DateTime<Utc>, DateTime<Utc>)]) -> HashMap<String, Vec<String>> {
    let mut sorted: Vec<&(String, DateTime<Utc>, DateTime<Utc>)> = spans.iter().filter(|s| s.2 > s.1).collect();
    sorted.sort_by_key(|s| s.1);
    let mut out: HashMap<String, Vec<String>> = HashMap::new();
    for (i, a) in sorted.iter().enumerate() {
        for b in &sorted[i + 1..] {
            if b.1 >= a.2 {
                break; // sorted by start: nothing later can overlap `a`
            }
            out.entry(a.0.clone()).or_default().push(b.0.clone());
            out.entry(b.0.clone()).or_default().push(a.0.clone());
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn t(s: &str) -> DateTime<Utc> {
        parse_ts(s).unwrap()
    }

    #[test]
    fn parses_the_shapes_servers_send() {
        let want = t("2026-12-11T09:00:00Z");
        assert_eq!(t("2026-12-11T09:00:00.000Z"), want);
        assert_eq!(t("2026-12-11T09:00:00+00:00"), want);
        assert_eq!(t("2026-12-11T20:00:00+11:00"), want);
        assert_eq!(t("2026-12-11T09:00:00"), want);
        assert_eq!(t("2026-12-11 09:00:00.123456"), want + Duration::microseconds(123456));
        assert_eq!(fmt_ts(want), "2026-12-11T09:00:00Z");
    }

    #[test]
    fn r1_chain_never_moves_a_conflict_stop_later_and_ignores_user_stops() {
        let r = |id: &str, start: &str, stop: Option<&str>| Running { id: id.into(), start_at: t(start), stop_at: stop.map(t) };
        // An old conflict stop at 09:30; a new timer at 12:00 must not stretch it to 12:00.
        let out = resolve_running(&[r("a", "2026-12-11T09:00:00Z", Some("2026-12-11T09:30:00Z")), r("b", "2026-12-11T12:00:00Z", None)]);
        assert!(out.is_empty());
        // Nothing running: nothing to do.
        assert!(resolve_running(&[r("a", "2026-12-11T09:00:00Z", Some("2026-12-11T09:30:00Z"))]).is_empty());
        // A conflict-stopped entry that starts after the last running one is cut off the chain.
        let out = resolve_running(&[r("a", "2026-12-11T09:00:00Z", None), r("z", "2026-12-11T11:00:00Z", Some("2026-12-11T11:30:00Z"))]);
        assert!(out.is_empty());
    }

    #[test]
    fn a_hand_set_stop_leaves_the_chain() {
        assert!(in_chain(None, None), "running");
        assert!(in_chain(Some("2026-12-11T09:30:00Z"), Some("conflict")), "provisional R1 stop");
        assert!(!in_chain(Some("2026-12-11T09:30:00Z"), Some(HAND_STOP)), "edited by hand: final");
        assert!(!in_chain(Some("2026-12-11T09:30:00Z"), Some("idle")));
        assert!(!in_chain(Some("2026-12-11T09:30:00Z"), None));
        // A conflict-stopped 09:00 entry that the user extends to 11:00 by hand,
        // with a timer running from 10:00: once marked "user" it is not in the
        // chain, so R1 leaves the 11:00 stop alone.
        let a = (Some("2026-12-11T11:00:00Z"), Some(HAND_STOP));
        let chain: Vec<Running> = [("a", "2026-12-11T09:00:00Z", a), ("b", "2026-12-11T10:00:00Z", (None, None))]
            .into_iter()
            .filter(|(_, _, (stop, by))| in_chain(*stop, *by))
            .map(|(id, start, (stop, _))| Running { id: id.into(), start_at: t(start), stop_at: stop.map(t) })
            .collect();
        assert!(resolve_running(&chain).is_empty());
        // Had it still said "conflict", R1 would pull it back to 10:00.
        let chain = vec![
            Running { id: "a".into(), start_at: t("2026-12-11T09:00:00Z"), stop_at: Some(t("2026-12-11T11:00:00Z")) },
            Running { id: "b".into(), start_at: t("2026-12-11T10:00:00Z"), stop_at: None },
        ];
        assert_eq!(resolve_running(&chain), vec![("a".to_string(), t("2026-12-11T10:00:00Z"))]);
    }

    #[test]
    fn stop_before_start_is_rejected() {
        assert!(check_stop("2026-12-11T09:00:00Z", Some("2026-12-11T08:59:59Z")).is_err());
        assert!(check_stop("2026-12-11T09:00:00Z", Some("2026-12-11T09:00:00Z")).is_ok());
        assert!(check_stop("2026-12-11T09:00:00Z", None).is_ok());
    }

    #[test]
    fn overlaps_are_symmetric_and_touching_is_fine() {
        let s = |id: &str, a: &str, b: &str| (id.to_string(), t(a), t(b));
        let o = overlaps(&[
            s("a", "2026-12-11T09:00:00Z", "2026-12-11T10:00:00Z"),
            s("b", "2026-12-11T09:30:00Z", "2026-12-11T11:00:00Z"),
            s("c", "2026-12-11T11:00:00Z", "2026-12-11T12:00:00Z"),
        ]);
        assert_eq!(o.get("a"), Some(&vec!["b".to_string()]));
        assert_eq!(o.get("b"), Some(&vec!["a".to_string()]));
        assert_eq!(o.get("c"), None);
    }
}
