import { describe, expect, it } from "vitest";
import { daySegments, segmentsOn } from "./daySpans";
import { occ } from "./testing/occ";
import {
  dayShift, dragShift, inBannerRow, invertShift, layoutBanners, layoutDay, shiftChanges, shiftedOccurrence, snap, snapDown, weekDays,
} from "./timeGrid";

const D = "2027-03-22"; // a Monday
const at = (hm: string, day = D) => `${day}T${hm}:00`;
const place = (...os: ReturnType<typeof occ>[]) =>
  Object.fromEntries(layoutDay(segmentsOn(os, D)).map((p) => [p.seg.occ.title, { top: p.top, bottom: p.bottom, col: p.col, cols: p.cols, span: p.span }]));

describe("snapping", () => {
  it("rounds to 15 minutes", () => {
    expect(snap(7)).toBe(0);
    expect(snap(8)).toBe(15);
    expect(snap(-8)).toBe(-15);
    expect(snapDown(29)).toBe(15);
  });
});

describe("which row an occurrence goes in", () => {
  it("all-day and 24 h+ timed events go to the banner row; overnight events stay in the grid", () => {
    expect(inBannerRow(occ("a", D, "2027-03-23"))).toBe(true);
    expect(inBannerRow(occ("b", at("09:00"), at("10:00")))).toBe(false);
    expect(inBannerRow(occ("c", at("22:00"), at("02:00", "2027-03-23")))).toBe(false);
    expect(inBannerRow(occ("d", at("09:00"), at("09:00", "2027-03-23")))).toBe(true);
  });
});

describe("layoutDay", () => {
  it("a single event takes the whole width", () => {
    expect(place(occ("A", at("09:00"), at("10:30")))).toEqual({ A: { top: 540, bottom: 630, col: 0, cols: 1, span: 1 } });
  });
  it("overlapping events sit side by side", () => {
    const r = place(occ("A", at("09:00"), at("11:00")), occ("B", at("10:00"), at("12:00")));
    expect(r.A).toMatchObject({ col: 0, cols: 2 });
    expect(r.B).toMatchObject({ col: 1, cols: 2 });
  });
  it("back-to-back events don't overlap", () => {
    const r = place(occ("A", at("09:00"), at("10:00")), occ("B", at("10:00"), at("11:00")));
    expect(r.A.cols).toBe(1);
    expect(r.B.cols).toBe(1);
  });
  it("a freed column is reused, and the cluster shares its column count", () => {
    const r = place(
      occ("A", at("09:00"), at("12:00")),
      occ("B", at("09:00"), at("10:00")),
      occ("C", at("10:00"), at("11:00")),
    );
    expect(r.A).toMatchObject({ col: 0, cols: 2 });
    expect(r.B).toMatchObject({ col: 1, cols: 2 });
    expect(r.C).toMatchObject({ col: 1, cols: 2 });
  });
  it("a segment widens over columns that stay free", () => {
    const r = place(
      occ("A", at("09:00"), at("10:00")),
      occ("B", at("09:00"), at("10:00")),
      occ("C", at("09:30"), at("11:00")),
      occ("D", at("10:00"), at("11:00")),
    );
    // A, B, C take three columns; D reuses column 0 but C is in the way of widening.
    expect(r.D).toMatchObject({ col: 0, cols: 3, span: 2 });
    expect(r.C).toMatchObject({ col: 2, span: 1 });
  });
  it("separate clusters have their own widths", () => {
    const r = place(
      occ("A", at("09:00"), at("10:00")),
      occ("B", at("09:30"), at("10:00")),
      occ("C", at("14:00"), at("15:00")),
    );
    expect(r.C).toMatchObject({ cols: 1, col: 0 });
  });
  it("short events are drawn at least 20 minutes tall and don't cover each other", () => {
    const r = place(occ("A", at("09:00"), at("09:05")), occ("B", at("09:10"), at("09:15")));
    expect(r.A).toMatchObject({ cols: 2 });
    expect(layoutDay(segmentsOn([occ("A", at("09:00"), at("09:05"))], D))[0].drawnBottom).toBe(560);
  });
  it("an event near midnight is pulled up to stay readable", () => {
    const [p] = layoutDay(segmentsOn([occ("A", at("23:55"), at("23:59"))], D));
    expect(p.top).toBe(1420);
    expect(p.drawnBottom).toBe(1440);
  });
  it("overnight events are clipped per day via daySpans", () => {
    const o = occ("Late", at("22:00"), at("02:00", "2027-03-23"));
    const [mon, tue] = daySegments([o], [D, "2027-03-23"]);
    expect(layoutDay(mon)[0]).toMatchObject({ top: 1320, bottom: 1440 });
    expect(layoutDay(tue)[0]).toMatchObject({ top: 0, bottom: 120 });
  });
  it("all-day segments are ignored", () => {
    expect(layoutDay(segmentsOn([occ("A", D, "2027-03-23")], D))).toEqual([]);
  });
});

