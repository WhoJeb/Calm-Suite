// Markdown -> blocks (spec §10 dialect), for pasting Markdown into a page.
//
// The rules are pinned by `shared/test-vectors/markdown.json` (its header is
// the full description); the server implements the same import for Ada. We
// let markdown-it do the hard CommonMark parsing and walk its token stream:
// `paragraph_open, inline, paragraph_close, bullet_list_open, …`. Each
// *_open … *_close pair becomes a block, and the `inline` tokens become rich
// text runs (spec §6).
//
// The result is a block TREE ({type, text, attrs, children}); `treeToNodes`
// flattens it into editor nodes with depths, fresh ids and default attrs.

import markdownit, { type MarkdownIt, type StateInline, type Token } from "markdown-it";
import type { Node as PMNode } from "prosemirror-model";
import { newId } from "./ids";
import { rowToNode } from "./model";
import { normaliseRichText } from "./richtext";
import type { BlockType, JsonObject, Marks, RichText, Run } from "./types";

export interface ImportBlock {
  type: BlockType;
  text: RichText;
  attrs: JsonObject;
  children: ImportBlock[];
}

export interface ImportContext {
  /** Known pages, to resolve [[Title]] (exactly one match, case-insensitive). */
  pages?: { id: string; title: string }[];
}

// --- a tiny markdown-it plugin: GFM's single-tilde ~strike~ --------------
// markdown-it only knows ~~double~~; GFM also accepts one tilde.
function singleTilde(state: StateInline, silent: boolean): boolean {
  const start = state.pos;
  const max = state.posMax;
  const src = state.src;
  if (src.charCodeAt(start) !== 0x7e || src.charCodeAt(start + 1) === 0x7e || src.charCodeAt(start - 1) === 0x7e) return false;
  if (silent || start + 2 > max || /\s/.test(src[start + 1])) return false;
  let pos = start + 1;
  let found = -1;
  while (pos < max) {
    if (src.charCodeAt(pos) === 0x7e && src.charCodeAt(pos + 1) !== 0x7e && src.charCodeAt(pos - 1) !== 0x7e) {
      found = pos;
      break;
    }
    state.pos = pos;
    state.md.inline.skipToken(state);
    pos = state.pos;
  }
  if (found < 0 || /\s/.test(src[found - 1])) {
    state.pos = start;
    return false;
  }
  state.posMax = found;
  state.pos = start + 1;
  state.push("s_open", "s", 1).markup = "~";
  state.md.inline.tokenize(state);
  state.push("s_close", "s", -1).markup = "~";
  state.pos = found + 1;
  state.posMax = max;
  return true;
}

let md: MarkdownIt | null = null;
function parser(): MarkdownIt {
  if (!md) {
    // CommonMark + the GFM bits the dialect uses: tables, ~~strike~~, bare-URL links.
    md = markdownit("commonmark", { html: true, linkify: true });
    md.enable(["table", "strikethrough", "linkify"]);
    md.inline.ruler.before("emphasis", "single_tilde", singleTilde);
  }
  return md;
}

const ASSET = /^calm:asset\/([0-9a-f]{64})$/;
const PAGE = /^calm:page\/([0-9a-fA-F-]+)$/;

// ---------------------------------------------------------------------------
// Inline tokens -> rich text
// ---------------------------------------------------------------------------

function inlineToRuns(tokens: Token[], ctx: ImportContext): RichText {
  const runs: Run[] = [];
  const marks: Marks = {};
  let mentionDepth = 0; // inside a link to calm:page — its text is dropped
  const push = (t: string) => {
    if (mentionDepth === 0 && t) runs.push({ t, m: { ...marks } });
  };
  for (const tok of tokens) {
    switch (tok.type) {
      case "text":
        push(tok.content);
        break;
      case "softbreak":
        push(" ");
        break;
      case "hardbreak":
        push("\n");
        break;
      case "code_inline":
        if (mentionDepth === 0) runs.push({ t: tok.content, m: { ...marks, c: true } });
        break;
      case "strong_open":
        marks.b = true;
        break;
      case "strong_close":
        delete marks.b;
        break;
      case "em_open":
        marks.i = true;
        break;
      case "em_close":
        delete marks.i;
        break;
      case "s_open":
        marks.s = true;
        break;
      case "s_close":
        delete marks.s;
        break;
      case "link_open": {
        const href = String(tok.attrGet("href") ?? "");
        const page = PAGE.exec(href);
        if (page) {
          // Any link to calm:page inside text is a mention; "@[Title](…)" drops its "@".
          const last = runs[runs.length - 1];
          if (last && "t" in last && last.t.endsWith("@")) last.t = last.t.slice(0, -1);
          runs.push({ mention: { page_id: page[1] }, m: { ...marks } });
          mentionDepth++;
        } else if (mentionDepth === 0) {
          marks.link = href;
        }
        break;
      }
      case "link_close":
        if (mentionDepth > 0) mentionDepth--;
        else delete marks.link;
        break;
      case "image": {
        // An image inside running text: a link run (text = alt, or the URL).
        const src = String(tok.attrGet("src") ?? "");
        const alt = tok.content || src;
        if (mentionDepth === 0) runs.push({ t: alt, m: { ...marks, link: src } });
        break;
      }
      case "html_inline":
        if (/^<u>$/i.test(tok.content)) marks.u = true;
        else if (/^<\/u>$/i.test(tok.content)) delete marks.u;
        else push(tok.content); // any other inline HTML stays literal text
        break;
      default:
        if (tok.content) push(tok.content);
    }
  }
  return resolveWikiLinks(normaliseRichText(runs), ctx);
}

