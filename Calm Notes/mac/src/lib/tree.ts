// The page tree, worked out from placements (pure functions, unit-tested).
//
// A page appears in the sidebar once per *placement* (spec §2): a parent page
// (or the top level) and a position among its siblings. A page with two
// placements ("Also show in…", multi-homing) shows up in two places, and each
// copy expands on its own — so expanded state is kept per placement, not per page.
//
// Siblings sort by (position, id), comparing by code point, exactly like the
// server and Android (spec §3); `sortByPosition` from the editor package does that.

import { generateKeyBetween, sortByPosition } from "@calm/notes-editor";
import type { Page, Placement } from "./types";

export interface TreeRow {
  placement: Placement;
  page: Page;
  depth: number;
  hasChildren: boolean;
  expanded: boolean;
  /** Page ids from the top of the tree down to (and including) this page. */
  path: string[];
}

/** Live placements grouped by parent page id ("" = top level), each group sorted. */
export function childrenByParent(placements: Placement[], pages: Map<string, Page>): Map<string, Placement[]> {
  const groups = new Map<string, Placement[]>();
  for (const p of placements) {
    if (p.deleted_at || !pages.has(p.page_id)) continue;
    // A placement under a parent we can't show (deleted, a template…) is hidden with it.
    if (p.parent_page_id && !pages.has(p.parent_page_id)) continue;
    const key = p.parent_page_id ?? "";
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(p);
  }
  for (const [k, list] of groups) groups.set(k, sortByPosition(list));
  return groups;
}

/**
 * The rows the sidebar shows: depth-first, only under expanded rows.
 * `expanded` holds placement ids. A page can't appear inside itself (the server
 * prevents cycles, but a half-synced tree might briefly have one), so a page
 * already on the current path is skipped.
 */
export function visibleRows(pages: Page[], placements: Placement[], expanded: Set<string>, include?: (p: Page) => boolean): TreeRow[] {
  const byId = new Map(pages.map((p) => [p.id, p]));
  const groups = childrenByParent(placements, byId);
  const out: TreeRow[] = [];
  const walk = (parent: string, depth: number, path: string[]) => {
    for (const pl of groups.get(parent) ?? []) {
      const page = byId.get(pl.page_id)!;
      if (path.includes(page.id)) continue;
      if (include && !include(page)) continue;
      const kids = groups.get(page.id) ?? [];
      const isOpen = expanded.has(pl.id);
      const here = [...path, page.id];
      out.push({ placement: pl, page, depth, hasChildren: kids.length > 0, expanded: isOpen, path: here });
      if (isOpen) walk(page.id, depth + 1, here);
    }
  };
  walk("", 0, []);
  return out;
}

/**
 * The breadcrumb for a page reached from search or a link: follow HOME
 * placements upwards (spec: "the one placement used for the page's breadcrumb").
 * Returns page ids from the top down to the page itself.
 */
export function homePath(pageId: string, placements: Placement[]): string[] {
  const homes = new Map<string, Placement>();
  for (const p of placements) {
    if (p.deleted_at) continue;
    const cur = homes.get(p.page_id);
    if (!cur || (p.is_home && !cur.is_home)) homes.set(p.page_id, p);
  }
  const path = [pageId];
  let at = pageId;
  while (true) {
    const parent = homes.get(at)?.parent_page_id;
    if (!parent || path.includes(parent)) break;
    path.unshift(parent);
    at = parent;
  }
  return path;
}

/** Would putting `pageId` under `newParent` make the page its own ancestor? */
export function wouldCycle(pageId: string, newParent: string | null, placements: Placement[]): boolean {
  if (!newParent) return false;
  if (newParent === pageId) return true;
  const parentsOf = new Map<string, string[]>();
  for (const p of placements) {
    if (p.deleted_at || !p.parent_page_id) continue;
    if (!parentsOf.has(p.page_id)) parentsOf.set(p.page_id, []);
    parentsOf.get(p.page_id)!.push(p.parent_page_id);
  }
  // Walk every ancestor of newParent (through any placement).
  const seen = new Set<string>();
  const stack = [newParent];
  while (stack.length) {
    const at = stack.pop()!;
    if (at === pageId) return true;
    if (seen.has(at)) continue;
    seen.add(at);
    stack.push(...(parentsOf.get(at) ?? []));
  }
  return false;
}

export type DropWhere = "before" | "inside" | "after";

/**
 * Where a dragged placement lands: its new parent and position. `target` is the
 * row it was dropped on. Returns null when the move would create a cycle or
 * changes nothing.
 */
export function dropPlacement(
  moving: Placement,
  target: Placement,
  where: DropWhere,
  placements: Placement[],
): { parent_page_id: string | null; position: string } | null {
  const live = placements.filter((p) => !p.deleted_at && p.id !== moving.id);
  const parent = where === "inside" ? target.page_id : target.parent_page_id;
  if (wouldCycle(moving.page_id, parent, placements)) return null;
  const siblings = sortByPosition(live.filter((p) => (p.parent_page_id ?? null) === (parent ?? null)));
  let before: string | null = null;
  let after: string | null = null;
  if (where === "inside") {
    before = siblings.length ? siblings[siblings.length - 1].position : null;
  } else {
    const i = siblings.findIndex((p) => p.id === target.id);
    if (where === "before") {
      before = i > 0 ? siblings[i - 1].position : null;
      after = target.position;
    } else {
      before = target.position;
      after = i + 1 < siblings.length ? siblings[i + 1].position : null;
    }
  }
  // Equal neighbours (same spot from two devices): there is no key strictly
  // between them, so go just after the lower one.
  if (before !== null && after !== null && before === after) after = null;
  if (before !== null && after !== null && before > after) [before, after] = [after, before];
  const position = generateKeyBetween(before, after);
  if ((moving.parent_page_id ?? null) === (parent ?? null) && position === moving.position) return null;
  return { parent_page_id: parent ?? null, position };
}

/** A position after every live placement under `parent`. */
export function endPosition(parent: string | null, placements: Placement[]): string {
  const sibs = sortByPosition(placements.filter((p) => !p.deleted_at && (p.parent_page_id ?? null) === parent));
  return generateKeyBetween(sibs.length ? sibs[sibs.length - 1].position : null, null);
}
