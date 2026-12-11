// The data shapes shared with the Rust side. Field names are identical to
// the Rust structs (src-tauri/src/models.rs), the SQLite columns and the
// server's sync JSON (spec §2), so nothing needs renaming on the way.

/** Columns every synced row has. */
export interface RowMeta {
  id: string;
  /** The server's version of the row (0 = never synced). */
  version: number;
  created_at: string;
  updated_at: string;
  deleted_at: string | null;
}

export interface Client extends RowMeta {
  name: string;
  rate_cents: number | null;
  archived: boolean;
}

export type Glyph = "●" | "■" | "▲" | "◆" | "○" | "□";
export const GLYPHS: Glyph[] = ["●", "■", "▲", "◆", "○", "□"];

export interface Project extends RowMeta {
  name: string;
  glyph: string;
  colour: string;
  client_id: string | null;
  billable_default: boolean;
  fee_type: "hourly" | "fixed";
  rate_cents: number | null;
  fixed_fee_cents: number | null;
  estimate_minutes: number | null;
  /** false = archived */
  active: boolean;
  /** Worked out by Rust: all time tracked on it. */
  tracked_seconds: number;
}

export interface Task extends RowMeta {
  project_id: string;
  name: string;
  rate_cents: number | null;
  estimate_minutes: number | null;
  done: boolean;
  tracked_seconds: number;
}

export interface Tag extends RowMeta {
  name: string;
  colour: string | null;
}

export type Source = "mac_timer" | "android_timer" | "manual" | "ada" | "split" | "api";

export interface Entry extends RowMeta {
  start_at: string;
  /** null = running */
  stop_at: string | null;
  timezone: string;
  description: string;
  project_id: string | null;
  task_id: string | null;
  tag_ids: string[];
  billable: boolean;
  rate_cents_snapshot: number | null;
  source: Source | string;
  device_id: string | null;
  stopped_by: null | "user" | "conflict" | "idle";
}

/** An entry plus what the rules (in Rust) say about it. */
export interface EntryView extends Entry {
  running: boolean;
  duration_seconds: number;
  rate_cents: number | null;
  earnings_cents: number;
  /** R6: rounded for reports (= duration when rounding is off). */
  rounded_seconds: number;
  rounded_earnings_cents: number;
  /** YYYY-MM-DD in the entry's own time zone (R5). */
  day: string;
  /** R7: ids of entries overlapping this one. */
  overlaps_with: string[];
}

export interface Favourite extends RowMeta {
  description: string;
  project_id: string | null;
  task_id: string | null;
  tag_ids: string[];
  billable: boolean;
  sort_order: number;
}

export interface Recent {
  description: string;
  project_id: string | null;
  task_id: string | null;
  tag_ids: string[];
  billable: boolean;
  last_start_at: string;
}

export interface Settings extends RowMeta {
  currency: string;
  default_rate_cents: number;
  week_start: number;
  home_timezone: string;
  idle_minutes: number;
  rounding_minutes: number;
  long_timer_hours: number;
  daily_goal_minutes: number;
  weekly_goal_minutes: number;
}

export interface SyncStatus {
  mode: "local" | "syncing" | "synced" | "offline";
  last_synced_at: string | null;
  pending: number;
  error: string | null;
  rejected: string | null;
  server_url: string | null;
  /** Paired with the server (the token never reaches the UI). */
  paired: boolean;
  /** The name this Mac is paired under. */
  device_name: string | null;
}

/** A stretch away from the Mac while a timer ran (from Rust's idle watcher). */
export interface Away {
  entry_id: string;
  from: string;
  to: string;
  minutes: number;
}

export interface TimerInput {
  description?: string;
  project_id?: string | null;
  task_id?: string | null;
  tag_ids?: string[];
  billable?: boolean | null;
  start_at?: string | null;
}

export interface EntryInput {
  description: string;
  project_id: string | null;
  task_id: string | null;
  tag_ids: string[];
  billable: boolean | null;
  start_at: string;
  stop_at: string;
}

export interface ProjectInput {
  name: string;
  glyph: string;
  colour: string;
  client_id: string | null;
  billable_default: boolean;
  fee_type: "hourly" | "fixed";
  rate_cents: number | null;
  fixed_fee_cents: number | null;
  estimate_minutes: number | null;
  active: boolean;
}

export type ApiErrorKind = "not_found" | "invalid" | "conflict" | "network" | "data" | "db" | "internal";

/** What the side-panel editor is showing: an existing entry, or a new manual one. */
export type EditorTarget = { kind: "edit"; entry: EntryView } | { kind: "new" };
