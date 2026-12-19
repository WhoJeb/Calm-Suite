import { describe, expect, it } from "vitest";
import { isoWeek, periodRange, rangeEyebrow, rangeTitle, shiftAnchor } from "./period";

const TODAY = "2026-12-19"; // a Saturday

describe("periodRange", () => {
  it("covers the day, week, month or year around the anchor", () => {
    expect(periodRange("day", TODAY)).toEqual([TODAY, TODAY]);
    expect(periodRange("week", TODAY)).toEqual(["2026-12-14", "2026-12-20"]);
    expect(periodRange("week", TODAY, 7)).toEqual(["2026-12-13", "2026-12-19"]);
    expect(periodRange("month", "2026-02-10")).toEqual(["2026-02-01", "2026-02-28"]);
    expect(periodRange("year", TODAY)).toEqual(["2026-01-01", "2026-12-31"]);
  });
});

describe("shiftAnchor", () => {
  it("steps by one period either way", () => {
    expect(shiftAnchor("day", TODAY, -1)).toBe("2026-12-18");
    expect(shiftAnchor("week", TODAY, 1)).toBe("2026-12-26");
    expect(shiftAnchor("month", "2026-12-31", 1)).toBe("2027-01-01");
    expect(shiftAnchor("month", "2026-01-15", -1)).toBe("2025-12-01");
    expect(shiftAnchor("year", TODAY, -1)).toBe("2025-01-01");
  });
});

describe("isoWeek", () => {
  it("numbers weeks the ISO way", () => {
    expect(isoWeek("2026-12-14")).toBe(51);
    expect(isoWeek("2027-01-01")).toBe(53);
    expect(isoWeek("2026-01-01")).toBe(1);
  });
});

describe("rangeTitle / rangeEyebrow", () => {
  it("writes short titles", () => {
    expect(rangeTitle("week", "2026-12-14", "2026-12-20", TODAY)).toBe("14–20 Dec");
    expect(rangeTitle("week", "2026-11-30", "2026-12-06", TODAY)).toBe("30 Nov – 6 Dec");
    expect(rangeTitle("week", "2026-12-28", "2027-01-03", TODAY)).toBe("28 Dec 2026 – 3 Jan 2027");
    expect(rangeTitle("day", TODAY, TODAY, TODAY)).toBe("Sat 19 Dec");
    expect(rangeTitle("month", "2026-12-01", "2026-12-31", TODAY)).toBe("December");
    expect(rangeTitle("month", "2025-12-01", "2025-12-31", TODAY)).toBe("December 2025");
    expect(rangeTitle("year", "2026-01-01", "2026-12-31", TODAY)).toBe("2026");
  });

  it("writes the eyebrow", () => {
    expect(rangeEyebrow("week", "2026-12-14", TODAY)).toBe("Week 51");
    expect(rangeEyebrow("day", TODAY, TODAY)).toBe("Today");
    expect(rangeEyebrow("month", "2026-12-01", TODAY)).toBe("2026");
  });
});
