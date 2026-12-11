import { describe, expect, it } from "vitest";
import { fixture } from "./fixtures";
import { clockRange, hm } from "./format";
import {
  commitmentState,
  estimateLines,
  goalMarks,
  hourGrid,
  ledger,
  projectLines,
  streakCells,
  weekDays,
  type LedgerRow,
  isHeldOut,
} from "./shift";
import type { Snapshot } from "./snapshot";
import { live, ms } from "./time";

const NOW = ms("2026-12-12T02:48:00+11:00");
const TZ = "Australia/Sydney";
const fri = () => fixture("friday")!;
const line = (r: LedgerRow) => `${r.kind} ${clockRange(r.start, r.end ?? NOW, TZ)}`;

describe("ledger", () => {
  it("merges entries, events and gaps in time order, events first on a tie", () => {
    const rows = ledger(fri(), NOW);
    expect(rows.map(line)).toEqual([
      "event 13:30–14:30",
      "entry 13:40–14:25",
      "gap 14:25–15:00",
      "entry 15:00–17:20",
      "gap 17:20–19:05",
      "event 19:00–19:30",
      "entry 19:05–20:35",
      "gap 20:35–22:10",
      "event 21:00–21:30",
      "entry 22:10–23:55",
      "gap 23:55–01:58",
      "entry 01:58–02:48",
      "event 03:30–04:00",
    ]);
  });
  it("leaves events out on request, and says what each gap held", () => {
    const rows = ledger(fri(), NOW, { events: false });
    expect(rows.some((r) => r.kind === "event")).toBe(false);
    const gaps = rows.filter((r) => r.kind === "gap");
    expect(gaps.map((g) => g.overlap?.label ?? null)).toEqual(["Instagram", "YouTube", "Call · Mikkel", "YouTube"]);
    expect(gaps.map((g) => g.missed.map((e) => e.id))).toEqual([[], ["ev-pachinko"], [], []]);
    expect(gaps.map((g) => g.longest)).toEqual([false, false, false, true]);
  });
  it("runs the running entry up to now", () => {
    const run = ledger(fri(), NOW + 65_000).find((r) => r.kind === "entry" && r.running)!;
    expect(run.kind === "entry" && run.end).toBe(null);
    expect(hm(run.kind === "entry" ? run.seconds : 0)).toBe("0:51");
  });
});

describe("the week", () => {
  it("lists all seven shift days against the daily goal", () => {
    const days = weekDays(fri(), live(fri(), NOW));
    expect(days.map((d) => `${d.label} ${hm(d.seconds)}`)).toEqual([
      "Mon 7:40", "Tue 8:15", "Wed 6:05", "Thu 8:30", "Fri 7:10", "Sat 0:00", "Sun 0:00",
    ]);
    expect(days.map((d) => d.future)).toEqual([false, false, false, false, false, true, true]);
    expect(days[4]).toMatchObject({ today: true, met: false });
    expect(days[1].ofGoal).toBeCloseTo(495 / 480);
  });
  it("marks the daily goal by day, today open until met", () => {
    const s = fri();
    expect(goalMarks(s, live(s, NOW)).map((m) => m.mark)).toEqual(["missed", "met", "missed", "met", "open", "future", "future"]);
    // 50 more minutes and Friday's goal is met
    expect(goalMarks(s, live(s, NOW + 3000_000))[4].mark).toBe("met");
  });
});

describe("projects and estimates", () => {
  it("lists projects by week with their estimate and plan", () => {
    const s = fri();
    const p = projectLines(s, live(s, NOW));
    expect(p.map((x) => `${x.project.name} ${hm(x.today)} ${hm(x.week)}`)).toEqual([
      "Fjord Labs 3:50 19:10", "Calm Suite 2:35 12:20", "Norwegian 0:45 3:05", "Admin 0:00 2:20", "Reading 0:00 0:45",
    ]);
    expect(p[0].estimate?.short).toBe("Invoice export");
    expect(p[1].estimate?.short).toBe("Notes");
    expect(p[4].plan).toEqual({ commitment: "Reading", period: "week", planned: 12600, tracked: 2700 });
    expect(p[2].plan).toBeNull();
  });
  it("finds the left/over and one bar scale", () => {
    const e = estimateLines(fri());
    expect(e.map((x) => [x.short, hm(x.left), hm(x.over)])).toEqual([["Invoice export", "3:20", "0:00"], ["Notes", "0:00", "11:30"]]);
    expect(e[1].actualOfScale).toBe(1);
    expect(e[0].estimateOfScale).toBeCloseTo(108000 / 113400);
  });
  it("falls back to the label when the estimate has no task ref", () => {
    const s = fri();
    s.estimates = s.estimates.map(({ task: _t, ...rest }) => rest);
    expect(estimateLines(s).map((x) => x.short)).toEqual(["Invoice export", "Notes"]);
  });
});

