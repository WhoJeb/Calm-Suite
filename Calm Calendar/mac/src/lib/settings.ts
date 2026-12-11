// App-wide settings. Most are constants; the week start is a per-device
// preference chosen in the settings panel and kept in localStorage.

import glyphs from "./glyphs.json";

export type WeekStart = 0 | 1;

const WEEK_START_KEY = "calm.weekStartsOn";
/** Fired on `window` when the week start changes (detail: the new value). */
export const WEEK_START_EVENT = "calm:week-start";

function readWeekStart(): WeekStart {
  try {
    const v = globalThis.localStorage?.getItem(WEEK_START_KEY);
    return v === "0" ? 0 : 1;
  } catch {
    return 1;
  }
}

/**
 * First day of the week: 0 = Sunday, 1 = Monday. The value stored when the
 * app started; read `weekStartsOn()` (and listen for `WEEK_START_EVENT`, or
 * use `onWeekStartChange`) to follow changes without a reload.
 */
export const WEEK_STARTS_ON: WeekStart = readWeekStart();

/** The current week start (0 = Sunday, 1 = Monday). */
export function weekStartsOn(): WeekStart {
  return readWeekStart();
}

/** Store a new week start and tell listeners. */
export function setWeekStartsOn(v: WeekStart): void {
  try {
    globalThis.localStorage?.setItem(WEEK_START_KEY, String(v));
  } catch {
    // storage unavailable: the choice lasts until the app restarts
  }
  if (typeof window !== "undefined") window.dispatchEvent(new CustomEvent(WEEK_START_EVENT, { detail: v }));
}

/** Call `cb` whenever the week start changes. Returns an unsubscribe function. */
export function onWeekStartChange(cb: (v: WeekStart) => void): () => void {
  if (typeof window === "undefined") return () => {};
  const h = (e: Event) => cb((e as CustomEvent<WeekStart>).detail);
  window.addEventListener(WEEK_START_EVENT, h);
  return () => window.removeEventListener(WEEK_START_EVENT, h);
}

/**
 * The glyphs a calendar can use. Shape, not colour, is the identifier.
 * Single source: glyphs.json, which the Rust side also reads (store.rs).
 */
export const GLYPHS: readonly string[] = glyphs;

/** Height of one event line in the month grid, in px (must match the CSS). */
export const MONTH_LINE_HEIGHT = 22;
