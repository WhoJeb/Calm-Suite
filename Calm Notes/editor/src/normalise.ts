// A plugin that keeps the document valid after every change.
//
// ProseMirror lets plugins look at a finished transaction and append a fix-up
// transaction ("appendTransaction"). We use that for three rules that would
// otherwise need care in every single command:
//
// 1. Every block has a unique id. Splitting a block with Enter copies its
//    attributes, id included, and pasting copies whole blocks; the later
//    duplicate gets a fresh id (= a new row), the first keeps the old one.
// 2. Depth never jumps: block i's depth is at most block i-1's depth + 1
//    (and the first block is at 0), so every block has a parent row.
// 3. When a person edits a block Ada wrote, its `a` badge (ada_unreviewed)
//    goes away (spec §2). Changes that came from the server don't count.

import type { Node as PMNode } from "prosemirror-model";
import { Plugin, PluginKey, type Transaction } from "prosemirror-state";
import { newId } from "./ids";

/** Transactions carrying this meta came from applyRemote, not from the user. */
export const REMOTE = "calm-remote";

export const normaliseKey = new PluginKey("calm-normalise");

function sameIgnoringAda(a: PMNode, b: PMNode): boolean {
  if (a.type !== b.type || !a.content.eq(b.content)) return false;
  const { ada: _a, ...restA } = a.attrs;
  const { ada: _b, ...restB } = b.attrs;
  return JSON.stringify(restA) === JSON.stringify(restB);
}

export function normalisePlugin(): Plugin {
  return new Plugin({
    key: normaliseKey,
    appendTransaction(transactions, oldState, newState) {
      if (!transactions.some((t) => t.docChanged)) return null;
      const remote = transactions.every((t) => t.getMeta(REMOTE));
      const oldById = new Map<string, PMNode>();
      if (!remote) oldState.doc.forEach((n, _o, i) => i > 0 && oldById.set(n.attrs.id, n));

      let tr: Transaction | null = null;
      const seen = new Set<string>();
      let prevDepth = -1;
      newState.doc.forEach((node, offset, index) => {
        if (index === 0) return; // title
        const attrs = { ...node.attrs };
        let changed = false;
        if (!attrs.id || seen.has(attrs.id)) {
          attrs.id = newId();
          attrs.ada = false; // a new row is the person's own
          attrs.conflictOf = null;
          changed = true;
        }
        seen.add(attrs.id);
        const maxDepth = prevDepth + 1;
        if (attrs.depth > maxDepth || attrs.depth < 0) {
          attrs.depth = Math.max(0, Math.min(attrs.depth, maxDepth));
          changed = true;
        }
        if (!remote && attrs.ada) {
          const old = oldById.get(attrs.id);
          if (!old || !sameIgnoringAda(old, node)) {
            attrs.ada = false;
            changed = true;
          }
        }
        prevDepth = attrs.depth;
        if (changed) {
          tr = tr ?? newState.tr;
          tr.setNodeMarkup(offset, undefined, attrs);
        }
      });
      if (tr) (tr as Transaction).setMeta("addToHistory", transactions.every((t) => t.getMeta("addToHistory") !== false));
      if (tr && remote) (tr as Transaction).setMeta(REMOTE, true);
      return tr;
    },
  });
}
