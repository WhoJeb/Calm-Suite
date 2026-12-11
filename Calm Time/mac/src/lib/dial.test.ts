import { describe, expect, it } from "vitest";
import { dayBounds, dialArcs, dialGradient, ringGradient } from "./dial";

const DAY = "2026-12-11";
/** Local time on DAY (or another day) as an ISO instant. */
const at = (hm: string, day = DAY) => {
  const [y, m, d] = day.split("-").map(Number);
  const [h, min] = hm.split(":").map(Number);
  return new Date(y, m - 1, d, h, min).toISOString();
};
const ms = (hm: string, day = DAY) => Date.parse(at(hm, day));

describe("dialArcs", () => {
  it("puts 00:00 at the top and 06:00 a quarter of the way round", () => {
    const arcs = dialArcs([{ start_at: at("00:00"), stop_at: at("06:00"), colour: "red" }], DAY, ms("23:00"));
    expect(arcs).toEqual([{ from: 0, to: 90, colour: "red" }]);
  });

  it("sorts entries and drops other days", () => {
    const arcs = dialArcs(
      [
        { start_at: at("12:00"), stop_at: at("13:00"), colour: "b" },
        { start_at: at("09:00"), stop_at: at("10:00"), colour: "a" },
        { start_at: at("09:00", "2026-12-10"), stop_at: at("10:00", "2026-12-10"), colour: "x" },
      ],
      DAY,
      ms("23:00"),
    );
    expect(arcs).toEqual([
      { from: 135, to: 150, colour: "a" },
      { from: 180, to: 195, colour: "b" },
    ]);
  });

  it("clips an entry that crosses midnight to this day's part", () => {
    const into = dialArcs([{ start_at: at("22:00", "2026-12-10"), stop_at: at("02:00"), colour: "c" }], DAY, ms("23:00"));
    expect(into).toEqual([{ from: 0, to: 30, colour: "c" }]);
    const outOf = dialArcs([{ start_at: at("22:00"), stop_at: at("02:00", "2026-12-12"), colour: "c" }], DAY, ms("23:00"));
    expect(outOf).toEqual([{ from: 330, to: 360, colour: "c" }]);
  });

  it("ends a running entry at now", () => {
    const arcs = dialArcs([{ start_at: at("14:00"), stop_at: null, colour: "run" }], DAY, ms("15:00"));
    expect(arcs).toEqual([{ from: 210, to: 225, colour: "run" }]);
  });

  it("ends a running entry from yesterday at midnight on yesterday's dial", () => {
    const arcs = dialArcs([{ start_at: at("23:00", "2026-12-10"), stop_at: null, colour: "run" }], "2026-12-10", ms("01:00"));
    expect(arcs).toEqual([{ from: 345, to: 360, colour: "run" }]);
  });

  it("lets the earlier entry keep an overlap and drops one fully covered", () => {
    const arcs = dialArcs(
      [
        { start_at: at("09:00"), stop_at: at("11:00"), colour: "a" },
        { start_at: at("10:00"), stop_at: at("12:00"), colour: "b" },
        { start_at: at("09:30"), stop_at: at("10:30"), colour: "c" },
      ],
      DAY,
      ms("23:00"),
    );
    expect(arcs).toEqual([
      { from: 135, to: 165, colour: "a" },
      { from: 165, to: 180, colour: "b" },
    ]);
  });

  it("ignores empty and future entries", () => {
    const arcs = dialArcs(
      [
        { start_at: at("09:00"), stop_at: at("09:00"), colour: "a" },
        { start_at: at("16:00"), stop_at: null, colour: "b" },
      ],
      DAY,
      ms("15:00"),
    );
    expect(arcs).toEqual([]);
  });
});

describe("dayBounds", () => {
  it("is local midnight to local midnight", () => {
    const [a, b] = dayBounds(DAY);
    expect(new Date(a).getHours()).toBe(0);
    expect(new Date(b).getDate()).toBe(12);
  });
});

describe("dialGradient", () => {
  it("fills the gaps with the track", () => {
    expect(dialGradient([{ from: 90, to: 180, colour: "red" }], "grey")).toBe("conic-gradient(grey 0deg 90deg, red 90deg 180deg, grey 180deg 360deg)");
  });
  it("is all track when there are no arcs", () => {
    expect(dialGradient([], "grey")).toBe("conic-gradient(grey 0deg 360deg)");
  });
  it("adds no trailing track when the last arc ends at midnight", () => {
    expect(dialGradient([{ from: 0, to: 360, colour: "red" }], "grey")).toBe("conic-gradient(red 0deg 360deg)");
  });
});

describe("ringGradient", () => {
  it("fills the fraction and clamps it", () => {
    expect(ringGradient(0.5, "ink", "track")).toBe("conic-gradient(ink 0deg 180deg, track 180deg 360deg)");
    expect(ringGradient(2, "ink", "track")).toBe("conic-gradient(ink 0deg 360deg, track 360deg 360deg)");
    expect(ringGradient(NaN, "ink", "track")).toBe("conic-gradient(ink 0deg 0deg, track 0deg 360deg)");
  });
});
