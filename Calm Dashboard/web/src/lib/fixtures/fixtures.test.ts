// The fixtures must agree with themselves and with spec §6 / §11's numbers.
import { describe, expect, it } from "vitest";
import { FIXTURES, fixture } from ".";

describe("friday fixture", () => {
  const s = fixture("friday")!;
  it("is the spec's Friday", () => {
    expect(s.generated_at).toBe("2026-12-12T02:48:00+11:00");
    expect(s.shift).toMatchObject({ day: "2026-12-11", active_start: "2026-12-11T13:30:00+11:00", left: 11520 });
    expect(s.totals.week).toMatchObject({ start: "2026-12-07", end: "2026-12-13", tracked: 135600, goal_left: 8400 });
    expect(s.goals.streak.met_days).toEqual(["2026-12-08", "2026-12-10"]);
  });
  it("adds up", () => {
    const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);
    expect(sum(s.entries.map((e) => e.seconds))).toBe(s.totals.today.tracked);
    expect(sum(s.gaps.map((g) => g.seconds))).toBe(s.totals.today.untracked);
    expect(sum(s.entries.filter((e) => e.billable).map((e) => e.seconds))).toBe(s.totals.today.billable);
    expect(sum(s.entries.map((e) => e.earnings_cents))).toBe(s.totals.today.earnings_cents);
    expect(sum(s.totals.week.days.map((d) => d.tracked))).toBe(s.totals.week.tracked);
    expect(sum(s.projects.map((p) => p.today))).toBe(s.totals.today.tracked);
    expect(sum(s.projects.map((p) => p.week))).toBe(s.totals.week.tracked);
    for (const g of s.gaps) expect((Date.parse(g.end) - Date.parse(g.start)) / 1000).toBe(g.seconds);
    for (const e of s.entries.filter((x) => x.end)) expect((Date.parse(e.end!) - Date.parse(e.start)) / 1000).toBe(e.seconds);
    expect((Date.parse(s.generated_at) - Date.parse(s.timer!.start)) / 1000).toBe(3000);
  });
  it("has a week-by-hour grid that adds up to the week (calendar days, held-out timer excluded)", () => {
    const h = s.hours!;
    expect(h).toHaveLength(7);
    for (const row of h) {
      expect(row).toHaveLength(24);
      for (const m of row) expect(m >= 0 && m <= 60).toBe(true);
    }
    const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);
    expect(sum(h.map(sum)) * 60).toBe(s.totals.week.tracked);
    // Friday's calendar day holds its four stopped entries (6:20); Saturday the running 0:50
    expect(sum(h[4]) * 60).toBe(s.totals.today.tracked - 3000);
    expect(sum(h[5]) * 60).toBe(3000);
    expect(fixture("phase1")!.hours).toBeNull();
    expect(sum(fixture("idle")!.hours![5])).toBe(0);
  });
  it("every variant builds", () => {
    for (const name of Object.keys(FIXTURES)) expect(fixture(name)?.version).toBe(1);
    expect(fixture("nope")).toBeNull();
  });
  it("idle adds up too", () => {
    const s = fixture("idle")!;
    expect(s.entries.reduce((a, e) => a + e.seconds, 0)).toBe(s.totals.today.tracked);
    expect(s.gaps.reduce((a, g) => a + g.seconds, 0)).toBe(s.totals.today.untracked);
  });
});
