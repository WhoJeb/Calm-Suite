// @vitest-environment happy-dom
// The native-toolbar commands the Android app sends over the WebView bridge.
import { afterEach, describe, expect, it } from "vitest";
import { TextSelection } from "prosemirror-state";
import { createEditor } from "../src/editor";
import { runCommand, selectionInfo } from "../src/bridge-commands";
import type { BlockRow, EditorHandle, RowPatch } from "../src/types";

const PAGE = "11111111-1111-4111-8111-111111111111";
const A = "aaaaaaaa-0000-4000-8000-000000000001";
const B = "bbbbbbbb-0000-4000-8000-000000000002";
const C = "cccccccc-0000-4000-8000-000000000003";

function row(id: string, position: string, t: string, type: BlockRow["type"] = "bulleted_list_item"): BlockRow {
  return { id, page_id: PAGE, parent_block_id: null, position, type, text: [{ t, m: {} }], attrs: {}, ada_unreviewed: false, conflict_of: null };
}

let current: EditorHandle | null = null;
afterEach(() => {
  current?.destroy();
  current = null;
});

function mount() {
  const patches: RowPatch[] = [];
  const el = document.createElement("div");
  document.body.append(el);
  const editor = createEditor(el, {
    page: { id: PAGE, title: "Page" },
    blocks: [row(A, "a0", "One"), row(B, "a1", "Two"), row(C, "a2", "Three", "paragraph")],
    theme: "light",
    host: {
      onMutations: (m) => patches.push(...m),
      uploadFile: async () => ({ sha256: "0".repeat(64) }),
      assetUrl: (s) => `/assets/${s}`,
      searchPages: async () => [],
      openPage: () => undefined,
      fetchBookmark: async () => null,
    },
    flushDelayMs: 10,
  });
  current = editor;
  return { editor, patches };
}

function caretIn(editor: EditorHandle, id: string) {
  const { view } = editor;
  view.state.doc.forEach((node, pos) => {
    if (node.attrs.id === id) view.dispatch(view.state.tr.setSelection(TextSelection.create(view.state.doc, pos + 1)));
  });
}

describe("native toolbar commands", () => {
  it("reports the caret's block and what can be done", () => {
    const { editor } = mount();
    caretIn(editor, A);
    expect(selectionInfo(editor.view)).toEqual({
      blockId: A, blockType: "bulleted_list_item", canIndent: false, canOutdent: false, canMoveUp: false, canMoveDown: true, marks: [],
    });
    caretIn(editor, B);
    expect(selectionInfo(editor.view).canIndent).toBe(true);
  });

  it("indent nests under the block above; outdent undoes it", () => {
    const { editor, patches } = mount();
    caretIn(editor, B);
    expect(runCommand(editor.view, { name: "indent" })).toBe(true);
    editor.flush();
    expect(patches.find((p) => p.row_id === B)?.fields.parent_block_id).toBe(A);
    expect(selectionInfo(editor.view).canOutdent).toBe(true);
    expect(runCommand(editor.view, { name: "outdent" })).toBe(true);
    editor.flush();
    expect(patches.filter((p) => p.row_id === B).at(-1)?.fields.parent_block_id).toBe(null);
  });

  it("turnInto changes the type in place (same row) and move swaps order", () => {
    const { editor, patches } = mount();
    caretIn(editor, C);
    expect(runCommand(editor.view, { name: "turnInto", blockType: "to_do" })).toBe(true);
    expect(selectionInfo(editor.view).blockType).toBe("to_do");
    expect(runCommand(editor.view, { name: "moveUp" })).toBe(true);
    editor.flush();
    const c = patches.filter((p) => p.row_id === C);
    expect(c.some((p) => p.fields.type === "to_do")).toBe(true);
    expect(c.some((p) => typeof p.fields.position === "string" && (p.fields.position as string) < "a1")).toBe(true);
  });

  it("turnInto an image inserts the picture block with the given attrs", () => {
    const { editor, patches } = mount();
    caretIn(editor, C);
    const sha = "f".repeat(64);
    runCommand(editor.view, { name: "turnInto", blockType: "image", data: { asset: sha, caption: [], width: null } });
    editor.flush();
    const img = patches.find((p) => p.fields.type === "image");
    expect(img?.fields.attrs).toEqual({ asset: sha, caption: [], width: null });
  });

  it("toggleMark bolds the selection and reports it; insertText types at the caret", () => {
    const { editor, patches } = mount();
    const { view } = editor;
    view.state.doc.forEach((node, pos) => {
      if (node.attrs.id === C) view.dispatch(view.state.tr.setSelection(TextSelection.create(view.state.doc, pos + 1, pos + 6)));
    });
    expect(runCommand(view, { name: "toggleMark", mark: "b" })).toBe(true);
    expect(selectionInfo(view).marks).toEqual(["b"]);
    caretIn(editor, A);
    expect(runCommand(view, { name: "insertText", text: "!" })).toBe(true);
    editor.flush();
    const c = patches.filter((p) => p.row_id === C).at(-1);
    expect(JSON.stringify(c?.fields.text)).toContain('"b":true');
    expect(patches.some((p) => p.row_id === A && JSON.stringify(p.fields.text).includes("!One"))).toBe(true);
  });

  it("the title has no block commands", () => {
    const { editor } = mount();
    const { view } = editor;
    view.dispatch(view.state.tr.setSelection(TextSelection.create(view.state.doc, 1)));
    expect(selectionInfo(view)).toMatchObject({ blockId: null, blockType: "title", canIndent: false, canMoveUp: false });
  });
});
