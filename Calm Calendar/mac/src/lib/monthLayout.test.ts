import { describe, expect, it } from "vitest";
import { layoutWeek } from "./monthLayout";
import { occ } from "./testing/occ";

const week = ["2027-03-22", "2027-03-23", "2027-03-24", "2027-03-25", "2027-03-26", "2027-03-27", "2027-03-28"];
const opts = { month: 3, today: "2027-03-24", maxLines: Infinity };

describe("layoutWeek: banners", () => {
  it("packs non-overlapping banners into one lane and overlapping ones into separate lanes", () => {
    const a = occ("A", "2027-03-22", "2027-03-24"); // Mon-Tue
    const b = occ("B", "2027-03-24", "2027-03-26"); // Wed-Thu
    const c = occ("C", "2027-03-23", "2027-03-25"); // Tue-Wed, overlaps both
    const { banners, lanes } = layoutWeek(week, [a, b, c], opts);
    const by = Object.fromEntries(banners.map((x) => [x.occ.title, x]));
    expect(lanes).toBe(2);
    expect(by.A).toMatchObject({ lane: 0, startCol: 0, endCol: 2 });
    expect(by.C).toMatchObject({ lane: 1, startCol: 1, endCol: 3 });
    expect(by.B).toMatchObject({ lane: 0, startCol: 2, endCol: 4 });
  });

  it("gives longer banners the top lane when they start the same day", () => {
    const short = occ("Short", "2027-03-22", "2027-03-23");
    const long = occ("Long", "2027-03-22", "2027-03-27");
    const { banners } = layoutWeek(week, [short, long], opts);
    expect(banners.find((b) => b.occ.title === "Long")!.lane).toBe(0);
  });

  it("clips banners to the week and marks continuation", () => {
    const a = occ("Span", "2027-03-18", "2027-04-02");
    const [b] = layoutWeek(week, [a], opts).banners;
    expect(b).toMatchObject({ startCol: 0, endCol: 7, continuesBefore: true, continuesAfter: true });
  });

  it("does not draw an all-day event on its exclusive end date", () => {
    const a = occ("Weekend", "2027-03-27", "2027-03-29"); // Sat-Sun
    const [b] = layoutWeek(week, [a], opts).banners;
    expect(b).toMatchObject({ startCol: 5, endCol: 7, continuesAfter: false });
    const next = ["2027-03-29", "2027-03-30", "2027-03-31", "2027-04-01", "2027-04-02", "2027-04-03", "2027-04-04"];
    expect(layoutWeek(next, [a], opts).banners).toEqual([]);
  });

  it("draws multi-day timed events as banners, with a time only in their first week", () => {
    const trip = occ("Trip", "2027-03-26T15:00:00", "2027-03-31T11:00:00");
    const [b] = layoutWeek(week, [trip], opts).banners;
    expect(b).toMatchObject({ startCol: 4, endCol: 7, showTime: true, continuesAfter: true });
    const next = ["2027-03-29", "2027-03-30", "2027-03-31", "2027-04-01", "2027-04-02", "2027-04-03", "2027-04-04"];
    const [b2] = layoutWeek(next, [trip], opts).banners;
    expect(b2).toMatchObject({ startCol: 0, endCol: 3, showTime: false, continuesBefore: true, continuesAfter: false });
    // A banner is not also listed as a timed line.
    expect(layoutWeek(week, [trip], opts).days.every((d) => d.timed.length === 0)).toBe(true);
  });

  it("shows timed events that started before the visible week (bug 6)", () => {
    const conf = occ("Conf", "2027-03-19T09:00:00", "2027-03-23T17:00:00");
    const [b] = layoutWeek(week, [conf], opts).banners;
    expect(b).toMatchObject({ startCol: 0, endCol: 2, continuesBefore: true, showTime: false });
  });
});

