// The app's shared state and the actions that change it.
//
// One object (`app`) holds what several parts of the window need: the tree
// (sidebar data), where you are (route + the path you came through, for
// breadcrumbs), whether the inspector or palette is open, the sync status and
// the keys that work in the open view (shown in the ⌘K footer). Svelte 5 "runes" make it reactive: `$state` fields
// re-render whatever reads them when they change. The file ends in
// `.svelte.ts` so the Svelte compiler handles those runes outside a component.
//
// Every write goes through api.ts to Rust, which saves it and queues it for
// sync. After a write we reload the sidebar (cheap; a few hundred rows) —
// simpler than patching our copy and always right.

import { SvelteMap, SvelteSet } from "svelte/reactivity";
import * as api from "./api";
import { homePath, endPosition } from "./tree";
import { today } from "./format";
import { lastPageId } from "./deeplink";
import { systemDark } from "./theme";
import { idSwatch } from "./look";
import { generateKeyBetween, newId, sortByPosition } from "@calm/notes-editor";
import type { EditorHandle } from "@calm/notes-editor";
import type { Page, PageData, Placement, RowPatch, Sidebar, SyncStatus } from "./types";

export type Route = { kind: "page"; id: string; via: string[] } | { kind: "trash" } | { kind: "settings" } | { kind: "home" };

export interface Hint {
  keys: string[];
  label: string;
}

const EXPANDED_KEY = "calm.notes.expanded";
const INSPECTOR_KEY = "calm.notes.inspector";

function loadExpanded(): string[] {
  try {
    return JSON.parse(localStorage.getItem(EXPANDED_KEY) ?? "[]");
  } catch {
    return [];
  }
}

class App {
  sidebar = $state<Sidebar>({ pages: [], placements: [], favourites: [], row_counts: {}, templates: [] });
  route = $state<Route>({ kind: "home" });
  inspector = $state(true);
  paletteOpen = $state(false);
  /** ⌘K "Import CSV as a new database…" (the dialog lives in +page.svelte). */
  csvImportOpen = $state(false);
  /** Set by ⌘⇧B: the inspector scrolls to backlinks. */
  focusSection = $state<"properties" | "backlinks" | "outline" | null>(null);
  sync = $state<SyncStatus | null>(null);
  dark = $state(false);
  /** Bumped when a sync changed rows of the current page/database: views reload. */
  remoteTick = $state(0);
  changedPages = $state<string[]>([]);
  /** What keys do right now (set by the open view; listed in the ⌘K footer). */
  hints = $state<Hint[]>([]);
  /** How the open view stands, e.g. "edited 2m ago · 612 w" (shown under its panel / table). */
  status = $state("");
  error = $state<string | null>(null);
  /** A quiet one-line message, shown as a toast ("Exported to ~/Downloads/Tasks.csv"). */
  notice = $state<string | null>(null);
  expanded = new SvelteSet<string>(loadExpanded());
  /** The open page's rows (PageView keeps them current as you type; the inspector reads them). */
  current = $state<PageData | null>(null);
  /** The open page's editor, for the outline (jump to a heading) and the Ada review. */
  editor: EditorHandle | null = null;

  private back: Route[] = [];
  private forward: Route[] = [];

  pageById = $derived(new Map(this.sidebar.pages.map((p) => [p.id, p])));

  constructor() {
    try {
      this.inspector = localStorage.getItem(INSPECTOR_KEY) !== "0";
    } catch {
      /* defaults */
    }
  }

  async start() {
    this.dark = systemDark();
    if (typeof matchMedia !== "undefined") {
      matchMedia("(prefers-color-scheme: dark)").addEventListener("change", (e) => (this.dark = e.matches));
    }
    await this.reload();
    this.sync = await api.syncStatus().catch(() => null);
    await api.onEvent<SyncStatus>("sync-status", (s) => (this.sync = s));
    await api.onEvent<{ pages: string[]; tables: string[] }>("data-changed", (d) => {
      this.changedPages = d.pages;
      this.remoteTick++;
      void this.reload();
    });
    // A calm-notes://page/<id> link opened while running (issue #58). An
    // unknown id lands on the page view's own "not found".
    await api.onUrls((urls) => {
      const id = lastPageId(urls);
      if (id && id !== this.pageId) this.open(id);
    }).catch(() => {});
    // Launched by such a link: open that page instead of the last one.
    const linked = lastPageId(await api.launchUrls());
    if (linked) {
      if (linked !== this.pageId) this.open(linked);
      return;
    }
    // Open where you were, else the first favourite, else the first page.
    const last = (() => {
      try {
        return localStorage.getItem("calm.notes.last");
      } catch {
        return null;
      }
    })();
    const first = last && this.pageById.has(last) ? last : (this.sidebar.favourites[0]?.page_id ?? this.topPages()[0]?.id);
    if (first) this.open(first, undefined, false);
  }

