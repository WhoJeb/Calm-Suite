// The registered themes (spec §10): Lantern (default, after dark), Logbook (by
// daylight) and Telemetry. Adding one is an entry here plus its folder
// (`themes/<id>/Layout.svelte` and `tokens.ts`) and its entry in design/tokens.json.

import LanternLayout from "./lantern/Layout.svelte";
import { lanternTokens } from "./lantern/tokens";
import LogbookLayout from "./logbook/Layout.svelte";
import { logbookTokens } from "./logbook/tokens";
import TelemetryLayout from "./telemetry/Layout.svelte";
import { telemetryTokens } from "./telemetry/tokens";
import type { Theme } from "./types";

export const THEMES: Theme[] = [
  { id: "lantern", name: "Lantern", component: LanternLayout, tokens: lanternTokens },
  { id: "logbook", name: "Logbook", component: LogbookLayout, tokens: logbookTokens },
  { id: "telemetry", name: "Telemetry", component: TelemetryLayout, tokens: telemetryTokens },
];

export const THEME_IDS = THEMES.map((t) => t.id);

export function themeById(id: string): Theme {
  return THEMES.find((t) => t.id === id) ?? THEMES[0];
}
