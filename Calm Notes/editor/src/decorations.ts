// Things drawn ON the document that are not part of it ("decorations").
//
// They are recomputed from the document after each change, never stored:
//   - numbered list numbers (1. 2. 3.) — a number is just "how many numbered
//     siblings came right before me", so storing it would only go stale;
//   - blocks hidden inside a collapsed toggle;
//   - the "live" block (the one with the caret; its gutter mark shows, in peach);
//   - placeholders in empty blocks and the empty title.
//
// A node decoration adds attributes (class, style) to the block's outer
// element, which the CSS in editor.css uses.

import { NodeSelection, Plugin, PluginKey, type EditorState } from "prosemirror-state";
import { Decoration, DecorationSet } from "prosemirror-view";
import { indexAt } from "./commands";

export const decorationsKey = new PluginKey("calm-decorations");

function build(state: EditorState): DecorationSet {
  const decos: Decoration[] = [];
  const { doc, selection } = state;
  // For a selected block (NodeSelection) `head` is just past it, so use `from`.
  const liveIndex = selection instanceof NodeSelection ? indexAt(doc, selection.from + 1) : indexAt(doc, selection.head);

  // Numbering state per depth.
  const lastType: string[] = [];
  const count: number[] = [];
  // When inside a collapsed toggle, the depth of that toggle (else -1).
  let hideDeeperThan = -1;

  doc.forEach((node, pos, index) => {
    if (index === 0) {
      if (node.content.size === 0) decos.push(Decoration.node(pos, pos + node.nodeSize, { class: "is-empty", "data-placeholder": "Untitled" }));
      return;
    }
    const depth = node.attrs.depth as number;
    const type = node.type.name;
    const classes: string[] = [];
    let style = "";

    if (hideDeeperThan >= 0 && depth > hideDeeperThan) classes.push("is-hidden");
    else hideDeeperThan = -1;
    if (type === "toggle" && !node.attrs.open) {
      if (hideDeeperThan < 0) hideDeeperThan = depth;
      // "· 4 blocks" after a collapsed toggle: how much is folded away.
      let n = 0;
      for (let j = index + 1; j < doc.childCount && doc.child(j).attrs.depth > depth; j++) n++;
      if (n) style += `--calm-count: "· ${n} block${n === 1 ? "" : "s"}";`;
    }

    lastType.length = depth + 1;
    count.length = depth + 1;
    if (type === "numbered_list_item") {
      count[depth] = (lastType[depth] === "numbered_list_item" ? count[depth] ?? 0 : 0) + 1;
      style += `--calm-num: "${count[depth]}.";`;
    }
    lastType[depth] = type;

    if (index === liveIndex) classes.push("is-live");
    if (node.isTextblock && node.content.size === 0) {
      classes.push("is-empty");
      if (index === liveIndex) classes.push("show-placeholder");
    }
    if (classes.length || style) {
      decos.push(Decoration.node(pos, pos + node.nodeSize, { class: classes.join(" "), style }));
    }
  });
  return DecorationSet.create(doc, decos);
}

export function decorationsPlugin(): Plugin {
  return new Plugin({
    key: decorationsKey,
    state: {
      init: (_config, state) => build(state),
      apply: (tr, old, _oldState, newState) => (tr.docChanged || tr.selectionSet ? build(newState) : old),
    },
    props: {
      decorations: (state) => decorationsKey.getState(state),
    },
  });
}
