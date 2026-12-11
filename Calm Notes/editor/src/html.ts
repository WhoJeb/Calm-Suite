// HTML -> blocks, for pasting from web pages, Google Docs, Apple Notes, …
//
// ProseMirror can parse HTML by itself using the schema's parseDOM rules, but
// our document is flat (schema.ts), and outside HTML nests lists inside list
// items. So for HTML that did NOT come from this editor we walk the DOM
// ourselves and build the same block tree the Markdown importer makes, then
// flatten it with depths. HTML copied from this editor carries our own
// `data-calm-type` attributes and goes through ProseMirror's parser instead.

import type { ImportBlock } from "./markdown";
import { normaliseRichText } from "./richtext";
import type { BlockType, Marks, RichText, Run } from "./types";

const BLOCK_TAGS = new Set([
  "P", "DIV", "H1", "H2", "H3", "H4", "H5", "H6", "UL", "OL", "LI", "BLOCKQUOTE", "PRE", "HR", "TABLE",
  "DETAILS", "SECTION", "ARTICLE", "HEADER", "FOOTER", "MAIN", "ASIDE", "FIGURE", "DL", "DT", "DD",
]);

function block(type: BlockType, text: RichText, attrs: Record<string, unknown> = {}, children: ImportBlock[] = []): ImportBlock {
  return { type, text: normaliseRichText(text), attrs, children };
}

/** Inline formatting implied by an element (tags and the inline styles Google Docs uses). */
function marksOf(el: HTMLElement, base: Marks): Marks {
  const m: Marks = { ...base };
  const tag = el.tagName;
  const style = el.style;
  if (tag === "STRONG" || (tag === "B" && style.fontWeight !== "normal")) m.b = true;
  if (tag === "EM" || tag === "I") m.i = true;
  if (tag === "S" || tag === "DEL" || tag === "STRIKE") m.s = true;
  if (tag === "U" || tag === "INS") m.u = true;
  if (tag === "CODE" || tag === "KBD" || tag === "SAMP") m.c = true;
  if (tag === "A" && el.getAttribute("href")) m.link = el.getAttribute("href")!;
  if (tag === "MARK") m.bg = "yellow";
  const weight = style.fontWeight;
  if (weight === "bold" || Number(weight) >= 600) m.b = true;
  if (weight === "normal" || (Number(weight) > 0 && Number(weight) < 600)) delete m.b;
  if (style.fontStyle === "italic") m.i = true;
  const deco = style.textDecoration || style.textDecorationLine;
  if (deco?.includes("line-through")) m.s = true;
  if (deco?.includes("underline") && tag !== "A") m.u = true;
  return m;
}

/** The inline content of `el` as rich text; nested lists are skipped (they become children). */
function inline(el: Node, base: Marks = {}, skipLists = true): RichText {
  const runs: Run[] = [];
  const walk = (node: Node, marks: Marks) => {
    if (node.nodeType === 3) {
      // Collapse whitespace like a browser does.
      const t = (node.textContent ?? "").replace(/[ \t\r\n]+/g, " ");
      if (t) runs.push({ t, m: marks });
      return;
    }
    if (node.nodeType !== 1) return;
    const e = node as HTMLElement;
    if (e.tagName === "BR") return void runs.push({ t: "\n", m: marks });
    if (skipLists && (e.tagName === "UL" || e.tagName === "OL")) return;
    if (e.tagName === "INPUT" || e.tagName === "SCRIPT" || e.tagName === "STYLE") return;
    if (e.tagName === "IMG") {
      const src = e.getAttribute("src");
      if (src) runs.push({ t: e.getAttribute("alt") || src, m: { ...marks, link: src } });
      return;
    }
    const mention = e.getAttribute("data-mention");
    if (mention) return void runs.push({ mention: { page_id: mention }, m: marks });
    const m = marksOf(e, marks);
    e.childNodes.forEach((c) => walk(c, m));
  };
  el.childNodes.forEach((c) => walk(c, base));
  // Trim the outer whitespace of the block.
  const out = normaliseRichText(runs);
  const first = out[0];
  if (first && "t" in first) first.t = first.t.replace(/^ +/, "");
  const last = out[out.length - 1];
  if (last && "t" in last) last.t = last.t.replace(/ +$/, "");
  return normaliseRichText(out);
}

function hasBlockChild(el: Element): boolean {
  return Array.from(el.children).some((c) => BLOCK_TAGS.has(c.tagName));
}

