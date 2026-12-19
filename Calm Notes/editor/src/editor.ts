// createEditor: the one function hosts call (spec §12).
//
// It wires everything together:
//   rows ──rowsToDoc──▶ ProseMirror document ──(user edits)──▶ RowTracker.diff ──▶ host.onMutations
//                         ▲
//   server rows ──applyRemote (never under the caret)──┘
//
// Edits are not sent per keystroke. Each local change (re)starts a short
// timer; when typing pauses (default 300 ms), on blur, or before remote rows
// are applied, we diff the document and send the patches. Typing a sentence
// therefore yields one patch for the block, holding its final text.

import "./editor.css";
import { titleAccessoryPlugin } from "./title-accessory";
import { baseKeymap, chainCommands, deleteSelection, joinBackward, selectNodeBackward, joinForward, selectNodeForward } from "prosemirror-commands";
import { history, redo, undo } from "prosemirror-history";
import { undoInputRule } from "prosemirror-inputrules";
import { keymap } from "prosemirror-keymap";
import type { Node as PMNode } from "prosemirror-model";
import { EditorState, NodeSelection, TextSelection, type Command, type Transaction } from "prosemirror-state";
import { EditorView } from "prosemirror-view";
import {
  backspaceAtStart,
  enterInTitle,
  enterSelectedBlock,
  exitCode,
  findBlockById,
  indent,
  indexAt,
  moveBlockDown,
  moveBlockUp,
  newlineInCodeBlock,
  outdent,
  posOfIndex,
  selectBlock,
  selectSibling,
  splitBlockSmart,
} from "./commands";
import { makeContext, type EditorContext } from "./context";
import { decorationsPlugin } from "./decorations";
import { installBlockDrag } from "./drag";
import { highlightPlugin } from "./highlight";
import { newId } from "./ids";
import { calmInputRules } from "./inputrules";
import { mentionPlugin } from "./mention";
import { blockNodes, inlineToRichText, RowTracker, rowsToDoc, stableStringify, type LocalBlockState } from "./model";
import { makeNodeViews } from "./nodeviews";
import { normalisePlugin, REMOTE } from "./normalise";
import { handleDrop, handlePaste } from "./paste";
import { schema } from "./schema";
import { slashPlugin } from "./slash";
import { markCommand, openLinkPrompt, toolbarPlugin } from "./toolbar";
import type { BlockRow, EditorHandle, EditorOptions, PageRow, Row, Theme } from "./types";

/** Shift-Enter: a line break inside the block (a "\n" in its text). */
const hardBreak: Command = (state, dispatch) => {
  const { $from } = state.selection;
  if ($from.parent.type.spec.code) return newlineInCodeBlock(state, dispatch);
  if (!$from.parent.isTextblock || $from.parent.type === schema.nodes.title) return false;
  if (dispatch) dispatch(state.tr.replaceSelectionWith(schema.nodes.hard_break.create()).scrollIntoView());
  return true;
};

/** Tab inside code inserts two spaces rather than nesting the block. */
const codeTab: Command = (state, dispatch) => {
  if (!state.selection.$from.parent.type.spec.code) return false;
  if (dispatch) dispatch(state.tr.insertText("  "));
  return true;
};

/** ⌘⏎ in a Mermaid block: show/hide its source (the preview stays). */
const toggleMermaidSource: Command = (state, dispatch) => {
  const index = indexAt(state.doc, state.selection.from);
  const node = state.doc.child(index);
  if (node.type.name !== "mermaid") return false;
  if (dispatch) {
    const pos = posOfIndex(state.doc, index);
    const tr = state.tr.setNodeMarkup(pos, undefined, { ...node.attrs, showSource: !node.attrs.showSource });
    // Don't leave the caret typing into hidden text.
    if (node.attrs.showSource) tr.setSelection(NodeSelection.create(tr.doc, pos));
    dispatch(tr);
  }
  return true;
};

const always: Command = () => true;