/** [[Title]] -> a mention when exactly one page has that title; else literal text. */
function resolveWikiLinks(text: RichText, ctx: ImportContext): RichText {
  const out: Run[] = [];
  for (const run of text) {
    if (!("t" in run) || !run.t.includes("[[")) {
      out.push(run);
      continue;
    }
    let rest = run.t;
    const re = /\[\[([^\]]+)\]\]/;
    let m: RegExpExecArray | null;
    while ((m = re.exec(rest))) {
      const wanted = m[1].trim().toLowerCase();
      const hits = (ctx.pages ?? []).filter((p) => p.title.trim().toLowerCase() === wanted);
      if (hits.length === 1) {
        out.push({ t: rest.slice(0, m.index), m: run.m });
        out.push({ mention: { page_id: hits[0].id }, m: run.m });
      } else {
        out.push({ t: rest.slice(0, m.index + m[0].length), m: run.m });
      }
      rest = rest.slice(m.index + m[0].length);
    }
    out.push({ t: rest, m: run.m });
  }
  return normaliseRichText(out);
}

/** A paragraph that is only one thing can be a block of its own (image, file, page link, bookmark). */
function specialParagraph(children: Token[]): ImportBlock | null {
  const meaningful = children.filter((t) => !(t.type === "text" && t.content.trim() === ""));
  if (meaningful.length === 1 && meaningful[0].type === "image") {
    const src = String(meaningful[0].attrGet("src") ?? "");
    const asset = ASSET.exec(src);
    if (asset) {
      const alt = meaningful[0].content;
      return block("image", [], { asset: asset[1], caption: alt ? [{ t: alt, m: {} }] : [], width: null });
    }
    return null;
  }
  if (meaningful.length >= 2 && meaningful[0].type === "link_open" && meaningful[meaningful.length - 1].type === "link_close") {
    const inner = meaningful.slice(1, -1);
    if (inner.some((t) => t.type === "link_open")) return null;
    const href = String(meaningful[0].attrGet("href") ?? "");
    const text = inner.map((t) => t.content).join("");
    const asset = ASSET.exec(href);
    if (asset) return block("file", [], { asset: asset[1] });
    const page = PAGE.exec(href);
    if (page) return block("page_link", [], { page_id: page[1] });
    const markup = meaningful[0].markup;
    if (markup === "autolink" || markup === "linkify" || text === href) {
      return block("bookmark", [], { url: href, title: null, description: null, image_url: null, site: null });
    }
  }
  return null;
}

function block(type: BlockType, text: RichText, attrs: JsonObject = {}, children: ImportBlock[] = []): ImportBlock {
  return { type, text, attrs, children };
}

// ---------------------------------------------------------------------------
// Block tokens -> tree
// ---------------------------------------------------------------------------

class Walker {
  i = 0;
  constructor(
    private tokens: Token[],
    private lines: string[],
    private ctx: ImportContext,
  ) {}

  /** Parse blocks until a token of type `close` (consumed) or the end. */
  blocks(close?: string): ImportBlock[] {
    const out: ImportBlock[] = [];
    while (this.i < this.tokens.length) {
      const tok = this.tokens[this.i];
      if (close && tok.type === close) {
        this.i++;
        return out;
      }
      // <details> … </details> spans several tokens: handled here.
      if (tok.type === "html_block" && /^<details>/i.test(tok.content.trim())) {
        out.push(this.details());
        continue;
      }
      if (tok.type === "html_block" && /^<\/details>/i.test(tok.content.trim())) {
        return out; // the caller (details) consumes it
      }
      const b = this.one();
      if (b) out.push(b);
    }
    return out;
  }

