// Browser-only stand-in for the Rust commands, used when the UI runs outside
// Tauri (plain `npm run dev`, and the Playwright screenshots in docs/). It keeps
// the §2 tables in memory, filled with the sample content of the Meridian
// mockups, and applies row patches the way `mutation.rs` does (page `prop:<id>`
// fields into `props`, tombstones on delete). No sync, no FTS5: search is a
// plain substring match. Never used inside the real app.

import type {
  Backlink, Block, BookmarkAttrs, DatabaseData, Page, PageData, Placement, Property, RowPatch, SearchHit, Sidebar,
  StoredAsset, SyncStatus, View, Favourite, RichText,
} from "./types";
import { today, isoDate } from "./format";

type Row = Record<string, unknown> & { id: string; version: number; created_at: string; updated_at: string; deleted_at: string | null };
type TableName = "pages" | "placements" | "blocks" | "properties" | "views" | "favourites" | "assets";

const tables: Record<TableName, Map<string, Row>> = {
  pages: new Map(), placements: new Map(), blocks: new Map(), properties: new Map(), views: new Map(), favourites: new Map(), assets: new Map(),
};

const DEFAULTS: Record<TableName, Record<string, unknown>> = {
  pages: { title: "", icon: null, cover: null, cover_position: 50, database_id: null, is_database: false, is_template: false, template_of: null, journal_date: null, full_width: false, source: "mac", ada_unreviewed: false, props: {} },
  placements: { page_id: "", parent_page_id: null, position: "a0", is_home: false },
  blocks: { page_id: "", parent_block_id: null, position: "a0", type: "paragraph", text: [], attrs: {}, ada_unreviewed: false, conflict_of: null },
  properties: { database_id: "", name: "", type: "text", config: {}, position: "a0" },
  views: { database_id: "", name: "", type: "table", config: {}, position: "a0" },
  favourites: { page_id: "", position: "a0" },
  assets: { sha256: "", mime: "application/octet-stream", bytes: 0, filename: "", width: null, height: null },
};

let clockMs = Date.now() - 3 * 86_400_000;
const stampNow = () => new Date().toISOString();
const uuid = () => crypto.randomUUID();
const clone = <T>(v: T): T => JSON.parse(JSON.stringify(v));

function put(table: TableName, id: string, fields: Record<string, unknown>, when?: string): Row {
  const ts = when ?? new Date((clockMs += 60_000)).toISOString();
  const row = { ...clone(DEFAULTS[table]), ...fields, id, version: 1, created_at: ts, updated_at: ts, deleted_at: null } as Row;
  tables[table].set(id, row);
  return row;
}

function applyPatch(p: RowPatch): boolean {
  const table = p.table as TableName;
  const map = tables[table];
  if (!map) throw { kind: "invalid", message: `unknown table ${p.table}` };
  const cur = map.get(p.row_id);
  const ts = stampNow();
  if (p.op === "delete") {
    if (!cur || cur.deleted_at) return false;
    cur.deleted_at = ts;
    cur.updated_at = ts;
    return true;
  }
  const row = cur ?? put(table, p.row_id, {}, ts);
  if (cur?.deleted_at) {
    // Restore (edit beats delete) and bring back what went with it.
    const stamp = cur.deleted_at;
    cur.deleted_at = null;
    if (table === "pages") for (const t of ["blocks", "placements", "favourites"] as TableName[]) for (const r of tables[t].values()) if (r.page_id === cur.id && r.deleted_at === stamp) r.deleted_at = null;
  }
  for (const [k, v] of Object.entries(p.fields ?? {})) {
    if (k.startsWith("prop:")) {
      const props = { ...((row.props as Record<string, unknown>) ?? {}) };
      if (v === null) delete props[k.slice(5)];
      else props[k.slice(5)] = v;
      row.props = props;
    } else {
      row[k] = clone(v);
    }
  }
  row.updated_at = ts;
  return true;
}

const live = (t: TableName) => [...tables[t].values()].filter((r) => !r.deleted_at);
const pageRow = (id: string) => tables.pages.get(id) as unknown as Page | undefined;

function plain(text: unknown): string {
  return ((text as RichText) ?? []).map((r) => ("t" in r ? r.t : "mention" in r ? (pageRow(r.mention.page_id)?.title ?? "") : "")).join("");
}

function endPos(parent: string | null): string {
  const n = live("placements").filter((p) => (p.parent_page_id ?? null) === parent).length;
  return `a${n.toString(36)}`;
}