  async reload() {
    try {
      this.sidebar = await api.sidebar();
    } catch (e) {
      this.fail(e);
    }
  }

  fail(e: unknown) {
    this.error = String(e);
    setTimeout(() => (this.error = null), 6000);
  }

  toast(message: string) {
    this.notice = message;
    setTimeout(() => {
      if (this.notice === message) this.notice = null;
    }, 6000);
  }

  /** Titles of pages the tree doesn't hold (database rows), learnt as views load them. */
  private extraTitles = new SvelteMap<string, string>();

  rememberTitles(pages: { id: string; title: string }[]) {
    for (const p of pages) if (this.extraTitles.get(p.id) !== p.title) this.extraTitles.set(p.id, p.title);
  }

  title(id: string): string {
    return this.pageById.get(id)?.title || this.extraTitles.get(id) || "Untitled";
  }

  topPages(): Page[] {
    const top = sortByPosition(this.sidebar.placements.filter((p) => !p.parent_page_id));
    return top.map((p) => this.pageById.get(p.page_id)).filter((p): p is Page => !!p);
  }

  /** The current page id, if a page is open. */
  get pageId(): string | null {
    return this.route.kind === "page" ? this.route.id : null;
  }

  // ---- navigation ----

  /**
   * Open a page. `via` is the path of page ids you came through (the tree
   * passes the row's path); without it the breadcrumb follows home placements.
   */
  open(id: string, via?: string[], remember = true) {
    const path = via ?? homePath(id, this.sidebar.placements);
    const next: Route = { kind: "page", id, via: path };
    this.go(next, remember);
    // Make the page visible in the tree: expand the placements along the path.
    for (let i = 0; i < path.length - 1; i++) {
      const pl = this.sidebar.placements.find((p) => p.page_id === path[i + 1] && p.parent_page_id === path[i]);
      const parentPl = this.sidebar.placements.find((p) => p.page_id === path[i] && (i === 0 ? !p.parent_page_id : p.parent_page_id === path[i - 1]));
      if (pl && parentPl) this.expanded.add(parentPl.id);
    }
    this.saveExpanded();
    void api.touchRecent(id).catch(() => {});
    try {
      localStorage.setItem("calm.notes.last", id);
    } catch {
      /* ignore */
    }
  }

  go(next: Route, remember = true) {
    if (remember && this.route.kind !== "home") this.back.push(this.route);
    if (remember) this.forward = [];
    this.route = next;
  }

  goBack() {
    const r = this.back.pop();
    if (r) {
      this.forward.push(this.route);
      this.route = r;
    }
  }

  goForward() {
    const r = this.forward.pop();
    if (r) {
      this.back.push(this.route);
      this.route = r;
    }
  }

  toggleExpanded(placementId: string) {
    if (this.expanded.has(placementId)) this.expanded.delete(placementId);
    else this.expanded.add(placementId);
    this.saveExpanded();
  }

  private saveExpanded() {
    try {
      localStorage.setItem(EXPANDED_KEY, JSON.stringify([...this.expanded]));
    } catch {
      /* ignore */
    }
  }

  toggleInspector() {
    this.inspector = !this.inspector;
    try {
      localStorage.setItem(INSPECTOR_KEY, this.inspector ? "1" : "0");
    } catch {
      /* ignore */
    }
  }

  // ---- writes ----

  async patch(patches: RowPatch[] | { table: string; row_id: string; op: "upsert" | "delete"; fields: Record<string, unknown> }[]) {
    try {
      await api.applyPatches(patches as RowPatch[]);
    } catch (e) {
      this.fail(e);
      throw e;
    }
  }

