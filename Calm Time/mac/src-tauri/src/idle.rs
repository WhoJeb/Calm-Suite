//! Idle detection: "you were away 10:12–10:41, what should happen to that time?"
//!
//! macOS keeps a count of seconds since the last keyboard/mouse/trackpad
//! event. We read it with ONE C function from the CoreGraphics framework,
//! `CGEventSourceSecondsSinceLastEventType` — no permission prompt needed,
//! because it only says HOW LONG since input, not what the input was.
//!
//! Rust can call C functions directly ("FFI", foreign function interface): we
//! declare the function's signature in an `extern "C"` block and tell the
//! linker which framework has it. Calling it is `unsafe` because Rust can't
//! check C code; this one only takes two numbers and returns one, so it's safe
//! in practice.
//!
//! The decision logic ([`IdleTracker`]) is plain Rust so it can be tested
//! with made-up numbers. The background thread polls every ~10 s.

use chrono::{DateTime, Duration, Utc};
use serde::{Deserialize, Serialize};

#[cfg(target_os = "macos")]
mod ffi {
    /// `kCGEventSourceStateCombinedSessionState`: input from every source in this login session.
    pub const COMBINED_SESSION_STATE: i32 = 0;
    /// `kCGAnyInputEventType`: any kind of input event.
    pub const ANY_INPUT_EVENT_TYPE: u32 = 0xFFFF_FFFF;

    #[link(name = "CoreGraphics", kind = "framework")]
    unsafe extern "C" {
        pub fn CGEventSourceSecondsSinceLastEventType(source_state: i32, event_type: u32) -> f64;
    }
}

/// Seconds since the last keyboard/mouse input anywhere on the Mac.
#[cfg(target_os = "macos")]
pub fn seconds_since_last_input() -> f64 {
    // SAFETY: a pure query that takes two plain numbers and returns a number.
    unsafe { ffi::CGEventSourceSecondsSinceLastEventType(ffi::COMBINED_SESSION_STATE, ffi::ANY_INPUT_EVENT_TYPE) }
}

/// Other systems: never idle (the feature is Mac-only for now).
#[cfg(not(target_os = "macos"))]
pub fn seconds_since_last_input() -> f64 {
    0.0
}

/// A stretch of time away from the Mac while a timer ran.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Away {
    /// The running entry it happened during.
    pub entry_id: String,
    /// When input stopped (ISO UTC).
    pub from: String,
    /// When input came back (ISO UTC).
    pub to: String,
    pub minutes: i64,
}

/// Remembers when the idle stretch began, and reports it when input resumes.
#[derive(Debug, Default)]
pub struct IdleTracker {
    since: Option<(String, DateTime<Utc>)>,
}

impl IdleTracker {
    /// Feed one poll. `watching` = the running entry (if any) is one we track
    /// idle time for: `(entry id, its start)`. Returns an [`Away`] once, at
    /// the moment input resumes after at least `threshold_minutes` idle.
    pub fn observe(&mut self, now: DateTime<Utc>, idle_seconds: f64, threshold_minutes: i64, watching: Option<(&str, DateTime<Utc>)>) -> Option<Away> {
        let Some((entry_id, started)) = watching else {
            self.since = None; // timer stopped (here or elsewhere): forget it
            return None;
        };
        if threshold_minutes <= 0 {
            self.since = None;
            return None;
        }
        let idle = Duration::milliseconds((idle_seconds * 1000.0) as i64);
        let last_input = now - idle;
        if idle >= Duration::minutes(threshold_minutes) {
            if self.since.as_ref().is_none_or(|(id, _)| id != entry_id) {
                // Idle can't begin before the timer did.
                self.since = Some((entry_id.to_string(), last_input.max(started)));
            }
            return None;
        }
        let (id, from) = self.since.take()?;
        if id != entry_id {
            return None;
        }
        let to = last_input.max(from);
        // Rounded to the nearest minute, as people read clocks.
        let minutes = ((to - from).num_seconds() + 30) / 60;
        if minutes < threshold_minutes {
            return None;
        }
        Some(Away { entry_id: id, from: crate::rules::fmt_ts(from), to: crate::rules::fmt_ts(to), minutes })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rules::parse_ts;

    #[test]
    fn reports_once_when_input_comes_back() {
        let mut t = IdleTracker::default();
        let start = parse_ts("2026-12-11T09:00:00Z").unwrap();
        let w = Some(("e1", start));
        let at = |hm: &str| parse_ts(&format!("2026-12-11T{hm}:00Z")).unwrap();
        // Busy, then idle since 10:12 (seen at 10:20 with 8 minutes idle).
        assert_eq!(t.observe(at("10:00"), 3.0, 5, w), None);
        assert_eq!(t.observe(at("10:20"), 480.0, 5, w), None);
        assert_eq!(t.observe(at("10:40"), 1680.0, 5, w), None);
        // Back at 10:41.
        let away = t.observe(at("10:41"), 1.0, 5, w).unwrap();
        assert_eq!((away.from.as_str(), away.minutes), ("2026-12-11T10:12:00Z", 29));
        assert_eq!(t.observe(at("10:42"), 1.0, 5, w), None, "only once");
    }

    #[test]
    fn short_pauses_and_stopped_timers_are_ignored() {
        let mut t = IdleTracker::default();
        let start = parse_ts("2026-12-11T09:00:00Z").unwrap();
        let at = |hm: &str| parse_ts(&format!("2026-12-11T{hm}:00Z")).unwrap();
        assert_eq!(t.observe(at("10:03"), 120.0, 5, Some(("e1", start))), None);
        assert_eq!(t.observe(at("10:04"), 1.0, 5, Some(("e1", start))), None);
        // Idle long, but the timer is stopped before input returns.
        t.observe(at("11:00"), 900.0, 5, Some(("e1", start)));
        assert_eq!(t.observe(at("11:10"), 1.0, 5, None), None);
    }

    #[test]
    fn idle_never_starts_before_the_timer() {
        let mut t = IdleTracker::default();
        let start = parse_ts("2026-12-11T10:30:00Z").unwrap(); // started by Ada while away
        let at = |hm: &str| parse_ts(&format!("2026-12-11T{hm}:00Z")).unwrap();
        t.observe(at("10:35"), 3000.0, 5, Some(("e1", start)));
        let away = t.observe(at("10:50"), 0.0, 5, Some(("e1", start))).unwrap();
        assert_eq!(away.from, "2026-12-11T10:30:00Z");
    }
}
