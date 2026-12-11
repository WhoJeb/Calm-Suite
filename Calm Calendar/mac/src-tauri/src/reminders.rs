//! Reminders: when each reminder fires, and a scheduler that fires them as
//! macOS notifications (through a [`Notifier`], so tests can collect them).
//!
//! **What fires when.** A reminder is stored as "minutes before start" (see
//! `sync/wire.rs` for the wire forms):
//! - timed events: `{minutes_before: m}` fires `m` minutes before the
//!   occurrence's real start instant (DST-correct: the start is resolved in the
//!   event's own zone by `event_time`).
//! - all-day events: `{days_before: d, at: "HH:MM"}` is `d * 1440 - (HH*60+MM)`
//!   minutes before midnight of the start date. All-day events float, so the
//!   fire time is a wall-clock time in the VIEWER's zone (this Mac's zone now):
//!   "1 day before at 09:00" fires at 09:00 local the day before, also across
//!   a DST change. Negative values (fire after midnight on the day) are fine.
//! - Every occurrence counts, with overrides applied: an override's own
//!   `reminders` (if set) replace the series', a moved occurrence fires for its
//!   new time, cancelled occurrences and exdates fire nothing.
//!
//! **Fired once.** `reminders_fired` remembers, per key
//! `event_id|recurrence_id|minutes`, the fire time it fired for. A key fires
//! again only if its fire time changed (the event was moved). A reminder
//! whose time passed while the Mac slept still fires once if it is at most
//! [`LOOKBACK`] (10 min) late; older ones are dropped silently.
//!
//! **Scheduler.** A background thread sleeps until the next fire time, but
//! never longer than [`TICK`] (30 s): the monotonic clock stops while a Mac
//! sleeps, and the wall clock or the zone can jump, so a short cap is the
//! robust way to notice wake-ups and time-zone changes. Each tick recomputes
//! what is due from the database; the 14-day schedule (next fire time, tray
//! menu) is rebuilt after every local write and sync pull ([`ReminderEngine::poke`]),
//! when the zone changes, when the wall clock jumps, and every 5 minutes.

use std::collections::{HashMap, HashSet};
use std::sync::mpsc::{Receiver, RecvTimeoutError, Sender, channel};
use std::sync::{Arc, Mutex};
use std::time::Duration as StdDuration;

use chrono::{DateTime, Duration, NaiveDateTime, NaiveTime, Utc};
use chrono_tz::Tz;
use rusqlite::{Connection, OptionalExtension};
use serde::Serialize;

use crate::error::AppResult;
use crate::event_time;
use crate::models::{Calendar, Event, EventOverride};
use crate::mutation::{self, Table};
use crate::occurrence;
use crate::recurrence::Range;

/// How late a missed reminder may still fire (e.g. after waking from sleep).
pub const LOOKBACK: Duration = Duration::minutes(10);
/// How far ahead the schedule looks.
pub const HORIZON: Duration = Duration::days(14);
/// The scheduler never sleeps longer than this.
pub const TICK: StdDuration = StdDuration::from_secs(30);
/// The schedule is rebuilt at least this often.
const REFRESH: Duration = Duration::minutes(5);
/// Largest reminder offset honoured (60 days).
const MAX_OFFSET_MIN: i64 = 60 * 1440;

/// One reminder of one occurrence, with when it fires.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Fire {
    /// `event_id|recurrence_id|minutes` (recurrence id empty for one-off events).
    pub key: String,
    pub event_id: String,
    pub recurrence_id: Option<String>,
    pub minutes_before: i64,
    pub fire_at: DateTime<Utc>,
    pub title: String,
    pub location: String,
    pub all_day: bool,
    /// Start in the viewer's zone: wall-clock "YYYY-MM-DDTHH:MM:SS", or a date.
    pub start: String,
    pub end: String,
    pub calendar_glyph: String,
}

fn key_of(event_id: &str, rid: Option<&str>, minutes: i64) -> String {
    format!("{event_id}|{}|{minutes}", rid.unwrap_or(""))
}

