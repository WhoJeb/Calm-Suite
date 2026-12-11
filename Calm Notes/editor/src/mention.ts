// "@" page mentions, and the page picker behind "Link to page" / "Linked view".
//
// Typing "@" opens a menu fed by `host.searchPages(query)` (the host searches
// its local index, so this works offline). Choosing a page inserts a mention
// run (spec §6: `{"mention": {"page_id"}}`). The same picker, opened by the
// slash menu in another mode, makes a `page_link` or `linked_view` block.

import { PluginKey, TextSelection } from "prosemirror-state";
import type { EditorView } from "prosemirror-view";
import { indexAt, posOfIndex } from "./commands";
import type { EditorContext } from "./context";
import { newId } from "./ids";
import { schema } from "./schema";
import { suggestPlugin, type SuggestItem, type SuggestState } from "./suggest";
import type { PageSummary } from "./types";

export const mentionKey = new PluginKey<SuggestState>("calm-mention");

/** The view config a new linked view starts with (spec §7 shape; `type` says how to draw it). */
export function defaultViewConfig(): Record<string, unknown> {
  return {
    type: "table",
    filter: null,
    sorts: [],
    group_by: null,
    visible: [],
    widths: {},
    board_property: null,
    date_property: null,
    end_property: null,
    timeline_scale: "week",
  };
}

/** Replace the (empty) block under the caret with a page_link / linked_view block, or insert one after it. */
function insertPageBlock(view: EditorView, kind: "page_link" | "linked_view", page: PageSummary): void {
  const { state } = view;
  const index = indexAt(state.doc, state.selection.from);
  if (index < 1) return;
  const node = state.doc.child(index);
  const pos = posOfIndex(state.doc, index);
  const data = kind === "page_link" ? { page_id: page.id } : { database_id: page.id, config: defaultViewConfig() };
  const empty = node.isTextblock && node.content.size === 0;
  const block = schema.nodes[kind].create({ id: empty ? node.attrs.id : newId(), depth: node.attrs.depth, data, title: page.title });
  const after = schema.nodes.paragraph.create({ id: newId(), depth: node.attrs.depth, data: {} });
  const tr = empty ? state.tr.replaceWith(pos, pos + node.nodeSize, [block, after]) : state.tr.insert(pos + node.nodeSize, [block, after]);
  const afterPos = (empty ? pos : pos + node.nodeSize) + block.nodeSize + 1;
  tr.setSelection(TextSelection.create(tr.doc, afterPos));
  view.dispatch(tr.scrollIntoView());
}

export function mentionPlugin(ctx: EditorContext) {
  return suggestPlugin({
    key: mentionKey,
    char: "@",
    className: "calm-mention-menu",
    empty: "No pages found",
    allowed(state, pos) {
      const $pos = state.doc.resolve(pos);
      const parent = $pos.parent;
      if (!parent.isTextblock || parent.type.spec.code || parent.type.name === "title") return false;
      const before = parent.textBetween(Math.max(0, $pos.parentOffset - 1), $pos.parentOffset, "\n", " ");
      return before === "" || /[\s([{"'“]/.test(before);
    },
    async items(query, mode): Promise<SuggestItem[]> {
      const pages = await ctx.host.searchPages(query);
      const group = mode === "linked_view" ? "Databases" : mode === "page_link" ? "Link to page" : "Mention a page";
      return pages.slice(0, 12).map((p) => ({ id: p.id, label: p.title || "Untitled", icon: p.icon ?? "¶", group, data: p }));
    },
    select(view, item, range, mode) {
      const page = item.data as PageSummary;
      if (mode === "page_link" || mode === "linked_view") {
        view.dispatch(view.state.tr.delete(range.from, range.to));
        insertPageBlock(view, mode, page);
        view.focus();
        return;
      }
      const mention = schema.nodes.mention.create({ page_id: page.id, title: page.title });
      const tr = view.state.tr.replaceWith(range.from, range.to, [mention, schema.text(" ")]);
      view.dispatch(tr.scrollIntoView());
      view.focus();
    },
  });
}