// ---------------------------------------------------------------------------
// Sample content (the mockups' world)
// ---------------------------------------------------------------------------

const ids = {
  work: uuid(), projects: uuid(), calmNotes: uuid(), design: uuid(), syncProto: uuid(), iconBrief: uuid(), calmTime: uuid(),
  meetings: uuid(), home: uuid(), reading: uuid(), garden: uuid(), roadmap: uuid(), weekly: uuid(),
  tasks: uuid(), projectsDb: uuid(), readingList: uuid(), plantings: uuid(), recipes: uuid(), journal: uuid(), template: uuid(),
};
const P = {
  name: uuid(), status: uuid(), due: uuid(), effort: uuid(), project: uuid(), tags: uuid(), modified: uuid(),
  // Phase 3: a relation Tasks → Projects (its reverse column "Tasks" is computed on Projects),
  // a rollup over it, and a formula.
  projects: uuid(), daysLeft: uuid(), pEffort: uuid(), pOpen: uuid(), pLead: uuid(),
};
const O = {
  todo: uuid(), doing: uuid(), review: uuid(), done: uuid(),
  pNotes: uuid(), pTime: uuid(), pHome: uuid(), pGarden: uuid(), pReading: uuid(),
  tDesign: uuid(), tSync: uuid(), tRitual: uuid(), tSearch: uuid(), tData: uuid(), tOutside: uuid(), tServer: uuid(),
};

function t(s: string, m?: Record<string, unknown>) {
  return m ? { t: s, m } : { t: s };
}