/// Every reminder firing in `[from, to]` (UTC), sorted by fire time.
/// `viewer` is the zone all-day reminders are read in.
pub fn fires_between(conn: &Connection, from: DateTime<Utc>, to: DateTime<Utc>, viewer: Tz) -> AppResult<Vec<Fire>> {
    let calendars: HashMap<String, Calendar> = mutation::read_typed_skipping_bad::<Calendar>(conn, Table::Calendars, "deleted_at IS NULL", &[])?
        .into_iter().map(|c| (c.id.clone(), c)).collect();
    let events: Vec<Event> = mutation::read_typed_skipping_bad(conn, Table::Events, "deleted_at IS NULL", &[])?;
    let mut overrides: HashMap<String, Vec<EventOverride>> = HashMap::new();
    for o in mutation::read_typed_skipping_bad::<EventOverride>(conn, Table::EventOverrides, "deleted_at IS NULL", &[])? {
        overrides.entry(o.event_id.clone()).or_default().push(o);
    }

    let mut out = Vec::new();
    for e in events {
        let ovs = overrides.get(&e.id).map(Vec::as_slice).unwrap_or(&[]);
        let max_offset = e.reminders.iter().chain(ovs.iter().flat_map(|o| o.reminders.iter().flatten()))
            .copied().max().unwrap_or(0).clamp(0, MAX_OFFSET_MIN);
        // Occurrences that could have a reminder in [from, to]: widened by the
        // largest offset ahead, and by two days for all-day dates and
        // negative (after-start) offsets.
        let range = Range {
            from: from.naive_utc() - Duration::days(2),
            to: to.naive_utc() + Duration::minutes(max_offset) + Duration::days(2),
            tz: Tz::UTC,
        };
        let occs = match occurrence::materialize(&e, ovs, &range, Tz::UTC) {
            Ok(o) => o,
            Err(err) => {
                eprintln!("reminders: skipping event {}: {err}", e.id);
                continue;
            }
        };
        for occ in occs {
            let Some(cal) = calendars.get(&occ.calendar_id) else { continue };
            let ov = occ.recurrence_id.as_ref().filter(|_| occ.overridden)
                .and_then(|rid| ovs.iter().find(|o| &o.recurrence_id == rid));
            let reminders = ov.and_then(|o| o.reminders.clone()).unwrap_or_else(|| e.reminders.clone());
            if reminders.is_empty() {
                continue;
            }
            // Start as naive UTC (timed) or the date at midnight (all-day).
            let (start_n, start_view, end_view) = if occ.all_day {
                (event_time::parse_date(&occ.start)?.and_time(NaiveTime::MIN), occ.start.clone(), occ.end.clone())
            } else {
                let s = event_time::parse_local(&occ.start)?.and_utc();
                let en = event_time::parse_local(&occ.end)?.and_utc();
                (s.naive_utc(), event_time::format_wall(s.with_timezone(&viewer).naive_local()),
                 event_time::format_wall(en.with_timezone(&viewer).naive_local()))
            };
            let mut seen = HashSet::new();
            for m in reminders {
                if !seen.insert(m) || m > MAX_OFFSET_MIN {
                    continue;
                }
                let fire_at = if occ.all_day {
                    // Wall-clock in the viewer's zone.
                    event_time::resolve(viewer, start_n - Duration::minutes(m)).with_timezone(&Utc)
                } else {
                    start_n.and_utc() - Duration::minutes(m)
                };
                if fire_at < from || fire_at > to {
                    continue;
                }
                out.push(Fire {
                    key: key_of(&e.id, occ.recurrence_id.as_deref(), m),
                    event_id: e.id.clone(),
                    recurrence_id: occ.recurrence_id.clone(),
                    minutes_before: m,
                    fire_at,
                    title: occ.title.clone(),
                    location: occ.location.clone(),
                    all_day: occ.all_day,
                    start: start_view.clone(),
                    end: end_view.clone(),
                    calendar_glyph: cal.glyph.clone(),
                });
            }
        }
    }
    out.sort_by(|a, b| (a.fire_at, &a.key).cmp(&(b.fire_at, &b.key)));
    Ok(out)
}

fn fmt_utc(t: DateTime<Utc>) -> String {
    t.to_rfc3339_opts(chrono::SecondsFormat::Secs, true)
}

