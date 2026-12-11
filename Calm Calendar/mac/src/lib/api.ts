// The ONLY place the UI talks to the Rust side.
//
// Each function calls a Tauri command (see src-tauri/src/commands.rs) with
// `invoke(name, args)`. Argument names are camelCase here; Tauri maps them to
// the snake_case parameters in Rust.
//
// Errors: Rust sends `{ kind, message }`; every function here rejects with an
// `ApiError` carrying that kind. `String(error)` gives the readable message.
//
// When the page is opened in a normal browser (e.g. `npm run dev` without
// Tauri) there is no Rust side, so we fall back to a small in-memory mock
// (mock.ts). That is only for looking at the layout.

import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import * as mock from "./mock";
import type {
  ApiErrorKind,
  CalEvent,
  Calendar,
  CalendarInput,
  EditResult,
  EmptyTrashResult,
  ExportResult,
  IcsFile,
  ImportSummary,
  ReminderFire,
  TrashItem,
  UndoInfo,
  UndoResult,
  EventChanges,
  EventInput,
  Label,
  Occurrence,
  OccurrenceDetail,
  Scope,
  SearchResult,
  SyncStatus,
} from "./types";

export const isTauri = typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;

/** A failed command: `kind` says what went wrong, `message` is for people. */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  constructor(kind: ApiErrorKind, message: string) {
    super(message);
    this.name = "ApiError";
    this.kind = kind;
  }
  override toString(): string {
    return this.message;
  }
}

function toApiError(e: unknown): ApiError {
  if (e instanceof ApiError) return e;
  if (e && typeof e === "object" && "kind" in e && "message" in e) {
    const { kind, message } = e as { kind: ApiErrorKind; message: string };
    return new ApiError(kind, message);
  }
  return new ApiError("internal", e instanceof Error ? e.message : String(e));
}

async function call<T>(cmd: string, args: Record<string, unknown> = {}): Promise<T> {
  try {
    return await (isTauri ? invoke<T>(cmd, args) : mock.handle<T>(cmd, args));
  } catch (e) {
    throw toApiError(e);
  }
}

export const listCalendars = () => call<Calendar[]>("list_calendars");
export const listLabels = () => call<Label[]>("list_labels");
export const createCalendar = (input: CalendarInput) => call<Calendar>("create_calendar", { input });
export const updateCalendar = (id: string, input: CalendarInput) => call<Calendar>("update_calendar", { id, input });
export const deleteCalendar = (id: string) => call<void>("delete_calendar", { id });
export const toggleCalendarHidden = (id: string) => call<Calendar>("toggle_calendar_hidden", { id });

export const createLabel = (name: string, colour: string) => call<Label>("create_label", { name, colour });
export const updateLabel = (id: string, name: string, colour: string) => call<Label>("update_label", { id, name, colour });
/** Deletes the label and takes it off every event using it. */
export const deleteLabel = (id: string) => call<void>("delete_label", { id });

export const getEvent = (id: string) => call<CalEvent>("get_event", { id });
export const createEvent = (input: EventInput) => call<CalEvent>("create_event", { input });
/** Replace a whole series from a full input. Prefer `editOccurrence`. */
export const updateEvent = (id: string, input: EventInput) => call<CalEvent>("update_event", { id, input });
export const deleteEvent = (id: string) => call<void>("delete_event", { id });

/** Effective fields of one occurrence (`recurrenceId` null for a one-off event). */
export const getOccurrence = (eventId: string, recurrenceId: string | null) =>
  call<OccurrenceDetail>("get_occurrence", { eventId, recurrenceId });

/**
 * Edit an occurrence. Send only the changed fields; Rust works out what the
 * scope means (override, series split, moving the series and its exceptions).
 * For a one-off event use `recurrenceId: null` and scope "all".
 */
export const editOccurrence = (eventId: string, recurrenceId: string | null, scope: Scope, changes: EventChanges) =>
  call<EditResult>("edit_occurrence", { eventId, recurrenceId, scope, changes });

/** Delete an occurrence with a scope (one-off events: `recurrenceId: null`, scope "all"). */
export const deleteOccurrence = (eventId: string, recurrenceId: string | null, scope: Scope) =>
  call<void>("delete_occurrence", { eventId, recurrenceId, scope });

/** Occurrences overlapping [from, to) — dates in the viewer's time zone. */
export const getOccurrences = (from: string, to: string, timezone: string) =>
  call<Occurrence[]>("get_occurrences", { from, to, timezone });

/**
 * Events whose title, location or description contains `query` (any case).
 * Upcoming hits first (soonest first), then past ones (latest first); a
 * series appears once, as its next occurrence (or its last, if it ended).
 */
export const searchEvents = (query: string, limit = 50) => call<SearchResult[]>("search_events", { query, limit });

// ---------------------------------------------------------------------------
// Sync
// ---------------------------------------------------------------------------

