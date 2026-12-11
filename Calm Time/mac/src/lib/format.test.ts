import { describe, expect, it } from "vitest";
import {
  addDays, centsToDollars, dayHeading, daysBetween, dollarsToCents, hmm, hours, isoFromLocal, isoWeekday,
  money, moneyShort, monthEndOf, normaliseClock, weekStartOf, clock,
} from "./format";

describe("durations and money", () => {
  it("shows hours and minutes, never seconds", () => {
    expect(hmm(0)).toBe("0:00");
    expect(hmm(59)).toBe("0:00");
    expect(hmm(6120 + 59)).toBe("1:42");
    expect(hmm(31 * 3600 + 20 * 60)).toBe("31:20");
  });
  it("formats goals", () => {
    expect(hours(2400)).toBe("40h");
    expect(hours(450)).toBe("7.5h");
  });
  it("formats A$ amounts", () => {
    expect(money(240800)).toBe("A$2,408.00");
    expect(money(3333)).toBe("A$33.33");
    expect(moneyShort(7149)).toBe("A$71");
    expect(moneyShort(7150)).toBe("A$72");
    expect(moneyShort(240850)).toBe("A$2,409");
    expect(moneyShort(123456789)).toBe("A$1,234,568");
  });
  it("converts dollars typed in a field", () => {
    expect(dollarsToCents("100")).toBe(10000);
    expect(dollarsToCents("A$125.5")).toBe(12550);
    expect(dollarsToCents("")).toBe(null);
    expect(dollarsToCents("abc")).toBe(undefined);
    expect(centsToDollars(10000)).toBe("100");
    expect(centsToDollars(12550)).toBe("125.50");
  });
});

describe("dates", () => {
  it("walks days and weeks", () => {
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
    expect(isoWeekday("2026-12-11")).toBe(5);
    expect(weekStartOf("2026-12-13")).toBe("2026-12-07");
    expect(weekStartOf("2026-12-07")).toBe("2026-12-07");
    expect(weekStartOf("2026-12-13", 7)).toBe("2026-12-13");
    expect(monthEndOf("2027-02-10")).toBe("2027-02-28");
    expect(daysBetween("2026-12-07", "2026-12-13")).toHaveLength(7);
  });
  it("names days", () => {
    expect(dayHeading("2026-12-11", "2026-12-11")).toBe("Friday 11 December");
    expect(dayHeading("2025-12-11", "2026-12-11")).toBe("Thursday 11 December 2025");
  });
  it("round-trips local clock times", () => {
    const iso = isoFromLocal("2026-12-11", "09:58");
    expect(iso).toMatch(/Z$/);
    expect(clock(iso)).toBe("09:58");
  });
  it("reads typed times", () => {
    expect(normaliseClock("9")).toBe("09:00");
    expect(normaliseClock("9:5")).toBe("09:05");
    expect(normaliseClock("1730")).toBe("17:30");
    expect(normaliseClock("25:00")).toBe(null);
  });
});