describe("layoutWeek: timed lines", () => {
  it("shows an overnight event on both days (bug 6)", () => {
    const night = occ("Night", "2027-03-24T22:00:00", "2027-03-25T02:00:00");
    const { days, banners } = layoutWeek(week, [night], opts);
    expect(banners).toEqual([]);
    expect(days.map((d) => d.timed.length)).toEqual([0, 0, 1, 1, 0, 0, 0]);
    expect(days[2].timed[0].continuesAfter).toBe(true);
    expect(days[3].timed[0].continuesBefore).toBe(true);
  });

  it("shows an overnight event from the previous week on Monday", () => {
    const night = occ("Night", "2027-03-21T23:00:00", "2027-03-22T01:00:00");
    expect(layoutWeek(week, [night], opts).days[0].timed.map((s) => s.occ.title)).toEqual(["Night"]);
  });

  it("sorts lines by start time", () => {
    const list = [occ("B", "2027-03-23T15:00:00", "2027-03-23T16:00:00"), occ("A", "2027-03-23T09:00:00", "2027-03-23T10:00:00")];
    expect(layoutWeek(week, list, opts).days[1].timed.map((s) => s.occ.title)).toEqual(["A", "B"]);
  });

  it("flags in-month, today and weekend days", () => {
    const { days } = layoutWeek(["2027-03-29", "2027-03-30", "2027-03-31", "2027-04-01", "2027-04-02", "2027-04-03", "2027-04-04"], [], opts);
    expect(days.map((d) => d.inMonth)).toEqual([true, true, true, false, false, false, false]);
    expect(days.map((d) => d.isWeekend)).toEqual([false, false, false, false, false, true, true]);
    expect(layoutWeek(week, [], opts).days[2].isToday).toBe(true);
  });
});

describe("layoutWeek: '+ N more' overflow", () => {
  const timed = (n: number, date = "2027-03-23") =>
    Array.from({ length: n }, (_, i) => occ(`T${i}`, `${date}T${String(8 + i).padStart(2, "0")}:00:00`, `${date}T${String(8 + i).padStart(2, "0")}:30:00`));

  it("shows everything when it fits", () => {
    const d = layoutWeek(week, timed(3), { ...opts, maxLines: 3 }).days[1];
    expect(d.timed).toHaveLength(3);
    expect(d.more).toBe(0);
  });

  it("keeps one line for '+ N more' when it doesn't fit", () => {
    const d = layoutWeek(week, timed(5), { ...opts, maxLines: 3 }).days[1];
    expect(d.timed.map((s) => s.occ.title)).toEqual(["T0", "T1"]);
    expect(d.more).toBe(3);
    expect(d.all).toHaveLength(5);
  });

  it("limits banner lanes and counts hidden banners per day", () => {
    const banners = [
      occ("A", "2027-03-22", "2027-03-29"),
      occ("B", "2027-03-22", "2027-03-25"),
      occ("C", "2027-03-23", "2027-03-24"),
    ];
    const lay = layoutWeek(week, banners, { ...opts, maxLines: 2 });
    expect(lay.lanes).toBe(1); // leaves room for one other line
    expect(lay.banners.map((b) => b.occ.title)).toEqual(["A"]);
    expect(lay.days.map((d) => d.more)).toEqual([1, 2, 1, 0, 0, 0, 0]);
  });

  it("combines hidden banners and timed overflow", () => {
    const list = [occ("A", "2027-03-23", "2027-03-24"), occ("B", "2027-03-23", "2027-03-24"), ...timed(2)];
    const d = layoutWeek(week, list, { ...opts, maxLines: 2 }).days[1];
    // 1 lane shown (A), 1 slot left: used by "+ N more" = B + 2 timed.
    expect(d.timed).toHaveLength(0);
    expect(d.more).toBe(3);
  });

  it("with maxLines 1 shows no banners and only the '+ N more' line", () => {
    const lay = layoutWeek(week, [occ("A", "2027-03-23", "2027-03-24")], { ...opts, maxLines: 1 });
    expect(lay.lanes).toBe(0);
    expect(lay.days[1].more).toBe(1);
  });
});
