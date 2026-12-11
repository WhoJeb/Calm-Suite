// The shapes that travel between the Rust side (src-tauri) and the UI.
//
// Row field names match spec §2 exactly — the same names are used in SQLite,
// in the sync JSON, in Rust and in the editor package — so a row from Rust can
// be handed to the editor (or back) as it is. Every row also carries the sync
// bookkeeping (`version`, `created_at`, `updated_at`, `deleted_at`).

import type { BlockRow, BookmarkAttrs, JsonObject, RowPatch, RichText } from "@calm/notes-editor";

export type { BlockRow, BookmarkAttrs, JsonObject, RowPatch, RichText };

export interface RowMeta {
  id: string;
  version: number;
  created_at: string;
  updated_at: string;
  deleted_at: string | null;
}

export interface Page extends RowMeta {
  title: string;
  icon: string | null;
  cover: string | null;
  cover_position: number;
  database_id: string | null;
  is_database: boolean;
  is_template: boolean;
  template_of: string | null;
  journal_date: string | null;
  full_width: boolean;
  source: string;
  ada_unreviewed: boolean;
  /** Property values by property id (spec §4). Missing on tree pages. */
  props?: Record<string, unknown>;
}

export interface Placement extends RowMeta {
  page_id: string;
  parent_page_id: string | null;
  position: string;
  is_home: boolean;
}

export type Block = BlockRow & RowMeta;

export type PropertyType =
  | "title" | "text" | "number" | "select" | "multi_select" | "status" | "date" | "checkbox"
  | "url" | "email" | "phone" | "relation" | "rollup" | "formula" | "created_time" | "last_edited_time";

export interface SelectOption {
  id: string;
  name: string;
  colour?: string;
  glyph?: string;
}

export interface Property extends RowMeta {
  database_id: string;
  name: string;
  type: PropertyType;
  config: JsonObject;
  position: string;
}

export type ViewType = "table" | "board" | "list" | "calendar" | "timeline";

export interface ViewConfig {
  filter?: FilterNode | null;
  sorts?: { property: string; direction: "asc" | "desc" }[];
  group_by?: string | null;
  visible?: string[];
  widths?: Record<string, number>;
  board_property?: string | null;
  date_property?: string | null;
  end_property?: string | null;
  timeline_scale?: "day" | "week" | "month";
  /** Linked views only (spec decision): which renderer. */
  type?: ViewType;
}

export interface Condition {
  property: string;
  op: string;
  value?: unknown;
}
export type FilterNode = Condition | { and: FilterNode[] } | { or: FilterNode[] };

export interface View extends RowMeta {
  database_id: string;
  name: string;
  type: ViewType;
  config: ViewConfig;
  position: string;
}

export interface Favourite extends RowMeta {
  page_id: string;
  position: string;
}

export interface Sidebar {
  pages: Page[];
  placements: Placement[];
  favourites: Favourite[];
  row_counts: Record<string, number>;
  templates: Page[];
}

export interface PageData {
  page: Page;
  blocks: Block[];
  database: Page | null;
  properties: Property[];
}

export interface DatabaseData {
  page: Page;
  properties: Property[];
  views: View[];
  rows: Page[];
  templates: Page[];
}

/** A relation property elsewhere pointing at a database, with that database's rows (reverse columns, rollups). */
export interface IncomingRelation {
  property: Property;
  database: Page;
  rows: Page[];
}

/** One file of an export (relative path; text, or a copy of a cached asset). */
export interface ExportFile {
  path: string;
  text?: string;
  asset?: string;
}

export interface SearchHit {
  page_id: string;
  title: string;
  icon: string | null;
  snippet: string;
  database: string | null;
  is_database: boolean;
}

export interface Backlink {
  page_id: string;
  title: string;
  icon: string | null;
  block_id: string;
  snippet: string;
}

export type SyncState = "idle" | "syncing" | "offline" | "error" | "unpaired";

export interface SyncStatus {
  state: SyncState;
  last_synced_at: string | null;
  pending_count: number;
  message: string | null;
  server_url: string;
  device_name: string | null;
  paired: boolean;
}

export interface StoredAsset {
  sha256: string;
  width: number | null;
  height: number | null;
  mime: string;
}

/** What a sync changed (the `data-changed` event). */
export interface DataChanged {
  pages: string[];
  tables: string[];
}

export type ApiErrorKind = "not_found" | "invalid" | "conflict" | "network" | "data" | "db" | "internal";
