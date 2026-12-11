// Editing commands for the flat block document (see schema.ts).
//
// A ProseMirror "command" is a function (state, dispatch?) => boolean. It
// returns false when it doesn't apply (so the keymap tries the next one) and,
// when `dispatch` is given, performs the change as one transaction. Called
// without `dispatch` it only answers "could I run?", which menus use.
//
// Vocabulary used below:
//   index      position of a block among the document's children (0 is the title)
//   subtree    a block plus the deeper blocks right after it (its descendants)

import type { Node as PMNode } from "prosemirror-model";
import { NodeSelection, TextSelection, type Command, type EditorState, type Transaction } from "prosemirror-state";
import { newId } from "./ids";
import { defaultData, isAtomBlockType, isCodeBlockType, isTextBlockType, NESTABLE, schema } from "./schema";
import type { BlockType, JsonObject } from "./types";

// ---------------------------------------------------------------------------
// Finding blocks
// ---------------------------------------------------------------------------

/** Document position where child `index` starts. */
export function posOfIndex(doc: PMNode, index: number): number {
  let pos = 0;
  for (let i = 0; i < index && i < doc.childCount; i++) pos += doc.child(i).nodeSize;
  return pos;
}

/** Index of the top-level child that contains `pos` (0 = title). */
export function indexAt(doc: PMNode, pos: number): number {
  const $pos = doc.resolve(Math.min(pos, doc.content.size));
  if ($pos.depth === 0) return Math.min($pos.index(0), doc.childCount - 1);
  return $pos.index(0);
}

export function depthAt(doc: PMNode, index: number): number {
  return index <= 0 || index >= doc.childCount ? -1 : doc.child(index).attrs.depth;
}

/** One past the last block of the subtree that starts at `index`. */
export function subtreeEnd(doc: PMNode, index: number): number {
  const d = depthAt(doc, index);
  let j = index + 1;
  while (j < doc.childCount && doc.child(j).attrs.depth > d) j++;
  return j;
}

/** The indexes of the blocks the selection touches: [first, last]. */
export function selectedRange(state: EditorState): [number, number] {
  const { from, to } = state.selection;
  if (state.selection instanceof NodeSelection) {
    const i = indexAt(state.doc, from + 1);
    return [i, i];
  }
  return [indexAt(state.doc, from), indexAt(state.doc, to)];
}

export function findBlockById(doc: PMNode, id: string): { node: PMNode; pos: number; index: number } | null {
  let found: { node: PMNode; pos: number; index: number } | null = null;
  doc.forEach((node, pos, index) => {
    if (!found && index > 0 && node.attrs.id === id) found = { node, pos, index };
  });
  return found;
}

// ---------------------------------------------------------------------------
// Making blocks
// ---------------------------------------------------------------------------

export function makeBlock(type: BlockType, depth: number, data?: JsonObject, content?: PMNode[] | PMNode | null): PMNode {
  const nodeType = schema.nodes[type];
  return nodeType.create({ id: newId(), depth, data: data ?? defaultData(type) }, content ?? null);
}

// ---------------------------------------------------------------------------
// Moving whole subtrees
// ---------------------------------------------------------------------------

/**
 * Move blocks [from, to) so that they end up before the block now at index
 * `target` (target may equal childCount = the end), shifting every moved
 * block's depth by `depthDelta`. Keeps the caret where it was in the moved text.
 */
export function moveBlocks(state: EditorState, from: number, to: number, target: number, depthDelta: number): Transaction {
  const { doc } = state;
  const tr = state.tr;
  const start = posOfIndex(doc, from);
  const end = posOfIndex(doc, to);
  const moved: PMNode[] = [];
  for (let i = from; i < to; i++) {
    const n = doc.child(i);
    moved.push(depthDelta ? n.type.create({ ...n.attrs, depth: Math.max(0, n.attrs.depth + depthDelta) }, n.content, n.marks) : n);
  }
  const sel = state.selection;
  const selInside = sel.from >= start && sel.to <= end;
  const insertAt = posOfIndex(doc, target);
  tr.delete(start, end);
  const mapped = tr.mapping.map(insertAt, insertAt >= end ? 1 : -1);
  tr.insert(mapped, moved);
  if (selInside) {
    const shift = mapped - start;
    if (sel instanceof NodeSelection) tr.setSelection(NodeSelection.create(tr.doc, sel.from + shift));
    else tr.setSelection(TextSelection.create(tr.doc, sel.anchor + shift, sel.head + shift));
  }
  return tr.scrollIntoView();
}