function seed() {
  const page = (id: string, title: string, icon: string | null, parent: string | null, extra: Record<string, unknown> = {}) => {
    put("pages", id, { title, icon, ...extra });
    if (parent !== undefined) put("placements", uuid(), { page_id: id, parent_page_id: parent, position: endPos(parent), is_home: true });
  };
  page(ids.work, "Work", "■", null);
  page(ids.projects, "Projects", "■", ids.work);
  page(ids.calmNotes, "Calm Notes", "■", ids.projects);
  page(ids.design, "Design review", "¶", ids.calmNotes, { database_id: ids.tasks });
  page(ids.syncProto, "Sync protocol", "¶", ids.calmNotes);
  page(ids.iconBrief, "Icon brief", "¶", ids.calmNotes, { ada_unreviewed: true, source: "ada" });
  page(ids.calmTime, "Calm Time", "■", ids.projects);
  page(ids.meetings, "Meetings", "■", ids.work);
  page(ids.home, "Home", "○", null);
  page(ids.reading, "Reading", "▲", null);
  page(ids.garden, "Garden", "◆", null);
  page(ids.roadmap, "Calm roadmap", "■", ids.work);
  page(ids.weekly, "Weekly plan", "¶", ids.meetings);
  for (let i = 0; i < 3; i++) page(uuid(), ["Standup notes", "Retro", "1:1 with Sam"][i], "¶", ids.meetings);
  for (const [title, parent] of [["Seed list", ids.garden], ["Pruning calendar", ids.garden], ["Kitchen", ids.home]] as const) page(uuid(), title, "¶", parent);

  // Databases
  const db = (id: string, title: string, icon: string) => {
    put("pages", id, { title, icon, is_database: true });
    put("placements", uuid(), { page_id: id, parent_page_id: null, position: endPos(null), is_home: true });
    put("properties", uuid(), { database_id: id, name: "Name", type: "title", position: "a0" });
  };
  db(ids.tasks, "Tasks", "⌗");
  tables.properties.delete([...tables.properties.values()].find((p) => p.database_id === ids.tasks)!.id);
  put("properties", P.name, { database_id: ids.tasks, name: "Name", type: "title", position: "a0" });
  put("properties", P.status, { database_id: ids.tasks, name: "Status", type: "status", position: "a1", config: {
    options: [
      { id: O.todo, name: "To do", glyph: "○", colour: "grey" }, { id: O.doing, name: "Doing", glyph: "◆", colour: "orange" },
      { id: O.review, name: "Review", glyph: "●", colour: "green" }, { id: O.done, name: "Done", glyph: "■", colour: "green" },
    ],
    groups: { todo: [O.todo], doing: [O.doing, O.review], done: [O.done] },
  } });
  put("properties", P.due, { database_id: ids.tasks, name: "Due", type: "date", position: "a2" });
  put("properties", P.effort, { database_id: ids.tasks, name: "Effort", type: "number", position: "a3", config: { format: "integer" } });
  put("properties", P.project, { database_id: ids.tasks, name: "Project", type: "select", position: "a4", config: { options: [
    { id: O.pNotes, name: "Calm Notes", glyph: "■", colour: "green" }, { id: O.pTime, name: "Calm Time", glyph: "■", colour: "purple" },
    { id: O.pHome, name: "Home", glyph: "○", colour: "blue" }, { id: O.pGarden, name: "Garden", glyph: "◆", colour: "yellow" },
    { id: O.pReading, name: "Reading", glyph: "▲", colour: "orange" },
  ] } });
  put("properties", P.tags, { database_id: ids.tasks, name: "Tags", type: "multi_select", position: "a5", config: { options: [
    { id: O.tDesign, name: "design", glyph: "○" }, { id: O.tSync, name: "sync", glyph: "○" }, { id: O.tRitual, name: "ritual", glyph: "○" },
    { id: O.tSearch, name: "search", glyph: "○" }, { id: O.tData, name: "data", glyph: "○" }, { id: O.tOutside, name: "outside", glyph: "○" },
    { id: O.tServer, name: "server", glyph: "○" },
  ] } });
  put("properties", P.modified, { database_id: ids.tasks, name: "Modified", type: "last_edited_time", position: "a6" });

  const task = (title: string, status: string, due: string, effort: number, project: string, tags: string[], ada = false, id = uuid()) => {
    const ex = tables.pages.get(id);
    const props = { [P.status]: status, [P.due]: { start: due, end: null, tz: null }, [P.effort]: effort, [P.project]: project, [P.tags]: tags };
    if (ex) Object.assign(ex, { props });
    else put("pages", id, { title, database_id: ids.tasks, props, ada_unreviewed: ada, source: ada ? "ada" : "mac" });
  };
  task("Quiet sync indicator", O.doing, "2026-12-12", 3, O.pNotes, [O.tDesign, O.tSync]);
  task("Board grouping by status", O.doing, "2026-12-13", 2, O.pNotes, [O.tDesign]);
  task("Weekly review template", O.doing, "2026-12-10", 1, O.pHome, [O.tRitual]);
  task("Design review", O.doing, "2026-12-14", 3, O.pNotes, [O.tDesign, O.tSync], false, ids.design);
  task("Slash menu shortcuts", O.review, "2026-12-10", 1, O.pNotes, [O.tDesign]);
  task("Icon set for page types", O.todo, "2026-12-14", 1, O.pNotes, [O.tDesign]);
  task("Search filters panel", O.todo, "2026-12-18", 3, O.pNotes, [O.tSearch]);
  task("Import Notion export", O.todo, "2026-12-19", 5, O.pNotes, [O.tData], true);
  task("Pair Pixel with Tower", O.todo, "2026-12-20", 1, O.pTime, [O.tSync]);
  task("Prune the roses", O.todo, "2026-12-20", 2, O.pGarden, [O.tOutside]);
  task("Order seed catalogue", O.todo, "2026-12-22", 1, O.pGarden, [], true);
  task("Mermaid theme tokens", O.todo, "2026-12-23", 2, O.pNotes, [O.tDesign]);
  task("Pairing screen copy", O.todo, "2026-12-21", 1, O.pNotes, []);
  task("Back up Tower appdata", O.todo, "2026-12-28", 1, O.pHome, [O.tServer]);
  task("Year-end reading review", O.todo, "2026-12-31", 2, O.pReading, [O.tRitual]);
  task("Draft the sync protocol", O.done, "2026-12-02", 3, O.pNotes, [O.tSync]);
  task("Choose the editor engine", O.done, "2026-12-04", 2, O.pNotes, []);

  const openThisMonth = {
    filter: { and: [
      { property: P.status, op: "is_not", value: O.done },
      { property: P.due, op: "before", value: "2026-12-31" },
      { or: [{ property: P.project, op: "is", value: O.pNotes }, { property: P.effort, op: "<=", value: 2 }] },
    ] },
    sorts: [{ property: P.due, direction: "asc" }, { property: P.effort, direction: "desc" }],
    group_by: P.status,
    visible: [P.status, P.due, P.effort, P.project, P.tags, P.modified],
    widths: { [P.name]: 300 },
  };
  put("views", uuid(), { database_id: ids.tasks, name: "Open this month", type: "table", position: "a0", config: openThisMonth });
  put("views", uuid(), { database_id: ids.tasks, name: "By status", type: "board", position: "a1", config: { filter: { and: [{ property: P.status, op: "is_not", value: O.done }] }, sorts: [{ property: P.due, direction: "asc" }], board_property: P.status, visible: [P.due, P.effort] } });
  put("views", uuid(), { database_id: ids.tasks, name: "Due", type: "calendar", position: "a2", config: { date_property: P.due } });
  put("views", uuid(), { database_id: ids.tasks, name: "Roadmap", type: "timeline", position: "a3", config: { date_property: P.due } });
  put("views", uuid(), { database_id: ids.tasks, name: "Inbox", type: "list", position: "a4", config: { filter: { and: [{ property: P.status, op: "is", value: O.todo }] }, sorts: [], visible: [P.project, P.due] } });

  // Projects: rows the Tasks "Projects" relation points at. Its "Tasks" column is
  // the relation's computed reverse side; "Effort" and "Open" are rollups over it.
  put("pages", ids.projectsDb, { title: "Projects", icon: "⌗", is_database: true });
  put("placements", uuid(), { page_id: ids.projectsDb, parent_page_id: null, position: endPos(null), is_home: true });
  put("properties", uuid(), { database_id: ids.projectsDb, name: "Name", type: "title", position: "a0" });
  put("properties", P.pLead, { database_id: ids.projectsDb, name: "Lead", type: "text", position: "a1" });
  put("properties", P.pEffort, { database_id: ids.projectsDb, name: "Effort", type: "rollup", position: "a2", config: { relation_property_id: `rev:${P.projects}`, target_property_id: P.effort, function: "sum" } });
  put("properties", P.pOpen, { database_id: ids.projectsDb, name: "Next due", type: "rollup", position: "a3", config: { relation_property_id: `rev:${P.projects}`, target_property_id: P.due, function: "earliest" } });
  put("views", uuid(), { database_id: ids.projectsDb, name: "All", type: "table", position: "a0", config: { filter: { and: [] }, sorts: [] } });
  const proj: Record<string, string> = {};
  for (const [title, lead] of [["Calm Notes", "Jeb"], ["Calm Time", "Jeb"], ["Garden", "Sam"], ["Home", "Sam"]]) {
    proj[title] = uuid();
    put("pages", proj[title], { title, database_id: ids.projectsDb, props: { [P.pLead]: [{ t: lead, m: {} }] } });
  }
  put("properties", P.projects, { database_id: ids.tasks, name: "Projects", type: "relation", position: "a7", config: { database_id: ids.projectsDb, reverse_name: "Tasks" } });
  put("properties", P.daysLeft, { database_id: ids.tasks, name: "Days left", type: "formula", position: "a8", config: { expression: 'if(empty(prop("Due")), "", dateBetween(prop("Due"), today(), "days"))' } });
  // A few tasks run over several days (timeline bars, multi-day calendar chips).
  const spans: Record<string, string> = { "Quiet sync indicator": "2026-12-16", "Search filters panel": "2026-12-23", "Import Notion export": "2026-12-30", "Back up Tower appdata": "2026-12-29" };
  for (const r of tables.pages.values()) {
    const end = spans[r.title as string];
    const props = r.props as Record<string, { start: string; end: string | null }>;
    if (end && r.database_id === ids.tasks) props[P.due] = { ...props[P.due], end };
  }
  const optToProj: Record<string, string> = { [O.pNotes]: proj["Calm Notes"], [O.pTime]: proj["Calm Time"], [O.pGarden]: proj.Garden, [O.pHome]: proj.Home };
  for (const r of tables.pages.values()) {
    if (r.database_id !== ids.tasks) continue;
    const props = r.props as Record<string, unknown>;
    const pid = optToProj[props[P.project] as string];
    if (pid) r.props = { ...props, [P.projects]: [pid] };
  }

  db(ids.readingList, "Reading list", "⌗");
  db(ids.plantings, "Plantings", "⌗");
  db(ids.recipes, "Recipes", "⌗");
  for (const [d, titles] of [[ids.readingList, ["The Overstory", "Braiding Sweetgrass", "Working in Public", "A Pattern Language"]], [ids.plantings, ["Tomatoes", "Basil", "Garlic"]], [ids.recipes, ["Dal", "Focaccia", "Miso soup"]]] as const) {
    put("views", uuid(), { database_id: d, name: "Table", type: "table", position: "a0", config: { filter: { and: [] }, sorts: [] } });
    for (const title of titles) put("pages", uuid(), { title, database_id: d });
  }

  // Journal with a few days.
  put("pages", ids.journal, { title: "Journal", icon: "◇", is_database: true });
  put("placements", uuid(), { page_id: ids.journal, parent_page_id: null, position: endPos(null), is_home: true });
  const jDate = uuid();
  put("properties", uuid(), { database_id: ids.journal, name: "Name", type: "title", position: "a0" });
  put("properties", jDate, { database_id: ids.journal, name: "Date", type: "date", position: "a1" });
  put("views", uuid(), { database_id: ids.journal, name: "Table", type: "table", position: "a0", config: { sorts: [{ property: jDate, direction: "desc" }], visible: [jDate] } });
  const jDay = uuid();
  put("pages", jDay, { title: "Wed 9 Dec 2026", database_id: ids.journal, journal_date: "2026-12-09", props: { [jDate]: { start: "2026-12-09", end: null, tz: null } } });

  // A template.
  put("pages", ids.template, { title: "Weekly review", icon: "◆", is_template: true });

  // Favourites.
  put("favourites", uuid(), { page_id: ids.roadmap, position: "a0" });
  put("favourites", uuid(), { page_id: ids.tasks, position: "a1" });

  // Blocks of "Design review" (the main mockup).
  let n = 0;
  const blk = (page: string, type: string, text: RichText, attrs: Record<string, unknown> = {}, extra: Record<string, unknown> = {}) => {
    const id = uuid();
    put("blocks", id, { page_id: page, type, text, attrs, position: `a${(n++).toString(36)}`, ...extra });
    return id;
  };
  blk(ids.design, "paragraph", [t("We agreed the board should group by "), t("status", { b: true }), t(", not owner — the owner is always me. Next step is making the "), t("sync_state", { c: true }), t(" visible without being loud; see "), { mention: { page_id: ids.syncProto } }, t(" and "), t("keep it off the main canvas", { bg: "yellow" }), t(".")]);
  blk(ids.design, "heading_2", [t("Open questions")]);
  blk(ids.design, "to_do", [t("Pick a code theme that works in both aluminium and anodised")], { checked: false });
  blk(ids.design, "to_do", [t("Mermaid diagrams in dark mode")], { checked: true });
  blk(ids.design, "to_do", [t("Should Ada's rows land in an inbox view first?")], { checked: false }, { ada_unreviewed: true });
  const toggle = blk(ids.design, "toggle", [t("Notes from Tuesday's walkthrough")]);
  for (const line of ["Tree drag feels right", "Gutter glyphs read well at 10px", "Inspector should default open", "Command strip needs sync state"]) {
    blk(ids.design, "bulleted_list_item", [t(line)], {}, { parent_block_id: toggle });
  }
  blk(ids.design, "linked_view", [], { database_id: ids.tasks, config: { type: "board", board_property: P.status, filter: { and: [{ property: P.project, op: "is", value: O.pNotes }, { property: P.status, op: "is_not", value: O.done }] }, sorts: [{ property: P.due, direction: "asc" }], visible: [P.due, P.effort] } });
  blk(ids.design, "heading_2", [t("Sync sketch")]);
  // A conflict copy (spec §9 rule 6): this Mac and the phone both reworded the same sentence.
  const said = blk(ids.design, "paragraph", [t("The command strip shows the sync state on the right, in mono.")]);
  blk(ids.design, "paragraph", [t("The command strip shows the sync state on the left, next to the mode.")], {}, { conflict_of: said });
  blk(ids.design, "code", [t('// a block is dirty until Tower acknowledges its version\nexport function isSettled(b: Block, ack: number) {\n  return b.version <= ack && b.status !== "conflict";\n}')], { language: "typescript" });

  blk(ids.weekly, "paragraph", [t("Plan: finish the "), { mention: { page_id: ids.design } }, t(" before Monday, then the pairing screen.")]);
  blk(ids.roadmap, "page_link", [], { page_id: ids.design });
  blk(jDay, "paragraph", [t("Walked through "), { mention: { page_id: ids.design } }, t(" with the board open.")]);
  blk(ids.syncProto, "paragraph", [t("Every change waits in the outbox and is pushed after a short pause.")]);
  blk(ids.iconBrief, "paragraph", [t("Glyph set for page types: ¶ page, ⌗ database, ◇ journal.")], {}, { ada_unreviewed: true });
  blk(ids.template, "heading_2", [t("Wins")]);
  blk(ids.template, "to_do", [t("")], { checked: false });
  blk(ids.template, "heading_2", [t("Next week")]);

  // "Design review" was opened recently.
  recentsList.unshift(ids.design, ids.tasks, ids.weekly);
  const design = tables.pages.get(ids.design)!;
  design.created_at = "2026-12-03T09:00:00.000Z";
  design.updated_at = new Date(Date.now() - 2 * 60_000).toISOString();
}

