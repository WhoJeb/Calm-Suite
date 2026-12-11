// Blocks -> Markdown (spec §10, export direction).
//
// The server already writes Markdown for Ada (calm_server/notes/markdown.py).
// The Mac (and later Android) needs the same thing for "Export page as
// Markdown", WITHOUT asking the server — exports work offline. So this is a
// line-by-line port of the Python `blocks_to_markdown`, and it runs the same
// `markdown.json` vectors, which pin the output byte for byte. If you change one,
// change the other: the vectors will tell you when they disagree.
//
// Input is a block *tree* ({type, text, attrs, children}), like ImportBlock.
// `rowsToTree` builds that tree from flat block rows (parent_block_id + position).

import { sortByPosition } from "./positions";
import { normaliseRichText } from "./richtext";
import type { BlockRow, JsonObject, Marks, RichText, Run } from "./types";

export interface ExportBlock {
  type: string;
  text?: RichText;
  attrs?: JsonObject;
  children?: ExportBlock[];
}

const LIST_TYPES = ["bulleted_list_item", "numbered_list_item", "to_do"];
const NESTING_TYPES = [...LIST_TYPES, "toggle"]; // the only types whose children Markdown can nest
const MARK_ORDER = ["link", "b", "i", "s", "u"] as const; // outermost first
const OPEN: Record<string, string> = { b: "**", i: "*", s: "~~", u: "<u>" };
const CLOSE: Record<string, string> = { b: "**", i: "*", s: "~~", u: "</u>" };
const DEFAULT_CALLOUT_ICON = "💡";

/** Backslash-escape what Markdown would otherwise read as syntax. */
function escape(text: string, lineStart: boolean): string {
  let out = text.replace(/([\\`*_[\]<~])/g, "\\$1");
  if (lineStart && out) {
    if ("#>-+=".includes(out[0])) out = "\\" + out;
    else {
      const m = /^(\d+)([.)])/.exec(out);
      if (m) out = m[1] + "\\" + out.slice(m[1].length);
    }
  }
  return out;
}

function codeSpan(text: string): string {
  const longest = Math.max(0, ...(text.match(/`+/g) ?? []).map((s) => s.length));
  const fence = "`".repeat(longest + 1);
  if (text.startsWith("`") || text.endsWith("`")) text = ` ${text} `;
  return `${fence}${text}${fence}`;
}

type Char = { t?: string; mention?: { page_id: string }; m: Record<string, unknown> };

/** "**bold **" doesn't parse as bold, so spaces at the edges of a marked stretch lose the mark. */
function moveEdgeSpaces(runs: RichText): RichText {
  const chars: Char[] = [];
  for (const run of runs) {
    if ("mention" in run) chars.push({ mention: run.mention, m: { ...(run.m ?? {}) } });
    else for (const ch of Array.from(run.t)) chars.push({ t: ch, m: { ...(run.m ?? {}) } });
  }
  for (const mark of ["b", "i", "s", "u", "link"]) {
    let i = 0;
    while (i < chars.length) {
      const value = chars[i].m[mark];
      if (!value) {
        i++;
        continue;
      }
      let j = i;
      while (j < chars.length && chars[j].m[mark] === value) j++;
      for (let k = i; k < j && chars[k].t === " "; k++) delete chars[k].m[mark];
      for (let k = j - 1; k >= i && chars[k].t === " "; k--) delete chars[k].m[mark];
      i = j;
    }
  }
  return normaliseRichText(chars as unknown as Run[]);
}

