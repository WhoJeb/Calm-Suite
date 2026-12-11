// The registered themes (spec §10). Adding Logbook or Telemetry is one entry
// here plus its folder (`themes/<id>/Layout.svelte` and `tokens.ts`).

import LanternLayout from "./lantern/Layout.svelte";
import { lanternTokens } from "./lantern/tokens";
import type { Theme } from "./types";

export const THEMES: Theme[] = [
  { id: "lantern", name: "Lantern", component: LanternLayout, tokens: lanternTokens },
  // { id: "logbook", name: "Logbook", component: LogbookLayout, tokens: logbookTokens },
  // { id: "telemetry", name: "Telemetry", component: TelemetryLayout, tokens: telemetryTokens },
];

export const THEME_IDS = THEMES.map((t) => t.id);

export function themeById(id: string): Theme {
  return THEMES.find((t) => t.id === id) ?? THEMES[0];
}
