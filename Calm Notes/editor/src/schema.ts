// The ProseMirror schema: what a Calm Notes page looks like inside the editor.
//
// THE KEY CHOICE: a FLAT document. In the database, blocks nest (a to-do can
// have child blocks, via `parent_block_id`). In the editor we do NOT nest
// ProseMirror nodes; every block is a direct child of the document and carries
// a `depth` attribute instead:
//
//     rows (tree)                       editor doc (flat)
//     ☐ Pick a theme                    ☐ Pick a theme          depth 0
//        • aluminium                    • aluminium             depth 1
//        • anodised                     • anodised              depth 1
//     ¶ Next paragraph                  ¶ Next paragraph        depth 0
//
// A block's parent is simply the nearest block above it with depth - 1.
// Why flat? ProseMirror's built-in editing (split with Enter, join with
// Backspace, select across blocks, undo) works on sibling textblocks out of
// the box; with real nesting every one of those needs custom code and has
// edge cases. Indenting becomes "depth + 1", moving a block moves it and the
// deeper blocks right after it (its subtree). The conversion to rows happens
// in `model.ts`.
//
// Node type names are exactly the block types of spec §5, so converting
// between a node and a row never needs a lookup table.
//
// Every block node has these attributes:
//   id          the block row's id (UUID)
//   depth       nesting level, 0 = top level
//   data        the row's `attrs` object, kept verbatim so nothing a newer
//               client stored is lost (to_do.checked, code.language, …)
//   ada         the row's `ada_unreviewed` (shows the `a` badge)
//   conflictOf  the row's `conflict_of` (styles it as a conflict copy)
// Some have local-only attributes that never become row fields (toggle `open`,
// mermaid `showSource`, `title` of a linked page) — see LOCAL_ATTRS.

import { Schema, type DOMOutputSpec, type MarkSpec, type NodeSpec, type Node as PMNode } from "prosemirror-model";
import type { BlockType, JsonObject } from "./types";

/** Block types whose content is rich text. */
export const TEXT_BLOCKS: BlockType[] = [
  "paragraph",
  "heading_1",
  "heading_2",
  "heading_3",
  "bulleted_list_item",
  "numbered_list_item",
  "to_do",
  "toggle",
  "quote",
  "callout",
];

/** Block types whose content is plain source text (no marks, no mentions). */
export const CODE_BLOCKS: BlockType[] = ["code", "mermaid"];

/** Block types with no editable text inside the flow (a node view draws them). */
export const ATOM_BLOCKS: BlockType[] = [
  "divider",
  "image",
  "file",
  "bookmark",
  "page_link",
  "linked_view",
  "table_of_contents",
];

export const ALL_BLOCKS: BlockType[] = [...TEXT_BLOCKS, ...CODE_BLOCKS, ...ATOM_BLOCKS];

/** The UI only offers nesting under these (spec §5). */
export const NESTABLE: BlockType[] = ["bulleted_list_item", "numbered_list_item", "to_do", "toggle"];

/** Attributes that live only in this editor and never become row fields. */
export const LOCAL_ATTRS = ["open", "showSource", "title"] as const;

/** Default `attrs` for a freshly made block of each type (spec §5). */
export function defaultData(type: BlockType): JsonObject {
  switch (type) {
    case "to_do":
      return { checked: false };
    case "callout":
      return { icon: "💡" };
    case "code":
      return { language: "typescript" };
    case "image":
      return { asset: null, caption: [], width: null };
    case "file":
      return { asset: null };
    case "bookmark":
      return { url: "", title: null, description: null, image_url: null, site: null };
    case "page_link":
      return { page_id: null };
    case "linked_view":
      return { database_id: null, config: {} };
    default:
      return {};
  }
}

