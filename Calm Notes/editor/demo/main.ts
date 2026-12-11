// The demo page (`npm run dev`): the editor with an in-memory mock host.
//
// It plays the part of the Mac app: it stores uploads in memory, searches a
// fixed list of pages, fakes bookmark fetching, renders the linked Tasks view
// as a board (with query.ts, the same engine the apps use) and shows every
// row patch the editor emits in the side panel. `window.__calm` exposes the
// editor and the patch log so browser tests can drive and check it.

import "../src/fonts.css";
import "./demo.css";
import { createEditor } from "../src/editor";
import { queryRows, type FilterNode, type Sort } from "../src/query";
import type { EditorHost, JsonObject, RowPatch, Theme } from "../src/types";
import { PAGE_ID, PAGES, seedBlocks, TASK_PROPERTIES, TASK_ROWS } from "./seed";

const patchLog: RowPatch[] = [];
const assets = new Map<string, string>(); // sha256 -> object URL

async function sha256(f: File): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", await f.arrayBuffer());
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

/** Draw a linked view as a Switchboard board: query line, columns by status, cards. */
function renderBoard(el: HTMLElement, attrs: JsonObject): () => void {
  const config = (attrs.config ?? {}) as { filter?: FilterNode; sorts?: Sort[]; board_property?: string };
  const rows = queryRows(TASK_ROWS, TASK_PROPERTIES, { filter: config.filter ?? null, sorts: config.sorts ?? [] }, { today: "2026-12-11" });
  const status = TASK_PROPERTIES.find((p) => p.id === (config.board_property ?? "prop-status"))!;
  const options = (status.config.options as { id: string; name: string; glyph: string }[]).filter((o) => rows.some((r) => r.props[status.id] === o.id));
  const tint: Record<string, string> = { "opt-todo": "todo", "opt-doing": "doing", "opt-review": "done", "opt-done": "done" };
  el.innerHTML = `
    <div class="lv">
      <div class="lvh"><span class="lv-glyph">⌗</span><b>Tasks</b><span class="dim">·</span><span>Board ▾</span>
        <span class="q">where <u>Project is Calm Notes</u> and <u>Status ≠ Done</u></span>
        <span class="q count">${rows.length} rows</span></div>
      <div class="board">${options
        .map((o) => {
          const cards = rows.filter((r) => r.props[status.id] === o.id);
          return `<div class="bcol"><div class="bh"><span class="chip c-${tint[o.id]}"><span class="gl">${o.glyph}</span>${o.name}</span><span class="n">${cards.length}</span></div>${cards
            .map((r) => {
              const due = (r.props["prop-due"] as { start: string }).start.slice(5);
              return `<div class="card"><div class="t">${r.title}</div><div class="m"><span class="chip c-blue">${due}</span><span class="chip c-todo">${r.props["prop-effort"]}</span></div></div>`;
            })
            .join("")}</div>`;
        })
        .join("")}</div>
    </div>`;
  return () => (el.innerHTML = "");
}

const host: EditorHost = {
  onMutations(m) {
    patchLog.push(...m);
    renderLog(m);
  },
  async uploadFile(f) {
    const sha = await sha256(f);
    assets.set(sha, URL.createObjectURL(f));
    return { sha256: sha };
  },
  assetUrl: (sha) => assets.get(sha) ?? `data:image/svg+xml,${encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="320" height="120"><rect width="100%" height="100%" fill="#E5DDD0"/></svg>')}`,
  async searchPages(q) {
    const query = q.trim().toLowerCase();
    return PAGES.filter((p) => p.id !== PAGE_ID && p.title.toLowerCase().includes(query));
  },
  openPage(id) {
    flash(`open page → ${PAGES.find((p) => p.id === id)?.title ?? id}`);
  },
  async fetchBookmark(url) {
    await new Promise((r) => setTimeout(r, 250));
    const site = new URL(url).hostname;
    return { url, title: `${site.replace(/^www\./, "")} — an article`, description: "Fetched by the client that pasted it (mock).", image_url: null, site };
  },
  renderLinkedView: renderBoard,
  resolvePage: (id) => PAGES.find((p) => p.id === id) ?? null,
};

// --- page chrome -------------------------------------------------------------

const logEl = document.getElementById("log")!;
const countEl = document.getElementById("patch-count")!;
const stripEl = document.getElementById("strip-status")!;

function renderLog(batch: RowPatch[]): void {
  countEl.textContent = String(patchLog.length);
  for (const p of batch) {
    const row = document.createElement("div");
    row.className = "logrow";
    const fields = Object.keys(p.fields);
    const text = p.fields.text as { t?: string }[] | undefined;
    const preview = text ? ` “${text.map((r) => r.t ?? "@").join("").slice(0, 40)}”` : "";
    row.innerHTML = `<span class="op ${p.op}">${p.op === "delete" ? "del" : fields.includes("page_id") ? "new" : "upd"}</span><span class="tbl">${p.table}</span><span class="id">${p.row_id.slice(-4)}</span><span class="f">${p.op === "delete" ? "" : fields.filter((f) => f !== "page_id").join(" ")}${preview}</span>`;
    logEl.prepend(row);
  }
  stripEl.textContent = `edited just now · ${patchLog.length} patches`;
}

function flash(msg: string): void {
  stripEl.textContent = msg;
}

let theme: Theme = (new URLSearchParams(location.search).get("theme") as Theme) || (matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light");
const editor = createEditor(document.getElementById("editor")!, {
  page: { id: PAGE_ID, title: "Design review" },
  blocks: seedBlocks(),
  theme,
  host,
});

function applyTheme(t: Theme): void {
  theme = t;
  document.body.className = t === "dark" ? "night" : "day";
  editor.setTheme(t);
  document.getElementById("theme")!.textContent = t === "dark" ? "◐ night" : "◑ day";
}
applyTheme(theme);
document.getElementById("theme")!.addEventListener("click", () => applyTheme(theme === "dark" ? "light" : "dark"));
document.getElementById("clear")!.addEventListener("click", () => {
  patchLog.length = 0;
  logEl.replaceChildren();
  countEl.textContent = "0";
});

declare global {
  interface Window {
    __calm: { editor: typeof editor; patches: RowPatch[]; setTheme(t: Theme): void };
  }
}
window.__calm = { editor, patches: patchLog, setTheme: applyTheme };
