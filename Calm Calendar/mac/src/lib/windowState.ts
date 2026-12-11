// Remembers small bits of window state between launches (sidebar open/closed,
// last viewed month, last view and the date it showed). localStorage persists inside the Tauri web view.
// Anything missing or malformed falls back to the defaults.

export type ViewName = "month" | "week" | "day" | "agenda";
export const VIEWS: readonly ViewName[] = ["month", "week", "day", "agenda"];

export interface WindowState {
  sidebarOpen: boolean;
  year: number;
  month: number;
  /** Last view; missing in state saved by older versions. */
  view?: ViewName;
  /** The date the Week/Day/Agenda view was showing ("YYYY-MM-DD"). */
  date?: string;
}

const KEY = "calm-calendar.window";

export function parseWindowState(raw: string | null, fallback: WindowState): WindowState {
  if (!raw) return fallback;
  try {
    const v = JSON.parse(raw) as Partial<WindowState>;
    const ok = (n: unknown, lo: number, hi: number) => Number.isInteger(n) && (n as number) >= lo && (n as number) <= hi;
    return {
      sidebarOpen: typeof v.sidebarOpen === "boolean" ? v.sidebarOpen : fallback.sidebarOpen,
      ...(ok(v.year, 1900, 9999) && ok(v.month, 1, 12)
        ? { year: v.year as number, month: v.month as number }
        : { year: fallback.year, month: fallback.month }),
      ...(VIEWS.includes(v.view as ViewName) ? { view: v.view } : fallback.view ? { view: fallback.view } : {}),
      ...(typeof v.date === "string" && /^\d{4}-\d{2}-\d{2}$/.test(v.date)
        ? { date: v.date }
        : fallback.date ? { date: fallback.date } : {}),
    };
  } catch {
    return fallback;
  }
}

function storage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
}

export function loadWindowState(fallback: WindowState): WindowState {
  return parseWindowState(storage()?.getItem(KEY) ?? null, fallback);
}

export function saveWindowState(state: WindowState): void {
  try {
    storage()?.setItem(KEY, JSON.stringify(state));
  } catch {
    // Storage full or unavailable: not worth bothering the user about.
  }
}