/// Reminders due at `now` that have not fired yet (at most [`LOOKBACK`] late).
pub fn due(conn: &Connection, now: DateTime<Utc>, viewer: Tz) -> AppResult<Vec<Fire>> {
    let mut out = Vec::new();
    for f in fires_between(conn, now - LOOKBACK, now, viewer)? {
        let fired: Option<String> = conn
            .query_row("SELECT fire_at FROM reminders_fired WHERE key = ?1", [&f.key], |r| r.get(0))
            .optional()?;
        if fired.as_deref() != Some(fmt_utc(f.fire_at).as_str()) {
            out.push(f);
        }
    }
    Ok(out)
}

/// Remember that `f` fired (local bookkeeping, not synced).
pub fn mark_fired(conn: &Connection, f: &Fire, now: DateTime<Utc>) -> AppResult<()> {
    conn.execute(
        "INSERT INTO reminders_fired (key, fire_at, fired_at) VALUES (?1, ?2, ?3)
         ON CONFLICT (key) DO UPDATE SET fire_at = excluded.fire_at, fired_at = excluded.fired_at",
        rusqlite::params![f.key, fmt_utc(f.fire_at), fmt_utc(now)],
    )?;
    Ok(())
}

/// Forget fired reminders older than 30 days.
pub fn prune_fired(conn: &Connection, now: DateTime<Utc>) -> AppResult<()> {
    conn.execute("DELETE FROM reminders_fired WHERE fire_at < ?1", [fmt_utc(now - Duration::days(30))])?;
    Ok(())
}

/// Readable notification text: (title, body).
pub fn notification_text(f: &Fire, now_local: NaiveDateTime) -> (String, String) {
    let title = format!("{} {}", f.calendar_glyph, f.title);
    let when = if f.all_day {
        match event_time::parse_date(&f.start) {
            Ok(d) if d == now_local.date() => "Today, all day".to_string(),
            Ok(d) if d == now_local.date() + Duration::days(1) => "Tomorrow, all day".to_string(),
            Ok(d) => format!("{}, all day", d.format("%a %-d %b")),
            Err(_) => "All day".into(),
        }
    } else {
        match (event_time::parse_local(&f.start), event_time::parse_local(&f.end)) {
            (Ok(s), Ok(e)) => {
                let day = if s.date() == now_local.date() {
                    String::new()
                } else if s.date() == now_local.date() + Duration::days(1) {
                    "Tomorrow ".into()
                } else {
                    format!("{} ", s.format("%a %-d %b"))
                };
                if e > s { format!("{day}{}–{}", s.format("%H:%M"), e.format("%H:%M")) } else { format!("{day}{}", s.format("%H:%M")) }
            }
            _ => String::new(),
        }
    };
    let body = if f.location.trim().is_empty() { when } else { format!("{when} · {}", f.location.trim()) };
    (title, body)
}

// ---------------------------------------------------------------------------
// The scheduler
// ---------------------------------------------------------------------------

/// Shows one reminder (in the app: a macOS notification).
pub type Notifier = Arc<dyn Fn(&Fire) + Send + Sync>;
/// Called after the schedule was rebuilt (in the app: refresh the tray menu).
pub type OnRefresh = Arc<dyn Fn() + Send + Sync>;

pub struct ReminderEngine {
    db: Arc<Mutex<Connection>>,
    notify: Notifier,
    on_refresh: OnRefresh,
    tx: Mutex<Sender<()>>,
    rx: Mutex<Option<Receiver<()>>>,
    /// The next fire time found by the last rebuild (for tests / status).
    next: Mutex<Option<DateTime<Utc>>>,
}

impl ReminderEngine {
    pub fn new(db: Arc<Mutex<Connection>>, notify: Notifier, on_refresh: OnRefresh) -> Arc<ReminderEngine> {
        let (tx, rx) = channel();
        Arc::new(ReminderEngine { db, notify, on_refresh, tx: Mutex::new(tx), rx: Mutex::new(Some(rx)), next: Mutex::new(None) })
    }

    /// Data changed (local write, sync pull, undo …): rebuild the schedule now.
    pub fn poke(&self) {
        if let Ok(tx) = self.tx.lock() {
            let _ = tx.send(());
        }
    }

