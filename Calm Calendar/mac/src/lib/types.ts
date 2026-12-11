// TypeScript mirrors of the Rust structs in src-tauri/src/models.rs.
// Field names are snake_case on purpose so they match the database and Rust.

/** "YYYY-MM-DD" */
export type ISODate = string;
/** Local wall-clock time "YYYY-MM-DDTHH:MM:SS" (no offset). */
export type LocalDateTime = string;

interface SyncColumns {
  id: string;
  created_at: string;
  updated_at: string;
  version: number;
  deleted_at: string | null;
}

export interface Calendar extends SyncColumns {
  name: string;
  colour: string;
  glyph: string;
  sort_order: number;
  default_reminders: number[];
  hidden: boolean;
}

export interface CalendarInput {
  name: string;
  colour: string;
  glyph: string;
  sort_order?: number | null;
  default_reminders: number[];
  hidden: boolean;
}

export interface Label extends SyncColumns {
  name: string;
  colour: string;
}

export interface Attendee {
  name: string;
  email: string;
}

export interface CalEvent extends SyncColumns {
  calendar_id: string;
  title: string;
  description: string;
  location: string;
  all_day: boolean;
  start: string;
  end: string;
  timezone: string | null;
  rrule: string | null;
  exdates: string[];
  label_ids: string[];
  attendees: Attendee[];
  reminders: number[];
}

export type EventInput = Omit<CalEvent, keyof SyncColumns>;

/** Which occurrences an edit or delete applies to. */
export type Scope = "this" | "following" | "all";

/**
 * The fields an edit changes; leave a field out when it did not change.
 * Times are in the event's own zone (as in `OccurrenceDetail`). `rrule: null`
 * stops repeating; a rule string is written relative to the occurrence's date.
 */
export interface EventChanges {
  title?: string;
  description?: string;
  location?: string;
  calendar_id?: string;
  all_day?: boolean;
  start?: string;
  end?: string;
  timezone?: string;
  rrule?: string | null;
  label_ids?: string[];
  attendees?: Attendee[];
  reminders?: number[];
}

/** Everything the editor shows for one occurrence: series fields with the override applied. */
export interface OccurrenceDetail {
  event_id: string;
  /** Nominal original start; null for one-off events. */
  recurrence_id: string | null;
  calendar_id: string;
  title: string;
  description: string;
  location: string;
  all_day: boolean;
  /** In the event's own zone; all-day end is exclusive. */
  start: string;
  end: string;
  timezone: string | null;
  /** The series' rule (null for one-off events). */
  rrule: string | null;
  label_ids: string[];
  attendees: Attendee[];
  reminders: number[];
  is_recurring: boolean;
  is_first: boolean;
  overridden: boolean;
}

/** Result of `edit_occurrence`: the series that now holds the edited occurrence. */
export interface EditResult {
  event_id: string;
}

/** Error kinds the Rust side reports (see src-tauri/src/error.rs). */
export type ApiErrorKind = "not_found" | "invalid" | "conflict" | "data" | "db" | "internal";

/** One appearance of an event, as returned by `get_occurrences`. */
export interface Occurrence {
  event_id: string;
  calendar_id: string;
  /** Nominal original start (the occurrence's id); null for one-off events. */
  recurrence_id: string | null;
  title: string;
  description: string;
  location: string;
  all_day: boolean;
  /** In the viewer's time zone (for drawing). */
  start: string;
  end: string;
  /** Nominal times in the event's own time zone (for editing). */
  event_start: string;
  event_end: string;
  timezone: string | null;
  is_recurring: boolean;
  overridden: boolean;
  label_ids: string[];
}

/**
 * One hit of `search_events`: an event, or for a series the occurrence that
 * represents it (the next one, else the last one). `start`/`end` are in the
 * event's own zone (dates for all-day events, end exclusive).
 */
export interface SearchResult {
  event_id: string;
  /** Nominal original start of the shown occurrence; null for one-off events. */
  recurrence_id: string | null;
  title: string;
  location: string;
  start: string;
  end: string;
  all_day: boolean;
  calendar_id: string;
  timezone: string | null;
}

/** Sync state shown in the sidebar and the settings panel. */
export type SyncState = "idle" | "syncing" | "offline" | "error" | "unpaired";

/** Payload of the `sync-status` event and of `get_sync_status` (src-tauri/src/sync/mod.rs). */
export interface SyncStatus {
  state: SyncState;
  /** UTC RFC 3339 time of the last successful round, or null. */
  last_synced_at: string | null;
  /** Local changes not yet sent to the server. */
  pending_count: number;
  /** Why the state is offline/error/unpaired, for people. */
  message: string | null;
  server_url: string;
  device_name: string | null;
  device_id: string | null;
  paired: boolean;
}

/** A stable key for one occurrence (used for selection). */
export function occurrenceKey(o: Pick<Occurrence, "event_id" | "recurrence_id">): string {
  return `${o.event_id}|${o.recurrence_id ?? ""}`;
}

/** What the event editor is open for: a new event on a date, or an existing occurrence. */
export type EditorTarget = { kind: "new"; date: ISODate } | { kind: "edit"; occ: Occurrence };

// ---------------------------------------------------------------------------
// Undo, trash, reminders, .ics (src-tauri/src/undo.rs, trash.rs, reminders.rs, ics/)
// ---------------------------------------------------------------------------

/** What ⌘Z / ⇧⌘Z would do now. */
export interface UndoInfo {
  can_undo: boolean;
  can_redo: boolean;
  /** e.g. "Delete event". */
  undo_label: string | null;
  redo_label: string | null;
}

/** Result of `undo_last` / `redo_last`. */
export interface UndoResult {
  /** False when there was nothing to undo/redo. */
  done: boolean;
  label: string | null;
  info: UndoInfo;
}

/** A deleted event in the Trash (last 30 days). */
export interface TrashItem {
  id: string;
  title: string;
  calendar_id: string;
  calendar_name: string;
  calendar_glyph: string;
  calendar_colour: string;
  /** Its calendar was deleted too; restoring puts it in the first calendar. */
  calendar_deleted: boolean;
  /** UTC RFC 3339. */
  deleted_at: string;
  /** In the event's own zone (date for all-day events). */
  start: string;
  all_day: boolean;
  timezone: string | null;
  is_recurring: boolean;
}

export interface EmptyTrashResult {
  removed: number;
  /** Kept because their deletion has not reached the server yet. */
  kept_pending: number;
}

/** One reminder of one occurrence and when it fires. */
export interface ReminderFire {
  key: string;
  event_id: string;
  recurrence_id: string | null;
  minutes_before: number;
  /** UTC RFC 3339. */
  fire_at: string;
  title: string;
  location: string;
  all_day: boolean;
  /** In the viewer's zone. */
  start: string;
  end: string;
  calendar_glyph: string;
}

/** What an .ics file holds. */
export interface IcsPreview {
  /** X-WR-CALNAME, else the file name. */
  suggested_name: string;
  events: number;
  exceptions: number;
  skipped: number;
}

/** A chosen .ics file (from the open dialog). */
export interface IcsFile {
  path: string;
  file_name: string;
  preview: IcsPreview;
}

export interface ImportSummary {
  calendar_id: string;
  calendar_name: string;
  created_calendar: boolean;
  imported: number;
  updated: number;
  unchanged: number;
  skipped: { title: string; reason: string }[];
  /** Unsupported properties kept in descriptions under "Imported details:". */
  unsupported: number;
  unsupported_names: [string, number][];
  labels_created: string[];
  notes: string[];
}

export interface ExportResult {
  path: string;
  events: number;
}