export const getSyncStatus = () => call<SyncStatus>("get_sync_status");
/** Register this Mac with the server using the server's pairing code. */
export const pairDevice = (serverUrl: string, pairingCode: string) =>
  call<SyncStatus>("pair_device", { serverUrl, pairingCode });
/** Forget this Mac's token. Local data stays. */
export const unpairDevice = () => call<SyncStatus>("unpair_device");
/** Change the server address (only while unpaired). */
export const setServerUrl = (serverUrl: string) => call<SyncStatus>("set_server_url", { serverUrl });
/** Start a sync round now; progress arrives as `sync-status` events. */
export const syncNow = () => call<SyncStatus>("sync_now");

// ---------------------------------------------------------------------------
// Undo / redo (one step per saved change; Rust emits `data-changed` after)
// ---------------------------------------------------------------------------

/** Undo the last change (any create/edit/move/delete/import/restore). */
export const undo = () => call<UndoResult>("undo_last");
/** Redo the last undone change. */
export const redo = () => call<UndoResult>("redo_last");
/** What undo/redo would do now (labels for menus/tooltips). */
export const undoStatus = () => call<UndoInfo>("undo_status");
/** Is there something to undo? */
export const canUndo = async () => (await undoStatus()).can_undo;

// ---------------------------------------------------------------------------
// Trash (deleted events of the last 30 days)
// ---------------------------------------------------------------------------

export const listTrash = () => call<TrashItem[]>("list_trash");
/** Restore a deleted event; it comes back as a NEW event (new id). */
export const restoreFromTrash = (id: string) => call<CalEvent>("restore_from_trash", { id });
/** Remove deleted events for good: older than 30 days, or all with `all`. */
export const emptyTrash = (all = false) => call<EmptyTrashResult>("empty_trash", { all });

// ---------------------------------------------------------------------------
// Reminders and .ics files
// ---------------------------------------------------------------------------

/** Reminders firing in the next `days` days, soonest first. */
export const upcomingReminders = (days = 14) => call<ReminderFire[]>("upcoming_reminders", { days });
/** Show the open dialog; null if cancelled. */
export const pickIcsFile = () => call<IcsFile | null>("pick_ics_file");
/** Import into an existing calendar, or into a new one with the given name. */
export const importIcs = (path: string, target: { calendarId: string } | { newCalendarName: string }) =>
  call<ImportSummary>("import_ics", {
    path,
    calendarId: "calendarId" in target ? target.calendarId : null,
    newCalendarName: "newCalendarName" in target ? target.newCalendarName : null,
  });
/** Export one calendar (or all with null) through the save dialog; null if cancelled. */
export const exportIcs = (calendarId: string | null) => call<ExportResult | null>("export_ics", { calendarId });

/** Window event the UI fires itself after it changed calendars/labels. */
const LOCAL_DATA_EVENT = "calm:data-changed";

/** Tell every `onDataChanged` listener that data changed (UI-side writes). */
export function notifyDataChanged(): void {
  if (typeof window !== "undefined") window.dispatchEvent(new CustomEvent(LOCAL_DATA_EVENT));
}

/**
 * Call `cb` when stored data changed outside the caller's own request: a sync
 * pull changed rows (Tauri event `data-changed`), or a component changed
 * calendars/labels (`notifyDataChanged`). Reload what you show. Returns an
 * unsubscribe function.
 */
export function onDataChanged(cb: () => void): () => void {
  const unsubs: (() => void)[] = [];
  if (typeof window !== "undefined") {
    window.addEventListener(LOCAL_DATA_EVENT, cb);
    unsubs.push(() => window.removeEventListener(LOCAL_DATA_EVENT, cb));
  }
  if (isTauri) {
    const p = listen("data-changed", () => cb());
    unsubs.push(() => void p.then((un) => un()));
  }
  return () => unsubs.forEach((u) => u());
}

/** Call `cb` with every `sync-status` update. Returns an unsubscribe function. */
export function onSyncStatus(cb: (s: SyncStatus) => void): () => void {
  if (!isTauri) return mock.onSyncStatus(cb);
  const p = listen<SyncStatus>("sync-status", (e) => cb(e.payload));
  return () => void p.then((un) => un());
}

/** Which occurrence to open (payload of the Rust `open-occurrence` event). */
export interface OpenTarget {
  event_id: string;
  recurrence_id: string | null;
  /** The day to show, "YYYY-MM-DD" (may be empty: then use the occurrence's own start). */
  date: string;
}

/**
 * Call `cb` when Rust asks to open an occurrence: a reminder notification or
 * a menu-bar line was clicked. Only inside Tauri (no-op in the browser mock).
 * Returns an unsubscribe function.
 */
export function onOpenOccurrence(cb: (t: OpenTarget) => void): () => void {
  if (!isTauri) return () => {};
  const p = listen<OpenTarget>("open-occurrence", (e) => cb(e.payload));
  return () => void p.then((un) => un());
}
