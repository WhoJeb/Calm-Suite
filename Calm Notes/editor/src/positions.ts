// Fractional position keys (spec §3).
//
// Siblings are ordered by a `position` string. To put a block between two
// others we make a new key that sorts between theirs ("a0" < "a0V" < "a1"),
// so a move or insert changes ONE row instead of renumbering every sibling.
// That matters for sync: fewer changed rows = fewer chances to conflict.
//
// We use the npm package `fractional-indexing` itself (version 4.x), which is
// the reference the spec names; the Python, Rust and Kotlin ports are checked
// against the same vectors (`shared/test-vectors/positions.json`).

import { generateKeyBetween, generateNKeysBetween } from "fractional-indexing";

export { generateKeyBetween, generateNKeysBetween };

/**
 * Compare two strings by code point. JavaScript's `<` on strings compares
 * UTF-16 units, which equals code-point order for the ASCII keys we use.
 * We never use `localeCompare`: a locale may put "a" before "B", and then two
 * devices would disagree about the order.
 */
export function compareCodePoint(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** Sort siblings by (position, id); the id breaks ties so every device agrees. */
export function sortByPosition<T extends { position: string; id: string }>(items: T[]): T[] {
  return [...items].sort(
    (x, y) => compareCodePoint(x.position, y.position) || compareCodePoint(x.id, y.id),
  );
}
