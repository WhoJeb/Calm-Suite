import { describe, expect, it } from "vitest";
import { isDaylight, readChoice, resolveTheme, saveChoice, STORAGE_KEY } from "./choice";

const SYD = "Australia/Sydney";
const night = Date.parse("2026-12-12T02:48:00+11:00");
const day = Date.parse("2026-12-12T13:00:00+11:00");

describe("resolveTheme", () => {
  it("uses a registered choice and falls back to Meridian", () => {
    const all = ["meridian", "lantern", "logbook", "telemetry"];
    expect(resolveTheme(null, all, night, SYD)).toBe("meridian");
    expect(resolveTheme("paper", all, day, SYD)).toBe("meridian");
    expect(resolveTheme("lantern", all, day, SYD)).toBe("lantern");
    expect(resolveTheme("meridian", all, night, SYD)).toBe("meridian");
  });
  it("falls back to the first registered theme when Meridian isn't there", () => {
    expect(resolveTheme("lantern", ["lantern"], night, SYD)).toBe("lantern");
    expect(resolveTheme("telemetry", ["lantern"], night, SYD)).toBe("lantern");
    expect(resolveTheme(null, ["lantern", "logbook"], night, SYD)).toBe("lantern");
    expect(resolveTheme("logbook", ["lantern", "logbook"], night, SYD)).toBe("logbook");
  });
  it("auto: Logbook by daylight, Lantern after dark (Meridian registered or not)", () => {
    expect(resolveTheme("auto", ["meridian", "lantern", "logbook", "telemetry"], day, SYD)).toBe("logbook");
    expect(resolveTheme("auto", ["meridian", "lantern", "logbook", "telemetry"], night, SYD)).toBe("lantern");
    expect(resolveTheme("auto", ["meridian"], night, SYD)).toBe("meridian");
    const all = ["lantern", "logbook", "telemetry"];
    expect(resolveTheme("auto", all, day, SYD)).toBe("logbook");
    expect(resolveTheme("auto", all, night, SYD)).toBe("lantern");
    expect(resolveTheme("auto", ["lantern"], day, SYD)).toBe("lantern");
  });
  it("knows when the sun is up", () => {
    expect(isDaylight(day, SYD)).toBe(true);
    expect(isDaylight(night, SYD)).toBe(false);
    expect(isDaylight(Date.parse("2026-12-12T05:30:00+11:00"), SYD)).toBe(false); // sunrise ≈ 5:39
    expect(isDaylight(Date.parse("2026-12-12T05:50:00+11:00"), SYD)).toBe(true);
    expect(isDaylight(Date.parse("2026-12-12T19:55:00+11:00"), SYD)).toBe(true); // sunset ≈ 20:03
    expect(isDaylight(Date.parse("2026-12-12T20:15:00+11:00"), SYD)).toBe(false);
  });
  it("auto switches at sunrise and sunset", () => {
    const all = ["lantern", "logbook", "telemetry"];
    const at = (t: string) => resolveTheme("auto", all, Date.parse(t), SYD);
    expect(at("2026-12-12T05:30:00+11:00")).toBe("lantern");
    expect(at("2026-12-12T05:50:00+11:00")).toBe("logbook");
    expect(at("2026-12-12T19:55:00+11:00")).toBe("logbook");
    expect(at("2026-12-12T20:15:00+11:00")).toBe("lantern");
    // winter in London: a short day
    expect(resolveTheme("auto", all, Date.parse("2026-12-12T08:30:00Z"), "Europe/London")).toBe("logbook");
    expect(resolveTheme("auto", all, Date.parse("2026-12-12T16:30:00Z"), "Europe/London")).toBe("lantern");
  });
  it("offers every registered theme by id", () => {
    expect(resolveTheme("telemetry", ["lantern", "logbook", "telemetry"], night, SYD)).toBe("telemetry");
    expect(resolveTheme("logbook", ["lantern", "logbook", "telemetry"], day, SYD)).toBe("logbook");
  });
});

describe("stored choice", () => {
  it("reads and writes localStorage['calm-dashboard-theme']", () => {
    const m = new Map<string, string>();
    const store = { getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v) };
    expect(readChoice(store)).toBe("meridian");
    saveChoice(store, "auto");
    expect(m.get(STORAGE_KEY)).toBe("auto");
    expect(readChoice(store)).toBe("auto");
    expect(readChoice(null)).toBe("meridian");
    expect(readChoice({ getItem: () => { throw new Error("denied"); } })).toBe("meridian");
  });
});