const recentsList: string[] = [];
const assetUrls = new Map<string, string>();
const listeners = new Map<string, Set<(p: unknown) => void>>();
let paired = false;
const syncState: SyncStatus = {
  state: "idle", last_synced_at: (() => { const d = new Date(); d.setHours(14, 2, 0, 0); return d.toISOString(); })(),
  pending_count: 0, message: null, server_url: "http://tower:8787", device_name: "Mac (Calm Notes)", paired: true,
};
paired = true;
seed();

/** The mock's ids, for tests and the screenshot script. */
export const MOCK_IDS = ids;

// ---------------------------------------------------------------------------
// Commands
// ---------------------------------------------------------------------------

function sidebar(): Sidebar {
  const pages = live("pages").filter((p) => !p.is_template && (!p.database_id || live("placements").some((pl) => pl.page_id === p.id)));
  const pageIds = new Set(pages.map((p) => p.id));
  const rowCounts: Record<string, number> = {};
  for (const p of live("pages")) if (p.database_id && !p.is_template) rowCounts[p.database_id as string] = (rowCounts[p.database_id as string] ?? 0) + 1;
  return clone({
    pages: pages.map(({ props: _p, ...rest }) => rest) as unknown as Page[],
    placements: live("placements").filter((p) => pageIds.has(p.page_id as string)) as unknown as Placement[],
    favourites: live("favourites").filter((f) => pageRow(f.page_id as string) && !pageRow(f.page_id as string)!.deleted_at) as unknown as Favourite[],
    row_counts: rowCounts,
    templates: live("pages").filter((p) => p.is_template) as unknown as Page[],
  });
}

