//! The data shapes, as Rust structs.
//!
//! Field names are identical everywhere (spec §2): SQLite columns, sync JSON,
//! these structs and the TypeScript types in `src/lib/types.ts`. Serde turns
//! them into JSON for the UI as-is.
//!
//! Three groups:
//! - rows       — exactly what is stored (Client, Project, Task, Tag, Entry, Favourite, Settings)
//! - views      — a row plus numbers worked out from the rules (EntryView, ProjectView …)
//! - inputs     — what the UI sends to create something

use serde::{Deserialize, Serialize};

// ---------------------------------------------------------------------------
// Rows
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Client {
    pub id: String,
    pub name: String,
    pub rate_cents: Option<i64>,
    pub archived: bool,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Project {
    pub id: String,
    pub name: String,
    /// One of ● ■ ▲ ◆ ○ □ — the shape identifies the project, colour only hints.
    pub glyph: String,
    pub colour: String,
    pub client_id: Option<String>,
    pub billable_default: bool,
    /// "hourly" or "fixed".
    pub fee_type: String,
    pub rate_cents: Option<i64>,
    pub fixed_fee_cents: Option<i64>,
    pub estimate_minutes: Option<i64>,
    /// false = archived.
    pub active: bool,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Task {
    pub id: String,
    pub project_id: String,
    pub name: String,
    pub rate_cents: Option<i64>,
    pub estimate_minutes: Option<i64>,
    pub done: bool,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Tag {
    pub id: String,
    pub name: String,
    pub colour: Option<String>,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Entry {
    pub id: String,
    pub start_at: String,
    /// None = the timer is running.
    pub stop_at: Option<String>,
    /// IANA zone where it was tracked (decides which day it belongs to, R5).
    pub timezone: String,
    pub description: String,
    pub project_id: Option<String>,
    pub task_id: Option<String>,
    pub tag_ids: Vec<String>,
    pub billable: bool,
    pub rate_cents_snapshot: Option<i64>,
    /// mac_timer | android_timer | manual | ada | split | api
    pub source: String,
    pub device_id: Option<String>,
    /// None | "user" | "conflict" | "idle"
    pub stopped_by: Option<String>,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Favourite {
    pub id: String,
    pub description: String,
    pub project_id: Option<String>,
    pub task_id: Option<String>,
    pub tag_ids: Vec<String>,
    pub billable: bool,
    pub sort_order: i64,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Settings {
    pub id: String,
    pub currency: String,
    pub default_rate_cents: i64,
    pub week_start: i64,
    pub home_timezone: String,
    pub idle_minutes: i64,
    pub rounding_minutes: i64,
    pub long_timer_hours: i64,
    pub daily_goal_minutes: i64,
    pub weekly_goal_minutes: i64,
    pub version: i64,
    pub created_at: String,
    pub updated_at: String,
    pub deleted_at: Option<String>,
}

// ---------------------------------------------------------------------------
// Views
// ---------------------------------------------------------------------------

/// An entry plus what the rules say about it, ready to show.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct EntryView {
    #[serde(flatten)]
    pub entry: Entry,
    pub running: bool,
    /// Length so far (running entries: until now).
    pub duration_seconds: i64,
    /// The rate used for money: the snapshot, or for a running entry the rate it would get (R3).
    pub rate_cents: Option<i64>,
    pub earnings_cents: i64,
    /// R6: duration rounded for reports (same as duration when rounding is off).
    pub rounded_seconds: i64,
    pub rounded_earnings_cents: i64,
    /// R5: YYYY-MM-DD in the entry's own time zone.
    pub day: String,
    /// R7: other entries that overlap this one in time.
    pub overlaps_with: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ProjectView {
    #[serde(flatten)]
    pub project: Project,
    pub tracked_seconds: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct TaskView {
    #[serde(flatten)]
    pub task: Task,
    pub tracked_seconds: i64,
}

/// One line of "recent": a distinct combination of what was tracked.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Recent {
    pub description: String,
    pub project_id: Option<String>,
    pub task_id: Option<String>,
    pub tag_ids: Vec<String>,
    pub billable: bool,
    pub last_start_at: String,
}

// ---------------------------------------------------------------------------
// Inputs
// ---------------------------------------------------------------------------

/// Start a timer. Anything left out gets a sensible default.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct TimerInput {
    pub description: String,
    pub project_id: Option<String>,
    pub task_id: Option<String>,
    pub tag_ids: Vec<String>,
    /// None = the project's billable default.
    pub billable: Option<bool>,
    /// None = now.
    pub start_at: Option<String>,
}

/// A manual (past) entry.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EntryInput {
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub project_id: Option<String>,
    #[serde(default)]
    pub task_id: Option<String>,
    #[serde(default)]
    pub tag_ids: Vec<String>,
    #[serde(default)]
    pub billable: Option<bool>,
    pub start_at: String,
    pub stop_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProjectInput {
    pub name: String,
    pub glyph: String,
    pub colour: String,
    #[serde(default)]
    pub client_id: Option<String>,
    #[serde(default)]
    pub billable_default: bool,
    #[serde(default = "hourly")]
    pub fee_type: String,
    #[serde(default)]
    pub rate_cents: Option<i64>,
    #[serde(default)]
    pub fixed_fee_cents: Option<i64>,
    #[serde(default)]
    pub estimate_minutes: Option<i64>,
    #[serde(default = "yes")]
    pub active: bool,
}

fn hourly() -> String {
    "hourly".into()
}
fn yes() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TaskInput {
    pub project_id: String,
    pub name: String,
    #[serde(default)]
    pub rate_cents: Option<i64>,
    #[serde(default)]
    pub estimate_minutes: Option<i64>,
    #[serde(default)]
    pub done: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ClientInput {
    pub name: String,
    #[serde(default)]
    pub rate_cents: Option<i64>,
    #[serde(default)]
    pub archived: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TagInput {
    pub name: String,
    #[serde(default)]
    pub colour: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FavouriteInput {
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub project_id: Option<String>,
    #[serde(default)]
    pub task_id: Option<String>,
    #[serde(default)]
    pub tag_ids: Vec<String>,
    #[serde(default)]
    pub billable: bool,
}