/** One block's rich text as inline Markdown. `continuation` prefixes lines after a hard break. */
export function inlineToMarkdown(runs: RichText | undefined, titles: Record<string, string>, continuation = ""): string {
  const plainRuns = normaliseRichText(runs ?? []).map((run) => {
    const m: Record<string, unknown> = { ...(run.m ?? {}) };
    delete m.color; // colour and highlight have no Markdown (spec decision)
    delete m.bg;
    return { ...run, m: m as Marks };
  });
  const list = moveEdgeSpaces(normaliseRichText(plainRuns));

  const out: string[] = [];
  const stack: [string, unknown][] = []; // open marks, outermost first
  let lineFresh = true; // nothing written yet on this line (for the leading-character escapes)
  const same = (a: [string, unknown], b: [string, unknown]) => a[0] === b[0] && a[1] === b[1];
  const close = (count: number) => {
    while (stack.length > count) {
      const [mark, value] = stack.pop()!;
      out.push(mark === "link" ? `](${value})` : CLOSE[mark]);
    }
  };

  for (const run of list) {
    const marks = (run.m ?? {}) as Record<string, unknown>;
    const wanted: [string, unknown][] = MARK_ORDER.filter((k) => marks[k]).map((k) => [k, marks[k]]);
    let keep = 0;
    while (keep < stack.length && wanted.some((w) => same(w, stack[keep]))) keep++;
    close(keep);
    for (const mark of wanted) {
      if (!stack.some((s) => same(s, mark))) {
        out.push(mark[0] === "link" ? "[" : OPEN[mark[0]]);
        stack.push(mark);
        lineFresh = false;
      }
    }
    if ("mention" in run) {
      const id = run.mention.page_id;
      out.push(`@[${escape(titles[id] || "Untitled", false)}](calm:page/${id})`);
      lineFresh = false;
      continue;
    }
    if (marks.c) {
      out.push(codeSpan(run.t));
      lineFresh = false;
      continue;
    }
    run.t.split("\n").forEach((line, n) => {
      if (n > 0) {
        out.push("\\\n" + continuation);
        lineFresh = true;
      }
      if (line) {
        out.push(escape(line, lineFresh));
        lineFresh = false;
      }
    });
  }
  close(0);
  return out.join("");
}

function indent(text: string, width: number): string {
  const pad = " ".repeat(width);
  return text
    .split("\n")
    .map((line) => (line ? pad + line : line))
    .join("\n");
}

/** Children of blocks Markdown can't nest are written after them at the same level. */
function flatten(blocks: ExportBlock[]): ExportBlock[] {
  const out: ExportBlock[] = [];
  for (const b of blocks) {
    out.push(b);
    if (!NESTING_TYPES.includes(b.type) && b.children?.length) out.push(...flatten(b.children));
  }
  return out;
}

