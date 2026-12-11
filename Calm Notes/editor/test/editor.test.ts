// @vitest-environment happy-dom
// createEditor in a fake DOM: coalesced patches, applyRemote and the caret rule.
import { afterEach, describe, expect, it, vi } from "vitest";
import { TextSelection } from "prosemirror-state";
import { createEditor } from "../src/editor";
import type { BlockRow, EditorHandle, EditorHost, RowPatch } from "../src/types";

const PAGE = "11111111-1111-4111-8111-111111111111";
const A = "aaaaaaaa-0000-4000-8000-000000000001";
const B = "bbbbbbbb-0000-4000-8000-000000000002";

function block(id: string, position: string, t: string): BlockRow {
  return { id, page_id: PAGE, parent_block_id: null, position, type: "paragraph", text: [{ t, m: {} }], attrs: {}, ada_unreviewed: false, conflict_of: null };
}

function mount(blocks: BlockRow[] = [block(A, "a0", "Alpha"), block(B, "a1", "Beta")]) {
  const patches: RowPatch[][] = [];
  const host: EditorHost = {
    onMutations: (m) => patches.push(m),
    uploadFile: async () => ({ sha256: "0".repeat(64) }),
    assetUrl: (s) => `/assets/${s}`,
    searchPages: async () => [],
    openPage: () => undefined,
    fetchBookmark: async () => null,
  };
  const el = document.createElement("div");
  document.body.append(el);
  const editor = createEditor(el, { page: { id: PAGE, title: "Page" }, blocks, theme: "light", host, flushDelayMs: 50 });
  return { editor, patches, el };
}

function caretAtEnd(editor: EditorHandle, id: string) {
  const { view } = editor;
  view.state.doc.forEach((node, pos) => {
    if (node.attrs.id === id) view.dispatch(view.state.tr.setSelection(TextSelection.create(view.state.doc, pos + node.nodeSize - 1)));
  });
}

let current: EditorHandle | null = null;
afterEach(() => {
  current?.destroy();
  current = null;
  vi.useRealTimers();
});

describe("createEditor", () => {
  it("renders the gutter marks and the title", () => {
    const { editor, el } = mount();
    current = editor;
    expect(el.querySelector(".calm-title")?.textContent).toBe("Page");
    expect([...el.querySelectorAll(".calm-block .calm-mark")].map((e) => e.textContent)).toEqual(["¶", "¶"]);
  });

  it("typing a word emits ONE patch for the block after the pause", () => {
    vi.useFakeTimers();
    const { editor, patches } = mount();
    current = editor;
    caretAtEnd(editor, A);
    for (const ch of " and more") editor.view.dispatch(editor.view.state.tr.insertText(ch));
    expect(patches).toHaveLength(0); // still typing
    vi.advanceTimersByTime(60);
    expect(patches).toEqual([[{ table: "blocks", row_id: A, op: "upsert", fields: { text: [{ t: "Alpha and more", m: {} }] } }]]);
  });

  it("applyRemote replaces other blocks but defers the block with the caret", () => {
    const { editor, patches } = mount();
    current = editor;
    editor.view.focus();
    caretAtEnd(editor, A);
    vi.spyOn(editor.view, "hasFocus").mockReturnValue(true);
    editor.applyRemote([{ ...block(A, "a0", "Alpha from server"), version: 2 }, { ...block(B, "a1", "Beta from server"), version: 2 }]);
    const texts = () => editor.view.state.doc.content.content.slice(1).map((n) => n.textContent);
    expect(texts()).toEqual(["Alpha", "Beta from server"]);
    expect(patches).toEqual([]); // remote changes are never echoed back
    // The caret leaves block A: its server text is applied now.
    caretAtEnd(editor, B);
    expect(texts()).toEqual(["Alpha from server", "Beta from server"]);
    editor.flush();
    expect(patches).toEqual([]);
  });

  it("a deferred row is dropped if the person typed in the block after it arrived", () => {
    const { editor } = mount();
    current = editor;
    caretAtEnd(editor, A);
    vi.spyOn(editor.view, "hasFocus").mockReturnValue(true);
    editor.applyRemote([block(A, "a0", "old server text")]);
    editor.view.dispatch(editor.view.state.tr.insertText("!"));
    caretAtEnd(editor, B);
    expect(editor.view.state.doc.child(1).textContent).toBe("Alpha!");
  });

  it("applyRemote adds, moves and deletes blocks; the caret stays in its block", () => {
    const { editor } = mount();
    current = editor;
    caretAtEnd(editor, B);
    const C = "cccccccc-0000-4000-8000-000000000003";
    editor.applyRemote([block(C, "Zz", "Charlie first"), { ...block(A, "a0", "Alpha"), deleted_at: "2026-12-11T00:00:00Z" }]);
    const ids = editor.view.state.doc.content.content.slice(1).map((n) => n.attrs.id);
    expect(ids).toEqual([C, B]);
    const { $head } = editor.view.state.selection;
    expect($head.parent.attrs.id).toBe(B);
  });

  it("editing a block Ada wrote clears its badge (ada_unreviewed: false)", () => {
    vi.useFakeTimers();
    const { editor, patches, el } = mount([{ ...block(A, "a0", "From Ada"), ada_unreviewed: true }]);
    current = editor;
    expect((el.querySelector(".calm-ada") as HTMLElement).style.display).toBe("");
    caretAtEnd(editor, A);
    editor.view.dispatch(editor.view.state.tr.insertText("."));
    vi.advanceTimersByTime(60);
    expect(patches[0][0].fields).toEqual({ text: [{ t: "From Ada.", m: {} }], ada_unreviewed: false });
    expect((el.querySelector(".calm-ada") as HTMLElement).style.display).toBe("none");
  });

  it("a remote title change updates the title", () => {
    const { editor, el } = mount();
    current = editor;
    editor.applyRemote([{ id: PAGE, title: "Renamed" }]);
    expect(el.querySelector(".calm-title")?.textContent).toBe("Renamed");
  });

  it("setTheme swaps the theme class", () => {
    const { editor, el } = mount();
    current = editor;
    editor.setTheme("dark");
    expect(el.querySelector(".calm-editor")?.classList.contains("calm-theme-dark")).toBe(true);
  });
});