/** ⌘⇧↑: swap the block (with its subtree) with the sibling above; at the top of a parent, move out of it. */
export const moveBlockUp: Command = (state, dispatch) => {
  const [first, last] = selectedRange(state);
  if (first < 1) return false;
  const end = subtreeEnd(state.doc, last);
  const d = depthAt(state.doc, first);
  // Walk up to the previous block at the same or a lower depth.
  let k = first - 1;
  while (k >= 1 && depthAt(state.doc, k) > d) k--;
  if (k < 1) return false;
  if (dispatch) {
    if (depthAt(state.doc, k) === d) dispatch(moveBlocks(state, first, end, k, 0));
    else dispatch(moveBlocks(state, first, end, k, -1)); // k is the parent: become its previous sibling
  }
  return true;
};

/** ⌘⇧↓: swap with the sibling below; at the end of a parent, move out after it. */
export const moveBlockDown: Command = (state, dispatch) => {
  const [first, last] = selectedRange(state);
  if (first < 1) return false;
  const end = subtreeEnd(state.doc, last);
  const d = depthAt(state.doc, first);
  if (end < state.doc.childCount && depthAt(state.doc, end) === d) {
    if (dispatch) dispatch(moveBlocks(state, first, end, subtreeEnd(state.doc, end), 0));
    return true;
  }
  if (d > 0) {
    // No next sibling: step out to become the parent's next sibling.
    if (dispatch) dispatch(moveBlocks(state, first, end, end, -1));
    return true;
  }
  return false;
};

// ---------------------------------------------------------------------------
// Nesting
// ---------------------------------------------------------------------------

function shiftDepths(tr: Transaction, from: number, to: number, delta: number): void {
  for (let i = from; i < to; i++) {
    const pos = posOfIndex(tr.doc, i);
    const n = tr.doc.child(i);
    tr.setNodeMarkup(pos, undefined, { ...n.attrs, depth: Math.max(0, n.attrs.depth + delta) });
  }
}

/** Could the selected blocks be nested one level deeper? */
export function canIndent(state: EditorState): boolean {
  const [first] = selectedRange(state);
  if (first < 2) return false; // the first block has nothing to nest under
  const d = depthAt(state.doc, first);
  // The new parent would be the nearest block above at the same depth.
  let k = first - 1;
  while (k >= 1 && depthAt(state.doc, k) > d) k--;
  if (k < 1 || depthAt(state.doc, k) !== d) return false;
  return NESTABLE.includes(state.doc.child(k).type.name as BlockType);
}

/** Tab: nest the selected blocks (and their subtrees) one level deeper. */
export const indent: Command = (state, dispatch) => {
  if (!canIndent(state)) return false;
  if (dispatch) {
    const [first, last] = selectedRange(state);
    const tr = state.tr;
    shiftDepths(tr, first, subtreeEnd(state.doc, last), 1);
    dispatch(tr.scrollIntoView());
  }
  return true;
};

/** ⇧Tab: un-nest. Later siblings become children of the block, as in Notion. */
export const outdent: Command = (state, dispatch) => {
  const [first, last] = selectedRange(state);
  if (first < 1 || depthAt(state.doc, first) === 0) return false;
  if (dispatch) {
    const tr = state.tr;
    shiftDepths(tr, first, subtreeEnd(state.doc, last), -1);
    dispatch(tr.scrollIntoView());
  }
  return true;
};

// ---------------------------------------------------------------------------
// Changing a block's type
// ---------------------------------------------------------------------------

