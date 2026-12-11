// Rows <-> editor document, and the diff that turns edits into row patches.
//
// The editor never sends "the user pressed a key". After a pause it compares
// the document with what it last knew about every block row (the snapshot),
// and emits only what changed: one patch per changed block, holding only the
// changed fields (spec §12 "diffs the document into row patches"). That is
// what the outbox and the server's field-level conflict detection (spec §9)
// want: if you edit a block's text, `position` is not sent, so a move made on
// another device does not conflict with it.
//
// Three jobs live here:
//   1. rows -> document  (`rowsToDoc`): sort siblings by (position, id), walk
//      the tree depth-first, give each block its depth (see schema.ts for why
//      the document is flat).
//   2. document -> rows  (`docToFlat`): read every block node back, find each
//      one's parent from the depths.
//   3. the diff          (`RowTracker.diff`): compare with the snapshot, choose
//      position keys for new or moved blocks, emit patches.

import type { Node as PMNode, Mark } from "prosemirror-model";
import { generateNKeysBetween, compareCodePoint, sortByPosition } from "./positions";
import { isMention, normaliseRichText, richTextEqual } from "./richtext";
import { isAtomBlockType, isCodeBlockType, schema } from "./schema";
import type { BlockRow, BlockType, JsonObject, Marks, PageRow, RichText, RowPatch, Run } from "./types";

/** Look up a page's title for mentions and page links (display only). */
export type TitleResolver = (pageId: string) => string | null;

/** Editor-only state of a block that we keep when the document is rebuilt. */
export interface LocalBlockState {
  open?: boolean;
  showSource?: boolean;
}

// ---------------------------------------------------------------------------
// Rich text <-> inline nodes
// ---------------------------------------------------------------------------

/** Our mark names <-> rich text mark keys: b i s u c are 1:1, link/color/bg carry a value. */
function marksFromRun(m: Marks | undefined): Mark[] {
  const out: Mark[] = [];
  if (!m) return out;
  if (m.link) out.push(schema.marks.link.create({ href: m.link }));
  if (m.b) out.push(schema.marks.b.create());
  if (m.i) out.push(schema.marks.i.create());
  if (m.s) out.push(schema.marks.s.create());
  if (m.u) out.push(schema.marks.u.create());
  if (m.c) out.push(schema.marks.c.create());
  if (m.color) out.push(schema.marks.color.create({ name: m.color }));
  if (m.bg) out.push(schema.marks.bg.create({ name: m.bg }));
  return out;
}

function runMarksFromNode(marks: readonly Mark[]): Marks {
  const m: Marks = {};
  for (const mark of marks) {
    switch (mark.type.name) {
      case "link":
        m.link = mark.attrs.href;
        break;
      case "color":
        m.color = mark.attrs.name;
        break;
      case "bg":
        m.bg = mark.attrs.name;
        break;
      default:
        (m as Record<string, boolean>)[mark.type.name] = true;
    }
  }
  return m;
}

/** Rich text -> the inline content of a text block. "\n" becomes a hard break. */
export function richTextToInline(text: RichText, resolveTitle?: TitleResolver): PMNode[] {
  const out: PMNode[] = [];
  for (const run of normaliseRichText(text)) {
    const marks = marksFromRun(run.m);
    if (isMention(run)) {
      const id = run.mention.page_id;
      out.push(schema.nodes.mention.create({ page_id: id, title: resolveTitle?.(id) ?? null }, null, marks));
      continue;
    }
    const lines = run.t.split("\n");
    lines.forEach((line, i) => {
      if (i > 0) out.push(schema.nodes.hard_break.create(null, null, marks));
      if (line) out.push(schema.text(line, marks));
    });
  }
  return out;
}

