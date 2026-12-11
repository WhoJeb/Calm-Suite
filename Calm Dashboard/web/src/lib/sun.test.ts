import { describe, expect, it } from "vitest";
import { clockText, placeForZone, skyGradient, skyStops, sunTimes, zoneOffsetMinutes } from "./sun";

const near = (actual: number | null, expected: number, within = 4) => {
  expect(actual).not.toBeNull();
  expect(Math.abs(actual! - expected)).toBeLessThanOrEqual(within);
};

describe("sunTimes", () => {
  it("matches published times for Sydney in summer (AEDT)", () => {
    // 11 Dec 2026: sunrise ≈ 5:39, sunset ≈ 19:58 (Geoscience Australia)
    const s = sunTimes("2026-12-11", placeForZone("Australia/Sydney"), "Australia/Sydney");
    near(s.rise, 5 * 60 + 39);
    near(s.set, 19 * 60 + 58);
  });

  it("matches London in winter (GMT)", () => {
    // 21 Dec: sunrise ≈ 8:04, sunset ≈ 15:54
    const s = sunTimes("2026-12-21", placeForZone("Europe/London"), "Europe/London");
    near(s.rise, 8 * 60 + 4);
    near(s.set, 15 * 60 + 54);
  });

  it("uses the zone's summer time offset", () => {
    // New York, 21 Jun (EDT): sunrise ≈ 5:25, sunset ≈ 20:31
    const s = sunTimes("2026-06-21", placeForZone("America/New_York"), "America/New_York");
    near(s.rise, 5 * 60 + 25);
    near(s.set, 20 * 60 + 31);
  });

  it("reports polar night and polar day", () => {
    const far = { name: "Svalbard", lat: 78.2, lon: 15.6 };
    expect(sunTimes("2026-12-21", far, "Europe/Oslo").kind).toBe("polar-night");
    expect(sunTimes("2026-06-21", far, "Europe/Oslo").kind).toBe("polar-day");
  });
});

describe("placeForZone", () => {
  it("knows common zones", () => {
    expect(placeForZone("Australia/Melbourne").name).toBe("Melbourne");
  });
  it("falls back to the equator at the zone's longitude", () => {
    const p = placeForZone("Asia/Kathmandu", new Date("2026-12-11T00:00:00Z"));
    expect(p.lat).toBe(0);
    expect(p.lon).toBeCloseTo(345 / 4);
    expect(p.name).toBe("Kathmandu");
  });
});

describe("zoneOffsetMinutes", () => {
  it("follows daylight saving", () => {
    expect(zoneOffsetMinutes("Australia/Sydney", new Date("2026-12-11T00:00:00Z"))).toBe(660);
    expect(zoneOffsetMinutes("Australia/Sydney", new Date("2026-06-11T00:00:00Z"))).toBe(600);
    expect(zoneOffsetMinutes("UTC", new Date())).toBe(0);
  });
});

describe("sky", () => {
  it("orders the colours through the day", () => {
    const stops = skyStops({ kind: "normal", rise: 339, set: 1198 });
    expect(stops.map((s) => s[0])).toEqual(["night", "dawn", "day", "day", "golden", "dusk", "night"]);
    for (let i = 1; i < stops.length; i++) expect(stops[i][1]).toBeGreaterThan(stops[i - 1][1]);
  });
  it("paints one colour on polar days", () => {
    expect(skyGradient({ kind: "polar-night", rise: null, set: null })).toBe(
      "linear-gradient(180deg, var(--sky-night) 0.00%, var(--sky-night) 100.00%)",
    );
  });
  it("writes positions as percentages of the day", () => {
    expect(skyGradient({ kind: "normal", rise: 360, set: 1080 })).toContain("var(--sky-dawn) 25.00%");
  });
});

describe("clockText", () => {
  it("wraps past midnight", () => {
    expect(clockText(339)).toBe("5:39");
    expect(clockText(1445)).toBe("0:05");
    expect(clockText(-10)).toBe("23:50");
  });
});