function getPage(id: string): PageData {
  const page = tables.pages.get(id);
  if (!page) throw { kind: "not_found", message: `page ${id}` };
  const dbId = (page.database_id ?? page.template_of) as string | null;
  return clone({
    page: page as unknown as Page,
    blocks: live("blocks").filter((b) => b.page_id === id) as unknown as Block[],
    database: dbId ? (tables.pages.get(dbId) as unknown as Page) : null,
    properties: dbId ? (live("properties").filter((p) => p.database_id === dbId).sort((a, b) => String(a.position).localeCompare(String(b.position))) as unknown as Property[]) : [],
  });
}

function getDatabase(id: string): DatabaseData {
  const page = tables.pages.get(id);
  if (!page) throw { kind: "not_found", message: `database ${id}` };
  const byPos = (a: Row, b: Row) => (String(a.position) < String(b.position) ? -1 : 1);
  return clone({
    page: page as unknown as Page,
    properties: live("properties").filter((p) => p.database_id === id).sort(byPos) as unknown as Property[],
    views: live("views").filter((v) => v.database_id === id).sort(byPos) as unknown as View[],
    rows: live("pages").filter((p) => p.database_id === id && !p.is_template) as unknown as Page[],
    templates: live("pages").filter((p) => p.template_of === id && p.is_template) as unknown as Page[],
  });
}

