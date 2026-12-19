// The ONLY place the UI talks to the Rust side.
//
// Each function calls a Tauri command (src-tauri/src/commands.rs) with
// `invoke(name, args)`. Argument names are camelCase here; Tauri maps them to
// the snake_case parameters in Rust.
//
// Errors: Rust sends `{ kind, message }`; every function here rejects with an
// `ApiError` carrying that kind.
//
// Events: Rust also TELLS the UI about things it didn't ask for — a sync
// pulled new rows (`data-changed`), the sync state moved (`sync-status`).
// `onEvent` subscribes to those.
//
// Opened in a plain browser (`npm run dev` without Tauri) there is no Rust
// side, so calls go to an in-memory mock (mock.ts) instead. That is how the
// screenshots in docs/ are made.

import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { getCurrent as deepLinkCurrent, onOpenUrl } from "@tauri-apps/plugin-deep-link";
import * as mock from "./mock";
import type {
  ApiErrorKind, Backlink, DatabaseData, Page, PageData, RowPatch, SearchHit, Sidebar, StoredAsset, SyncStatus, Block,
  BookmarkAttrs, ExportFile, IncomingRelation,
} from "./types";

export const isTauri = typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;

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

// ---- reading ----
export const sidebar = () => call<Sidebar>("sidebar");
export const getPage = (id: string) => call<PageData>("get_page", { id });
/** Every block of the page, tombstones included (for editor.applyRemote). */
export const pageBlocksAll = (id: string) => call<Block[]>("page_blocks_all", { id });
export const getDatabase = (id: string) => call<DatabaseData>("get_database", { id });
/** Relation properties in other databases that point at this one (for reverse columns and rollups). */
export const relationsTo = (id: string) => call<IncomingRelation[]>("relations_to", { id });
export const trash = () => call<Page[]>("trash");
export const backlinks = (id: string) => call<Backlink[]>("backlinks", { id });
export const search = (q: string, limit = 20) => call<SearchHit[]>("search", { q, limit });
export const recents = (limit = 8) => call<Page[]>("recents", { limit });
export const touchRecent = (id: string) => call<void>("touch_recent", { id });

// ---- writing ----
/** Save row patches (from the editor or the UI) in one transaction. */
export const applyPatches = (patches: RowPatch[]) => call<number>("apply_patches", { patches });
export const createPage = (parent: string | null, title: string, icon: string | null = null) => call<string>("create_page", { parent, title, icon });
export const createDatabase = (parent: string | null, title: string) => call<string>("create_database", { parent, title });
export const deletePage = (id: string) => call<void>("delete_page", { id });
export const restorePage = (id: string) => call<void>("restore_page", { id });
export const createFromTemplate = (template: string, target: { parent_page_id?: string | null; title?: string } = {}) =>
  call<string>("create_from_template", { template, target });
export const setTemplate = (id: string, on: boolean) => call<void>("set_template", { id, on });
/** Today's note (made if missing). `day` is the local date YYYY-MM-DD. */
export const dailyNote = (day: string) => call<string>("daily_note", { day });
export const fetchBookmark = (url: string) => call<BookmarkAttrs>("fetch_bookmark", { url });

/**
 * Keep a pasted/dropped file. In the app the bytes go as the raw request
 * body (fast, no JSON), with the name, type and image size in headers.
 */
export async function storeAsset(file: File, width?: number, height?: number): Promise<StoredAsset> {
  if (!isTauri) return mock.storeAsset(file, width, height);
  const headers: Record<string, string> = {
    "x-filename": encodeURIComponent(file.name || "file"),
    "x-mime": file.type || "",
  };
  if (width) headers["x-width"] = String(width);
  if (height) headers["x-height"] = String(height);
  try {
    return await invoke<StoredAsset>("store_asset", new Uint8Array(await file.arrayBuffer()), { headers });
  } catch (e) {
    throw toApiError(e);
  }
}

/** Where the web view loads an asset from (served by lib.rs from the local cache). */
export function assetUrl(sha256: string): string {
  return isTauri ? `calm-asset://localhost/${sha256}` : mock.assetUrl(sha256);
}

// ---- export (issue #33) ----
/**
 * Write an export to ~/Downloads and reveal it in Finder: one file (`folder`
 * false, `files[0]`) or a folder of files. Resolves to the path written.
 */
export const exportFiles = (name: string, folder: boolean, files: ExportFile[]) => call<string>("export_files", { name, folder, files });
/** The macOS print panel for the window (its PDF button saves a PDF). */
export const printPage = () => (isTauri ? call<void>("print_page") : Promise.resolve(window.print()));

// ---- sync ----
export const syncStatus = () => call<SyncStatus>("sync_status");
export const syncNow = () => call<void>("sync_now");
export const pair = (serverUrl: string, pairingCode: string) => call<SyncStatus>("pair", { serverUrl, pairingCode });
export const unpair = () => call<SyncStatus>("unpair");
export const reindex = () => call<void>("reindex");
export const dataFolder = () => call<string>("data_folder");

/** Subscribe to an event from Rust; returns the unsubscribe function. */
export async function onEvent<T>(name: "data-changed" | "sync-status", handler: (payload: T) => void): Promise<() => void> {
  if (!isTauri) return mock.onEvent(name, handler as (p: unknown) => void);
  return listen<T>(name, (e) => handler(e.payload));
}

// ---- calm-notes:// links (deeplink.ts parses them) ----

/** The URLs the app was launched with (cold start), if any. */
export async function launchUrls(): Promise<string[]> {
  if (!isTauri) return mock.launchUrls();
  return (await deepLinkCurrent().catch(() => null)) ?? [];
}

/** URLs opened while the app runs (macOS forwards them to this window). */
export async function onUrls(handler: (urls: string[]) => void): Promise<() => void> {
  if (!isTauri) return () => {};
  return onOpenUrl(handler);
}