/** JSON with sorted keys and no spaces (Python's json.dumps(sort_keys=True, separators=(",", ":"))). */
function sortedJson(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(sortedJson).join(",")}]`;
  if (value && typeof value === "object") {
    const keys = Object.keys(value as object).sort();
    return `{${keys.map((k) => `${JSON.stringify(k)}:${sortedJson((value as Record<string, unknown>)[k])}`).join(",")}}`;
  }
  return JSON.stringify(value);
}

function plain(text: RichText | undefined): string {
  return (text ?? []).map((r) => ("t" in r ? r.t : "")).join("");
}

function blockMarkdown(block: ExportBlock, num: number, titles: Record<string, string>, files: Record<string, string>): string | null {
  const t = block.type;
  const text = block.text ?? [];
  const attrs = (block.attrs ?? {}) as Record<string, unknown>;
  const children = block.children ?? [];

  if (t === "paragraph") return inlineToMarkdown(text, titles) || null;
  if (t === "heading_1" || t === "heading_2" || t === "heading_3") return "#".repeat(Number(t.slice(-1))) + " " + inlineToMarkdown(text, titles);
  if (LIST_TYPES.includes(t)) {
    const marker = t === "bulleted_list_item" ? "- " : t === "numbered_list_item" ? `${num}. ` : attrs.checked ? "- [x] " : "- [ ] ";
    const width = t !== "numbered_list_item" ? 2 : marker.length;
    let line = marker + inlineToMarkdown(text, titles, " ".repeat(width));
    if (children.length) {
      const childMd = blocksMarkdown(children, titles, files);
      if (childMd) line += (LIST_TYPES.includes(flatten(children)[0].type) ? "\n" : "\n\n") + indent(childMd, width);
    }
    return line;
  }
  if (t === "toggle") {
    const head = `<details>\n<summary>${inlineToMarkdown(text, titles)}</summary>\n\n`;
    const childMd = blocksMarkdown(children, titles, files);
    return head + (childMd ? childMd + "\n\n" : "") + "</details>";
  }
  if (t === "quote") return "> " + inlineToMarkdown(text, titles, "> ");
  if (t === "callout") {
    const icon = (attrs.icon as string) || DEFAULT_CALLOUT_ICON;
    const head = "> [!NOTE]" + (icon === DEFAULT_CALLOUT_ICON ? "" : " " + icon);
    const body = inlineToMarkdown(text, titles, "> ");
    return head + (body ? "\n> " + body : "");
  }
  if (t === "divider") return "---";
  if (t === "code" || t === "mermaid") {
    const raw = plain(text);
    const language = t === "mermaid" ? "mermaid" : ((attrs.language as string) || "");
    if (language === "table") return raw;
    const longest = Math.max(0, ...(raw.match(/`+/g) ?? []).map((s) => s.length));
    const fence = "`".repeat(Math.max(3, longest + 1));
    return `${fence}${language}\n${raw}\n${fence}`;
  }
  if (t === "image") {
    const caption = plain(normaliseRichText((attrs.caption as RichText) ?? []));
    return `![${caption.replace(/([\\[\]])/g, "\\$1")}](calm:asset/${attrs.asset ?? ""})`;
  }
  if (t === "file") {
    const sha = String(attrs.asset ?? "");
    return `[${escape(files[sha] || "file", false)}](calm:asset/${sha})`;
  }
  if (t === "bookmark") return `<${attrs.url ?? ""}>`;
  if (t === "page_link") {
    const id = String(attrs.page_id ?? "");
    return `[${escape(titles[id] || "Untitled", false)}](calm:page/${id})`;
  }
  if (t === "linked_view") return `<!-- calm:linked_view ${sortedJson(attrs)} -->`;
  if (t === "table_of_contents") return "<!-- calm:table_of_contents -->";
  return inlineToMarkdown(text, titles) || null; // an unknown type: keep its words
}

function blocksMarkdown(blocks: ExportBlock[], titles: Record<string, string>, files: Record<string, string>): string {
  const parts: [string, string][] = [];
  let num = 0;
  for (const block of flatten(blocks)) {
    num = block.type === "numbered_list_item" ? num + 1 : 0;
    const md = blockMarkdown(block, num, titles, files);
    if (md !== null) parts.push([block.type, md]);
  }
  let out = "";
  parts.forEach(([type, md], i) => {
    if (i > 0) out += LIST_TYPES.includes(parts[i - 1][0]) && LIST_TYPES.includes(type) ? "\n" : "\n\n";
    out += md;
  });
  return out;
}

/** A page's block tree as Markdown. `titles`: page id -> title; `files`: sha256 -> filename. */
export function blocksToMarkdown(blocks: ExportBlock[], titles: Record<string, string> = {}, files: Record<string, string> = {}): string {
  const md = blocksMarkdown(blocks, titles, files);
  return md ? md + "\n" : "";
}

/** Flat block rows (live ones) -> the tree the exporters read, siblings in (position, id) order. */
export function rowsToTree(rows: Pick<BlockRow, "id" | "parent_block_id" | "position" | "type" | "text" | "attrs" | "deleted_at">[]): ExportBlock[] {
  const live = rows.filter((r) => !r.deleted_at);
  const ids = new Set(live.map((r) => r.id));
  const kids = new Map<string | null, typeof live>();
  for (const r of live) {
    // A block whose parent is gone shows at the top level rather than vanishing.
    const parent = r.parent_block_id && ids.has(r.parent_block_id) ? r.parent_block_id : null;
    if (!kids.has(parent)) kids.set(parent, []);
    kids.get(parent)!.push(r);
  }
  const build = (parent: string | null): ExportBlock[] =>
    sortByPosition(kids.get(parent) ?? []).map((r) => ({ type: r.type, text: r.text, attrs: r.attrs, children: build(r.id) }));
  return build(null);
}