/** The inline content of a text block -> normalised rich text. */
export function inlineToRichText(node: PMNode): RichText {
  const runs: Run[] = [];
  node.forEach((child) => {
    const m = runMarksFromNode(child.marks);
    if (child.isText) runs.push({ t: child.text ?? "", m });
    else if (child.type.name === "hard_break") runs.push({ t: "\n", m });
    else if (child.type.name === "mention") runs.push({ mention: { page_id: child.attrs.page_id }, m });
  });
  return normaliseRichText(runs);
}

// ---------------------------------------------------------------------------
// One block: row <-> node
// ---------------------------------------------------------------------------

/** What a block node says about its row (everything except parent and position). */
export interface FlatBlock {
  id: string;
  depth: number;
  type: BlockType;
  text: RichText;
  attrs: JsonObject;
  ada_unreviewed: boolean;
  conflict_of: string | null;
  parent_block_id: string | null;
}

export function rowToNode(
  row: Pick<BlockRow, "id" | "type" | "text" | "attrs" | "ada_unreviewed" | "conflict_of">,
  depth: number,
  local: LocalBlockState = {},
  resolveTitle?: TitleResolver,
): PMNode {
  // An unknown type from a newer client shows as a paragraph, but keeps its
  // stored type in `data` so we never rewrite it (see docToFlat).
  const known = schema.nodes[row.type] && row.type !== ("title" as string);
  const nodeType = known ? schema.nodes[row.type] : schema.nodes.paragraph;
  const attrs: Record<string, unknown> = {
    id: row.id,
    depth,
    data: known ? (row.attrs ?? {}) : { ...(row.attrs ?? {}), __unknownType: row.type },
    ada: !!row.ada_unreviewed,
    conflictOf: row.conflict_of ?? null,
  };
  // Toggles open closed, as in the mockup ("· 4 blocks"); open/closed is per device, never synced.
  if (row.type === "toggle") attrs.open = local.open ?? false;
  if (row.type === "mermaid") attrs.showSource = local.showSource ?? true;
  if (isAtomBlockType(row.type)) {
    attrs.rawText = row.text ?? [];
    const pageId = (row.attrs?.page_id as string | undefined) ?? null;
    attrs.title = pageId ? (resolveTitle?.(pageId) ?? null) : null;
    return nodeType.create(attrs);
  }
  if (isCodeBlockType(row.type)) {
    const source = (row.text ?? []).map((r) => (isMention(r) ? "" : r.t)).join("");
    return nodeType.create(attrs, source ? schema.text(source) : null);
  }
  return nodeType.create(attrs, richTextToInline(row.text ?? [], resolveTitle));
}

function nodeToFlat(node: PMNode): Omit<FlatBlock, "parent_block_id"> {
  const type = node.type.name as BlockType;
  let text: RichText;
  if (isAtomBlockType(type)) text = node.attrs.rawText ?? [];
  else if (isCodeBlockType(type)) text = node.textContent ? [{ t: node.textContent, m: {} }] : [];
  else text = inlineToRichText(node);
  let attrs = node.attrs.data as JsonObject;
  let storedType: BlockType = type;
  if (attrs && "__unknownType" in attrs) {
    const { __unknownType, ...rest } = attrs;
    storedType = __unknownType as BlockType;
    attrs = rest;
  }
  return {
    id: node.attrs.id,
    depth: node.attrs.depth,
    type: storedType,
    text,
    attrs: attrs ?? {},
    ada_unreviewed: !!node.attrs.ada,
    conflict_of: node.attrs.conflictOf ?? null,
  };
}

// ---------------------------------------------------------------------------
// Whole page: rows -> document
// ---------------------------------------------------------------------------

function isLive(row: { deleted_at?: string | null }): boolean {
  return !row.deleted_at;
}

/**
 * Order live blocks as the page shows them: depth-first, siblings sorted by
 * (position, id). Blocks whose parent is missing or deleted are shown at the
 * top level (an orphan is better shown than lost); blocks caught in a parent
 * cycle (only possible with corrupt data) are appended at the end.
 */
