// The look: one of the themes in styles/themes.json (generated with tokens.css
// from design/tokens.json; the first, Switchboard, is the default; Paper is
// selectable in Settings). The choice is kept on this Mac only (localStorage —
// spec §2 lists "theme choice" as not synced) and applied as
// <html data-theme="…">; tokens.css does the rest. Light/dark follows macOS.

import themes from "./styles/themes.json";

export interface Theme {
  id: string;
  label: string;
}

export const THEMES: Theme[] = themes;
const KEY = "calm.notes.theme";

/** A known theme id, else the default (the first). */
export function resolveTheme(id: string | null | undefined, list: Theme[] = THEMES): string {
  return list.find((t) => t.id === id)?.id ?? list[0].id;
}

function stored(): string | null {
  try {
    return localStorage.getItem(KEY);
  } catch {
    return null;
  }
}

export function currentTheme(): string {
  return resolveTheme(stored());
}

export function setTheme(id: string): string {
  const theme = resolveTheme(id);
  try {
    localStorage.setItem(KEY, theme);
  } catch {
    /* private mode: still apply it for now */
  }
  document.documentElement.dataset.theme = theme;
  return theme;
}

export function applyStoredTheme() {
  document.documentElement.dataset.theme = currentTheme();
}

/** Is macOS in dark mode right now? (The editor needs "light" | "dark".) */
export function systemDark(): boolean {
  return typeof matchMedia !== "undefined" && matchMedia("(prefers-color-scheme: dark)").matches;
}
