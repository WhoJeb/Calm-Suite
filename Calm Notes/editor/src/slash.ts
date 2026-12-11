// The slash menu: type "/" to insert or convert a block (Switchboard mockup).
//
// Grouped, filterable, keyboard-driven. Every row shows its Markdown shortcut
// on the right, so using the menu teaches the shortcuts. ⏎ inserts, ⇥
// inserts and nests under the block above, Esc closes.

import { PluginKey, TextSelection } from "prosemirror-state";
import type { EditorView } from "prosemirror-view";
import { indent, indexAt, makeBlock, posOfIndex, turnInto } from "./commands";
import { mentionKey } from "./mention";
import { isCodeBlockType } from "./schema";
import { openSuggest, suggestPlugin, type SuggestItem, type SuggestState } from "./suggest";
import type { BlockType } from "./types";

export const slashKey = new PluginKey<SuggestState>("calm-slash");

interface SlashEntry {
  type: BlockType;
  label: string;
  group: string;
  icon: string;
  hint: string;
  keywords: string;
  data?: Record<string, unknown>;
}

export const SLASH_ENTRIES: SlashEntry[] = [
  { type: "paragraph", label: "Text", group: "Text", icon: "¶", hint: "", keywords: "paragraph plain" },
  { type: "heading_1", label: "Heading 1", group: "Text", icon: "H1", hint: "#", keywords: "h1 title big" },
  { type: "heading_2", label: "Heading 2", group: "Text", icon: "H2", hint: "##", keywords: "h2 subtitle" },
  { type: "heading_3", label: "Heading 3", group: "Text", icon: "H3", hint: "###", keywords: "h3" },
  { type: "bulleted_list_item", label: "Bulleted list", group: "Text", icon: "•", hint: "-", keywords: "bullet ul unordered" },
  { type: "numbered_list_item", label: "Numbered list", group: "Text", icon: "1.", hint: "1.", keywords: "number ol ordered" },
  { type: "to_do", label: "To-do list", group: "Text", icon: "[ ]", hint: "[]", keywords: "todo task checkbox check" },
  { type: "toggle", label: "Toggle", group: "Text", icon: "▸", hint: ">>", keywords: "collapse details fold" },
  { type: "quote", label: "Quote", group: "Text", icon: "”", hint: ">", keywords: "blockquote citation" },
  { type: "callout", label: "Callout", group: "Text", icon: "!", hint: ">!", keywords: "note tip warning info" },
  { type: "divider", label: "Divider", group: "Text", icon: "—", hint: "---", keywords: "rule line hr separator" },
  { type: "code", label: "Code block", group: "Code & diagrams", icon: "{}", hint: "```", keywords: "snippet program source" },
  { type: "mermaid", label: "Mermaid diagram", group: "Code & diagrams", icon: "◇→", hint: "```mmd", keywords: "diagram chart flow graph" },
  { type: "image", label: "Image", group: "Media", icon: "▣", hint: "/img", keywords: "picture photo" },
  { type: "file", label: "File", group: "Media", icon: "▤", hint: "/file", keywords: "attachment upload pdf" },
  { type: "bookmark", label: "Bookmark", group: "Media", icon: "↗", hint: "/link", keywords: "url web link embed" },
  { type: "page_link", label: "Link to page", group: "Pages & databases", icon: "→", hint: "[[", keywords: "page child link" },
  { type: "linked_view", label: "Linked view of database", group: "Pages & databases", icon: "⌗", hint: "/view", keywords: "database table board view" },
  { type: "table_of_contents", label: "Table of contents", group: "Pages & databases", icon: "≡", hint: "/toc", keywords: "toc outline headings" },
];

/** Filter the menu: label words, keywords, or the shortcut itself. */
export function filterSlash(query: string): SlashEntry[] {
  const q = query.trim().toLowerCase();
  if (!q) return SLASH_ENTRIES;
  return SLASH_ENTRIES.filter((e) => {
    const words = `${e.label} ${e.keywords}`.toLowerCase().split(/[\s-]+/);
    return (
      e.label.toLowerCase().includes(q) ||
      words.some((w) => w.startsWith(q)) ||
      (e.hint && e.hint.replace(/^\//, "").toLowerCase().startsWith(q))
    );
  });
}

/** Run a slash entry at the caret (also used by tests and the Android toolbar). */
export function applySlashEntry(view: EditorView, type: BlockType, nest = false): void {
  // Pages and databases need a page picked first: open the page picker.
  if (type === "page_link" || type === "linked_view") {
    openSuggest(view, mentionKey, type);
    return;
  }
  // Converting a block that already has text would surprise; insert a new block after it instead.
  const { state } = view;
  const index = indexAt(state.doc, state.selection.from);
  const node = state.doc.child(index);
  if (index > 0 && node.isTextblock && node.content.size > 0 && !isCodeBlockType(type)) {
    const end = posOfIndex(state.doc, index) + node.nodeSize;
    const tr = state.tr.insert(end, makeBlock("paragraph", node.attrs.depth));
    tr.setSelection(TextSelection.create(tr.doc, end + 1));
    view.dispatch(tr);
  }
  turnInto(type)(view.state, view.dispatch);
  if (nest) indent(view.state, view.dispatch);
  view.focus();
}

export function slashPlugin() {
  return suggestPlugin({
    key: slashKey,
    char: "/",
    className: "calm-slash",
    footer: "↑↓ choose   ⏎ insert   ⇥ nest   esc",
    blockClass: "is-slash",
    placeholder: "Filter blocks…",
    // Only in ordinary text, at the start of a block or after a space.
    allowed(state, pos) {
      const $pos = state.doc.resolve(pos);
      const parent = $pos.parent;
      if (!parent.isTextblock || parent.type.spec.code || parent.type.name === "title") return false;
      const before = parent.textBetween(Math.max(0, $pos.parentOffset - 1), $pos.parentOffset, "\n", " ");
      return before === "" || /\s/.test(before);
    },
    items(query): SuggestItem[] {
      return filterSlash(query).map((e) => ({ id: e.type, label: e.label, group: e.group, icon: e.icon, hint: e.hint, data: e }));
    },
    select(view, item, range, _mode, { nest }) {
      view.dispatch(view.state.tr.delete(range.from, range.to));
      applySlashEntry(view, (item.data as SlashEntry).type, nest);
    },
  });
}