    pub fn next_fire(&self) -> Option<DateTime<Utc>> {
        *self.next.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// Fire what is due at `now`, remembering each one. Returns what fired.
    pub fn fire_due(&self, now: DateTime<Utc>, viewer: Tz) -> Vec<Fire> {
        let due = {
            let Ok(conn) = self.db.lock() else { return vec![] };
            match due(&conn, now, viewer) {
                Ok(d) => {
                    for f in &d {
                        if let Err(e) = mark_fired(&conn, f, now) {
                            eprintln!("reminders: could not record {}: {e}", f.key);
                        }
                    }
                    d
                }
                Err(e) => {
                    eprintln!("reminders: {e}");
                    vec![]
                }
            }
        };
        for f in &due {
            (self.notify)(f);
        }
        due
    }

    /// Rebuild the 14-day schedule; returns the next fire time after `now`.
    pub fn rebuild(&self, now: DateTime<Utc>, viewer: Tz) -> Option<DateTime<Utc>> {
        let next = {
            let Ok(conn) = self.db.lock() else { return None };
            let _ = prune_fired(&conn, now);
            match fires_between(&conn, now + Duration::seconds(1), now + HORIZON, viewer) {
                Ok(f) => f.first().map(|f| f.fire_at),
                Err(e) => {
                    eprintln!("reminders: {e}");
                    None
                }
            }
        };
        *self.next.lock().unwrap_or_else(|p| p.into_inner()) = next;
        (self.on_refresh)();
        next
    }

    /// Start the background thread (once).
    pub fn start(self: &Arc<Self>) {
        let Some(rx) = self.rx.lock().ok().and_then(|mut r| r.take()) else { return };
        let me = self.clone();
        std::thread::Builder::new()
            .name("reminders".into())
            .spawn(move || me.run(rx))
            .expect("start the reminder thread");
    }

    fn run(self: Arc<Self>, rx: Receiver<()>) {
        let mut dirty = true;
        let mut last_zone: Option<Tz> = None;
        let mut last_rebuild = Utc::now() - REFRESH * 2;
        let mut last_tick_wall = Utc::now();
        let mut last_tick_mono = std::time::Instant::now();
        loop {
            let now = Utc::now();
            let viewer = crate::store::local_zone();
            // Did the wall clock jump (sleep/wake, clock change)?
            let wall_elapsed = (now - last_tick_wall).num_seconds();
            let mono_elapsed = last_tick_mono.elapsed().as_secs() as i64;
            let jumped = (wall_elapsed - mono_elapsed).abs() > 60;
            last_tick_wall = now;
            last_tick_mono = std::time::Instant::now();

            self.fire_due(now, viewer);
            if dirty || jumped || last_zone != Some(viewer) || now - last_rebuild >= REFRESH {
                self.rebuild(now, viewer);
                last_rebuild = now;
                last_zone = Some(viewer);
                dirty = false;
            }
            let wait = self.next_fire()
                .map(|t| (t - Utc::now()).to_std().unwrap_or(StdDuration::ZERO))
                .unwrap_or(TICK)
                .min(TICK);
            match rx.recv_timeout(wait + StdDuration::from_millis(50)) {
                Ok(()) => {
                    // Coalesce a burst of pokes.
                    while rx.try_recv().is_ok() {}
                    dirty = true;
                }
                Err(RecvTimeoutError::Timeout) => {}
                Err(RecvTimeoutError::Disconnected) => return,
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;
    use crate::models::*;
    use crate::store;

    fn utc(s: &str) -> DateTime<Utc> {
        event_time::parse_local(s).unwrap().and_utc()
    }

    fn cal(conn: &mut Connection) -> Calendar {
        store::create_calendar(conn, CalendarInput {
            name: "Work".into(), colour: "#333333".into(), glyph: "■".into(), sort_order: None, default_reminders: vec![10], hidden: false,
        }).unwrap()
    }

    fn timed(cal: &str, title: &str, start: &str, end: &str, rrule: Option<&str>, reminders: Vec<i64>) -> EventInput {
        EventInput {
            calendar_id: cal.into(), title: title.into(), description: String::new(), location: String::new(),
            all_day: false, start: start.into(), end: end.into(), timezone: Some("Europe/London".into()),
            rrule: rrule.map(Into::into), exdates: vec![], label_ids: vec![], attendees: vec![], reminders,
        }
    }

    fn london() -> Tz {
        Tz::Europe__London
    }

    #[test]
    fn timed_reminder_fires_minutes_before_across_dst() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn);
        // Weekly 09:00 London, 10 min before. Clocks go forward 2027-03-28.
        store::create_event(&mut conn, timed(&c.id, "Standup", "2027-03-22T09:00", "2027-03-22T09:15", Some("FREQ=WEEKLY"), vec![10])).unwrap();
        let f = fires_between(&conn, utc("2027-03-20T00:00:00"), utc("2027-04-01T00:00:00"), london()).unwrap();
        let at: Vec<String> = f.iter().map(|f| fmt_utc(f.fire_at)).collect();
        // 08:50 GMT = 08:50Z before the change, 08:50 BST = 07:50Z after.
        assert_eq!(at, vec!["2027-03-22T08:50:00Z", "2027-03-29T07:50:00Z"]);
        assert_eq!(f[1].start, "2027-03-29T09:00:00", "shown in the viewer's zone");
        assert_eq!(f[1].recurrence_id.as_deref(), Some("2027-03-29T09:00:00"));
    }

    #[test]
    fn all_day_reminder_fires_at_wall_clock_in_viewer_zone() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn);
        let mut i = timed(&c.id, "Holiday", "2027-03-29", "2027-03-30", None, vec![900]); // 1 day before at 09:00
        i.all_day = true;
        store::create_event(&mut conn, i).unwrap();
        // Viewer in London: 09:00 BST on the 28th (the day the clocks change) = 08:00Z.
        let f = fires_between(&conn, utc("2027-03-20T00:00:00"), utc("2027-04-01T00:00:00"), london()).unwrap();
        assert_eq!(fmt_utc(f[0].fire_at), "2027-03-28T08:00:00Z");
        // Viewer in New York: 09:00 EDT = 13:00Z.
        let f = fires_between(&conn, utc("2027-03-20T00:00:00"), utc("2027-04-01T00:00:00"), Tz::America__New_York).unwrap();
        assert_eq!(fmt_utc(f[0].fire_at), "2027-03-28T13:00:00Z");
        // "On the day at 09:00" is -540.
        let mut i = timed(&c.id, "Day of", "2027-01-10", "2027-01-11", None, vec![-540]);
        i.all_day = true;
        store::create_event(&mut conn, i).unwrap();
        let f = fires_between(&conn, utc("2027-01-09T00:00:00"), utc("2027-01-12T00:00:00"), london()).unwrap();
        assert_eq!(fmt_utc(f[0].fire_at), "2027-01-10T09:00:00Z");
    }

