import { describe, expect, it } from "vitest";
import { addDays, addMonthsClamped, daysBetween, formatRange, monthWeeks, shiftMonth, weekday } from "./dates";

describe("monthWeeks", () => {
  it("always returns 6 weeks of 7 consecutive days", () => {
    for (let m = 1; m <= 12; m++) {
      for (const ws of [0, 1]) {
        const weeks = monthWeeks(2027, m, ws);
        expect(weeks).toHaveLength(6);
        const flat = weeks.flat();
        expect(flat).toHaveLength(42);
        for (let i = 1; i < flat.length; i++) expect(daysBetween(flat[i - 1], flat[i])).toBe(1);
      }
    }
  });

  it("February 2027 (a 4-row month with Monday start) still shows 6 rows", () => {
    const weeks = monthWeeks(2027, 2, 1);
    expect(weeks).toHaveLength(6);
    expect(weeks[0][0]).toBe("2027-02-01"); // 1 Feb 2027 is a Monday
    expect(weeks[3][6]).toBe("2027-02-28");
    expect(weeks[5][6]).toBe("2027-03-14");
  });

  it("starts weeks on Monday when weekStartsOn = 1", () => {
    const weeks = monthWeeks(2027, 3, 1);
    for (const w of weeks) expect(weekday(w[0])).toBe(1);
    expect(weeks[0][0]).toBe("2027-03-01");
    // March 2027 starts on a Monday; August 2027 on a Sunday (6 leading days).
    expect(monthWeeks(2027, 8, 1)[0][0]).toBe("2027-07-26");
    expect(monthWeeks(2027, 8, 1)[0][6]).toBe("2027-08-01");
  });

  it("starts weeks on Sunday when weekStartsOn = 0", () => {
    const weeks = monthWeeks(2027, 8, 0);
    for (const w of weeks) expect(weekday(w[0])).toBe(0);
    expect(weeks[0][0]).toBe("2027-08-01");
  });

  it("contains every day of the month", () => {
    const flat = monthWeeks(2027, 12, 1).flat();
    expect(flat).toContain("2027-12-01");
    expect(flat).toContain("2027-12-31");
  });
});

describe("date helpers", () => {
  it("addDays crosses month and year boundaries", () => {
    expect(addDays("2027-12-31", 1)).toBe("2028-01-01");
    expect(addDays("2028-03-01", -1)).toBe("2028-02-29");
  });
  it("shiftMonth wraps years", () => {
    expect(shiftMonth(2027, 1, -1)).toEqual({ year: 2026, month: 12 });
    expect(shiftMonth(2027, 12, 1)).toEqual({ year: 2028, month: 1 });
  });
});

describe("ranges and months", () => {
  it("formats a week range", () => {
    expect(formatRange("2027-03-22", "2027-03-28").year).toBe("2027");
    expect(formatRange("2026-12-28", "2027-01-03").main).toContain("2026");
  });
  it("clamps the day when moving by months", () => {
    expect(addMonthsClamped("2027-01-31", 1)).toBe("2027-02-28");
    expect(addMonthsClamped("2027-03-15", -3)).toBe("2026-12-15");
  });
});

import { formatTime as _ft, normalizeTime24 as _nt } from "./dates";
describe("24-hour times", () => {
  it("formats without AM/PM", () => {
    expect(_ft("2026-12-11T09:05:00")).toBe("09:05");
    expect(_ft("2026-12-11T21:30")).toBe("21:30");
  });
  it("normalises typed times", () => {
    expect(_nt("930")).toBe("09:30");
    expect(_nt("9")).toBe("09:00");
    expect(_nt("14:3")).toBe("14:03");
    expect(_nt("2359")).toBe("23:59");
    expect(_nt("24:00")).toBeNull();
    expect(_nt("9pm")).toBeNull();
  });
});
