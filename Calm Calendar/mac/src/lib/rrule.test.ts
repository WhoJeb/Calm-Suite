import { describe, expect, it } from "vitest";
import { buildRule, defaultSpec, describeRule, followStart, parseRule, repeatPresets } from "./rrule";

// 2026-12-19 is a Saturday (3rd Saturday; not the last week: 19 + 7 = 26 <= 31).
// 2026-12-28 is a Monday in the last week of December.
const SAT = "2026-12-19";
const MON_LAST = "2026-12-28";

describe("buildRule", () => {
  it("leaves BYDAY out for a weekly rule on the start's own day", () => {
    expect(buildRule(defaultSpec(SAT), SAT)).toBe("FREQ=WEEKLY");
  });
  it("writes interval, weekdays in Monday order, and an end", () => {
    const spec = { ...defaultSpec(SAT), interval: 2, byDay: ["TH", "MO"], end: { kind: "count" as const, count: 10 } };
    expect(buildRule(spec, SAT)).toBe("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=10");
  });
  it("writes a date-only UNTIL", () => {
    const spec = { ...defaultSpec(SAT, "DAILY"), end: { kind: "until" as const, date: "2027-02-18" } };
    expect(buildRule(spec, SAT)).toBe("FREQ=DAILY;UNTIL=20270218");
  });
  it("writes the monthly modes", () => {
    expect(buildRule({ ...defaultSpec(SAT, "MONTHLY"), monthMode: "day" }, SAT)).toBe("FREQ=MONTHLY");
    expect(buildRule({ ...defaultSpec(SAT, "MONTHLY"), monthMode: "nth" }, SAT)).toBe("FREQ=MONTHLY;BYDAY=3SA");
    expect(buildRule({ ...defaultSpec(MON_LAST, "MONTHLY"), monthMode: "last" }, MON_LAST)).toBe("FREQ=MONTHLY;BYDAY=-1MO");
  });
});

describe("parseRule", () => {
  it("round-trips what buildRule writes", () => {
    for (const rule of [
      "FREQ=DAILY",
      "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=10",
      "FREQ=MONTHLY;BYDAY=3SA",
      "FREQ=YEARLY;UNTIL=20300101",
    ]) {
      expect(buildRule(parseRule(rule, SAT)!, SAT)).toBe(rule);
    }
  });
  it("accepts a UTC UNTIL and keeps its date", () => {
    expect(parseRule("FREQ=DAILY;UNTIL=20270110T085959Z", SAT)?.end).toEqual({ kind: "until", date: "2027-01-10" });
  });
  it("gives null for rules it can't show", () => {
    expect(parseRule("FREQ=HOURLY", SAT)).toBeNull();
    expect(parseRule("FREQ=MONTHLY;BYDAY=2TU", SAT)).toBeNull();
    expect(parseRule("FREQ=YEARLY;BYWEEKNO=20", SAT)).toBeNull();
    expect(parseRule("FREQ=MONTHLY;BYMONTHDAY=3", SAT)).toBeNull();
  });
});

describe("describeRule", () => {
  it("says it plainly", () => {
    expect(describeRule(null, SAT)).toBe("Does not repeat");
    expect(describeRule("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", SAT)).toBe("Every weekday");
    expect(describeRule("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=10", SAT)).toMatch(/^Every 2 weeks on Mon and Thu, 10 times$/);
    expect(describeRule("FREQ=MONTHLY;BYDAY=3SA", SAT)).toBe("Every month on the 3rd Saturday");
    expect(describeRule("FREQ=MONTHLY", SAT)).toBe("Every month on day 19");
    expect(describeRule("FREQ=SECONDLY", SAT)).toBe("Custom rule");
  });
});

describe("repeatPresets", () => {
  it("offers last-weekday only in the last week", () => {
    expect(repeatPresets(SAT).some((p) => p.key === "last")).toBe(false);
    expect(repeatPresets(MON_LAST).some((p) => p.key === "last")).toBe(true);
  });
});

describe("followStart", () => {
  it("moves a single-day weekly rule to the new weekday", () => {
    expect(followStart("FREQ=WEEKLY;COUNT=4", SAT, "2026-12-21")).toBe("FREQ=WEEKLY;COUNT=4");
    expect(followStart("FREQ=WEEKLY;BYDAY=MO,SA", SAT, "2026-12-20")).toBe("FREQ=WEEKLY;BYDAY=MO,SU");
  });
  it("leaves rules it doesn't understand alone", () => {
    expect(followStart("FREQ=MONTHLY;BYMONTHDAY=1,15", SAT, "2026-12-20")).toBe("FREQ=MONTHLY;BYMONTHDAY=1,15");
  });
});
