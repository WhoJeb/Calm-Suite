// Rows -> document -> patches: the round trip at the heart of the editor (issue #19).
import { describe, expect, it } from "vitest";
import { EditorState, TextSelection } from "prosemirror-state";
import { indent, moveBlockDown, moveBlockUp, outdent, splitBlockSmart } from "../src/commands";
import { assignPositions, docToFlat, orderBlocks, RowTracker, rowsToDoc } from "../src/model";
import { generateKeyBetween } from "../src/positions";
import { normaliseRichText } from "../src/richtext";
import { schema } from "../src/schema";
import type { BlockRow, RowPatch } from "../src/types";

const PAGE = "11111111-1111-4111-8111-111111111111";
let n = 0;
const id = () => `00000000-0000-4000-8000-${String(++n).padStart(12, "0")}`;

function row(partial: Partial<BlockRow> & Pick<BlockRow, "type">): BlockRow {
  return {
    id: id(),
    page_id: PAGE,
    parent_block_id: null,
    position: "a0",
    text: [],
    attrs: {},
    ada_unreviewed: false,
    conflict_of: null,
    ...partial,
  };
}

/** A page with every kind of block, nesting, marks and a mention. */
function samplePage(): BlockRow[] {
  const p1 = row({ type: "paragraph", position: "a0", text: [{ t: "We agreed on ", m: {} }, { t: "status", m: { b: true } }, { t: ", see ", m: {} }, { mention: { page_id: "p-sync" }, m: {} }, { t: "line\nbreak", m: { bg: "yellow" } }] });
  const h = row({ type: "heading_2", position: "a1", text: [{ t: "Open questions", m: {} }] });
  const todo = row({ type: "to_do", position: "a2", text: [{ t: "Pick a theme", m: {} }], attrs: { checked: false } });
  const child1 = row({ type: "bulleted_list_item", parent_block_id: todo.id, position: "a0", text: [{ t: "aluminium", m: {} }] });
  const child2 = row({ type: "bulleted_list_item", parent_block_id: todo.id, position: "a1", text: [{ t: "anodised", m: { i: true, link: "https://x.test" } }] });
  const grandchild = row({ type: "paragraph", parent_block_id: child2.id, position: "a0", text: [{ t: "deep", m: {} }] });
  const toggle = row({ type: "toggle", position: "a3", text: [{ t: "Notes from Tuesday", m: {} }] });
  const tchild = row({ type: "quote", parent_block_id: toggle.id, position: "a0", text: [{ t: "a quote", m: {} }] });
  const code = row({ type: "code", position: "a4", text: [{ t: "const x = 1;\nreturn x;", m: {} }], attrs: { language: "typescript" } });
  const mermaid = row({ type: "mermaid", position: "a5", text: [{ t: "graph TD; A-->B", m: {} }] });
  const divider = row({ type: "divider", position: "a6" });
  const image = row({ type: "image", position: "a7", attrs: { asset: "ab".repeat(32), caption: [{ t: "A lake", m: {} }], width: null } });
  const bookmark = row({ type: "bookmark", position: "a8", attrs: { url: "https://x.test", title: "X", description: null, image_url: null, site: "x.test" } });
  const link = row({ type: "page_link", position: "a9", attrs: { page_id: "p-other" } });
  const lv = row({ type: "linked_view", position: "aA", attrs: { database_id: "db", config: { type: "board", filter: null } } });
  const toc = row({ type: "table_of_contents", position: "aB" });
  const callout = row({ type: "callout", position: "aC", text: [{ t: "Careful", m: {} }], attrs: { icon: "⚠️" }, ada_unreviewed: true });
  const conflict = row({ type: "paragraph", position: "aD", text: [{ t: "other text", m: {} }], conflict_of: p1.id });
  const file = row({ type: "file", position: "aE", attrs: { asset: "cd".repeat(32) } });
  const h1 = row({ type: "heading_1", position: "aF", text: [{ t: "Big", m: {} }] });
  const h3 = row({ type: "heading_3", position: "aG", text: [{ t: "Small", m: {} }] });
  const num = row({ type: "numbered_list_item", position: "aH", text: [{ t: "first", m: { s: true, u: true, c: true, color: "red" } }] });
  return [p1, h, todo, child1, child2, grandchild, toggle, tchild, code, mermaid, divider, image, bookmark, link, lv, toc, callout, conflict, file, h1, h3, num];
}

