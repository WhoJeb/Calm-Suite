// ⌘K: what the palette lists and how typing narrows it (pure; unit-tested).
//
// Three kinds of entries: pages (from the offline FTS5 search, or recent pages
// when nothing is typed), commands (new page, today, toggle inspector, theme…)
// and templates ("New from template: Weekly review"). Commands match by a
// simple subsequence score so "tdy" finds "Today's note" and "insp" finds
// "Toggle inspector"; pages are already ranked by the search.

export interface Command {
  id: string;
  label: string;
  /** The key that does the same outside the palette, e.g. "⌘D". */
  key?: string;
  group: "Commands" | "Templates" | "Go to";
  keywords?: string;
}

/**
 * How well `q` matches `text` as a subsequence: higher is better, 0 = no
 * match. Consecutive letters and word starts score more.
 */
export function score(text: string, q: string): number {
  const t = text.toLowerCase();
  const s = q.trim().toLowerCase();
  if (!s) return 1;
  if (t.includes(s)) return 100 + (t.startsWith(s) ? 50 : 0) - t.indexOf(s);
  let at = 0;
  let total = 0;
  let run = 0;
  for (const ch of s) {
    if (ch === " ") continue;
    const i = t.indexOf(ch, at);
    if (i < 0) return 0;
    run = i === at ? run + 1 : 1;
    total += run + (i === 0 || t[i - 1] === " " ? 3 : 0);
    at = i + 1;
  }
  return total;
}

/** Commands matching `q`, best first (original order on ties). */
export function filterCommands(cmds: Command[], q: string): Command[] {
  return cmds
    .map((c, i) => ({ c, i, s: Math.max(score(c.label, q), c.keywords ? score(c.keywords, q) - 5 : 0) }))
    .filter((x) => x.s > 0)
    .sort((a, b) => b.s - a.s || a.i - b.i)
    .map((x) => x.c);
}

/** Move a selection index by `delta`, wrapping around a list of `n` items. */
export function moveSelection(index: number, delta: number, n: number): number {
  if (n <= 0) return 0;
  return (((index + delta) % n) + n) % n;
}