  private details(): ImportBlock {
    const tok = this.tokens[this.i++];
    const summary = /<summary>([\s\S]*?)<\/summary>/i.exec(tok.content)?.[1] ?? "";
    const text = inlineToRuns(parser().parseInline(summary.trim(), {})[0]?.children ?? [], this.ctx);
    // Anything after </summary> in the same HTML block would be lost; the dialect never puts it there.
    let children: ImportBlock[] = [];
    if (!/<\/details>\s*$/i.test(tok.content.trim())) {
      children = this.blocks();
      const end = this.tokens[this.i];
      if (end && end.type === "html_block" && /^<\/details>/i.test(end.content.trim())) this.i++;
    }
    return block("toggle", text, {}, children);
  }

  private one(): ImportBlock | null {
    const tok = this.tokens[this.i];
    switch (tok.type) {
      case "paragraph_open": {
        const inline = this.tokens[this.i + 1];
        this.i += 3; // open, inline, close
        return specialParagraph(inline.children ?? []) ?? block("paragraph", inlineToRuns(inline.children ?? [], this.ctx));
      }
      case "heading_open": {
        const level = Math.min(3, Number(tok.tag.slice(1)));
        const inline = this.tokens[this.i + 1];
        this.i += 3;
        return block(`heading_${level}` as BlockType, inlineToRuns(inline.children ?? [], this.ctx));
      }
      case "bullet_list_open":
      case "ordered_list_open": {
        // A list holds several items; return them through a flat "list" marker.
        this.i++;
        const items: ImportBlock[] = [];
        const closeType = tok.type.replace("_open", "_close");
        while (this.i < this.tokens.length && this.tokens[this.i].type !== closeType) {
          if (this.tokens[this.i].type === "list_item_open") {
            this.i++;
            items.push(this.listItem(tok.type === "ordered_list_open"));
          } else this.i++;
        }
        this.i++;
        return { type: "__list" as BlockType, text: [], attrs: {}, children: items };
      }
      case "blockquote_open": {
        this.i++;
        return this.quote(this.blocks("blockquote_close"));
      }
      case "fence": {
        this.i++;
        const lang = tok.info.trim().split(/\s+/)[0] ?? "";
        const source = tok.content.replace(/\n$/, "");
        const text = source ? [{ t: source, m: {} }] : [];
        return lang === "mermaid" ? block("mermaid", text) : block("code", text, { language: lang });
      }
      case "code_block": {
        this.i++;
        const source = tok.content.replace(/\n$/, "");
        return block("code", source ? [{ t: source, m: {} }] : [], { language: "" });
      }
      case "hr":
        this.i++;
        return block("divider", []);
      case "html_block": {
        this.i++;
        const html = tok.content.trim();
        const lv = /^<!--\s*calm:linked_view\s+([\s\S]*?)\s*-->$/.exec(html);
        if (lv) {
          try {
            return block("linked_view", [], JSON.parse(lv[1]));
          } catch {
            /* fall through: keep as text */
          }
        }
        if (/^<!--\s*calm:table_of_contents\s*-->$/.test(html)) return block("table_of_contents", []);
        return block("paragraph", html ? [{ t: html, m: {} }] : []);
      }
      case "table_open": {
        const [from, to] = tok.map ?? [0, 0];
        while (this.i < this.tokens.length && this.tokens[this.i].type !== "table_close") this.i++;
        this.i++;
        const source = this.lines
          .slice(from, to)
          .map((l) => l.replace(/\s+$/, ""))
          .join("\n");
        return block("code", [{ t: source, m: {} }], { language: "table" });
      }
      default:
        this.i++;
        return null;
    }
  }

  private listItem(ordered: boolean): ImportBlock {
    const inner = this.flattenLists(this.blocks("list_item_close"));
    let text: RichText = [];
    let children = inner;
    if (inner[0]?.type === "paragraph") {
      text = inner[0].text;
      children = inner.slice(1);
    }
    if (ordered) return block("numbered_list_item", text, {}, children);
    // GFM task list item: "[ ] " / "[x] " at the start of the text.
    const first = text[0];
    if (first && "t" in first) {
      const m = /^\[([ xX])\](?:\s+|$)/.exec(first.t);
      if (m) {
        const rest = [{ ...first, t: first.t.slice(m[0].length) }, ...text.slice(1)];
        return block("to_do", normaliseRichText(rest), { checked: m[1] !== " " }, children);
      }
    }
    return block("bulleted_list_item", text, {}, children);
  }

