// Seed content for the demo: the "Design review" page from the Switchboard
// mockup, plus a small Tasks database for the linked board view.

import type { BlockRow, PageSummary } from "../src/types";
import type { PropertyDef, QueryRow } from "../src/query";

export const PAGE_ID = "6f1c2d3e-0000-4000-8000-000000000001";
export const SYNC_PAGE = "6f1c2d3e-0000-4000-8000-000000000002";
export const TASKS_DB = "6f1c2d3e-0000-4000-8000-0000000000d1";

export const PAGES: PageSummary[] = [
  { id: PAGE_ID, title: "Design review", icon: "¶" },
  { id: SYNC_PAGE, title: "Sync protocol", icon: "¶" },
  { id: "6f1c2d3e-0000-4000-8000-000000000003", title: "Icon brief", icon: "¶" },
  { id: "6f1c2d3e-0000-4000-8000-000000000004", title: "Calm roadmap", icon: "■" },
  { id: "6f1c2d3e-0000-4000-8000-000000000005", title: "Weekly plan", icon: "¶" },
  { id: TASKS_DB, title: "Tasks", icon: "⌗" },
  { id: "6f1c2d3e-0000-4000-8000-0000000000d2", title: "Reading list", icon: "⌗" },
];

let counter = 0;
const bid = () => `b10c0000-0000-4000-8000-${String(++counter).padStart(12, "0")}`;

function b(type: BlockRow["type"], position: string, text: BlockRow["text"] = [], attrs: BlockRow["attrs"] = {}, extra: Partial<BlockRow> = {}): BlockRow {
  return { id: bid(), page_id: PAGE_ID, parent_block_id: null, position, type, text, attrs, ada_unreviewed: false, conflict_of: null, ...extra };
}

export function seedBlocks(): BlockRow[] {
  counter = 0;
  const intro = b("paragraph", "a0", [
    { t: "We agreed the board should group by ", m: {} },
    { t: "status", m: { b: true } },
    { t: ", not owner — the owner is always me. Next step is making the ", m: {} },
    { t: "sync_state", m: { c: true } },
    { t: " visible without being loud; see ", m: {} },
    { mention: { page_id: SYNC_PAGE }, m: {} },
    { t: " and ", m: {} },
    { t: "keep it off the main canvas", m: { bg: "yellow" } },
    { t: ".", m: {} },
  ]);
  const h = b("heading_2", "a1", [{ t: "Open questions", m: {} }]);
  const t1 = b("to_do", "a2", [{ t: "Pick a code theme that works in both aluminium and anodised", m: {} }], { checked: false });
  const t2 = b("to_do", "a3", [{ t: "Mermaid diagrams in dark mode", m: {} }], { checked: true });
  const t3 = b("to_do", "a4", [{ t: "Should Ada's rows land in an inbox view first?", m: {} }], { checked: false }, { ada_unreviewed: true });
  const toggle = b("toggle", "a5", [{ t: "Notes from Tuesday's walkthrough", m: {} }]);
  const kids = [
    "The gutter marks make the structure readable at a glance.",
    "Slash menu shortcuts teach Markdown as you go.",
    "Conflict copies should look like a draft, not an error.",
    "Keep orange for what is live.",
  ].map((t, i) => b("bulleted_list_item", `a${i}`, [{ t, m: {} }], {}, { parent_block_id: toggle.id }));
  const view = b("linked_view", "a6", [], {
    database_id: TASKS_DB,
    config: {
      type: "board",
      board_property: "prop-status",
      filter: { and: [{ property: "prop-project", op: "is", value: "opt-calm" }, { property: "prop-status", op: "is_not", value: "opt-done" }] },
      sorts: [{ property: "prop-due", direction: "asc" }],
      visible: ["prop-due", "prop-effort"],
    },
  });
  const h2 = b("heading_2", "a7", [{ t: "Sync sketch", m: {} }]);
  const code = b(
    "code",
    "a8",
    [
      {
        t: '// a block is dirty until Tower acknowledges its version\nexport function isSettled(b: Block, ack: number) {\n  return b.version <= ack && b.status !== "conflict";\n}',
        m: {},
      },
    ],
    { language: "typescript" },
  );
  const mermaid = b("mermaid", "a9", [{ t: "flowchart LR\n  Edit --> Outbox\n  Outbox -->|push| Tower\n  Tower -->|pull| Phone", m: {} }]);
  const callout = b("callout", "aA", [{ t: "Conflict copies are never deleted automatically — tidy them by hand.", m: {} }], { icon: "💡" });
  const conflict = b("paragraph", "aB", [{ t: "Phone version: the owner is always me, so group by status.", m: {} }], {}, { conflict_of: intro.id });
  const quote = b("quote", "aC", [{ t: "Dense, but never cluttered.", m: {} }]);
  return [intro, h, t1, t2, t3, toggle, ...kids, view, h2, code, mermaid, callout, conflict, quote];
}

// --- the Tasks database behind the linked view -------------------------------

export const TASK_PROPERTIES: PropertyDef[] = [
  { id: "prop-name", name: "Name", type: "title", config: {} },
  {
    id: "prop-status",
    name: "Status",
    type: "status",
    config: {
      options: [
        { id: "opt-todo", name: "Todo", colour: "grey", glyph: "○" },
        { id: "opt-doing", name: "Doing", colour: "orange", glyph: "◆" },
        { id: "opt-review", name: "Review", colour: "green", glyph: "●" },
        { id: "opt-done", name: "Done", colour: "green", glyph: "■" },
      ],
      groups: { todo: ["opt-todo"], doing: ["opt-doing", "opt-review"], done: ["opt-done"] },
    },
  },
  { id: "prop-project", name: "Project", type: "select", config: { options: [{ id: "opt-calm", name: "Calm Notes", colour: "grey", glyph: "■" }, { id: "opt-garden", name: "Garden", colour: "green", glyph: "○" }] } },
  { id: "prop-due", name: "Due", type: "date", config: {} },
  { id: "prop-effort", name: "Effort", type: "number", config: { format: "integer" } },
];

function task(n: number, title: string, status: string, due: string, effort: number, project = "opt-calm"): QueryRow {
  return {
    id: `7a5c0000-0000-4000-8000-${String(n).padStart(12, "0")}`,
    title,
    created_at: `2026-12-0${(n % 9) + 1}T09:00:00.000000Z`,
    updated_at: "2026-12-10T09:00:00.000000Z",
    props: { "prop-status": status, "prop-project": project, "prop-due": { start: due, end: null, tz: null }, "prop-effort": effort },
  };
}

export const TASK_ROWS: QueryRow[] = [
  task(1, "Icon set for page types", "opt-todo", "2026-12-14", 1),
  task(2, "Search filters panel", "opt-todo", "2026-12-18", 3),
  task(3, "Quiet sync indicator", "opt-doing", "2026-12-12", 3),
  task(4, "Board grouping", "opt-doing", "2026-12-13", 2),
  task(5, "Slash menu shortcuts", "opt-review", "2026-12-10", 1),
  task(6, "Ship the editor package", "opt-done", "2026-12-09", 5),
  task(7, "Prune roses", "opt-todo", "2026-12-20", 2, "opt-garden"),
  task(8, "Pairing screen copy", "opt-todo", "2026-12-21", 1),
];