export function orderBlocks(blocks: BlockRow[]): { row: BlockRow; depth: number }[] {
  const live = blocks.filter(isLive);
  const ids = new Set(live.map((b) => b.id));
  const children = new Map<string | null, BlockRow[]>();
  for (const b of live) {
    const parent = b.parent_block_id && ids.has(b.parent_block_id) ? b.parent_block_id : null;
    if (!children.has(parent)) children.set(parent, []);
    children.get(parent)!.push(b);
  }
  const out: { row: BlockRow; depth: number }[] = [];
  const seen = new Set<string>();
  const walk = (parent: string | null, depth: number) => {
    for (const b of sortByPosition(children.get(parent) ?? [])) {
      if (seen.has(b.id)) continue;
      seen.add(b.id);
      out.push({ row: b, depth });
      walk(b.id, depth + 1);
    }
  };
  walk(null, 0);
  // Cycle leftovers (a -> b -> a): show them flat at the end rather than drop them.
  for (const b of sortByPosition(live.filter((b) => !seen.has(b.id)))) out.push({ row: b, depth: 0 });
  return out;
}

export interface BuildOptions {
  resolveTitle?: TitleResolver;
  local?: Map<string, LocalBlockState>;
  /** Nodes to use as they are for some ids (the block under the caret). */
  keep?: Map<string, PMNode>;
  /** Id for the empty paragraph made when a page has no blocks. */
  makeId?: () => string;
}

/** Build the editor document for a page. A page with no blocks gets one empty paragraph. */
export function rowsToDoc(title: string, blocks: BlockRow[], opts: BuildOptions = {}): PMNode {
  const titleNode = schema.nodes.title.create(null, title ? schema.text(title) : null);
  const nodes = blockNodes(blocks, opts);
  if (nodes.length === 0) {
    const id = (opts.makeId ?? (() => "00000000-0000-4000-8000-000000000000"))();
    nodes.push(schema.nodes.paragraph.create({ id, depth: 0, data: {} }));
  }
  return schema.nodes.doc.create(null, [titleNode, ...nodes]);
}

export function blockNodes(blocks: BlockRow[], opts: BuildOptions = {}): PMNode[] {
  return orderBlocks(blocks).map(({ row, depth }) => {
    const kept = opts.keep?.get(row.id);
    if (kept) return kept.attrs.depth === depth ? kept : kept.type.create({ ...kept.attrs, depth }, kept.content, kept.marks);
    return rowToNode(row, depth, opts.local?.get(row.id), opts.resolveTitle);
  });
}

// ---------------------------------------------------------------------------
// Whole page: document -> rows
// ---------------------------------------------------------------------------

/** Read the document's blocks in order, with each one's parent worked out from depths. */
export function docToFlat(doc: PMNode): FlatBlock[] {
  const out: FlatBlock[] = [];
  // stack[d] = id of the most recent block at depth d
  const stack: string[] = [];
  doc.forEach((node, _offset, index) => {
    if (index === 0) return; // the title
    const flat = nodeToFlat(node);
    // Depth can't jump by more than one; clamp defensively (the editor's
    // normalising plugin keeps it valid, but a test may build any doc).
    const depth = Math.min(flat.depth, stack.length);
    stack.length = depth;
    const parent = depth > 0 ? stack[depth - 1] : null;
    stack[depth] = flat.id;
    out.push({ ...flat, depth, parent_block_id: parent });
  });
  return out;
}

export function docTitle(doc: PMNode): string {
  return doc.firstChild?.textContent ?? "";
}

// ---------------------------------------------------------------------------
// The diff
// ---------------------------------------------------------------------------

/** JSON with object keys sorted, so {a,b} and {b,a} compare equal. */
export function stableStringify(v: unknown): string {
  if (Array.isArray(v)) return `[${v.map(stableStringify).join(",")}]`;
  if (v && typeof v === "object") {
    const keys = Object.keys(v as object).sort();
    return `{${keys.map((k) => `${JSON.stringify(k)}:${stableStringify((v as JsonObject)[k])}`).join(",")}}`;
  }
  return JSON.stringify(v ?? null);
}

