//! Data shapes shared between the database, the commands and the frontend.
//!
//! `#[derive(Serialize, Deserialize)]` lets serde turn these structs into JSON
//! (for the Svelte side and the outbox) and back. Field names stay snake_case so
//! they match the database columns; `src/lib/types.ts` mirrors them in TypeScript.
//!
//! Every synced row carries the same "sync columns":
//! - `id`         UUID made on this device (so offline creates never clash)
//! - `created_at` / `updated_at`  RFC 3339 UTC timestamps
//! - `version`    starts at 1 and goes up by 1 on every change
//! - `deleted_at` set instead of really deleting (a "tombstone"), so the
//!                deletion can be synced to other devices later

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Calendar {
    pub id: String,
    pub name: String,
    pub colour: String,
    /// One of ● ■ ▲ ◆ ○ □ — the shape is how a calendar is recognised, even in grayscale.
    pub glyph: String,
    pub sort_order: i64,
    /// Reminder offsets in minutes before start, applied to new events.
    pub default_reminders: Vec<i64>,
    pub hidden: bool,
    pub created_at: String,
    pub updated_at: String,
    pub version: i64,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CalendarInput {
    pub name: String,
    pub colour: String,
    pub glyph: String,
    #[serde(default)]
    pub sort_order: Option<i64>,
    #[serde(default)]
    pub default_reminders: Vec<i64>,
    #[serde(default)]
    pub hidden: bool,
}

/// Labels are global: any event in any calendar can use any label.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Label {
    pub id: String,
    pub name: String,
    pub colour: String,
    pub created_at: String,
    pub updated_at: String,
    pub version: i64,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Attendee {
    pub name: String,
    pub email: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Event {
    pub id: String,
    pub calendar_id: String,
    pub title: String,
    pub description: String,
    pub location: String,
    pub all_day: bool,
    /// Timed: local wall-clock "YYYY-MM-DDTHH:MM:SS" in `timezone`. All-day: "YYYY-MM-DD".
    pub start: String,
    /// Same format as `start`. For all-day events the end date is exclusive.
    pub end: String,
    /// IANA zone like "Europe/London"; None for all-day events.
    pub timezone: Option<String>,
    /// RFC 5545 rule text, e.g. "FREQ=MONTHLY;BYDAY=2TU"; None if it doesn't repeat.
    pub rrule: Option<String>,
    pub exdates: Vec<String>,
    pub label_ids: Vec<String>,
    pub attendees: Vec<Attendee>,
    /// Minutes before start.
    pub reminders: Vec<i64>,
    pub created_at: String,
    pub updated_at: String,
    pub version: i64,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EventInput {
    pub calendar_id: String,
    pub title: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub location: String,
    pub all_day: bool,
    pub start: String,
    pub end: String,
    #[serde(default)]
    pub timezone: Option<String>,
    #[serde(default)]
    pub rrule: Option<String>,
    #[serde(default)]
    pub exdates: Vec<String>,
    #[serde(default)]
    pub label_ids: Vec<String>,
    #[serde(default)]
    pub attendees: Vec<Attendee>,
    #[serde(default)]
    pub reminders: Vec<i64>,
}

/// A change to ONE occurrence of a recurring series ("this event"). It stores
/// only the fields that differ from the series; `None` means "same as the
/// series", so later "all events" edits still reach this occurrence.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct EventOverride {
    pub id: String,
    pub event_id: String,
    /// The occurrence's NOMINAL original start (see `event_time`).
    pub recurrence_id: String,
    pub title: Option<String>,
    pub description: Option<String>,
    pub location: Option<String>,
    pub start: Option<String>,
    pub end: Option<String>,
    pub calendar_id: Option<String>,
    pub all_day: Option<bool>,
    pub timezone: Option<String>,
    pub label_ids: Option<Vec<String>>,
    pub attendees: Option<Vec<Attendee>>,
    pub reminders: Option<Vec<i64>>,
    pub cancelled: bool,
    /// Drawn even if the series rule no longer generates `recurrence_id`
    /// (e.g. imported exceptions). Edits made in this app never set it.
    #[serde(default)]
    pub detached: bool,
    pub created_at: String,
    pub updated_at: String,
    pub version: i64,
    pub deleted_at: Option<String>,
}

impl EventOverride {
    /// True when the override changes nothing (and can be removed).
    pub fn is_empty(&self) -> bool {
        self.title.is_none() && self.description.is_none() && self.location.is_none()
            && self.start.is_none() && self.end.is_none() && self.calendar_id.is_none()
            && self.all_day.is_none() && self.timezone.is_none() && self.label_ids.is_none()
            && self.attendees.is_none() && self.reminders.is_none() && !self.cancelled && !self.detached
    }
}

/// Which occurrences an edit or delete applies to.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Scope {
    /// Only this occurrence (an override, or an exdate for deletes).
    This,
    /// This occurrence and every later one (the series is split here).
    Following,
    /// The whole series.
    All,
}

/// Deserialize a field that may be absent (unchanged), `null` (cleared) or a value.
fn double_option<'de, D, T>(d: D) -> Result<Option<Option<T>>, D::Error>
where
    D: serde::Deserializer<'de>,
    T: Deserialize<'de>,
{
    Ok(Some(Option::deserialize(d)?))
}

/// The fields an edit changes. Absent = unchanged. Times are in the event's
/// own zone, like `OccurrenceDetail`'s `start`/`end`.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct EventChanges {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub title: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub location: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub calendar_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub all_day: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub start: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub end: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub timezone: Option<String>,
    /// `null` stops the series repeating; a string is a new rule, written
    /// relative to this occurrence's (new) start date.
    #[serde(default, deserialize_with = "double_option", skip_serializing_if = "Option::is_none")]
    pub rrule: Option<Option<String>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub label_ids: Option<Vec<String>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub attendees: Option<Vec<Attendee>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reminders: Option<Vec<i64>>,
}

