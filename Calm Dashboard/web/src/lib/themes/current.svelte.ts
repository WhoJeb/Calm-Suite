// The theme the page draws in: the saved choice resolved against the registry,
// re-resolved as "now" moves (so Auto changes at sunrise and sunset).

import { readChoice, resolveTheme, saveChoice, type ThemeChoice } from "./choice";
import { THEME_IDS, themeById } from "./registry";

class CurrentTheme {
  choice = $state<ThemeChoice>("lantern");

  load() {
    this.choice = readChoice(typeof localStorage === "undefined" ? null : localStorage);
  }

  set(choice: ThemeChoice) {
    this.choice = choice;
    saveChoice(typeof localStorage === "undefined" ? null : localStorage, choice);
  }

  resolve(now: number, tz: string) {
    return themeById(resolveTheme(this.choice, THEME_IDS, now, tz));
  }
}

export const currentTheme = new CurrentTheme();