/** The type mark shown in the gutter (spec §12's list; atoms not listed there get a close cousin). */
export function gutterMark(type: string, data: JsonObject): string {
  switch (type) {
    case "paragraph":
      return "¶";
    case "heading_1":
      return "H1";
    case "heading_2":
      return "H2";
    case "heading_3":
      return "H3";
    case "bulleted_list_item":
      return "•";
    case "numbered_list_item":
      return "1.";
    case "to_do":
      return data.checked ? "☑" : "☐";
    case "toggle":
      return "▸";
    case "quote":
      return "”";
    case "callout":
      return "!";
    case "divider":
      return "—";
    case "code":
      return "```";
    case "mermaid":
      return "◇";
    case "image":
      return "▣";
    case "linked_view":
      return "⌗";
    case "file":
      return "▤";
    case "bookmark":
      return "↗";
    case "page_link":
      return "→";
    case "table_of_contents":
      return "≡";
  }
  return "¶";
}

// Attributes every block shares. `data` is an object; ProseMirror compares
// attrs by reference/JSON, so we always replace it, never mutate it.
const commonAttrs = {
  id: { default: "" },
  depth: { default: 0 },
  data: { default: {} as JsonObject },
  ada: { default: false },
  conflictOf: { default: null as string | null },
};

/** Read the common attrs back from the HTML we write in toDOM (copy/paste inside the editor). */
function parseCommon(el: HTMLElement): Record<string, unknown> {
  let data: JsonObject = {};
  try {
    data = JSON.parse(el.getAttribute("data-attrs") || "{}");
  } catch {
    data = {};
  }
  return {
    id: el.getAttribute("data-id") || "",
    depth: Number(el.getAttribute("data-depth") || 0),
    data,
    ada: false,
    conflictOf: null,
  };
}

/** Semantic HTML for a block (used for the clipboard; the screen uses node views). */
function blockDOM(tag: string, node: PMNode, hole: boolean): DOMOutputSpec {
  const attrs = {
    "data-calm-type": node.type.name,
    "data-id": node.attrs.id,
    "data-depth": String(node.attrs.depth),
    "data-attrs": JSON.stringify(node.attrs.data),
  };
  return hole ? [tag, attrs, 0] : [tag, attrs];
}

function textBlock(type: BlockType, tag: string, extra: Partial<NodeSpec> = {}): NodeSpec {
  return {
    group: "block",
    content: "inline*",
    attrs: { ...commonAttrs, ...(type === "toggle" ? { open: { default: true } } : {}) },
    defining: true,
    parseDOM: [{ tag: `[data-calm-type="${type}"]`, getAttrs: (el) => parseCommon(el as HTMLElement) }],
    toDOM: (node) => blockDOM(tag, node, true),
    ...extra,
  };
}

function codeBlock(type: BlockType): NodeSpec {
  return {
    group: "block",
    content: "text*",
    marks: "",
    code: true,
    defining: true,
    attrs: { ...commonAttrs, ...(type === "mermaid" ? { showSource: { default: true } } : {}) },
    parseDOM: [
      {
        tag: `[data-calm-type="${type}"]`,
        preserveWhitespace: "full",
        getAttrs: (el) => parseCommon(el as HTMLElement),
      },
    ],
    toDOM: (node) => blockDOM("pre", node, true),
  };
}

function atomBlock(type: BlockType): NodeSpec {
  return {
    group: "block",
    atom: true,
    selectable: true,
    // `rawText` keeps a row's `text` for atom types (normally []), so an
    // unexpected value from another client is never overwritten by accident.
    attrs: { ...commonAttrs, rawText: { default: [] }, title: { default: null } },
    parseDOM: [{ tag: `[data-calm-type="${type}"]`, getAttrs: (el) => parseCommon(el as HTMLElement) }],
    toDOM: (node) => blockDOM(type === "divider" ? "hr" : "div", node, false),
  };
}

