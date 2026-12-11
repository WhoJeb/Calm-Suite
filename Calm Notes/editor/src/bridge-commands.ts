// Block commands for a NATIVE toolbar (the Android app's row above the keyboard).
//
// On the Mac the person reaches these through keys (Tab, ⌘⇧↑ …) and the slash
// menu. On a phone there are no such keys, so the Android app draws its own
// toolbar (spec ui-concepts, "Mobile": type, indent, outdent, move up/down,
// more) and sends the editor a `command` message over the WebView bridge. The
// editor answers with `selection` messages, so the toolbar can show which type
// the caret's block has and grey out what can't be done.
//
// Kept apart from webview.ts so it can be unit-tested in a fake DOM.

import { redo, undo } from "prosemirror-history";
import type { EditorView } from "prosemirror-view";
import { canIndent, indexAt, indent, moveBlockDown, moveBlockUp, outdent, turnInto } from "./commands";
import type { BlockType, JsonObject } from "./types";

/** Kotlin → editor: `{"type":"command", "name", "blockType"?, "data"?}`. */
export interface CommandMessage {
  name: "turnInto" | "indent" | "outdent" | "moveUp" | "moveDown" | "undo" | "redo";
  /** For turnInto: the §5 block type. */
  blockType?: BlockType;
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
  };
}
