// The themes' tokens are registered in the suite's design/tokens.json (spec §10);
// its `dashboard` block for each theme must equal what the web app draws with.
import { describe, expect, it } from "vitest";
import { lanternTokens } from "./lantern/tokens";
import { meridianDark, meridianLight } from "./meridian/tokens";
import { SWATCHES } from "./meridian/look";
import { DEFAULT_THEME } from "./choice";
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

// Meridian is the suite's own entry (spec §10): night = the dashboard's dark tokens, day = its light ones.
describe("design/tokens.json → themes.meridian", () => {
  type Colours = Record<string, string>;
  const m = (json.themes as unknown as Record<string, { day: { color: Colours; palette: Colours }; night: { color: Colours }; font: { family: Colours } }>).meridian;
  const pairs = [
    ["bg", "background"],
    ["band", "band"],
    ["ink", "ink"],
    ["ink2", "ink-secondary"],
    ["hair", "hairline"],
    ["hair2", "grid-line"],
    ["accent", "accent"],
  ] as const;
  it("dark tokens are its night colours, light tokens its day colours", () => {
    const night = { ...m.day.color, ...m.night.color };
    for (const [ours, theirs] of pairs) {
      expect(meridianDark.colours[ours]).toBe(night[theirs]);
      expect(meridianLight.colours[ours]).toBe(m.day.color[theirs]);
    }
    expect(meridianDark.colours["on-accent"]).toBe(m.day.color["today-ink"]);
    expect(meridianDark.scheme).toBe("dark");
    expect(meridianLight.scheme).toBe("light");
  });
  it("uses Inter and the twelve swatches", () => {
    expect(meridianDark.fonts.display).toBe(m.font.family.display);
    expect(Object.values(SWATCHES)).toEqual(Object.values(m.day.palette));
  });
  it("is the default theme", () => {
    expect(DEFAULT_THEME).toBe("meridian");
  });
});