const nodes: Record<string, NodeSpec> = {
  // `title` first: the page title is the first line of the document.
  doc: { content: "title block+" },
  title: {
    content: "text*",
    marks: "",
    defining: true,
    parseDOM: [{ tag: "h1.calm-title" }],
    toDOM: () => ["h1", { class: "calm-title" }, 0],
  },
  paragraph: textBlock("paragraph", "p"),
  heading_1: textBlock("heading_1", "h1"),
  heading_2: textBlock("heading_2", "h2"),
  heading_3: textBlock("heading_3", "h3"),
  bulleted_list_item: textBlock("bulleted_list_item", "li"),
  numbered_list_item: textBlock("numbered_list_item", "li"),
  to_do: textBlock("to_do", "li"),
  toggle: textBlock("toggle", "div"),
  quote: textBlock("quote", "blockquote"),
  callout: textBlock("callout", "aside"),
  code: codeBlock("code"),
  mermaid: codeBlock("mermaid"),
  divider: atomBlock("divider"),
  image: atomBlock("image"),
  file: atomBlock("file"),
  bookmark: atomBlock("bookmark"),
  page_link: atomBlock("page_link"),
  linked_view: atomBlock("linked_view"),
  table_of_contents: atomBlock("table_of_contents"),
  text: { group: "inline" },
  // A page mention (spec §6 mention run). `title` is display-only.
  mention: {
    group: "inline",
    inline: true,
    atom: true,
    selectable: true,
    attrs: { page_id: { default: "" }, title: { default: null as string | null } },
    parseDOM: [
      {
        tag: "a[data-mention]",
        getAttrs: (el) => ({
          page_id: (el as HTMLElement).getAttribute("data-mention"),
          title: (el as HTMLElement).textContent,
        }),
      },
    ],
    toDOM: (node) => [
      "a",
      { class: "calm-mention", "data-mention": node.attrs.page_id, href: `calm:page/${node.attrs.page_id}` },
      node.attrs.title || "Untitled",
    ],
  },
  // A newline inside a block's text ("\n" in the run, spec §6).
  hard_break: {
    group: "inline",
    inline: true,
    selectable: false,
    parseDOM: [{ tag: "br" }],
    toDOM: () => ["br"],
  },
};

// Mark order matters: it is the nesting order when rendering, outermost first.
const marks: Record<string, MarkSpec> = {
  link: {
    attrs: { href: { default: "" } },
    inclusive: false,
    parseDOM: [{ tag: "a[href]:not([data-mention])", getAttrs: (el) => ({ href: (el as HTMLElement).getAttribute("href") }) }],
    toDOM: (mark) => ["a", { href: mark.attrs.href, class: "calm-link", rel: "noopener" }, 0],
  },
  b: {
    parseDOM: [{ tag: "strong" }, { tag: "b" }, { style: "font-weight=bold" }, { style: "font-weight=700" }],
    toDOM: () => ["strong", 0],
  },
  i: { parseDOM: [{ tag: "em" }, { tag: "i" }, { style: "font-style=italic" }], toDOM: () => ["em", 0] },
  s: { parseDOM: [{ tag: "s" }, { tag: "del" }, { tag: "strike" }], toDOM: () => ["s", 0] },
  u: { parseDOM: [{ tag: "u" }], toDOM: () => ["u", 0] },
  c: { parseDOM: [{ tag: "code" }], toDOM: () => ["code", { class: "calm-inline-code" }, 0], excludes: "" },
  color: {
    attrs: { name: { default: "grey" } },
    parseDOM: [{ tag: "span[data-color]", getAttrs: (el) => ({ name: (el as HTMLElement).getAttribute("data-color") }) }],
    toDOM: (mark) => ["span", { "data-color": mark.attrs.name, class: `calm-fg-${mark.attrs.name}` }, 0],
  },
  bg: {
    attrs: { name: { default: "yellow" } },
    parseDOM: [{ tag: "mark", getAttrs: (el) => ({ name: (el as HTMLElement).getAttribute("data-bg") || "yellow" }) }],
    toDOM: (mark) => ["mark", { "data-bg": mark.attrs.name, class: `calm-bg-${mark.attrs.name}` }, 0],
  },
};

export const schema = new Schema({ nodes, marks });

export function isTextBlockType(type: string): boolean {
  return (TEXT_BLOCKS as string[]).includes(type);
}
export function isCodeBlockType(type: string): boolean {
  return (CODE_BLOCKS as string[]).includes(type);
}
export function isAtomBlockType(type: string): boolean {
  return (ATOM_BLOCKS as string[]).includes(type);
}

/** The suite's tint names, for text colour and highlight (muted palette of 8). */
export const TINTS = ["grey", "brown", "orange", "yellow", "green", "blue", "purple", "red"] as const;