function calmKeymap() {
  return keymap({
    Enter: chainCommands(enterSelectedBlock, enterInTitle, newlineInCodeBlock, splitBlockSmart),
    "Shift-Enter": hardBreak,
    "Mod-Enter": chainCommands(toggleMermaidSource, exitCode),
    Backspace: chainCommands(undoInputRule, deleteSelection, backspaceAtStart, joinBackward, selectNodeBackward),
    Delete: chainCommands(deleteSelection, joinForward, selectNodeForward),
    Tab: chainCommands(codeTab, indent, always), // never let Tab move focus out of the editor
    "Shift-Tab": chainCommands(outdent, always),
    "Mod-Shift-ArrowUp": moveBlockUp,
    "Mod-Shift-ArrowDown": moveBlockDown,
    Escape: selectBlock,
    j: selectSibling(1),
    k: selectSibling(-1),
    // ⌘I and ⌘K are left to the app (inspector, command bar; spec §13), so
    // italic and link live on ⌘⇧I and ⌘⇧K instead.
    "Mod-b": markCommand(schema.marks.b),
    "Mod-Shift-i": markCommand(schema.marks.i),
    "Mod-Shift-k": openLinkPrompt,
    "Mod-u": markCommand(schema.marks.u),
    "Mod-e": markCommand(schema.marks.c),
    "Mod-Shift-x": markCommand(schema.marks.s),
    "Mod-z": undo,
    "Shift-Mod-z": redo,
    "Mod-y": redo,
  });
}