/**
 * Turn the block under the caret into `type`, as part of transaction `tr`.
 * Text and code types convert in place (same id, so it stays the same row;
 * marks are dropped when going to code). Atom types (divider, image…)
 * replace an empty block, or are inserted after a block that has text; the
 * caret then goes to a fresh paragraph after the atom.
 */
export function turnIntoTr(tr: Transaction, type: BlockType, data?: JsonObject): boolean {
  const index = indexAt(tr.doc, tr.selection.from);
  if (index < 1) return false;
  const pos = posOfIndex(tr.doc, index);
  const node = tr.doc.child(index);
  const newData = data ?? defaultData(type);
  if (isAtomBlockType(type)) {
    const empty = node.isTextblock && node.content.size === 0;
    const atom = schema.nodes[type].create({ id: empty ? node.attrs.id : newId(), depth: node.attrs.depth, data: newData });
    const after = makeBlock("paragraph", node.attrs.depth);
    const at = empty ? pos : pos + node.nodeSize;
    if (empty) tr.replaceWith(pos, pos + node.nodeSize, [atom, after]);
    else tr.insert(at, [atom, after]);
    tr.setSelection(TextSelection.create(tr.doc, at + atom.nodeSize + 1));
    tr.scrollIntoView();
    return true;
  }
  if (node.isAtom) return false;
  const extra: Record<string, unknown> = {};
  if (type === "toggle") extra.open = true;
  if (type === "mermaid") extra.showSource = true;
  tr.setBlockType(pos + 1, pos + node.nodeSize - 1, schema.nodes[type], {
    id: node.attrs.id,
    depth: node.attrs.depth,
    data: newData,
    ada: node.attrs.ada,
    conflictOf: node.attrs.conflictOf,
    ...extra,
  });
  tr.scrollIntoView();
  return true;
}

/** Command form of turnIntoTr. */
export function turnInto(type: BlockType, data?: JsonObject): Command {
  return (state, dispatch) => {
    const index = indexAt(state.doc, state.selection.from);
    if (index < 1 || (state.doc.child(index).isAtom && !isAtomBlockType(type))) return false;
    if (!dispatch) return true;
    const tr = state.tr;
    if (!turnIntoTr(tr, type, data)) return false;
    dispatch(tr);
    return true;
  };
}

/** Flip a to-do's checkbox (by block position). */
export function toggleTodoAt(pos: number): Command {
  return (state, dispatch) => {
    const node = state.doc.nodeAt(pos);
    if (!node || node.type.name !== "to_do") return false;
    if (dispatch) {
      dispatch(
        state.tr.setNodeMarkup(pos, undefined, {
          ...node.attrs,
          data: { ...node.attrs.data, checked: !node.attrs.data.checked },
        }),
      );
    }
    return true;
  };
}

/** Replace a block's `data` (attrs row field) — used by node views (language picker, caption…). */
export function setBlockData(pos: number, patch: JsonObject, extraAttrs: JsonObject = {}): Command {
  return (state, dispatch) => {
    const node = state.doc.nodeAt(pos);
    if (!node) return false;
    if (dispatch) {
      dispatch(state.tr.setNodeMarkup(pos, undefined, { ...node.attrs, ...extraAttrs, data: { ...node.attrs.data, ...patch } }));
    }
    return true;
  };
}

// ---------------------------------------------------------------------------
// Conflict copies (spec §9 rule 6, issue #32)
// ---------------------------------------------------------------------------

export type ConflictChoice = "this" | "that" | "both";

/**
 * Settle a conflict copy. The server made the copy (`conflict_of` = the
 * original's id) when two devices edited the same words; the copy holds the
 * text the server had, the original holds the text that arrived last.
 *   "this" — keep the copy's text: it replaces the original's text (so the
 *            original keeps its id, place and children) and the copy goes;
 *   "that" — keep the original: the copy goes;
 *   "both" — keep both as ordinary blocks: the copy loses its marker.
 * Nothing special is sent: the usual diff turns this into a block delete and a
 * text / `conflict_of` change, which sync like any other edit.
 */
