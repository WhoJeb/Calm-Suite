// The themes' tokens are registered in the suite's design/tokens.json (spec §10);
// its `dashboard` block for each theme must equal what the web app draws with.
import { describe, expect, it } from "vitest";
import { lanternTokens } from "./lantern/tokens";
import { logbookTokens } from "./logbook/tokens";
import { telemetryTokens } from "./telemetry/tokens";
import json from "../../../../../design/tokens.json";

type Registered = { dashboard?: unknown; day: { color: { background: string } }; font: { family: { display: string } } };

describe("design/tokens.json", () => {
  const registered = json.themes as unknown as Record<string, Registered>;
  const themes = { lantern: lanternTokens, logbook: logbookTokens, telemetry: telemetryTokens };
  for (const [id, tokens] of Object.entries(themes)) {
    it(`registers ${id} with the web app's colours and fonts`, () => {
      const t = registered[id];
      expect(t?.dashboard).toEqual(tokens);
      expect(t.day.color.background).toBe(tokens.colours.bg);
      expect(t.font.family.display).toBe(tokens.fonts.display);
    });
  }
});