    #[test]
    fn overrides_cancellations_and_exdates_are_respected() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn);
        let e = store::create_event(&mut conn, timed(&c.id, "Gym", "2027-01-04T18:00", "2027-01-04T19:00", Some("FREQ=WEEKLY;COUNT=4"), vec![30])).unwrap();
        // 2nd: moved to 20:00 with its own reminders; 3rd: deleted; 4th: own reminder list emptied.
        store::edit_occurrence(&mut conn, &e.id, Some("2027-01-11T18:00:00"), Scope::This, EventChanges {
            start: Some("2027-01-11T20:00".into()), end: Some("2027-01-11T21:00".into()), reminders: Some(vec![5, 60]), title: Some("Late gym".into()), ..Default::default()
        }).unwrap();
        store::delete_occurrence(&mut conn, &e.id, Some("2027-01-18T18:00:00"), Scope::This).unwrap();
        store::edit_occurrence(&mut conn, &e.id, Some("2027-01-25T18:00:00"), Scope::This, EventChanges { reminders: Some(vec![]), ..Default::default() }).unwrap();
        let f = fires_between(&conn, utc("2027-01-01T00:00:00"), utc("2027-02-01T00:00:00"), london()).unwrap();
        let got: Vec<(String, i64, &str)> = f.iter().map(|f| (fmt_utc(f.fire_at), f.minutes_before, f.title.as_str())).collect();
        assert_eq!(got, vec![
            ("2027-01-04T17:30:00Z".into(), 30, "Gym"),
            ("2027-01-11T19:00:00Z".into(), 60, "Late gym"),
            ("2027-01-11T19:55:00Z".into(), 5, "Late gym"),
        ]);
    }

    #[test]
    fn deleted_events_and_calendars_fire_nothing() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn);
        let e = store::create_event(&mut conn, timed(&c.id, "A", "2027-01-04T10:00", "2027-01-04T11:00", None, vec![10])).unwrap();
        store::delete_event(&mut conn, &e.id).unwrap();
        assert!(fires_between(&conn, utc("2027-01-01T00:00:00"), utc("2027-02-01T00:00:00"), london()).unwrap().is_empty());
        store::create_event(&mut conn, timed(&c.id, "B", "2027-01-04T10:00", "2027-01-04T11:00", None, vec![10])).unwrap();
        store::delete_calendar(&mut conn, &c.id).unwrap();
        assert!(fires_between(&conn, utc("2027-01-01T00:00:00"), utc("2027-02-01T00:00:00"), london()).unwrap().is_empty());
    }

    #[test]
    fn fires_once_late_ones_within_ten_minutes_and_again_if_moved() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn);
        let e = store::create_event(&mut conn, timed(&c.id, "Call", "2027-01-04T10:00", "2027-01-04T10:30", None, vec![10])).unwrap();
        // 09:50Z is the fire time.
        assert!(due(&conn, utc("2027-01-04T09:49:00"), london()).unwrap().is_empty());
        let d = due(&conn, utc("2027-01-04T09:58:00"), london()).unwrap(); // woke 8 min late
        assert_eq!(d.len(), 1);
        mark_fired(&conn, &d[0], utc("2027-01-04T09:58:00")).unwrap();
        assert!(due(&conn, utc("2027-01-04T09:59:00"), london()).unwrap().is_empty(), "never twice");
        // Too late (more than 10 min): dropped.
        let e2 = store::create_event(&mut conn, timed(&c.id, "Old", "2027-01-04T09:00", "2027-01-04T09:30", None, vec![10])).unwrap();
        assert!(due(&conn, utc("2027-01-04T09:59:00"), london()).unwrap().iter().all(|f| f.event_id != e2.id));
        // Moving the event re-arms its reminder.
        store::edit_occurrence(&mut conn, &e.id, None, Scope::All, EventChanges { start: Some("2027-01-04T10:05".into()), end: Some("2027-01-04T10:35".into()), ..Default::default() }).unwrap();
        assert_eq!(due(&conn, utc("2027-01-04T09:56:00"), london()).unwrap().len(), 1);
    }

    #[test]
    fn engine_fires_through_the_notifier_and_finds_the_next_time() {
        let mut conn = db::open_in_memory().unwrap();
        let c = cal(&mut conn);
        store::create_event(&mut conn, timed(&c.id, "Call", "2027-01-04T10:00", "2027-01-04T10:30", None, vec![10, 60])).unwrap();
        let got = Arc::new(Mutex::new(Vec::new()));
        let g = got.clone();
        let engine = ReminderEngine::new(Arc::new(Mutex::new(conn)), Arc::new(move |f: &Fire| g.lock().unwrap().push(f.key.clone())), Arc::new(|| {}));
        assert_eq!(engine.rebuild(utc("2027-01-04T08:00:00"), london()).map(fmt_utc).as_deref(), Some("2027-01-04T09:00:00Z"));
        assert_eq!(engine.fire_due(utc("2027-01-04T09:00:10"), london()).len(), 1);
        assert_eq!(engine.fire_due(utc("2027-01-04T09:00:40"), london()).len(), 0);
        assert_eq!(engine.rebuild(utc("2027-01-04T09:01:00"), london()).map(fmt_utc).as_deref(), Some("2027-01-04T09:50:00Z"));
        engine.fire_due(utc("2027-01-04T09:50:00"), london());
        assert_eq!(got.lock().unwrap().len(), 2);
    }

    #[test]
    fn notification_text_reads_well() {
        let f = Fire {
            key: "k".into(), event_id: "e".into(), recurrence_id: None, minutes_before: 10, fire_at: utc("2027-01-04T09:50:00"),
            title: "Standup".into(), location: "Room 2".into(), all_day: false, start: "2027-01-04T10:00:00".into(),
            end: "2027-01-04T10:15:00".into(), calendar_glyph: "■".into(),
        };
        let now = event_time::parse_local("2027-01-04T09:50:00").unwrap();
        assert_eq!(notification_text(&f, now), ("■ Standup".into(), "10:00–10:15 · Room 2".into()));
        let g = Fire { all_day: true, start: "2027-01-05".into(), end: "2027-01-06".into(), location: String::new(), ..f };
        assert_eq!(notification_text(&g, now).1, "Tomorrow, all day");
    }
}
