// The shapes this package shares with its hosts (the Mac app and the Android
// WebView) and with the server. Names match spec §2 exactly, because the same
// rows travel through SQLite, Postgres, the sync JSON, Rust and Kotlin; if a
// name differs anywhere, a field silently goes missing in one of them.
//
// Only the fields the editor reads or writes are listed. Hosts may pass rows
// with more fields (version, change_seq, …); the editor ignores them.

// ---------------------------------------------------------------------------
// Rich text (spec §6)
// ---------------------------------------------------------------------------

/** Inline formatting on a run. Every key is optional; absent = off. */
export interface Marks {
  b?: boolean; // bold
  i?: boolean; // italic
  s?: boolean; // strikethrough
  u?: boolean; // underline
  c?: boolean; // inline code
  link?: string; // url
  color?: string; // tint name, e.g. "blue"
  bg?: string; // tint name, used as a highlight
}

/** A stretch of text that shares the same marks. */
export interface TextRun {
  t: string;
  m?: Marks;
}

/** An inline link to another page. It has no `t`: the title is looked up. */
export interface MentionRun {
  mention: { page_id: string };
  m?: Marks;
}

export type Run = TextRun | MentionRun;

/** Rich text = a list of runs. `[]` is empty text. */
export type RichText = Run[];

// ---------------------------------------------------------------------------
// Rows (spec §2)
// ---------------------------------------------------------------------------

/** Every block type of spec §5, spelled exactly as stored. */
export type BlockType =
  | "paragraph"
  | "heading_1"
  | "heading_2"
  | "heading_3"
  | "bulleted_list_item"
  | "numbered_list_item"
  | "to_do"
  | "toggle"
  | "quote"
  | "callout"
  | "divider"
  | "code"
  | "mermaid"
  | "image"
  | "file"
  | "bookmark"
  | "page_link"
  | "linked_view"
  | "table_of_contents";

/** A JSON object (block `attrs`, view `config`, …). */
export type JsonObject = { [key: string]: unknown };

/** One row of the `blocks` table. */
export interface BlockRow {
  id: string;
  page_id: string;
  parent_block_id: string | null;
  position: string;
  type: BlockType;
  text: RichText;
  attrs: JsonObject;
  ada_unreviewed: boolean;
  conflict_of: string | null;
  deleted_at?: string | null;
  version?: number;
  created_at?: string;
  updated_at?: string;
}

/** One row of the `pages` table (only the fields the editor needs). */
export interface PageRow {
  id: string;
  title: string;
  icon?: string | null;
  ada_unreviewed?: boolean;
  deleted_at?: string | null;
  [field: string]: unknown;
}

/** Anything `applyRemote` accepts: page rows and block rows. */
export type Row = PageRow | BlockRow;

/**
 * A change the editor wants saved, shaped like a sync mutation (spec §9)
 * minus the bookkeeping the host adds (`mutation_id`, `base_version`).
 * `fields` holds only the fields that changed. A new block lists all its fields.
 */
export interface RowPatch {
  table: "blocks" | "pages";
  row_id: string;
  op: "upsert" | "delete";
  fields: JsonObject;
}

// ---------------------------------------------------------------------------
// Block attrs that hosts produce (spec §5)
// ---------------------------------------------------------------------------

export interface BookmarkAttrs {
  url: string;
  title: string | null;
  description: string | null;
  image_url: string | null;
  site: string | null;
}

export interface PageSummary {
  id: string;
  title: string;
  icon: string | null;
}

// ---------------------------------------------------------------------------
// Host interface (spec §12)
// ---------------------------------------------------------------------------

/** What the editor asks of the app hosting it. */
export interface EditorHost {
  /** Block/page changes as row patches; the host puts them in its outbox. */
  onMutations(m: RowPatch[]): void;
  /** Store a file as an asset (the host uploads it before pushing the block). */
  uploadFile(f: File): Promise<{ sha256: string; width?: number; height?: number }>;
  /** A URL the WebView/browser can load the asset from. */
  assetUrl(sha256: string): string;
  /** For `@` mentions and page links. */
  searchPages(q: string): Promise<PageSummary[]>;
  openPage(id: string): void;
  /** Fetched by the client that pastes the link (spec §5 bookmark). */
  fetchBookmark(url: string): Promise<BookmarkAttrs | null>;
  /**
   * Host renders a database view into `el`; returns a cleanup function.
   * `update(patch)` merges `patch` into the block's attrs (e.g. `{config}` when
   * the person edits the linked view's own filter inside the page); the block
   * is then re-rendered with the new attrs.
   */
  renderLinkedView?(el: HTMLElement, attrs: JsonObject, update: (patch: JsonObject) => void): () => void;
  /**
   * Optional addition (see spec "Decisions made while building"): the title
   * and icon of a page id, so mentions and page links can show a name.
   * Without it they show "Untitled" until the user picks the page again.
   */
  resolvePage?(id: string): PageSummary | null;
  /**
   * Optional: draw something into `el`, which sits right under the page title
   * (outside the document: never saved, not editable). The Mac shows a database
   * row's properties there. Returns a cleanup function.
   */
  renderTitleAccessory?(el: HTMLElement): () => void;
}

export type Theme = "light" | "dark";

export interface EditorOptions {
  page: PageRow;
  blocks: BlockRow[];
  theme: Theme;
  host: EditorHost;
  /**
   * How long typing must pause before patches are emitted (ms). Typing a word
   * yields one patch per block instead of one per key. Default 300.
   */
  flushDelayMs?: number;
}

/** What `createEditor` returns (spec §12) plus `flush`, handy for hosts and tests. */
export interface EditorHandle {
  applyRemote(rows: Row[]): void;
  setTheme(t: Theme): void;
  focusBlock(id: string): void;
  destroy(): void;
  /** Emit any pending patches now (also happens on blur and destroy). */
  flush(): void;
  /** Escape hatch for tests and advanced hosts: the ProseMirror view. */
  readonly view: import("prosemirror-view").EditorView;
}
