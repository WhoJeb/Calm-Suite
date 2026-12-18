import { describe, expect, it } from "vitest";
import { DEFAULT_PREFS, parsePrefs } from "./prefsData";

describe("parsePrefs", () => {
  it("falls back to the defaults", () => {
    expect(parsePrefs(null)).toEqual(DEFAULT_PREFS);
    expect(parsePrefs("not json")).toEqual(DEFAULT_PREFS);
  });
  it("keeps the old week-start setting", () => {
    expect(parsePrefs(null, "0").weekStartsOn).toBe(0);
    expect(parsePrefs(JSON.stringify({ weekStartsOn: 1 }), "0").weekStartsOn).toBe(1);
  });
  it("reads valid values and drops bad ones", () => {
    const p = parsePrefs(JSON.stringify({ openOn: "week", defaultLength: 30, secondZone: "Europe/London", weekNumbers: false, appearance: "dark" }));
    expect(p).toMatchObject({ openOn: "week", defaultLength: 30, secondZone: "Europe/London", weekNumbers: false, appearance: "dark" });
    const bad = parsePrefs(JSON.stringify({ openOn: "year", defaultLength: 2, appearance: "blue", weekNumbers: "yes" }));
    expect(bad).toMatchObject({ openOn: "last", defaultLength: 60, appearance: "system", weekNumbers: true });
  });
});
