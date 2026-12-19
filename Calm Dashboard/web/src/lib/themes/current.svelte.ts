// The theme the page draws in: the saved choice resolved against the registry,
// re-resolved as "now" moves (so Auto changes at sunrise and sunset), plus the
// system's light/dark preference for themes that follow it (Meridian).

import { DEFAULT_THEME, readChoice, resolveTheme, saveChoice, type ThemeChoice } from "./choice";
import { THEME_IDS, themeById } from "./registry";
import { tokensFor, type Theme } from "./types";

class CurrentTheme {
  choice = $state<ThemeChoice>(DEFAULT_THEME);
  /** True while the system prefers a light appearance. */
  prefersLight = $state(false);
  #watching = false;

  load() {
    this.choice = readChoice(typeof localStorage === "undefined" ? null : localStorage);
    if (!this.#watching && typeof matchMedia !== "undefined") {
      this.#watching = true;
      const mq = matchMedia("(prefers-color-scheme: light)");
      this.prefersLight = mq.matches;
      mq.addEventListener("change", (e) => (this.prefersLight = e.matches));
    }
  }

  set(choice: ThemeChoice) {
    this.choice = choice;
    saveChoice(typeof localStorage === "undefined" ? null : localStorage, choice);
  }

  resolve(now: number, tz: string) {
    return themeById(resolveTheme(this.choice, THEME_IDS, now, tz));
  }

  /** The tokens a theme paints with right now (its light set by day, for themes that have one). */
  tokens(theme: Theme) {
    return tokensFor(theme, this.prefersLight);
  }
}

export const currentTheme = new CurrentTheme();