describe("commitments", () => {
  it("says running, lapsed or never", () => {
    const s = fri();
    expect(commitmentState(s.commitments[0], s.shift.day)).toEqual({ kind: "going", days: 23 });
    expect(commitmentState(s.commitments[1], s.shift.day)).toEqual({ kind: "off", days: 3, since: "2026-12-08" });
    expect(commitmentState({ ...s.commitments[1], last_tracked_day: null }, s.shift.day)).toEqual({ kind: "never" });
  });
  it("draws a streak as its last cells", () => {
    expect(streakCells(3, 5)).toEqual([false, false, true, true, true]);
    expect(streakCells(40, 4)).toEqual([true, true, true, true]);
    expect(streakCells(0, 2)).toEqual([false, false]);
  });
});

describe("hourGrid", () => {
  it("is null until the backend sends hours", () => {
    const s = fixture("phase1")!;
    expect(hourGrid(s, live(s, NOW))).toBeNull();
  });
  it("lays calendar-day hours out by shift day, from the rollover hour", () => {
    const s = fri();
    const g = hourGrid(s, live(s, NOW))!;
    expect(g.hours.slice(0, 3)).toEqual([6, 7, 8]);
    expect(g.hours[18]).toBe(0);
    // each shift-day row adds up to that shift day's total (no time before 06:00 Monday)
    const rowMinutes = g.rows.map((r) => r.cells.reduce((a, b) => a + b, 0));
    expect(rowMinutes).toEqual(s.totals.week.days.map((d) => d.tracked / 60));
    // Friday's night: 01:58–02:48 Saturday sits on Friday's row, columns 01 and 02
    expect(g.rows[4].cells[19]).toBe(2);
    expect(g.rows[4].cells[20]).toBe(48);
    expect(g.rows[4].seconds).toBe(25800);
  });
  it("outlines held-out timers across rows and marks now", () => {
    const s = fri();
    const g = hourGrid(s, live(s, NOW))!;
    // Thu 22:28 → Fri 07:40: Thursday's row from 22:28 to its end, Friday's from 06:00 to 07:40
    expect(g.held.map((h) => [h.row, +h.from.toFixed(2), +h.to.toFixed(2)])).toEqual([
      [3, 16.47, 24],
      [4, 0, 1.67],
    ]);
    expect(g.now).toEqual({ row: 4, at: 20.8 });
  });
  it("adds the running timer's minutes since the snapshot", () => {
    const s = fri();
    const g = hourGrid(s, live(s, NOW + 10 * 60_000))!;
    expect(g.rows[4].cells[20]).toBe(58);
    expect(g.rows[4].seconds).toBe(25800 + 600);
  });
});

describe("isHeldOut", () => {
  const base = { flags: [] } as unknown as Snapshot;
  it("never holds out a running long timer", () => {
    expect(isHeldOut(base, { id: "a", flag: "long_timer", running: true })).toBe(false);
  });
  it("holds out a stopped long timer unless its flag says otherwise", () => {
    expect(isHeldOut(base, { id: "a", flag: "long_timer", running: false })).toBe(true);
    const acked = { flags: [{ entry_id: "a", held_out: false }] } as unknown as Snapshot;
    expect(isHeldOut(acked, { id: "a", flag: "long_timer", running: false })).toBe(false);
  });
  it("ignores unflagged entries", () => {
    expect(isHeldOut(base, { id: "a", flag: null, running: false })).toBe(false);
  });
});