/** Mount an editor for one page into `el`. */
export function createEditor(el: HTMLElement, opts: EditorOptions): EditorHandle {
  const ctx: EditorContext = makeContext(opts.host, opts.theme);
  const tracker = new RowTracker(opts.page.id, opts.page, opts.blocks);
  const flushDelay = opts.flushDelayMs ?? 300;

  const wrapper = document.createElement("div");
  wrapper.className = `calm-editor calm-theme-${opts.theme}`;
  el.append(wrapper);

  const doc = rowsToDoc(opts.page.title, tracker.blockRows(), { resolveTitle: ctx.resolveTitle, makeId: newId });
  const state = EditorState.create({
    doc,
    plugins: [
      calmInputRules(),
      slashPlugin(),
      mentionPlugin(ctx),
      calmKeymap(),
      keymap(baseKeymap),
      history(),
      normalisePlugin(),
      decorationsPlugin(),
      highlightPlugin(),
      toolbarPlugin(),
      ...[titleAccessoryPlugin(opts.host)].filter((p) => p !== null),
    ],
  });

  // --- flushing local edits as patches
  let timer: ReturnType<typeof setTimeout> | null = null;
  let dirtySince = 0;
  let destroyed = false;
  const flush = () => {
    if (timer) clearTimeout(timer);
    timer = null;
    dirtySince = 0;
    if (destroyed) return;
    const patches = tracker.diff(view.state.doc);
    if (patches.length) opts.host.onMutations(patches);
  };
  const scheduleFlush = () => {
    const now = Date.now();
    if (!dirtySince) dirtySince = now;
    if (timer) clearTimeout(timer);
    // Debounce, but never hold edits back for more than 2 s of continuous typing.
    const wait = Math.max(0, Math.min(flushDelay, dirtySince + 2000 - now));
    timer = setTimeout(flush, wait);
  };

  // --- remote rows waiting for the caret to leave their block
  const deferred = new Map<string, { row: Row; textAtArrival: string }>();

  const caretBlockId = (): string | null => {
    if (!view.hasFocus()) return null;
    const index = indexAt(view.state.doc, view.state.selection.head);
    return index === 0 ? "__title__" : view.state.doc.child(index).attrs.id;
  };
  const blockFingerprint = (id: string): string => {
    if (id === "__title__") return view.state.doc.child(0).textContent;
    const found = findBlockById(view.state.doc, id);
    return found ? stableStringify([found.node.type.name, inlineToRichText(found.node), found.node.textContent]) : "";
  };

  const applyDeferred = () => {
    if (!deferred.size) return;
    const caret = caretBlockId();
    const ready: Row[] = [];
    for (const [id, entry] of [...deferred]) {
      if (id === caret) continue;
      deferred.delete(id);
      // If the person edited the block after this row arrived, their newer
      // text is on its way to the server; the server's answer will come back
      // through applyRemote, so this older row is dropped.
      if (blockFingerprint(id) === entry.textAtArrival) ready.push(entry.row);
    }
    if (ready.length) applyRemote(ready);
  };

  const view: EditorView = new EditorView(wrapper, {
    state,
    nodeViews: makeNodeViews(ctx),
    attributes: { class: "calm-doc", spellcheck: "true" },
    dispatchTransaction(tr: Transaction) {
      const before = view.state;
      const next = before.apply(tr);
      view.updateState(next);
      if (next.doc !== before.doc) {
        if (!tr.getMeta(REMOTE)) scheduleFlush();
        ctx.tocViews.forEach((v) => v.refresh());
      }
      if (deferred.size && !next.selection.eq(before.selection)) applyDeferred();
    },
    handlePaste: (v, event) => handlePaste(v, event as ClipboardEvent, ctx),
    handleDrop: (v, event) => handleDrop(v, event as DragEvent, ctx),
    handleClickOn(_v, _pos, node, _nodePos, event) {
      if (node.type === schema.nodes.mention) {
        event.preventDefault();
        opts.host.openPage(node.attrs.page_id);
        return true;
      }
      return false;
    },
    handleClick(v, pos, event) {
      // ⌘-click opens ordinary links (a plain click just places the caret).
      if (!(event.metaKey || event.ctrlKey)) return false;
      const link = v.state.doc.resolve(pos).marks().find((m) => m.type === schema.marks.link);
      if (link) window.open(link.attrs.href, "_blank", "noopener");
      return !!link;
    },
    handleDOMEvents: {
      blur: () => {
        flush();
        setTimeout(applyDeferred, 0);
        return false;
      },
    },
  });
  ctx.view = view;
  const removeDrag = installBlockDrag(view, wrapper);

  // --- applyRemote: server rows in, without disturbing the caret's block
  function applyRemote(rows: Row[]): void {
    if (destroyed) return;
    flush(); // send our own pending edits first, so the snapshot equals the document
    const caret = caretBlockId();
    const skip = new Set<string>();
    for (const row of rows) {
      const id = (row as BlockRow | PageRow).id === tracker.pageId && !("type" in row) ? "__title__" : row.id;
      if (caret && id === caret) {
        skip.add(row.id);
        deferred.set(id, { row, textAtArrival: blockFingerprint(id) });
      }
    }
    const { changed, title } = tracker.mergeRemote(rows, skip);
    if (!changed.size && !title) return;

    // Rebuild the list of block nodes from the snapshot, keeping editor-only
    // state (toggle open, Mermaid source shown) and the caret's node as is.
    const { doc } = view.state;
    const local = new Map<string, LocalBlockState>();
    const keep = new Map<string, PMNode>();
    doc.forEach((node, _pos, index) => {
      if (index === 0) return;
      local.set(node.attrs.id, { open: node.attrs.open, showSource: node.attrs.showSource });
      if (!changed.has(node.attrs.id)) keep.set(node.attrs.id, node); // unchanged: reuse the very same node
    });
    let nodes = blockNodes(tracker.blockRows(), { resolveTitle: ctx.resolveTitle, local, keep });
    if (!nodes.length) nodes = [schema.nodes.paragraph.create({ id: newId(), depth: 0, data: {} })];
    const titleNode = title && caret !== "__title__" ? schema.nodes.title.create(null, tracker.pageTitle ? schema.text(tracker.pageTitle) : null) : doc.child(0);
    const next = [titleNode, ...nodes];

    // Replace only the stretch that differs, so the selection maps cleanly.
    let start = 0;
    while (start < next.length && start < doc.childCount && next[start] === doc.child(start)) start++;
    let endOld = doc.childCount;
    let endNew = next.length;
    while (endOld > start && endNew > start && next[endNew - 1] === doc.child(endOld - 1)) {
      endOld--;
      endNew--;
    }
    if (start === endOld && start === endNew) return;
    const tr = view.state.tr.replaceWith(posOfIndex(doc, start), posOfIndex(doc, endOld), next.slice(start, endNew));
    tr.setMeta(REMOTE, true).setMeta("addToHistory", false);
    view.dispatch(tr); // marked REMOTE: no flush, and the tracker already holds these rows
  }

  const handle: EditorHandle = {
    applyRemote,
    setTheme(t: Theme) {
      ctx.theme = t;
      wrapper.classList.remove("calm-theme-light", "calm-theme-dark");
      wrapper.classList.add(`calm-theme-${t}`);
      ctx.themeViews.forEach((v) => v.refresh());
    },
    focusBlock(id: string) {
      const found = findBlockById(view.state.doc, id);
      if (!found) return;
      const sel = found.node.isTextblock
        ? TextSelection.create(view.state.doc, found.pos + found.node.nodeSize - 1)
        : NodeSelection.create(view.state.doc, found.pos);
      view.dispatch(view.state.tr.setSelection(sel).scrollIntoView());
      view.focus();
    },
    flush,
    view,
    destroy() {
      if (destroyed) return;
      flush();
      destroyed = true;
      removeDrag();
      view.destroy();
      wrapper.remove();
    },
  };
  return handle;
}

/** For tests and debugging: the EditorView behind a mounted editor element. */
export type { EditorView };