export function resolveConflict(copyId: string, choice: ConflictChoice): Command {
  return (state, dispatch) => {
    const copy = findBlockById(state.doc, copyId);
    if (!copy || !copy.node.attrs.conflictOf) return false;
    if (!dispatch) return true;
    const tr = state.tr;
    const original = findBlockById(state.doc, copy.node.attrs.conflictOf);
    if (choice === "both" || (choice === "this" && !original)) {
      // (An original that is already gone: keeping "this" just keeps the copy.)
      tr.setNodeMarkup(copy.pos, undefined, { ...copy.node.attrs, conflictOf: null });
    } else if (choice === "that") {
      tr.delete(copy.pos, copy.pos + copy.node.nodeSize);
    } else if (original) {
      tr.delete(copy.pos, copy.pos + copy.node.nodeSize);
      const pos = tr.mapping.map(original.pos);
      const node = tr.doc.nodeAt(pos)!;
      if (node.isTextblock && copy.node.isTextblock) tr.replaceWith(pos + 1, pos + node.nodeSize - 1, copy.node.content);
      else tr.setNodeMarkup(pos, undefined, { ...node.attrs, data: copy.node.attrs.data });
    }
    dispatch(tr.scrollIntoView());
    return true;
  };
}

// ---------------------------------------------------------------------------
// Enter and Backspace
// ---------------------------------------------------------------------------

const CONTINUING: BlockType[] = ["bulleted_list_item", "numbered_list_item", "to_do"];

/** Enter in the title: go to (or make) the first block. */
const enterInTitle: Command = (state, dispatch) => {
  const { $from } = state.selection;
  if ($from.parent.type !== schema.nodes.title) return false;
  if (dispatch) {
    const tr = state.tr;
    const titleEnd = state.doc.child(0).nodeSize;
    const first = state.doc.child(1);
    if (!(first && first.isTextblock && first.content.size === 0)) tr.insert(titleEnd, makeBlock("paragraph", 0));
    tr.setSelection(TextSelection.create(tr.doc, titleEnd + 1));
    dispatch(tr.scrollIntoView());
  }
  return true;
};

/**
 * Enter in a block:
 * - empty list item / to-do / toggle / quote / callout: un-nest it, or at the
 *   top level turn it into a paragraph (the usual way out of a list);
 * - caret at the start of a non-empty block: a new empty block goes ABOVE, so
 *   the text keeps its row id (better for sync than moving the text to a new row);
 * - otherwise split: the new block continues lists and to-dos, and becomes
 *   the first child when the block is an open toggle or already has children.
 */
export const splitBlockSmart: Command = (state, dispatch) => {
  const { $from, $to, empty } = state.selection;
  if (!($from.parent.isTextblock && $from.sameParent($to))) return false;
  const block = $from.parent;
  const type = block.type.name as BlockType;
  if (!isTextBlockType(type)) return false;
  const index = $from.index(0);
  const pos = posOfIndex(state.doc, index);
  const depth = block.attrs.depth as number;

  if (block.content.size === 0 && type !== "paragraph") {
    if (depth > 0) return outdent(state, dispatch);
    return turnInto("paragraph")(state, dispatch);
  }
  if (empty && $from.parentOffset === 0 && block.content.size > 0) {
    if (dispatch) {
      const newType: BlockType = CONTINUING.includes(type) ? type : "paragraph";
      const tr = state.tr.insert(pos, makeBlock(newType, depth));
      tr.setSelection(TextSelection.create(tr.doc, tr.mapping.map($from.pos)));
      dispatch(tr.scrollIntoView());
    }
    return true;
  }
  if (!dispatch) return true;
  const hasChildren = depthAt(state.doc, index + 1) > depth;
  const intoChild = hasChildren || (type === "toggle" && block.attrs.open);
  const newType: BlockType = CONTINUING.includes(type) && !(type === "toggle") ? type : "paragraph";
  const tr = state.tr;
  if (!empty) tr.deleteSelection();
  const at = tr.selection.from;
  tr.split(at, 1, [
    {
      type: schema.nodes[newType],
      attrs: { id: newId(), depth: intoChild ? depth + 1 : depth, data: defaultData(newType) },
    },
  ]);
  dispatch(tr.scrollIntoView());
  return true;
};