function relationsTo(id: string) {
  return clone(live("properties").filter((p) => p.type === "relation" && (p.config as { database_id?: string })?.database_id === id).map((property) => ({
    property,
    database: tables.pages.get(property.database_id as string),
    rows: live("pages").filter((r) => r.database_id === property.database_id && !r.is_template),
  })).filter((x) => x.database && !x.database.deleted_at));
}

/** The last export_files call (browser mock only). */
export let lastExport: { name: string; folder: boolean; files: unknown[] } | null = null;

function propText(p: Row): string {
  const out: string[] = [];
  for (const [pid, v] of Object.entries((p.props as Record<string, unknown>) ?? {})) {
    const opts = ((tables.properties.get(pid)?.config as { options?: { id: string; name: string }[] })?.options) ?? [];
    const one = (x: unknown) => opts.find((o) => o.id === x)?.name ?? (typeof x === "string" ? (pageRow(x)?.title ?? x) : String(x));
    if (Array.isArray(v)) out.push(v.every((x) => typeof x === "string") ? v.map(one).join(" ") : plain(v));
    else if (v && typeof v === "object" && "start" in v) out.push(String((v as { start: string }).start));
    else if (typeof v === "string" || typeof v === "number") out.push(one(v));
  }
  return out.join(" ");
}