function listItems(list: Element, ordered: boolean): ImportBlock[] {
  const out: ImportBlock[] = [];
  for (const li of Array.from(list.children)) {
    if (li.tagName !== "LI") continue;
    const checkbox = li.querySelector(":scope > input[type=checkbox], :scope > p > input[type=checkbox]") as HTMLInputElement | null;
    const children: ImportBlock[] = [];
    for (const c of Array.from(li.children)) {
      if (c.tagName === "UL" || c.tagName === "OL") children.push(...listItems(c, c.tagName === "OL"));
    }
    // A <p> inside the <li>: its first paragraph is the item text.
    const firstP = li.querySelector(":scope > p");
    const text = firstP ? inline(firstP) : inline(li);
    if (checkbox) out.push(block("to_do", text, { checked: checkbox.checked || checkbox.hasAttribute("checked") }, children));
    else if (/^\[[ xX]\]\s/.test(firstText(text))) {
      const checked = /^\[[xX]\]/.test(firstText(text));
      out.push(block("to_do", stripPrefix(text, 4), { checked }, children));
    } else out.push(block(ordered ? "numbered_list_item" : "bulleted_list_item", text, {}, children));
  }
  return out;
}

function firstText(text: RichText): string {
  const f = text[0];
  return f && "t" in f ? f.t : "";
}
function stripPrefix(text: RichText, n: number): RichText {
  const [f, ...rest] = text;
  return f && "t" in f ? [{ ...f, t: f.t.slice(n) }, ...rest] : text;
}

function blocksOf(parent: Element): ImportBlock[] {
  const out: ImportBlock[] = [];
  let loose: Node[] = []; // inline nodes sitting directly in a container
  const flush = () => {
    if (!loose.length) return;
    const holder = document.createElement("p");
    loose.forEach((n) => holder.append(n.cloneNode(true)));
    const text = inline(holder);
    if (text.length) out.push(block("paragraph", text));
    loose = [];
  };
  parent.childNodes.forEach((node) => {
    if (node.nodeType !== 1) {
      if (node.nodeType === 3) loose.push(node);
      return;
    }
    const el = node as HTMLElement;
    const tag = el.tagName;
    if (!BLOCK_TAGS.has(tag) && tag !== "BR" && tag !== "IMG") {
      loose.push(node);
      return;
    }
    if (tag === "BR") {
      loose.push(node);
      return;
    }
    flush();
    switch (tag) {
      case "H1":
        out.push(block("heading_1", inline(el)));
        break;
      case "H2":
        out.push(block("heading_2", inline(el)));
        break;
      case "H3":
      case "H4":
      case "H5":
      case "H6":
        out.push(block("heading_3", inline(el)));
        break;
      case "UL":
      case "OL":
        out.push(...listItems(el, tag === "OL"));
        break;
      case "BLOCKQUOTE": {
        const inner = blocksOf(el);
        if (inner[0]?.type === "paragraph") out.push(block("quote", inner[0].text, {}, inner.slice(1)));
        else out.push(block("quote", [], {}, inner));
        break;
      }
      case "PRE": {
        const code = el.querySelector("code");
        const lang = /(?:language|lang)-([\w+#-]+)/.exec(code?.className ?? el.className)?.[1] ?? "";
        const source = (el.textContent ?? "").replace(/\n$/, "");
        out.push(block(lang === "mermaid" ? "mermaid" : "code", source ? [{ t: source, m: {} }] : [], lang === "mermaid" ? {} : { language: lang }));
        break;
      }
      case "HR":
        out.push(block("divider", []));
        break;
      case "IMG": {
        const src = el.getAttribute("src");
        if (src) out.push(block("paragraph", [{ t: el.getAttribute("alt") || src, m: { link: src } }]));
        break;
      }
      case "TABLE": {
        // Tables travel as text (spec §10 "tables-as-text"): a GFM table in a code block.
        const rows = Array.from(el.querySelectorAll("tr")).map((tr) =>
          `| ${Array.from(tr.children).map((c) => (c.textContent ?? "").trim().replace(/\|/g, "\\|")).join(" | ")} |`,
        );
        if (rows.length) {
          const cols = (rows[0].match(/ \| /g)?.length ?? 0) + 1;
          rows.splice(1, 0, `|${" --- |".repeat(cols)}`);
          out.push(block("code", [{ t: rows.join("\n"), m: {} }], { language: "table" }));
        }
        break;
      }
      case "DETAILS": {
        const summary = el.querySelector(":scope > summary");
        const clone = el.cloneNode(true) as HTMLElement;
        clone.querySelector(":scope > summary")?.remove();
        out.push(block("toggle", summary ? inline(summary) : [], {}, blocksOf(clone)));
        break;
      }
      default:
        // <p>, <div>, <section>…: a paragraph, unless it wraps other blocks.
        if (hasBlockChild(el)) out.push(...blocksOf(el));
        else {
          const text = inline(el);
          if (text.length) out.push(block("paragraph", text));
        }
    }
  });
  flush();
  return out;
}

/** Parse pasted HTML into a block tree. Uses the browser's DOMParser. */
export function htmlToBlocks(html: string): ImportBlock[] {
  const doc = new DOMParser().parseFromString(html, "text/html");
  return blocksOf(doc.body);
}