  private quote(inner: ImportBlock[]): ImportBlock {
    inner = this.flattenLists(inner);
    const first = inner[0];
    if (first?.type === "paragraph") {
      // The marker line and the first text line are one paragraph in CommonMark;
      // look at the raw text of its first run.
      const head = first.text[0];
      // "[!NOTE]" etc. at the very start makes it a callout; its icon and
      // text are re-read from the source lines in fixCallouts below.
      if (head && "t" in head && /^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]/.test(head.t)) {
        return this.callout(first, inner.slice(1));
      }
      return block("quote", first.text, {}, inner.slice(1));
    }
    return block("quote", [], {}, inner);
  }

  /** Mark the block as a callout; markdownToBlocks fills in icon and text. */
  private callout(first: ImportBlock, rest: ImportBlock[]): ImportBlock {
    return { ...first, type: "__callout" as BlockType, children: rest };
  }

  /** Lists come back wrapped in a "__list" marker; splice their items in. */
  private flattenLists(blocks: ImportBlock[]): ImportBlock[] {
    const out: ImportBlock[] = [];
    for (const b of blocks) {
      if ((b.type as string) === "__list") out.push(...b.children);
      else out.push(b);
    }
    return out;
  }
}

/**
 * Callouts need the raw source: "[!NOTE] icon" is a line of its own, and the
 * rest of the paragraph is the text. Re-tokenise the blockquote's first
 * paragraph by line using the token map.
 */
function fixCallouts(tokens: Token[], lines: string[], ctx: ImportContext): Map<number, { icon: string; text: RichText }> {
  const found = new Map<number, { icon: string; text: RichText }>();
  for (let i = 0; i < tokens.length; i++) {
    const t = tokens[i];
    if (t.type !== "blockquote_open" || tokens[i + 1]?.type !== "paragraph_open") continue;
    const para = tokens[i + 1];
    const [from, to] = para.map ?? [0, 0];
    const raw = lines.slice(from, to).map((l) => l.replace(/^\s*>\s?/, ""));
    const m = /^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\][ \t]*(.*)$/.exec(raw[0] ?? "");
    if (!m) continue;
    const icon = m[2].trim() || "💡";
    const body = raw.slice(1).join("\n");
    const inline = body ? parser().parseInline(body, {})[0]?.children ?? [] : [];
    found.set(i, { icon, text: inlineToRuns(inline, ctx) });
  }
  return found;
}

/** Parse Markdown into a block tree. */
export function markdownToBlocks(markdown: string, ctx: ImportContext = {}): ImportBlock[] {
  const tokens = parser().parse(markdown, {});
  const lines = markdown.split("\n");
  const callouts = fixCallouts(tokens, lines, ctx);
  // Remember which blockquote_open each callout came from: walk and patch in order.
  const calloutQueue = [...callouts.entries()].sort((a, b) => a[0] - b[0]).map(([, v]) => v);
  const walker = new Walker(tokens, lines, ctx);
  const tree = flattenTop(walker.blocks());
  // Replace "__callout" markers (in document order) with real callouts.
  const fix = (blocks: ImportBlock[]): ImportBlock[] =>
    blocks.map((b) => {
      const children = fix(b.children);
      if ((b.type as string) === "__callout") {
        const c = calloutQueue.shift() ?? { icon: "💡", text: b.text };
        return block("callout", c.text, { icon: c.icon }, children);
      }
      return { ...b, children };
    });
  return fix(tree);
}

function flattenTop(blocks: ImportBlock[]): ImportBlock[] {
  const out: ImportBlock[] = [];
  for (const b of blocks) {
    const children = flattenTop(b.children);
    if ((b.type as string) === "__list") out.push(...children);
    else out.push({ ...b, children });
  }
  return out;
}

/** A block tree -> flat editor nodes (fresh ids), starting at `depth`. */
export function treeToNodes(tree: ImportBlock[], depth = 0, resolveTitle?: (id: string) => string | null): PMNode[] {
  const out: PMNode[] = [];
  const walk = (blocks: ImportBlock[], d: number) => {
    for (const b of blocks) {
      out.push(
        rowToNode({ id: newId(), type: b.type, text: b.text, attrs: b.attrs, ada_unreviewed: false, conflict_of: null }, d, {}, resolveTitle ?? undefined),
      );
      walk(b.children, d + 1);
    }
  };
  walk(tree, depth);
  return out;
}

/** Does this plain text look like Markdown with structure (worth parsing as blocks)? */
export function looksLikeMarkdown(text: string): boolean {
  return /(^|\n)\s{0,3}(#{1,6}\s|[-*+]\s|\d+[.)]\s|>\s?|```|~~~|---\s*$|\|.*\|)/.test(text) || /\*\*[^*]+\*\*|\[[^\]]+\]\([^)]+\)/.test(text);
}
