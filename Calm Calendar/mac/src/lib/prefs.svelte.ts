// Per-device preferences (Settings), kept in localStorage and shared as one
// reactive object. Components read `prefs.x`; Settings writes through `setPref`.
//
// Appearance is applied to the window itself (Tauri `setTheme`), so the
// `prefers-color-scheme` media queries in tokens.css follow it.

import { isTauri } from "./api";
import { parsePrefs, type Prefs } from "./prefsData";

export { DEFAULT_PREFS, type Appearance, type OpenOn, type Prefs } from "./prefsData";

const KEY = "calm-calendar.prefs";
// The week start lived on its own before; read it once so nobody loses it.
const OLD_WEEK_KEY = "calm.weekStartsOn";

function storage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
}

export const prefs: Prefs = $state(parsePrefs(storage()?.getItem(KEY) ?? null, storage()?.getItem(OLD_WEEK_KEY) ?? null));

export function setPref<K extends keyof Prefs>(key: K, value: Prefs[K]): void {
  prefs[key] = value;
  try {
    storage()?.setItem(KEY, JSON.stringify(prefs));
  } catch {
    // the choice lasts until the app restarts
  }
  if (key === "appearance") void applyAppearance();
}

/** Put the chosen appearance on the window (inside Tauri) and the page. */
export async function applyAppearance(): Promise<void> {
  const a = prefs.appearance;
  if (typeof document !== "undefined") {
    document.documentElement.style.colorScheme = a === "system" ? "" : a;
  }
  if (!isTauri) return;
  try {
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().setTheme(a === "system" ? null : a);
  } catch {
    // older permission set: the window keeps following the Mac
  }
}
