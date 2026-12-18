// Per-device preferences: their shape, defaults and how stored text is read
// back (pure, tested). The live, reactive copy is in prefs.svelte.ts.

import type { ViewName } from "./windowState";

export type Appearance = "system" | "light" | "dark";
export type OpenOn = ViewName | "last";

export interface Prefs {
  /** 0 = Sunday, 1 = Monday. */
  weekStartsOn: 0 | 1;
  /** Which view the app opens on. */
  openOn: OpenOn;
  /** Length of a new event, in minutes. */
  defaultLength: number;
  /** Calendar new events go in; null = the first visible one. */
  defaultCalendarId: string | null;
  /** A second time zone shown beside the hours in Week and Day; null = none. */
  secondZone: string | null;
  /** Week numbers down the side of the month. */
  weekNumbers: boolean;
  appearance: Appearance;
}

export const DEFAULT_PREFS: Prefs = {
  weekStartsOn: 1,
  openOn: "last",
  defaultLength: 60,
  defaultCalendarId: null,
  secondZone: null,
  weekNumbers: true,
  appearance: "system",
};

/** Parse stored prefs; anything missing or malformed falls back to the default. */
export function parsePrefs(raw: string | null, oldWeek: string | null = null): Prefs {
  const p: Prefs = { ...DEFAULT_PREFS };
  if (oldWeek === "0") p.weekStartsOn = 0;
  if (!raw) return p;
  let v: Partial<Record<keyof Prefs, unknown>>;
  try {
    v = JSON.parse(raw);
  } catch {
    return p;
  }
  if (v.weekStartsOn === 0 || v.weekStartsOn === 1) p.weekStartsOn = v.weekStartsOn;
  if (["month", "week", "day", "agenda", "last"].includes(v.openOn as string)) p.openOn = v.openOn as OpenOn;
  if (Number.isInteger(v.defaultLength) && (v.defaultLength as number) >= 5 && (v.defaultLength as number) <= 24 * 60)
    p.defaultLength = v.defaultLength as number;
  if (typeof v.defaultCalendarId === "string" || v.defaultCalendarId === null) p.defaultCalendarId = v.defaultCalendarId;
  if (typeof v.secondZone === "string" || v.secondZone === null) p.secondZone = v.secondZone;
  if (typeof v.weekNumbers === "boolean") p.weekNumbers = v.weekNumbers;
  if (["system", "light", "dark"].includes(v.appearance as string)) p.appearance = v.appearance as Appearance;
  return p;
}