/** Mod-Enter in a code block: leave it, with a new paragraph below. */
export const exitCode: Command = (state, dispatch) => {
  const { $from } = state.selection;
  if (!isCodeBlockType($from.parent.type.name) || $from.parent.type.name === "mermaid") return false;
  if (dispatch) {
    const index = $from.index(0);
    const end = posOfIndex(state.doc, index) + $from.parent.nodeSize;
    const tr = state.tr.insert(end, makeBlock("paragraph", $from.parent.attrs.depth));
    tr.setSelection(TextSelection.create(tr.doc, end + 1));
    dispatch(tr.scrollIntoView());
  }
  return true;
};

/** Enter in code: a newline (ProseMirror's newlineInCode, limited to our code types). */
export const newlineInCodeBlock: Command = (state, dispatch) => {
  const { $head, $anchor } = state.selection;
  if (!$head.parent.type.spec.code || !$head.sameParent($anchor)) return false;
  if (dispatch) dispatch(state.tr.insertText("\n").scrollIntoView());
  return true;
};

/**
 * Backspace at the very start of a block:
 * - a non-paragraph text block becomes a paragraph (keeps its text and id);
 * - a nested paragraph un-nests;
 * - the first block, if empty and not alone, is removed and the caret goes to the title;
 * - otherwise ProseMirror's own joinBackward merges it into the block above.
 */
export const backspaceAtStart: Command = (state, dispatch) => {
  const { $from, empty } = state.selection;
  if (!empty || $from.parentOffset !== 0) return false;
  const block = $from.parent;
  if (block.type === schema.nodes.title) return true; // nothing above the title
  const type = block.type.name;
  const index = $from.index(0);
  if ((isTextBlockType(type) && type !== "paragraph") || (isCodeBlockType(type) && block.content.size === 0)) {
    return turnInto("paragraph")(state, dispatch);
  }
  if (block.attrs.depth > 0) return outdent(state, dispatch);
  if (index === 1) {
    if (block.content.size === 0 && state.doc.childCount > 2) {
      if (dispatch) {
        const pos = posOfIndex(state.doc, 1);
        const tr = state.tr.delete(pos, pos + block.nodeSize);
        tr.setSelection(TextSelection.create(tr.doc, pos - 1));
        dispatch(tr);
      }
    }
    return true; // never merge a block into the title
  }
  return false;
};

/** Esc: select the whole block under the caret (the "block mode" of the concept). */
export const selectBlock: Command = (state, dispatch) => {
  if (state.selection instanceof NodeSelection) return false;
  const index = indexAt(state.doc, state.selection.from);
  if (index < 1) return false;
  if (dispatch) dispatch(state.tr.setSelection(NodeSelection.create(state.doc, posOfIndex(state.doc, index))));
  return true;
};

/** j / k with a block selected: select the next / previous block. */
export function selectSibling(dir: 1 | -1): Command {
  return (state, dispatch) => {
    if (!(state.selection instanceof NodeSelection) || state.selection.$from.depth !== 0) return false;
    const index = indexAt(state.doc, state.selection.from + 1) + dir;
    if (index < 1 || index >= state.doc.childCount) return true;
    if (dispatch) dispatch(state.tr.setSelection(NodeSelection.create(state.doc, posOfIndex(state.doc, index))).scrollIntoView());
    return true;
  };
}

/** Enter with a block selected: back into its text, at the end. */
export const enterSelectedBlock: Command = (state, dispatch) => {
  const sel = state.selection;
  if (!(sel instanceof NodeSelection) || !sel.node.isTextblock) return false;
  if (dispatch) dispatch(state.tr.setSelection(TextSelection.create(state.doc, sel.from + sel.node.nodeSize - 1)));
  return true;
};

export { enterInTitle };
