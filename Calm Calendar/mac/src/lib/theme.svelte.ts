// The look of the app. Themes come from design/tokens.json; this app's list
// (default first) is chosen in package.json's `tokens` script and written to
// styles/themes.json. Each theme is a set of CSS variables under
// `:root[data-theme="<id>"]`; dark mode follows the Mac in every theme.
//
// The choice is per device, kept in localStorage. Adding a theme later is
// tokens.json + the npm script; the Settings dropdown lists it by itself.

import list from "./styles/themes.json";

export interface ThemeInfo {
  id: string;
  label: string;
}

export const THEMES: readonly ThemeInfo[] = list;
const KEY = "calm.theme";

function stored(): string {
  try {
    const v = globalThis.localStorage?.getItem(KEY);
    if (v && THEMES.some((t) => t.id === v)) return v;
  } catch {
    // storage unavailable
  }
  return THEMES[0].id;
}

/** The current theme; components read `theme.id` to follow changes. */
export const theme = $state({ id: stored() });

function apply(id: string) {
  if (typeof document !== "undefined") document.documentElement.dataset.theme = id;
}

/** Put the stored theme on the page. Call once, before the first render. */
export function applyStoredTheme(): void {
  apply(theme.id);
}

export function setTheme(id: string): void {
  if (!THEMES.some((t) => t.id === id)) return;
  theme.id = id;
  apply(id);
  try {
    globalThis.localStorage?.setItem(KEY, id);
  } catch {
    // the choice lasts until the app restarts
  }
}