function search(q: string, limit: number): SearchHit[] {
  const words = q.toLowerCase().split(/\W+/).filter(Boolean);
  if (!words.length) return [];
  const hits: (SearchHit & { titleHit: boolean; at: string })[] = [];
  for (const p of live("pages")) {
    if (p.is_template) continue;
    const title = String(p.title);
    // Like the Rust index: blocks' text plus the row's property values (option names, dates, related titles).
    const body = [...live("blocks").filter((b) => b.page_id === p.id).map((b) => plain(b.text)), propText(p)].filter(Boolean).join(" ");
    const hay = `${title} ${body}`.toLowerCase();
    if (!words.every((w) => hay.split(/\W+/).some((x) => x.startsWith(w)))) continue;
    const titleHit = words.every((w) => title.toLowerCase().split(/\W+/).some((x) => x.startsWith(w)));
    const i = body.toLowerCase().indexOf(words[0]);
    const snippet = i >= 0 ? `…${body.slice(Math.max(0, i - 30), i)}«${body.slice(i, i + words[0].length)}»${body.slice(i + words[0].length, i + 50)}…` : "";
    hits.push({ page_id: p.id, title, icon: p.icon as string | null, snippet, database: p.database_id ? String(pageRow(p.database_id as string)?.title ?? "") : null, is_database: !!p.is_database, titleHit, at: p.updated_at });
  }
  hits.sort((a, b) => Number(b.titleHit) - Number(a.titleHit) || b.at.localeCompare(a.at));
  return hits.slice(0, limit).map(({ titleHit: _t, at: _a, ...h }) => h);
}

function backlinks(id: string): Backlink[] {
  const out: Backlink[] = [];
  for (const b of live("blocks")) {
    const page = pageRow(b.page_id as string);
    if (!page || page.deleted_at || page.id === id) continue;
    const json = JSON.stringify(b.text) + JSON.stringify(b.attrs);
    if (!json.includes(`"page_id":"${id}"`)) continue;
    out.push({ page_id: page.id, title: page.title, icon: page.icon, block_id: b.id, snippet: plain(b.text) });
  }
  return out;
}

function trash(): Page[] {
  return clone([...tables.pages.values()].filter((p) => p.deleted_at).sort((a, b) => String(b.deleted_at).localeCompare(String(a.deleted_at))) as unknown as Page[]);
}

function createPage(parent: string | null, title: string, icon: string | null, extra: Record<string, unknown> = {}): string {
  const id = uuid();
  put("pages", id, { title, icon, ...extra }, stampNow());
  put("placements", uuid(), { page_id: id, parent_page_id: parent, position: endPos(parent), is_home: true }, stampNow());
  return id;
}

function copyBlocks(from: string, to: string) {
  const fresh = new Map<string, string>();
  const src = live("blocks").filter((b) => b.page_id === from);
  for (const b of src) fresh.set(b.id, uuid());
  for (const b of src) put("blocks", fresh.get(b.id)!, { ...clone(b), page_id: to, parent_block_id: b.parent_block_id ? fresh.get(b.parent_block_id as string) ?? null : null, ada_unreviewed: false, conflict_of: null }, stampNow());
}

function fromTemplate(template: string, target: { parent_page_id?: string | null; title?: string }): string {
  const tpl = tables.pages.get(template)!;
  const db = tpl.template_of as string | null;
  const fields = { title: target.title ?? tpl.title, icon: tpl.icon, props: clone(tpl.props ?? {}), database_id: db };
  const id = db ? (put("pages", uuid(), fields, stampNow()).id) : createPage(target.parent_page_id ?? null, String(fields.title), fields.icon as string | null, { props: fields.props });
  copyBlocks(template, id);
  return id;
}

function dailyNote(day: string): string {
  const found = live("pages").find((p) => p.database_id === ids.journal && p.journal_date === day);
  if (found) return found.id;
  const d = new Date(`${day}T12:00:00`);
  const title = `${["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][d.getDay()]} ${d.getDate()} ${["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][d.getMonth()]} ${d.getFullYear()}`;
  const dateProp = live("properties").find((p) => p.database_id === ids.journal && p.type === "date")!;
  return put("pages", uuid(), { title, database_id: ids.journal, journal_date: day, props: { [dateProp.id]: { start: day, end: null, tz: null } } }, stampNow()).id;
}

function emit(name: string, payload: unknown) {
  for (const h of listeners.get(name) ?? []) h(payload);
}

