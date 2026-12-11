// Rich text helpers (spec §6).
//
// The same text can be written as runs in many ways: [{t:"ab"}] or
// [{t:"a"},{t:"b"}], with `m: {}` or without, with `b: false` or not. Before
// we compare or store text we bring it to ONE normal form, so "did this block
// change?" is a plain deep-equality check and every implementation (Python,
// TypeScript, Rust, Kotlin) stores byte-identical JSON.
//
// Normal form (spec §6 + the Phase 0 decision):
//   - mark keys whose value is false, null or "" are dropped; `m` is always present;
//   - runs with an empty `t` are dropped;
//   - adjacent TEXT runs with equal marks are merged;
//   - mention runs never merge with anything.

import type { Marks, MentionRun, RichText, Run, TextRun } from "./types";

export function isMention(run: Run): run is MentionRun {
  return (run as MentionRun).mention !== undefined;
}

/** Drop "off" mark values and sort keys, so equal marks look identical. */
export function normaliseMarks(m: Marks | undefined | null): Marks {
  const out: Record<string, unknown> = {};
  if (!m) return out as Marks;
  for (const key of Object.keys(m).sort()) {
    const value = (m as Record<string, unknown>)[key];
    if (value === false || value === null || value === "" || value === undefined) continue;
    out[key] = value;
  }
  return out as Marks;
}

export function marksEqual(a: Marks | undefined, b: Marks | undefined): boolean {
  return JSON.stringify(normaliseMarks(a)) === JSON.stringify(normaliseMarks(b));
}

/** Return the normal form of `text` (never mutates the input). */
export function normaliseRichText(text: RichText | null | undefined): RichText {
  const out: Run[] = [];
  for (const run of text ?? []) {
    const m = normaliseMarks(run.m);
    if (isMention(run)) {
      out.push({ mention: { page_id: run.mention.page_id }, m });
      continue;
    }
    if (!run.t) continue;
    const prev = out[out.length - 1];
    if (prev && !isMention(prev) && marksEqual(prev.m, m)) {
      (prev as TextRun).t += run.t;
    } else {
      out.push({ t: run.t, m });
    }
  }
  return out;
}

export function richTextEqual(a: RichText | null | undefined, b: RichText | null | undefined): boolean {
  return JSON.stringify(normaliseRichText(a)) === JSON.stringify(normaliseRichText(b));
}

/**
 * Plain text: the `t`s joined. Mentions contribute `titleOf(page_id)` (search
 * wants the title) or "" by default (merging wants nothing).
 */
export function plainText(text: RichText | null | undefined, titleOf?: (pageId: string) => string): string {
  let s = "";
  for (const run of text ?? []) {
    if (isMention(run)) s += titleOf ? titleOf(run.mention.page_id) : "";
    else s += run.t;
  }
  return s;
}

/** A one-run rich text, or [] for "". */
export function plainRun(t: string): RichText {
  return t ? [{ t, m: {} }] : [];
}