  async newPage(parent: string | null = null, title = "") {
    try {
      const id = await api.createPage(parent, title, "¶");
      await this.reload();
      if (parent) {
        const pl = this.sidebar.placements.find((p) => p.page_id === parent);
        if (pl) this.expanded.add(pl.id);
      }
      this.open(id);
      return id;
    } catch (e) {
      this.fail(e);
    }
  }

  async newDatabase(parent: string | null = null, title = "Untitled database") {
    try {
      const id = await api.createDatabase(parent, title);
      await this.reload();
      this.open(id);
      return id;
    } catch (e) {
      this.fail(e);
    }
  }

  async fromTemplate(template: string, parent: string | null = null) {
    try {
      const id = await api.createFromTemplate(template, { parent_page_id: parent });
      await this.reload();
      this.open(id);
    } catch (e) {
      this.fail(e);
    }
  }

  /** ⌘D: today's note in the Journal (made on first use). */
  async today() {
    try {
      const id = await api.dailyNote(today());
      await this.reload();
      this.open(id);
    } catch (e) {
      this.fail(e);
    }
  }

  async deletePage(id: string) {
    try {
      await api.deletePage(id);
      if (this.pageId === id) {
        const via = this.route.kind === "page" ? this.route.via : [];
        const parent = via.length > 1 ? via[via.length - 2] : null;
        if (parent) this.open(parent, via.slice(0, -1), false);
        else this.route = { kind: "home" };
      }
      await this.reload();
    } catch (e) {
      this.fail(e);
    }
  }

  async restore(id: string) {
    try {
      await api.restorePage(id);
      await this.reload();
    } catch (e) {
      this.fail(e);
    }
  }

  /** A page's swatch (the small square in lists): a database row takes its database's. */
  colourOf(id: string): string {
    const p = this.pageById.get(id);
    return idSwatch(p?.database_id ?? id);
  }

  isFavourite(id: string): boolean {
    return this.sidebar.favourites.some((f) => f.page_id === id);
  }

  async toggleFavourite(id: string) {
    const fav = this.sidebar.favourites.find((f) => f.page_id === id);
    if (fav) {
      await this.patch([{ table: "favourites", row_id: fav.id, op: "delete", fields: {} }]);
    } else {
      const last = sortByPosition(this.sidebar.favourites).at(-1)?.position ?? null;
      await this.patch([{ table: "favourites", row_id: newId(), op: "upsert", fields: { page_id: id, position: generateKeyBetween(last, null) } }]);
    }
    await this.reload();
  }

  /** "Also show in…": one more placement for the page (multi-homing). */
  async alsoShowIn(pageId: string, parent: string | null) {
    const exists = this.sidebar.placements.some((p) => p.page_id === pageId && (p.parent_page_id ?? null) === parent);
    if (exists) return;
    await this.patch([{ table: "placements", row_id: newId(), op: "upsert", fields: { page_id: pageId, parent_page_id: parent, position: endPosition(parent, this.sidebar.placements), is_home: false } }]);
    await this.reload();
  }

  /** Remove one placement (the page stays, shown elsewhere). The last one can't go: delete the page instead. */
  async removePlacement(pl: Placement) {
    const others = this.sidebar.placements.filter((p) => p.page_id === pl.page_id && p.id !== pl.id);
    if (!others.length) return this.deletePage(pl.page_id);
    const patches: RowPatch[] = [{ table: "placements", row_id: pl.id, op: "delete", fields: {} } as unknown as RowPatch];
    // Keep exactly one home: hand it to another placement.
    if (pl.is_home) patches.push({ table: "placements", row_id: others[0].id, op: "upsert", fields: { is_home: true } } as unknown as RowPatch);
    await this.patch(patches);
    await this.reload();
  }

  async movePlacement(pl: Placement, to: { parent_page_id: string | null; position: string }) {
    await this.patch([{ table: "placements", row_id: pl.id, op: "upsert", fields: to }]);
    if (to.parent_page_id) {
      const parentPl = this.sidebar.placements.find((p) => p.page_id === to.parent_page_id);
      if (parentPl) this.expanded.add(parentPl.id);
    }
    await this.reload();
  }

  async setPageFields(id: string, fields: Record<string, unknown>) {
    await this.patch([{ table: "pages", row_id: id, op: "upsert", fields }]);
    await this.reload();
  }
}

export const app = new App();
