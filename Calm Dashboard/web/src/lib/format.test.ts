import { describe, expect, it } from "vitest";
import {
  amount,
  capitalise,
  change,
  clock,
  clockRange,
  clockSeconds,
  countWord,
  currencySymbol,
  dateLabel,
  dateLong,
  dateSpan,
  dayOf,
  daysBetween,
  eventShortTitle,
  hm,
  hmCompact,
  hms,
  hourlyRate,
  inTime,
  localDate,
  localParts,
  minutesShort,
  money,
  percent,
  percent1,
  plural,
  shortName,
  tMinus,
  weekdayLong,
  weekdayShort,
} from "./format";

const SYD = "Australia/Sydney";

describe("durations", () => {
  it("formats h:mm, flooring to the minute", () => {
    expect(hm(0)).toBe("0:00");
    expect(hm(3000)).toBe("0:50");
    expect(hm(3059)).toBe("0:50");
    expect(hm(25800)).toBe("7:10");
    expect(hm(135600)).toBe("37:40");
    expect(hm(33120)).toBe("9:12");
    expect(hm(-1200)).toBe("-0:20");
    expect(hm(-30)).toBe("0:00");
  });
  it("formats h:mm:ss", () => {
    expect(hms(3007)).toBe("0:50:07");
    expect(hms(-5)).toBe("0:00:00");
  });
  it("formats compact spans", () => {
    expect(hmCompact(11520)).toBe("3h12");
    expect(hmCompact(3600)).toBe("1h00");
    expect(hmCompact(2520)).toBe("42 min");
    expect(minutesShort(2880)).toBe("48m");
    expect(minutesShort(4320)).toBe("1h12");
  });
  it("counts down, rounding up", () => {
    expect(inTime(2520)).toBe("in 42 min");
    expect(inTime(2519)).toBe("in 42 min");
    expect(inTime(2461)).toBe("in 42 min");
    expect(inTime(3900)).toBe("in 1h05");
    expect(inTime(30)).toBe("in 1 min");
    expect(inTime(0)).toBe("now");
    expect(inTime(-60)).toBe("now");
  });
});

describe("money", () => {
  it("uses whole units and the currency's symbol", () => {
    expect(money(38333, "AUD")).toBe("A$383");
    expect(money(191667, "AUD")).toBe("A$1,917");
    expect(money(1250, "USD")).toBe("$13");
    expect(money(4000, "EUR")).toBe("€40");
  });
  it("falls back for unknown currency codes", () => {
    expect(money(1000, "nope")).toBe("nope 10");
  });
  it("finds a whole hourly rate", () => {
    expect(hourlyRate(38333, 13800, "AUD")).toBe("A$100");
    expect(hourlyRate(0, 13800, "AUD")).toBeNull();
    expect(hourlyRate(1000, 0, "AUD")).toBeNull();
    expect(hourlyRate(10000, 4321, "AUD")).toBeNull(); // A$83.31/h: no single rate
  });
});

describe("clock times in the snapshot's zone", () => {
  it("reads wall-clock time in the zone, not the machine's", () => {
    expect(clock("2026-12-12T02:48:00+11:00", SYD)).toBe("02:48");
    expect(clock("2026-12-11T15:48:00Z", SYD)).toBe("02:48");
    expect(clock("2026-12-12T02:48:00+11:00", "Europe/London")).toBe("15:48");
    expect(clock(Date.parse("2026-12-11T13:30:00+11:00"), SYD)).toBe("13:30");
  });
  it("formats ranges over midnight", () => {
    expect(clockRange("2026-12-11T23:55:00+11:00", "2026-12-12T01:58:00+11:00", SYD)).toBe("23:55–01:58");
  });
  it("finds the local date and weekday", () => {
    expect(localDate("2026-12-11T14:00:00Z", SYD)).toBe("2026-12-12");
    expect(localParts("2026-12-12T00:00:00+11:00", SYD)).toMatchObject({ hour: 0, minute: 0, weekday: 6 });
    expect(dayOf("2026-12-12T02:48:00+11:00", SYD)).toBe("Sat 12 Dec");
  });
  it("handles daylight saving", () => {
    expect(clock("2026-06-01T02:48:00+10:00", SYD)).toBe("02:48");
  });
});

describe("dates", () => {
  it("names days", () => {
    expect(dateLabel("2026-12-08")).toBe("Tue 8 Dec");
    expect(weekdayShort("2026-12-07")).toBe("Mon");
    expect(weekdayShort("2026-12-13")).toBe("Sun");
    expect(weekdayLong("2026-12-11")).toBe("Friday");
  });
  it("counts days", () => {
    expect(daysBetween("2026-12-08", "2026-12-11")).toBe(3);
    expect(daysBetween("2026-12-31", "2027-01-01")).toBe(1);
    expect(daysBetween("2026-12-11", "2026-12-11")).toBe(0);
  });
});

describe("numbers and words", () => {
  it("formats ratios and changes", () => {
    expect(percent(0.889)).toBe("89%");
    expect(percent(1.575)).toBe("158%");
    expect(change(24600, 18600)).toBe("+32%");
    expect(change(6000, 7200)).toBe("-17%");
    expect(change(100, 100)).toBe("±0%");
    expect(change(100, 0)).toBeNull();
  });
  it("writes small words", () => {
    expect(countWord(5)).toBe("Five");
    expect(countWord(9)).toBe("9");
    expect(plural(1, "day")).toBe("1 day");
    expect(plural(23, "day")).toBe("23 days");
    expect(shortName("Fjord Labs")).toBe("Fjord");
    expect(capitalise("couldn't reach calm-server")).toBe("Couldn't reach calm-server");
  });
  it("drops a commitment prefix from event titles", () => {
    expect(eventShortTitle("Reading — Pachinko", "Reading")).toBe("Pachinko");
    expect(eventShortTitle("reading: Pachinko", "Reading")).toBe("Pachinko");
    expect(eventShortTitle("Reading", "Reading")).toBe("Reading");
    expect(eventShortTitle("Call · Mikkel", null)).toBe("Call · Mikkel");
    expect(eventShortTitle("Readingroom tour", "Reading")).toBe("Readingroom tour");
  });
});

describe("helpers for Logbook and Telemetry", () => {
  it("writes report dates and week spans", () => {
    expect(dateLong("2026-12-11")).toBe("Friday 11 December");
    expect(dateSpan("2026-12-07", "2026-12-13")).toBe("Mon 7 – Sun 13");
    expect(dateSpan("2026-12-28", "2027-01-03")).toBe("Mon 28 Dec – Sun 3 Jan");
  });
  it("writes bare amounts, currency symbols and one-decimal percentages", () => {
    expect(amount(23333)).toBe("233");
    expect(amount(191667)).toBe("1,917");
    expect(currencySymbol("AUD")).toBe("A$");
    expect(currencySymbol("USD")).toBe("$");
    expect(currencySymbol("??")).toBe("??");
    expect(percent1(135600 / 144000)).toBe("94.2%");
    expect(percent1(1)).toBe("100.0%");
  });
  it("counts down T-minus, rounding up", () => {
    expect(tMinus(42 * 60)).toBe("T−42m");
    expect(tMinus(41 * 60 + 1)).toBe("T−42m");
    expect(tMinus(65 * 60)).toBe("T−1h05");
    expect(tMinus(0)).toBe("T−0m");
  });
  it("reads the clock with seconds in the zone", () => {
    expect(clockSeconds(Date.parse("2026-12-12T02:48:07+11:00"), SYD)).toBe("02:48:07");
  });
});