/**
 * Longest increasing subsequence of positions, by index. These blocks can
 * keep their keys; only the others need new ones. Moving one block among a
 * hundred then changes exactly one row.
 */
function longestIncreasing(keys: (string | null)[]): Set<number> {
  // Classic O(n log n) patience method over the non-null entries.
  const tails: number[] = []; // index into keys of the smallest tail for each length
  const prev = new Array<number>(keys.length).fill(-1);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (k === null) continue;
    let lo = 0;
    let hi = tails.length;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (compareCodePoint(keys[tails[mid]]!, k) < 0) lo = mid + 1;
      else hi = mid;
    }
    if (lo > 0) prev[i] = tails[lo - 1];
    tails[lo] = i;
  }
  const keep = new Set<number>();
  let i = tails.length ? tails[tails.length - 1] : -1;
  while (i >= 0) {
    keep.add(i);
    i = prev[i];
  }
  return keep;
}

/**
 * Choose a position for every block of one sibling group, in display order.
 * `existing[i]` is the block's current key if it is still under the same
 * parent, else null. Kept keys never change.
 */
export function assignPositions(existing: (string | null)[]): string[] {
  const keep = longestIncreasing(existing);
  const out = new Array<string>(existing.length);
  let i = 0;
  while (i < existing.length) {
    if (keep.has(i)) {
      out[i] = existing[i]!;
      i++;
      continue;
    }
    // A run of blocks needing keys, between two kept neighbours (or the ends).
    let j = i;
    while (j < existing.length && !keep.has(j)) j++;
    const lower = i > 0 ? out[i - 1] : null;
    const upper = j < existing.length ? existing[j]! : null;
    const keys = generateNKeysBetween(lower, upper, j - i);
    for (let k = i; k < j; k++) out[k] = keys[k - i];
    i = j;
  }
  return out;
}

const BLOCK_FIELDS = ["parent_block_id", "position", "type", "text", "attrs", "ada_unreviewed", "conflict_of"] as const;

function fieldEqual(field: string, a: unknown, b: unknown): boolean {
  if (field === "text") return richTextEqual(a as RichText, b as RichText);
  if (field === "attrs") return stableStringify(a ?? {}) === stableStringify(b ?? {});
  return (a ?? null) === (b ?? null);
}

/**
 * Remembers the last known state of the page's rows (what the host has, as
 * far as this editor knows) and turns document changes into patches.
 */
export class RowTracker {
  /** Live block rows by id. */
  readonly rows = new Map<string, BlockRow>();
  pageTitle: string;
  pageAdaUnreviewed: boolean;

  constructor(
    readonly pageId: string,
    page: Pick<PageRow, "title" | "ada_unreviewed">,
    blocks: BlockRow[],
  ) {
    this.pageTitle = page.title ?? "";
    this.pageAdaUnreviewed = !!page.ada_unreviewed;
    for (const b of blocks) if (isLive(b) && b.page_id === pageId) this.rows.set(b.id, { ...b });
  }