/** Rebuild rows from upsert patches (as a server would store them). */
function rowsFromPatches(patches: RowPatch[]): Map<string, Record<string, unknown>> {
  const out = new Map<string, Record<string, unknown>>();
  for (const p of patches) {
    if (p.table !== "blocks") continue;
    if (p.op === "delete") out.delete(p.row_id);
    else out.set(p.row_id, { ...(out.get(p.row_id) ?? {}), ...p.fields, id: p.row_id });
  }
  return out;
}

describe("rows -> doc -> patches round trip", () => {
  it("an unchanged document produces no patches", () => {
    const rows = samplePage();
    const tracker = new RowTracker(PAGE, { title: "Design review" }, rows);
    const doc = rowsToDoc("Design review", rows);
    expect(tracker.diff(doc)).toEqual([]);
  });

  it("patches from an empty snapshot reproduce every row (except position keys, whose order is kept)", () => {
    const rows = samplePage();
    const doc = rowsToDoc("Design review", rows);
    const tracker = new RowTracker(PAGE, { title: "Design review" }, []);
    const patches = tracker.diff(doc);
    expect(patches.filter((p) => p.table === "blocks")).toHaveLength(rows.length);
    const rebuilt = rowsFromPatches(patches);
    for (const r of rows) {
      const got = rebuilt.get(r.id)!;
      expect(got, r.type).toBeDefined();
      expect(got.type).toBe(r.type);
      expect(got.parent_block_id).toBe(r.parent_block_id);
      expect(got.text).toEqual(normaliseRichText(r.text));
      expect(got.attrs).toEqual(r.attrs);
      expect(got.ada_unreviewed).toBe(r.ada_unreviewed);
      expect(got.conflict_of).toBe(r.conflict_of);
      expect(got.page_id).toBe(PAGE);
    }
    // ... and building a document from the rebuilt rows gives the same document.
    const again = rowsToDoc("Design review", [...rebuilt.values()] as unknown as BlockRow[]);
    expect(again.eq(doc)).toBe(true);
  });

  it("orders siblings by (position, id) and nests by parent", () => {
    const rows = samplePage();
    const flat = docToFlat(rowsToDoc("t", rows));
    expect(flat.map((b) => b.depth).slice(0, 8)).toEqual([0, 0, 0, 1, 1, 2, 0, 1]);
    const tie1 = row({ type: "paragraph", position: "a0", id: "b" } as Partial<BlockRow> & { type: "paragraph" });
    const tie2 = row({ type: "paragraph", position: "a0", id: "a" } as Partial<BlockRow> & { type: "paragraph" });
    expect(orderBlocks([tie1, tie2]).map((x) => x.row.id)).toEqual(["a", "b"]);
  });

  it("an orphan (parent deleted) shows at the top level; tombstones are skipped", () => {
    const a = row({ type: "paragraph", position: "a0" });
    const orphan = row({ type: "paragraph", parent_block_id: "gone", position: "a1" });
    const dead = row({ type: "paragraph", position: "a2", deleted_at: "2026-12-01T00:00:00Z" });
    expect(orderBlocks([a, orphan, dead]).map((x) => [x.row.id, x.depth])).toEqual([
      [a.id, 0],
      [orphan.id, 0],
    ]);
  });
});

