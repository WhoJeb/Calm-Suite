import { describe, expect, it } from "vitest";
import { coverage, daySegments, monthKind, segmentsOn, touches } from "./daySpans";
import { occ } from "./testing/occ";

const week = ["2027-03-22", "2027-03-23", "2027-03-24", "2027-03-25", "2027-03-26", "2027-03-27", "2027-03-28"];
const titlesPerDay = (segs: ReturnType<typeof daySegments>) => segs.map((d) => d.map((s) => s.occ.title));

describe("coverage", () => {
  it("one-day all-day event covers only its start (end is exclusive)", () => {
    expect(coverage(occ("A", "2027-03-04", "2027-03-05"))).toEqual({ first: "2027-03-04", last: "2027-03-04", days: 1 });
  });
  it("multi-day all-day event ends the day before its end date", () => {
    expect(coverage(occ("A", "2027-03-04", "2027-03-07"))).toMatchObject({ last: "2027-03-06", days: 3 });
  });
  it("all-day event with end <= start covers its start day", () => {
    expect(coverage(occ("A", "2027-03-04", "2027-03-04"))).toMatchObject({ last: "2027-03-04", days: 1 });
  });
  it("timed event ending exactly at midnight does not cover the next day", () => {
    expect(coverage(occ("A", "2027-03-04T22:00:00", "2027-03-05T00:00:00"))).toMatchObject({ last: "2027-03-04", days: 1 });
  });
  it("timed event ending one minute after midnight does cover it", () => {
    expect(coverage(occ("A", "2027-03-04T22:00:00", "2027-03-05T00:01:00"))).toMatchObject({ last: "2027-03-05", days: 2 });
  });
  it("zero-length and inverted timed events cover their start day", () => {
    expect(coverage(occ("A", "2027-03-04T00:00:00", "2027-03-04T00:00:00")).last).toBe("2027-03-04");
    expect(coverage(occ("A", "2027-03-04T10:00:00", "2027-03-04T09:00:00")).last).toBe("2027-03-04");
  });
  it("accepts times without seconds", () => {
    expect(coverage(occ("A", "2027-03-04T23:00", "2027-03-05T01:00")).days).toBe(2);
  });
});

describe("touches", () => {
  it("respects exclusive ends", () => {
    const a = occ("A", "2027-03-04", "2027-03-05");
    expect(touches(a, "2027-03-04")).toBe(true);
    expect(touches(a, "2027-03-05")).toBe(false);
    expect(touches(a, "2027-03-03")).toBe(false);
  });
});

describe("monthKind", () => {
  it("all-day is a banner", () => expect(monthKind(occ("A", "2027-03-04", "2027-03-05"))).toBe("banner"));
  it("same-day timed is a line", () =>
    expect(monthKind(occ("A", "2027-03-04T09:00:00", "2027-03-04T10:00:00"))).toBe("line"));
  it("overnight (one midnight, < 24 h) is a line", () =>
    expect(monthKind(occ("A", "2027-03-04T22:00:00", "2027-03-05T02:00:00"))).toBe("line"));
  it("24 h or more is a banner even across one midnight", () =>
    expect(monthKind(occ("A", "2027-03-04T10:00:00", "2027-03-05T10:00:00"))).toBe("banner"));
  it("covering 3+ days is a banner", () =>
    expect(monthKind(occ("A", "2027-03-04T23:00:00", "2027-03-06T01:00:00"))).toBe("banner"));
  it("ending at midnight the next day stays a line", () =>
    expect(monthKind(occ("A", "2027-03-04T09:00:00", "2027-03-05T00:00:00"))).toBe("line"));
});

