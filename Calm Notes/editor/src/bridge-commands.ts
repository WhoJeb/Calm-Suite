// Block commands for a NATIVE toolbar (the Android app's row above the keyboard).
//
// On the Mac the person reaches these through keys (Tab, ⌘⇧↑ …) and the slash
// menu. On a phone there are no such keys, so the Android app draws its own
// toolbar (spec ui-concepts, "Mobile": type, indent, outdent, move up/down,
// bold / italic, "@" and "/", more) and sends the editor a `command` message
// over the WebView bridge. The
// editor answers with `selection` messages, so the toolbar can show which type
// the caret's block has and grey out what can't be done.
//
// Kept apart from webview.ts so it can be unit-tested in a fake DOM.

import { redo, undo } from "prosemirror-history";
import type { EditorView } from "prosemirror-view";
import { canIndent, indexAt, indent, moveBlockDown, moveBlockUp, outdent, turnInto } from "./commands";
import { schema } from "./schema";
import { markActive, markCommand } from "./toolbar";
import type { BlockType, JsonObject } from "./types";

/** The inline marks a toolbar may toggle (spec §5 mark keys). */
const TOGGLABLE = ["b", "i", "u", "s", "c"] as const;
type MarkKey = (typeof TOGGLABLE)[number];

/** Kotlin → editor: `{"type":"command", "name", "blockType"?, "data"?}`. */
export interface CommandMessage {
  name: "turnInto" | "indent" | "outdent" | "moveUp" | "moveDown" | "undo" | "redo" | "toggleMark" | "insertText";
  /** For turnInto: the §5 block type. */
  blockType?: BlockType;
  /** For toggleMark: "b" bold, "i" italic, "u" underline, "s" strike, "c" code. */
  mark?: MarkKey;
  /** For insertText: what to type at the caret, as if typed ("@" opens the page menu, "/" the block menu). */
  text?: string;
  /** For turnInto: the new block's attrs (e.g. an image's `{asset, caption, width}`). */
  data?: JsonObject;
}

/** Editor → Kotlin: where the caret is and what the toolbar may offer. */
export interface SelectionInfo {
  /** The caret's block id, or null in the title (or with no focus). */
  blockId: string | null;
  /** Its §5 type, or "title". */
  blockType: string;
  canIndent: boolean;
  canOutdent: boolean;
  canMoveUp: boolean;
  canMoveDown: boolean;
  /** The marks on at the caret (or the selection's start), e.g. ["b"]. */
  marks: string[];
}

/** Run one toolbar command; true if it changed something. */
export function runCommand(view: EditorView, msg: CommandMessage): boolean {
  const { state, dispatch } = view;
  let done = false;
  switch (msg.name) {
    case "turnInto":
      done = !!msg.blockType && turnInto(msg.blockType, msg.data)(state, dispatch);
      break;
    case "indent":
      done = indent(state, dispatch);
      break;
    case "outdent":
      done = outdent(state, dispatch);
      break;
    case "moveUp":
      done = moveBlockUp(state, dispatch);
      break;
    case "moveDown":
      done = moveBlockDown(state, dispatch);
      break;
    case "undo":
      done = undo(state, dispatch);
      break;
    case "redo":
      done = redo(state, dispatch);
      break;
    case "toggleMark": {
      const type = msg.mark && TOGGLABLE.includes(msg.mark) ? schema.marks[msg.mark] : undefined;
      done = !!type && markCommand(type)(state, dispatch);
      break;
    }
    case "insertText": {
      const text = msg.text ?? "";
      if (!text) break;
      const { from, to } = state.selection;
      // Through handleTextInput, as real typing goes, so "@" and "/" open their menus.
      const handled = view.someProp("handleTextInput", (f) => f(view, from, to, text, () => view.state.tr.insertText(text, from, to)));
      if (!handled) dispatch(state.tr.insertText(text, from, to));
      done = true;
      break;
    }
  }
  // Tapping a native button takes focus from the WebView; give it back so the
  // keyboard stays up and typing goes on in the same block.
  if (!view.hasFocus()) view.focus();
  return done;
}

/** What the toolbar shows for the current selection. */
export function selectionInfo(view: EditorView): SelectionInfo {
  const { state } = view;
  const index = indexAt(state.doc, state.selection.from);
  const node = state.doc.child(index);
  const inTitle = index === 0;
  return {
    blockId: inTitle ? null : (node.attrs.id as string),
    blockType: inTitle ? "title" : node.type.name,
    canIndent: !inTitle && canIndent(state),
    canOutdent: !inTitle && outdent(state),
    canMoveUp: !inTitle && moveBlockUp(state),
    canMoveDown: !inTitle && moveBlockDown(state),
    marks: TOGGLABLE.filter((k) => schema.marks[k] && markActive(state, schema.marks[k])),
  };
}