impl EventChanges {
    pub fn is_empty(&self) -> bool {
        *self == EventChanges::default()
    }
}

/// Everything the editor needs about one occurrence: the series fields with
/// the override (if any) applied.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct OccurrenceDetail {
    pub event_id: String,
    /// Nominal original start; None for one-off events.
    pub recurrence_id: Option<String>,
    pub calendar_id: String,
    pub title: String,
    pub description: String,
    pub location: String,
    pub all_day: bool,
    /// In the event's own zone (date for all-day, end exclusive).
    pub start: String,
    pub end: String,
    pub timezone: Option<String>,
    /// The series' rule (None for one-off events).
    pub rrule: Option<String>,
    pub label_ids: Vec<String>,
    pub attendees: Vec<Attendee>,
    pub reminders: Vec<i64>,
    pub is_recurring: bool,
    /// True when this is the first occurrence of its series.
    pub is_first: bool,
    pub overridden: bool,
}

/// Result of an edit: which series now holds the edited occurrence.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EditResult {
    pub event_id: String,
}

/// What the month view draws: one concrete appearance of an event.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Occurrence {
    pub event_id: String,
    pub calendar_id: String,
    /// NOMINAL original start of this occurrence (its id); None for one-off events.
    pub recurrence_id: Option<String>,
    pub title: String,
    pub description: String,
    pub location: String,
    pub all_day: bool,
    /// Start/end in the VIEWER's time zone (what to draw), from the real instants.
    pub start: String,
    pub end: String,
    /// Nominal start/end in the EVENT's own time zone (what the editor edits).
    pub event_start: String,
    pub event_end: String,
    pub timezone: Option<String>,
    pub is_recurring: bool,
    pub overridden: bool,
    pub label_ids: Vec<String>,
}

/// One hit of `search_events`: an event, or for a series the occurrence that
/// best represents it (the next one, else the last one). `start`/`end` are in
/// the event's own zone (date for all-day, end exclusive), like the editor.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SearchResult {
    pub event_id: String,
    /// Nominal original start of the shown occurrence; None for one-off events.
    pub recurrence_id: Option<String>,
    pub title: String,
    pub location: String,
    pub start: String,
    pub end: String,
    pub all_day: bool,
    pub calendar_id: String,
    pub timezone: Option<String>,
}
