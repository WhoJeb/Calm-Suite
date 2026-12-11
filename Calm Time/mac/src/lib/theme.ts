// The look of the app: one of the themes in styles/themes.json (generated with
// tokens.css from design/tokens.json; the first is the default). The choice
// is kept on this Mac only (localStorage) and applied as
// <html data-theme="…">; tokens.css does the rest. Dark mode follows macOS.

import themes from "./styles/themes.json";

export interface Theme {
  id: string;
  label: string;
}

export const THEMES: Theme[] = themes;
const KEY = "calm.time.theme";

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

/** Switch to `id` (unknown → default), remember it and apply it. */
export function setTheme(id: string): string {
  const theme = resolveTheme(id);
  try {
    localStorage.setItem(KEY, theme);
  } catch {
    /* private mode etc.: still apply it for now */
  }
  document.documentElement.dataset.theme = theme;
  return theme;
}

/** Apply the remembered theme; called once at startup, before the first render. */
export function applyStoredTheme() {
  document.documentElement.dataset.theme = currentTheme();
}
