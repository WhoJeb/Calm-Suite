import { describe, expect, it } from "vitest";
import { resolveTheme, THEMES } from "./theme";

describe("resolveTheme", () => {
  const list = [
    { id: "instrument", label: "Instrument" },
    { id: "paper", label: "Paper" },
  ];
  it("keeps a known theme", () => expect(resolveTheme("paper", list)).toBe("paper"));
  it("falls back to the first for unknown or missing", () => {
    expect(resolveTheme("neon", list)).toBe("instrument");
    expect(resolveTheme(null, list)).toBe("instrument");
    expect(resolveTheme(undefined, list)).toBe("instrument");
  });
  it("has the generated themes, default first", () => {
    expect(THEMES.length).toBeGreaterThan(0);
    expect(resolveTheme(null)).toBe(THEMES[0].id);
  });
});