describe("conflict copies (issue #32)", () => {
  const C = "cccccccc-0000-4000-8000-000000000003";
  const withCopy = () => [block(A, "a0", "Ours"), { ...block(C, "a0V", "Theirs"), conflict_of: A }, block(B, "a1", "Beta")];

  it("shows the marker and the menu on the copy only", () => {
    const { editor, el } = mount(withCopy());
    current = editor;
    const copy = el.querySelector(`[data-id="${C}"]`)!;
    expect(copy.classList.contains("is-conflict")).toBe(true);
    expect((copy.querySelector(".calm-conflict-mark") as HTMLElement).style.display).toBe("");
    expect((el.querySelector(`[data-id="${A}"] .calm-conflict-mark`) as HTMLElement).style.display).toBe("none");
    (copy.querySelector(".calm-conflict-tag") as HTMLElement).click();
    expect([...copy.querySelectorAll(".calm-conflict-choice")].map((b) => b.textContent)).toEqual(["keep this", "keep that ↑", "keep both"]);
  });

  it("keep this: the copy's text goes into the original, the copy is deleted", () => {
    const { editor, el, patches } = mount(withCopy());
    current = editor;
    (el.querySelector(`[data-id="${C}"] [data-choice="this"]`) as HTMLElement).click();
    editor.flush();
    expect(patches.flat()).toEqual(expect.arrayContaining([
      { table: "blocks", row_id: C, op: "delete", fields: {} },
      { table: "blocks", row_id: A, op: "upsert", fields: { text: [{ t: "Theirs", m: {} }] } },
    ]));
    expect(el.querySelector(`[data-id="${C}"]`)).toBeNull();
  });

  it("keep that: only the copy is deleted", () => {
    const { editor, el, patches } = mount(withCopy());
    current = editor;
    (el.querySelector(`[data-id="${C}"] [data-choice="that"]`) as HTMLElement).click();
    editor.flush();
    expect(patches.flat()).toEqual([{ table: "blocks", row_id: C, op: "delete", fields: {} }]);
  });

  it("keep both: the copy loses its marker", () => {
    const { editor, el, patches } = mount(withCopy());
    current = editor;
    (el.querySelector(`[data-id="${C}"] [data-choice="both"]`) as HTMLElement).click();
    editor.flush();
    expect(patches.flat()).toEqual([{ table: "blocks", row_id: C, op: "upsert", fields: { conflict_of: null } }]);
    expect(el.querySelector(`[data-id="${C}"]`)!.classList.contains("is-conflict")).toBe(false);
  });
});

import { openLinkPrompt } from "../src/toolbar";

describe("link shortcut (⌘K belongs to the app, so links are ⌘⇧K)", () => {
  it("asks the toolbar for its link field only when text is selected", () => {
    const { editor } = mount();
    current = editor;
    const { view } = editor;
    caretAtEnd(editor, A);
    expect(openLinkPrompt(view.state)).toBe(false); // nothing selected: the key falls through
    let start = 0;
    view.state.doc.forEach((node, pos) => { if (node.attrs.id === A) start = pos + 1; });
    view.dispatch(view.state.tr.setSelection(TextSelection.create(view.state.doc, start, start + 5)));
    const before = view.state.doc;
    let dispatched = 0;
    expect(openLinkPrompt(view.state, (tr) => { dispatched++; view.dispatch(tr); })).toBe(true);
    expect(dispatched).toBe(1);
    expect(view.state.doc.eq(before)).toBe(true); // it only opens the field; the text is untouched
  });
});