  /** Compare `doc` with the snapshot, update the snapshot, return the patches. */
  diff(doc: PMNode): RowPatch[] {
    const patches: RowPatch[] = [];

    // --- the page title
    const title = docTitle(doc);
    if (title !== this.pageTitle) {
      const fields: JsonObject = { title };
      if (this.pageAdaUnreviewed) fields.ada_unreviewed = false; // a person edited it
      patches.push({ table: "pages", row_id: this.pageId, op: "upsert", fields });
      this.pageTitle = title;
      this.pageAdaUnreviewed = false;
    }

    // --- blocks: work out positions per sibling group
    const flat = docToFlat(doc);
    const groups = new Map<string | null, FlatBlock[]>();
    for (const b of flat) {
      if (!groups.has(b.parent_block_id)) groups.set(b.parent_block_id, []);
      groups.get(b.parent_block_id)!.push(b);
    }
    const positions = new Map<string, string>();
    for (const [parent, members] of groups) {
      const existing = members.map((b) => {
        const old = this.rows.get(b.id);
        return old && (old.parent_block_id ?? null) === parent ? old.position : null;
      });
      assignPositions(existing).forEach((p, i) => positions.set(members[i].id, p));
    }

    // --- upserts, in document order (a parent always before its children)
    const seen = new Set<string>();
    for (const b of flat) {
      seen.add(b.id);
      const next: BlockRow = {
        id: b.id,
        page_id: this.pageId,
        parent_block_id: b.parent_block_id,
        position: positions.get(b.id)!,
        type: b.type,
        text: normaliseRichText(b.text),
        attrs: b.attrs,
        ada_unreviewed: b.ada_unreviewed,
        conflict_of: b.conflict_of,
      };
      const old = this.rows.get(b.id);
      if (!old) {
        patches.push({
          table: "blocks",
          row_id: b.id,
          op: "upsert",
          fields: {
            page_id: next.page_id,
            parent_block_id: next.parent_block_id,
            position: next.position,
            type: next.type,
            text: next.text,
            attrs: next.attrs,
            ada_unreviewed: next.ada_unreviewed,
            conflict_of: next.conflict_of,
          },
        });
        this.rows.set(b.id, next);
        continue;
      }
      const fields: JsonObject = {};
      for (const f of BLOCK_FIELDS) {
        if (!fieldEqual(f, old[f], next[f])) fields[f] = next[f];
      }
      if (Object.keys(fields).length) {
        patches.push({ table: "blocks", row_id: b.id, op: "upsert", fields });
        this.rows.set(b.id, { ...old, ...next });
      }
    }

    // --- deletes: rows we knew about that are no longer in the document
    for (const id of [...this.rows.keys()]) {
      if (!seen.has(id)) {
        patches.push({ table: "blocks", row_id: id, op: "delete", fields: {} });
        this.rows.delete(id);
      }
    }
    return patches;
  }

  /**
   * Take in rows from the server (via the host). Returns the ids of blocks
   * that changed, were added or were removed, and whether the title changed.
   */
  mergeRemote(rows: (BlockRow | PageRow)[], skip: Set<string> = new Set()): { changed: Set<string>; title: boolean } {
    const changed = new Set<string>();
    let title = false;
    for (const row of rows) {
      if (isBlockRow(row)) {
        if (row.page_id !== this.pageId || skip.has(row.id)) continue;
        if (!isLive(row)) {
          if (this.rows.delete(row.id)) changed.add(row.id);
        } else {
          const old = this.rows.get(row.id);
          const merged = { ...(old ?? {}), ...row } as BlockRow;
          if (!old || BLOCK_FIELDS.some((f) => !fieldEqual(f, old[f], merged[f]))) changed.add(row.id);
          this.rows.set(row.id, merged);
        }
      } else if (row.id === this.pageId && !skip.has(row.id)) {
        if (typeof row.title === "string" && row.title !== this.pageTitle) {
          this.pageTitle = row.title;
          title = true;
        }
        if (row.ada_unreviewed !== undefined) this.pageAdaUnreviewed = !!row.ada_unreviewed;
      }
    }
    return { changed, title };
  }

  /** The snapshot as block rows (for building a document). */
  blockRows(): BlockRow[] {
    return [...this.rows.values()];
  }
}

export function isBlockRow(row: BlockRow | PageRow): row is BlockRow {
  return typeof (row as BlockRow).page_id === "string" && typeof (row as BlockRow).type === "string";
}

/** Rows from a flat list, as a server would store them (used by tests and the demo). */
export function flatToRows(pageId: string, doc: PMNode): BlockRow[] {
  const t = new RowTracker(pageId, { title: docTitle(doc) }, []);
  t.diff(doc);
  return t.blockRows();
}

/** Sort helper for tests: rows by id. */
export function byId<T extends { id: string }>(rows: T[]): T[] {
  return [...rows].sort((a, b) => compareCodePoint(a.id, b.id));
}