describe("daySegments", () => {
  it("puts a same-day timed event only on its day, unclipped", () => {
    const a = occ("A", "2027-03-23T09:00:00", "2027-03-23T10:00:00");
    const segs = daySegments([a], week);
    expect(titlesPerDay(segs)).toEqual([[], ["A"], [], [], [], [], []]);
    expect(segs[1][0]).toMatchObject({
      start: "2027-03-23T09:00:00", end: "2027-03-23T10:00:00", continuesBefore: false, continuesAfter: false, allDay: false,
    });
  });

  it("splits an overnight event over both days, clipped at midnight", () => {
    const a = occ("Night", "2027-03-24T22:00:00", "2027-03-25T02:00:00");
    const segs = daySegments([a], week);
    expect(titlesPerDay(segs)).toEqual([[], [], ["Night"], ["Night"], [], [], []]);
    expect(segs[2][0]).toMatchObject({ start: "2027-03-24T22:00:00", end: "2027-03-25T00:00:00", continuesBefore: false, continuesAfter: true });
    expect(segs[3][0]).toMatchObject({ start: "2027-03-25T00:00:00", end: "2027-03-25T02:00:00", continuesBefore: true, continuesAfter: false });
  });

  it("covers every day of a multi-day timed event", () => {
    const a = occ("Trip", "2027-03-22T15:00:00", "2027-03-25T11:00:00");
    const segs = daySegments([a], week);
    expect(titlesPerDay(segs).map((d) => d.length)).toEqual([1, 1, 1, 1, 0, 0, 0]);
    expect(segs[1][0]).toMatchObject({ start: "2027-03-23T00:00:00", end: "2027-03-24T00:00:00", continuesBefore: true, continuesAfter: true });
  });

  it("includes events that started before the visible range", () => {
    const timed = occ("Conf", "2027-03-19T09:00:00", "2027-03-23T17:00:00");
    const allDay = occ("Holiday", "2027-03-15", "2027-03-24");
    const segs = daySegments([timed, allDay], week);
    expect(titlesPerDay(segs)).toEqual([["Holiday", "Conf"], ["Holiday", "Conf"], [], [], [], [], []]);
    expect(segs[0][1].continuesBefore).toBe(true);
    expect(segs[1][1]).toMatchObject({ end: "2027-03-23T17:00:00", continuesAfter: false });
  });

  it("includes events that continue past the visible range", () => {
    const a = occ("Late", "2027-03-28T23:00:00", "2027-03-29T01:00:00");
    const segs = daySegments([a], week);
    expect(segs[6][0]).toMatchObject({ continuesAfter: true, end: "2027-03-29T00:00:00" });
  });

  it("does not put an all-day event on its exclusive end date", () => {
    const a = occ("Day", "2027-03-24", "2027-03-25");
    expect(titlesPerDay(daySegments([a], week))).toEqual([[], [], ["Day"], [], [], [], []]);
  });

  it("does not put a timed event ending at 00:00 on the next day", () => {
    const a = occ("Eve", "2027-03-24T20:00:00", "2027-03-25T00:00:00");
    const segs = daySegments([a], week);
    expect(titlesPerDay(segs)).toEqual([[], [], ["Eve"], [], [], [], []]);
    expect(segs[2][0].continuesAfter).toBe(false);
  });

  it("ignores events entirely outside the range", () => {
    const before = occ("B", "2027-03-20T09:00:00", "2027-03-22T00:00:00");
    const after = occ("A", "2027-03-29", "2027-03-30");
    expect(daySegments([before, after], week).flat()).toEqual([]);
  });

  it("works over a DST change: days are calendar days, not 24 h blocks", () => {
    // 28 March 2027 is the UK clocks-forward day (a 23-hour day locally). The
    // strings are local times, so the segment is simply 00:00 → 00:00.
    const a = occ("Weekend", "2027-03-27T20:00:00", "2027-03-29T08:00:00");
    const segs = daySegments([a], ["2027-03-27", "2027-03-28", "2027-03-29"]);
    expect(segs[1][0]).toMatchObject({ start: "2027-03-28T00:00:00", end: "2027-03-29T00:00:00" });
    expect(segs.map((d) => d.length)).toEqual([1, 1, 1]);
  });

  it("orders all-day first, then by start, then longer first, then title", () => {
    const list = [
      occ("Late", "2027-03-23T15:00:00", "2027-03-23T16:00:00"),
      occ("Short", "2027-03-23T09:00:00", "2027-03-23T09:30:00"),
      occ("Long", "2027-03-23T09:00:00", "2027-03-23T11:00:00"),
      occ("Holiday", "2027-03-23", "2027-03-24"),
      occ("Night", "2027-03-22T23:00:00", "2027-03-23T01:00:00"),
    ];
    expect(segmentsOn(list, "2027-03-23").map((s) => s.occ.title)).toEqual(["Holiday", "Night", "Long", "Short", "Late"]);
  });

  it("handles a non-contiguous day list", () => {
    const a = occ("Trip", "2027-03-22", "2027-03-29");
    const segs = daySegments([a], ["2027-03-28", "2027-03-22"]);
    expect(segs.map((d) => d.length)).toEqual([1, 1]);
  });
});