describe("layoutBanners", () => {
  const week = weekDays(D, 1);
  it("packs overlapping banners into lanes and clips to the range", () => {
    const { banners, lanes } = layoutBanners(week, [
      occ("Trip", "2027-03-20", "2027-03-24"), // Sat–Tue, starts before the week
      occ("Conf", "2027-03-23", "2027-03-26"), // Tue–Thu
      occ("Late", "2027-03-25", "2027-03-26"), // Thu
      occ("Meeting", at("09:00"), at("10:00")), // not a banner
    ]);
    expect(lanes).toBe(2);
    const by = Object.fromEntries(banners.map((b) => [b.occ.title, b]));
    expect(by.Trip).toMatchObject({ lane: 0, startCol: 0, endCol: 2, continuesBefore: true, continuesAfter: false });
    expect(by.Conf).toMatchObject({ lane: 1, startCol: 1, endCol: 4 });
    expect(by.Late).toMatchObject({ lane: 0, startCol: 3, endCol: 4 });
    expect(by.Meeting).toBeUndefined();
  });
  it("works for a single day", () => {
    const { banners, lanes } = layoutBanners([D], [occ("Trip", "2027-03-20", "2027-03-30")]);
    expect(lanes).toBe(1);
    expect(banners[0]).toMatchObject({ startCol: 0, endCol: 1, continuesBefore: true, continuesAfter: true });
  });
});

describe("weekDays", () => {
  it("starts on the configured day", () => {
    expect(weekDays("2027-03-24", 1)[0]).toBe("2027-03-22");
    expect(weekDays("2027-03-24", 0)[0]).toBe("2027-03-21");
    expect(weekDays("2027-03-21", 1)[6]).toBe("2027-03-21");
  });
});

describe("drag maths", () => {
  const o = occ("A", at("09:10"), at("10:10"));
  it("move snaps the new start and keeps the duration", () => {
    expect(dragShift(o, "move", 33)).toEqual({ startDelta: 35, endDelta: 35 }); // 09:43 → 09:45
    // Sideways only: the time stays 09:10.
    expect(dragShift(o, "move", 3, 2)).toEqual({ startDelta: 2 * 1440, endDelta: 2 * 1440 });
    expect(dragShift(o, "move", 8, 1)).toEqual({ startDelta: 1440 + 5, endDelta: 1440 + 5 });
  });
  it("resize snaps the end and keeps at least 15 minutes", () => {
    expect(dragShift(o, "resize", 22)).toEqual({ startDelta: 0, endDelta: 20 }); // 10:32 → 10:30
    expect(dragShift(o, "resize", -120)).toEqual({ startDelta: 0, endDelta: -45 }); // ends 09:25: start + 15
    expect(dragShift(o, "resize", 5)).toEqual({ startDelta: 0, endDelta: 0 });
  });
  it("edits send only what changed, in the event's own zone", () => {
    const own = { ...o, event_start: "2027-03-22T13:10:00", event_end: "2027-03-22T14:10:00" };
    expect(shiftChanges(own, { startDelta: 30, endDelta: 30 })).toEqual({ start: "2027-03-22T13:40:00", end: "2027-03-22T14:40:00" });
    expect(shiftChanges(own, { startDelta: 0, endDelta: 15 })).toEqual({ end: "2027-03-22T14:25:00" });
  });
  it("shifted occurrence and undo", () => {
    const s = { startDelta: 60 * 15, endDelta: 60 * 15 };
    const moved = shiftedOccurrence(o, s);
    expect(moved.start).toBe("2027-03-23T00:10:00");
    expect(shiftedOccurrence(moved, invertShift(s)).start).toBe("2027-03-22T09:10:00");
  });
  it("all-day events move by whole days and stay dates", () => {
    const allDay = occ("Trip", "2027-03-22", "2027-03-25");
    expect(shiftChanges(allDay, dayShift(3))).toEqual({ start: "2027-03-25", end: "2027-03-28" });
    expect(shiftedOccurrence(allDay, dayShift(-1))).toMatchObject({ start: "2027-03-21", end: "2027-03-24" });
  });
});
