// The day ribbon on the Timer screen (and Reports → Day): one horizontal
// band for a day, each entry a block in its project's colour, a now line,
// and hour ticks below. Pure functions, no Svelte — tested in ribbon.test.ts.
//
// The band shows 08:00–20:00 unless entries (or now) fall outside it; then it
// widens to whole even hours that hold them, at most 00:00–24:00.

export interface RibbonEntry {
  id: string;
  start_at: string;
  /** null = running (ends at `now`). */
  stop_at: string | null;
}

export interface RibbonBlock {
  id: string;
  /** Percent of the band from the left. */
  left: number;
  width: number;
  running: boolean;
}

export interface RibbonWindow {
  /** Hours from local midnight, e.g. 8 and 20. */
  from: number;
  to: number;
}

/** Local midnight at the start and end of `day` (YYYY-MM-DD), in ms. Handles DST days. */
export function dayBounds(day: string): [number, number] {
  const [y, m, d] = day.split("-").map(Number);
  return [new Date(y, m - 1, d).getTime(), new Date(y, m - 1, d + 1).getTime()];
}

/** Local time of `t` as hours since `day`'s midnight (may be < 0 or > 24). */
function hourOf(t: number, day: string): number {
  const [y, m, d] = day.split("-").map(Number);
  const local = new Date(t);
  // Wall-clock hours, so a DST day still puts 14:00 at 14.
  const days = Math.round((new Date(local.getFullYear(), local.getMonth(), local.getDate()).getTime() - new Date(y, m - 1, d).getTime()) / 86_400_000);
  return days * 24 + local.getHours() + local.getMinutes() / 60 + local.getSeconds() / 3600;
}

/** The hours the band covers: 8–20, widened to even hours around the entries and `now` (if on that day). */
export function ribbonWindow(entries: RibbonEntry[], day: string, now: number): RibbonWindow {
  let lo = 8;
  let hi = 20;
  const [dayStart, dayEnd] = dayBounds(day);
  const marks: number[] = [];
  for (const e of entries) {
    const s = Math.max(Date.parse(e.start_at), dayStart);
    const t = Math.min(e.stop_at ? Date.parse(e.stop_at) : now, dayEnd);
    if (t <= s) continue;
    marks.push(hourOf(s, day), t >= dayEnd ? 24 : hourOf(t, day));
  }
  if (now >= dayStart && now < dayEnd) marks.push(hourOf(now, day));
  for (const h of marks) {
    lo = Math.min(lo, Math.floor(h / 2) * 2);
    hi = Math.max(hi, Math.ceil(h / 2) * 2);
  }
  return { from: Math.max(0, lo), to: Math.min(24, hi) };
}

const round = (n: number) => Math.round(n * 100) / 100;

/** Blocks for `day`'s entries in `win`: clipped to the day and the band, sorted, empty ones dropped. */
export function ribbonBlocks(entries: RibbonEntry[], day: string, now: number, win: RibbonWindow): RibbonBlock[] {
  const [dayStart, dayEnd] = dayBounds(day);
  const span = win.to - win.from;
  const pct = (h: number) => round(((Math.min(win.to, Math.max(win.from, h)) - win.from) / span) * 100);
  return entries
    .map((e) => {
      const s = Math.max(Date.parse(e.start_at), dayStart);
      const t = Math.min(e.stop_at ? Date.parse(e.stop_at) : now, dayEnd);
      if (t <= s) return null;
      const left = pct(hourOf(s, day));
      const right = pct(t >= dayEnd ? 24 : hourOf(t, day));
      return { id: e.id, left, width: round(right - left), running: e.stop_at === null };
    })
    .filter((b): b is RibbonBlock => b !== null && b.width > 0)
    .sort((a, b) => a.left - b.left);
}

/** Where `now` sits on the band (percent), or null when it isn't on that day. */
export function ribbonNow(day: string, now: number, win: RibbonWindow): number | null {
  const [dayStart, dayEnd] = dayBounds(day);
  if (now < dayStart || now >= dayEnd) return null;
  return round(((hourOf(now, day) - win.from) / (win.to - win.from)) * 100);
}

/** Hour labels ("08:00" …) every 2 hours, or every 4 when the band is wider than 12 hours, with their place (percent). */
export function ribbonTicks(win: RibbonWindow): { label: string; at: number }[] {
  const span = win.to - win.from;
  const step = span > 12 ? 4 : 2;
  const out: { label: string; at: number }[] = [];
  for (let h = win.from; h <= win.to; h += step) out.push({ label: `${String(h).padStart(2, "0")}:00`, at: round(((h - win.from) / span) * 100) });
  return out;
}