describe("edits -> patches", () => {
  function setup(rows = samplePage()) {
    const tracker = new RowTracker(PAGE, { title: "Design review" }, rows);
    let state = EditorState.create({ schema, doc: rowsToDoc("Design review", rows) });
    return { tracker, rows, get state() { return state; }, set state(s) { state = s; } };
  }
  const blockPos = (state: EditorState, blockId: string) => {
    let pos = -1;
    state.doc.forEach((node, p) => {
      if (node.attrs.id === blockId) pos = p;
    });
    return pos;
  };

  it("typing several characters into one block yields one patch with only the text", () => {
    const t = setup();
    const target = t.rows[1]; // heading "Open questions"
    const at = blockPos(t.state, target.id) + 1 + "Open questions".length;
    for (const ch of " today") t.state = t.state.apply(t.state.tr.insertText(ch, at + " today".indexOf(ch)));
    const patches = t.tracker.diff(t.state.doc);
    expect(patches).toEqual([{ table: "blocks", row_id: target.id, op: "upsert", fields: { text: [{ t: "Open questions today", m: {} }] } }]);
  });

  it("editing the title patches the page", () => {
    const t = setup();
    t.state = t.state.apply(t.state.tr.insertText("!", 1 + "Design review".length));
    expect(t.tracker.diff(t.state.doc)).toEqual([{ table: "pages", row_id: PAGE, op: "upsert", fields: { title: "Design review!" } }]);
  });

  it("Enter splits: the new block is new (all fields), the old block only changes text", () => {
    const t = setup();
    const target = t.rows[1];
    const at = blockPos(t.state, target.id) + 1 + "Open".length;
    t.state = t.state.apply(t.state.tr.setSelection(TextSelection.create(t.state.doc, at)));
    splitBlockSmart(t.state, (tr) => (t.state = t.state.apply(tr)));
    const patches = t.tracker.diff(t.state.doc);
    expect(patches).toHaveLength(2);
    expect(patches[0]).toEqual({ table: "blocks", row_id: target.id, op: "upsert", fields: { text: [{ t: "Open", m: {} }] } });
    expect(patches[1].fields).toMatchObject({ type: "paragraph", parent_block_id: null, text: [{ t: " questions", m: {} }], page_id: PAGE });
    // the new block sits between the heading (a1) and the to-do (a2)
    const pos = patches[1].fields.position as string;
    expect(pos > "a1" && pos < "a2").toBe(true);
  });

  it("moving a block down past a sibling changes one position (either block may take the new key)", () => {
    const t = setup();
    const heading = t.rows[1];
    const todo = t.rows[2];
    t.state = t.state.apply(t.state.tr.setSelection(TextSelection.create(t.state.doc, blockPos(t.state, heading.id) + 2)));
    moveBlockDown(t.state, (tr) => (t.state = t.state.apply(tr)));
    // The to-do moved up together with its two children and grandchild (its subtree).
    expect(docToFlat(t.state.doc).slice(0, 6).map((b) => b.id)).toEqual([t.rows[0].id, todo.id, t.rows[3].id, t.rows[4].id, t.rows[5].id, heading.id]);
    const patches = t.tracker.diff(t.state.doc);
    expect(patches).toHaveLength(1);
    expect([heading.id, todo.id]).toContain(patches[0].row_id);
    expect(Object.keys(patches[0].fields)).toEqual(["position"]);
    moveBlockUp(t.state, (tr) => (t.state = t.state.apply(tr)));
    expect(t.tracker.diff(t.state.doc)).toHaveLength(1);
    expect(docToFlat(t.state.doc).slice(0, 3).map((b) => b.id)).toEqual([t.rows[0].id, heading.id, todo.id]);
  });

  it("Tab nests under the block above (parent + position change); Shift-Tab un-nests", () => {
    const rows = [
      row({ type: "to_do", position: "a0", text: [{ t: "one", m: {} }], attrs: { checked: false } }),
      row({ type: "to_do", position: "a1", text: [{ t: "two", m: {} }], attrs: { checked: false } }),
    ];
    const t = setup(rows);
    t.state = t.state.apply(t.state.tr.setSelection(TextSelection.create(t.state.doc, blockPos(t.state, rows[1].id) + 2)));
    expect(indent(t.state, (tr) => (t.state = t.state.apply(tr)))).toBe(true);
    let patches = t.tracker.diff(t.state.doc);
    expect(patches).toEqual([{ table: "blocks", row_id: rows[1].id, op: "upsert", fields: { parent_block_id: rows[0].id, position: "a0" } }]);
    expect(outdent(t.state, (tr) => (t.state = t.state.apply(tr)))).toBe(true);
    patches = t.tracker.diff(t.state.doc);
    expect(patches[0].fields.parent_block_id).toBeNull();
  });

  it("deleting a block emits a delete", () => {
    const t = setup();
    const target = t.rows[10]; // divider
    const pos = blockPos(t.state, target.id);
    t.state = t.state.apply(t.state.tr.delete(pos, pos + 1));
    expect(t.tracker.diff(t.state.doc)).toEqual([{ table: "blocks", row_id: target.id, op: "delete", fields: {} }]);
  });
});

describe("assignPositions", () => {
  it("keeps the longest run of ordered keys and fills the gaps", () => {
    expect(assignPositions(["a0", "a1", "a2"])).toEqual(["a0", "a1", "a2"]);
    const moved = assignPositions(["a0", "a2", "a1", "a3"]); // one block out of order
    expect(moved[0]).toBe("a0");
    expect(moved[3]).toBe("a3");
    expect(moved.filter((p, i) => p === ["a0", "a2", "a1", "a3"][i])).toHaveLength(3);
    expect([...moved].sort()).toEqual(moved);
    expect(assignPositions([null, null])).toEqual(["a0", "a1"]);
    expect(assignPositions(["a0", null, "a1"])[1]).toBe(generateKeyBetween("a0", "a1"));
    // equal keys (two devices inserted at the same spot): one of them is re-keyed
    const tie = assignPositions(["a0", "a0"]);
    expect(tie[0] < tie[1]).toBe(true);
  });
});