export async function handle<T>(cmd: string, args: Record<string, unknown>): Promise<T> {
  const a = args as Record<string, never>;
  const out = ((): unknown => {
    switch (cmd) {
      case "sidebar": return sidebar();
      case "get_page": return getPage(a.id);
      case "page_blocks_all": return clone([...tables.blocks.values()].filter((b) => b.page_id === a.id));
      case "get_database": return getDatabase(a.id);
      case "trash": return trash();
      case "relations_to": return relationsTo(a.id);
      case "export_files": {
        // No disk in the browser: remember what would have been written (the screenshot script reads it).
        lastExport = { name: a.name, folder: a.folder, files: a.files };
        (globalThis as { __calmLastExport?: unknown }).__calmLastExport = lastExport;
        return `~/Downloads/${a.name}`;
      }
      case "backlinks": return backlinks(a.id);
      case "search": return search(a.q, a.limit ?? 20);
      case "recents": return clone(recentsList.map((id) => tables.pages.get(id)).filter((p) => p && !p.deleted_at).slice(0, a.limit ?? 8));
      case "touch_recent": {
        const i = recentsList.indexOf(a.id);
        if (i >= 0) recentsList.splice(i, 1);
        recentsList.unshift(a.id);
        return null;
      }
      case "apply_patches": return (a.patches as RowPatch[]).filter(applyPatch).length;
      case "create_page": return createPage(a.parent, a.title, a.icon);
      case "create_database": {
        const id = createPage(a.parent, a.title, "⌗", { is_database: true });
        put("properties", uuid(), { database_id: id, name: "Name", type: "title", position: "a0" }, stampNow());
        put("views", uuid(), { database_id: id, name: "Table", type: "table", position: "a0", config: { filter: { and: [] }, sorts: [] } }, stampNow());
        return id;
      }
      case "delete_page": return applyPatch({ table: "pages", row_id: a.id, op: "delete", fields: {} }), null;
      case "restore_page": return applyPatch({ table: "pages", row_id: a.id, op: "upsert", fields: {} }), null;
      case "create_from_template": return fromTemplate(a.template, a.target ?? {});
      case "set_template": {
        const p = tables.pages.get(a.id)!;
        if (a.on && p.database_id) Object.assign(p, { template_of: p.database_id, database_id: null });
        if (!a.on && p.template_of) Object.assign(p, { database_id: p.template_of, template_of: null });
        p.is_template = a.on;
        return null;
      }
      case "daily_note": return dailyNote(a.day);
      case "fetch_bookmark": {
        const u = new URL(a.url);
        return { url: a.url, title: `${u.hostname.replace(/^www\./, "")} — a page`, description: "Fetched by the Mac that pasted it (mock).", image_url: null, site: u.hostname } satisfies BookmarkAttrs;
      }
      case "sync_status": return { ...syncState, paired };
      case "sync_now": return null;
      case "pair": paired = true; return { ...syncState, paired: true, server_url: a.serverUrl };
      case "unpair": paired = false; return { ...syncState, state: "unpaired", paired: false, device_name: null };
      case "reindex": return null;
      case "data_folder": return "~/Library/Application Support/app.calm.notes";
      default: throw { kind: "internal", message: `mock: no command ${cmd}` };
    }
  })();
  return clone(out) as T;
}

export async function storeAsset(file: File, width?: number, height?: number): Promise<StoredAsset> {
  const digest = await crypto.subtle.digest("SHA-256", await file.arrayBuffer());
  const sha256 = Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
  assetUrls.set(sha256, URL.createObjectURL(file));
  put("assets", uuid(), { sha256, mime: file.type, bytes: file.size, filename: file.name, width: width ?? null, height: height ?? null });
  return { sha256, width: width ?? null, height: height ?? null, mime: file.type };
}

export function assetUrl(sha: string): string {
  return assetUrls.get(sha) ?? `data:image/svg+xml,${encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="640" height="200"><rect width="100%" height="100%" fill="#E5DDD0"/></svg>')}`;
}

export function onEvent(name: string, handler: (p: unknown) => void): () => void {
  if (!listeners.has(name)) listeners.set(name, new Set());
  listeners.get(name)!.add(handler);
  return () => listeners.get(name)?.delete(handler);
}

/** For the screenshot script: pretend a sync is running or another device changed things. */
export function simulate(kind: "syncing" | "idle") {
  syncState.state = kind;
  emit("sync-status", { ...syncState });
}

void isoDate;
void today;

/**
 * For screenshots: `?open=design` (a key of MOCK_IDS) opens that sample page
 * at start, as if the app had been launched with a calm-notes:// link.
 */
export function launchUrls(): string[] {
  if (typeof location === "undefined") return [];
  const key = new URLSearchParams(location.search).get("open") as keyof typeof ids | null;
  return key && ids[key] ? [`calm-notes://page/${ids[key]}`] : [];
}
