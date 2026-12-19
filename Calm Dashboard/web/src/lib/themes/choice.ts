// Which theme to draw: the saved choice (a theme id or "auto"), resolved
// against the registered themes. Pure, so it can be tested without Svelte.

import { localDate, localParts } from "../format";
import { placeForZone, sunTimes } from "../sun";

export const STORAGE_KEY = "calm-dashboard-theme";
export const DEFAULT_THEME = "meridian";
export const DAY_THEME = "logbook";
export const NIGHT_THEME = "lantern";

export type ThemeChoice = string; // a theme id or "auto"

/** True between local sunrise and sunset at `now` in `tz` (place from the zone, as Calm Calendar does). */
export function isDaylight(now: number, tz: string): boolean {
  const sun = sunTimes(localDate(now, tz), placeForZone(tz, new Date(now)), tz);
  if (sun.kind !== "normal") return sun.kind === "polar-day";
  const p = localParts(now, tz);
  const minutes = p.hour * 60 + p.minute;
  return minutes >= sun.rise && minutes < sun.set;
}

/**
 * The theme id to draw. `auto` is Logbook by daylight and Lantern otherwise;
 * a theme that isn't registered (yet) falls back to the default (Meridian).
 */
export function resolveTheme(choice: ThemeChoice | null, available: string[], now: number, tz: string): string {
  const fallback = available.includes(DEFAULT_THEME) ? DEFAULT_THEME : available[0];
  if (choice === "auto") {
    const want = isDaylight(now, tz) ? DAY_THEME : NIGHT_THEME;
    return available.includes(want) ? want : fallback;
  }
  return choice && available.includes(choice) ? choice : fallback;
}

export function readChoice(storage: Pick<Storage, "getItem"> | null | undefined): ThemeChoice {
  try {
    return storage?.getItem(STORAGE_KEY) || DEFAULT_THEME;
  } catch {
    return DEFAULT_THEME;
  }
}

export function saveChoice(storage: Pick<Storage, "setItem"> | null | undefined, choice: ThemeChoice): void {
  try {
    storage?.setItem(STORAGE_KEY, choice);
  } catch {
    /* private mode: the choice lasts for this page only */
  }
}
