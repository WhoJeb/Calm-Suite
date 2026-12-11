// The 24-hour dial on the Timer screen: a ring where 00:00 is at the top and
// each entry of the day is an arc in its project's colour. Pure functions,
// no Svelte — unit-tested in dial.test.ts.
//
// The arcs are drawn with one CSS `conic-gradient`, so they must come out in
// order and must not overlap: where two entries overlap, the earlier one keeps
// the shared stretch and the later one starts where it ends.

/** What the dial needs from an entry. `stop_at: null` = running (ends at `now`). */
export interface DialEntry {
  start_at: string;
  stop_at: string | null;
  /** Any CSS colour, e.g. "#2F5FA6" or "var(--color-accent)". */
  colour: string;
}

/** One arc, in degrees clockwise from the top (0 = 00:00, 360 = 24:00). */
export interface DialArc {
  from: number;
  to: number;
  colour: string;
}

/** Local midnight at the start and end of `day` (YYYY-MM-DD), in ms. Handles DST days. */
export function dayBounds(day: string): [number, number] {
  const [y, m, d] = day.split("-").map(Number);
  return [new Date(y, m - 1, d).getTime(), new Date(y, m - 1, d + 1).getTime()];
}

const round = (n: number) => Math.round(n * 100) / 100;

/**
 * The arcs for `day`: each entry clipped to that day's midnights (so one that
 * crosses midnight shows only its part of this day), a running entry ending
 * at `now`, sorted, overlaps removed, empty arcs dropped.
 */
export function dialArcs(entries: DialEntry[], day: string, now: number): DialArc[] {
  const [dayStart, dayEnd] = dayBounds(day);
  const span = dayEnd - dayStart;
  const deg = (t: number) => round(((t - dayStart) / span) * 360);

  const clipped = entries
    .map((e) => {
      const start = Date.parse(e.start_at);
      const stop = e.stop_at ? Date.parse(e.stop_at) : now;
      return { from: Math.max(start, dayStart), to: Math.min(stop, dayEnd), colour: e.colour };
    })
    .filter((a) => a.to > a.from)
    .sort((a, b) => a.from - b.from);

  const arcs: DialArc[] = [];
  let at = 0;
  for (const a of clipped) {
    const from = Math.max(deg(a.from), at);
    const to = deg(a.to);
    if (to <= from) continue;
    arcs.push({ from, to, colour: a.colour });
    at = to;
  }
  return arcs;
}

/** A CSS conic-gradient for the arcs, with `track` in the gaps. */
export function dialGradient(arcs: DialArc[], track: string): string {
  const stops: string[] = [];
  let at = 0;
  for (const a of arcs) {
    if (a.from > at) stops.push(`${track} ${at}deg ${a.from}deg`);
    stops.push(`${a.colour} ${a.from}deg ${a.to}deg`);
    at = a.to;
  }
  if (at < 360 || stops.length === 0) stops.push(`${track} ${at}deg 360deg`);
  return `conic-gradient(${stops.join(", ")})`;
}

/** A small progress ring: `fill` from the top for `fraction` (clamped to 0–1), then `track`. */
export function ringGradient(fraction: number, fill: string, track: string): string {
  const d = round(Math.min(1, Math.max(0, Number.isFinite(fraction) ? fraction : 0)) * 360);
  return `conic-gradient(${fill} 0deg ${d}deg, ${track} ${d}deg 360deg)`;
}
