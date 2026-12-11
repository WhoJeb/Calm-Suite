// The ONLY place the UI talks to the Rust side.
//
// Each function calls a Tauri command (see src-tauri/src/commands.rs) with
// `invoke(name, args)`. Argument names are camelCase here; Tauri maps them to
// the snake_case parameters in Rust.
//
// Errors: Rust sends `{ kind, message }`; every function here rejects with an
// `ApiError` carrying that kind. `String(error)` gives the readable message.
//
// Events: Rust also TELLS the UI about things it didn't ask for (a sync
// pulled new rows, you came back from being idle, the hotkey was pressed).
// `onEvent` subscribes to those.
//
// When the page is opened in a normal browser (e.g. `npm run dev` without
// Tauri) there is no Rust side, so we fall back to a small in-memory mock
// (mock.ts). That is only for looking at the layout.

import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import * as mock from "./mock";
import type {
  ApiErrorKind,
  Away,
  Client,
  Entry,
  EntryInput,
  EntryView,
  Favourite,
  Project,
  ProjectInput,
  Recent,
  Settings,
  SyncStatus,
  Tag,
  Task,
  TimerInput,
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

/** Fields to change on a row (only the ones you pass are changed). */
type Changes = Record<string, unknown>;

// ---- entries ----
export const getRunning = () => call<EntryView | null>("get_running");
/** Entries whose day is between `from` and `to` (YYYY-MM-DD, inclusive), newest first. */
export const listEntries = (from: string, to: string) => call<EntryView[]>("list_entries", { from, to });
export const listRecent = () => call<Recent[]>("list_recent");
export const startTimer = (input: TimerInput) => call<EntryView>("start_timer", { input });
export const stopTimer = (at: string | null = null) => call<EntryView | null>("stop_timer", { at });
export const continueEntry = (id: string) => call<EntryView>("continue_entry", { id });
export const createEntry = (input: EntryInput) => call<EntryView>("create_entry", { input });
export const updateEntry = (id: string, changes: Changes) => call<EntryView>("update_entry", { id, changes });
/** Returns the deleted entry, for Undo (`restoreEntry`). */
export const deleteEntry = (id: string) => call<Entry>("delete_entry", { id });
export const restoreEntry = (entry: Entry) => call<EntryView>("restore_entry", { entry });
export const splitEntry = (id: string, at: string) => call<EntryView[]>("split_entry", { id, at });

// ---- projects, tasks, clients, tags, favourites ----
export const listProjects = () => call<Project[]>("list_projects");
export const createProject = (input: ProjectInput) => call<Project>("create_project", { input });
export const updateProject = (id: string, changes: Changes) => call<Project>("update_project", { id, changes });
export const deleteProject = (id: string) => call<void>("delete_project", { id });
export const listTasks = () => call<Task[]>("list_tasks");
export const createTask = (input: { project_id: string; name: string; estimate_minutes?: number | null; rate_cents?: number | null }) =>
  call<Task>("create_task", { input });
export const updateTask = (id: string, changes: Changes) => call<Task>("update_task", { id, changes });
export const deleteTask = (id: string) => call<void>("delete_task", { id });
export const listClients = () => call<Client[]>("list_clients");
export const createClient = (input: { name: string; rate_cents?: number | null }) => call<Client>("create_client", { input });
export const updateClient = (id: string, changes: Changes) => call<Client>("update_client", { id, changes });
export const listTags = () => call<Tag[]>("list_tags");
export const createTag = (input: { name: string; colour?: string | null }) => call<Tag>("create_tag", { input });
export const updateTag = (id: string, changes: Changes) => call<Tag>("update_tag", { id, changes });
export const deleteTag = (id: string) => call<void>("delete_tag", { id });
export const listFavourites = () => call<Favourite[]>("list_favourites");
export const createFavourite = (input: { description: string; project_id: string | null; task_id: string | null; tag_ids: string[]; billable: boolean }) =>
  call<Favourite>("create_favourite", { input });
export const deleteFavourite = (id: string) => call<void>("delete_favourite", { id });

// ---- settings and sync ----
export const getSettings = () => call<Settings>("get_settings");
export const updateSettings = (changes: Changes) => call<Settings>("update_settings", { changes });
export const syncStatus = () => call<SyncStatus>("sync_status");
export const syncNow = () => call<SyncStatus>("sync_now");
/** Pair with the server using its pairing code (the same code Calm Calendar uses). */
export const pairDevice = (serverUrl: string, pairingCode: string) => call<SyncStatus>("pair_device", { serverUrl, pairingCode });
/** Unpair; the note says when the server couldn't be told. */
export const unpairDevice = () => call<[SyncStatus, string | null]>("unpair_device");

// ---- idle ----
export const getPendingAway = () => call<Away | null>("get_pending_away");
export const resolveAway = (action: "keep" | "discard" | "stop") => call<void>("resolve_away", { action });

// ---- files ----
/** Writes into ~/Downloads and returns the full path. */
export async function saveCsv(filename: string, contents: string): Promise<string> {
  if (isTauri) return call<string>("save_csv", { filename, contents });
  // Browser preview: an ordinary download.
  const url = URL.createObjectURL(new Blob([contents], { type: "text/csv" }));
  const a = Object.assign(document.createElement("a"), { href: url, download: filename });
  a.click();
  URL.revokeObjectURL(url);
  return `Downloads/${filename}`;
}

// ---- events from Rust ----
export type EventName = "data-changed" | "sync-status" | "idle-away" | "focus-quick-start";

/** Subscribe to an event from Rust. Returns an unsubscribe function. */
export function onEvent<T>(name: EventName, handler: (payload: T) => void): () => void {
  if (!isTauri) return () => {};
  const off = listen<T>(name, (e) => handler(e.payload));
  return () => void off.then((f) => f());
}
