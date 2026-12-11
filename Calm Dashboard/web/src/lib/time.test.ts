import { describe, expect, it } from "vitest";
import { fixture } from "./fixtures";
import { hourTicks, live, liveNow, midnightIn, ms, shiftAxis, xOf } from "./time";

const NOW = ms("2026-12-12T02:48:00+11:00");

describe("liveNow", () => {
  it("runs from generated_at by the client's elapsed time, whatever the client clock says", () => {
    const received = Date.parse("2030-01-01T00:00:00Z");
    expect(liveNow("2026-12-12T02:48:00+11:00", received, received)).toBe(NOW);
    expect(liveNow("2026-12-12T02:48:00+11:00", received, received + 61_000)).toBe(NOW + 61_000);
  });
  it("never runs backwards if the client clock jumps back", () => {
    expect(liveNow("2026-12-12T02:48:00+11:00", 5000, 1000)).toBe(NOW);
  });
});

describe("live totals", () => {
  const s = fixture("friday")!;
  it("matches the snapshot at generated_at", () => {
    const l = live(s, NOW);
    expect(l.elapsed).toBe(3000);
    expect(l.todayTracked).toBe(25800);
    expect(l.goalLeft).toBe(3000);
    expect(l.weekTracked).toBe(135600);
    expect(l.shiftLeft).toBe(11520);
    expect(l.projectToday("p-calm")).toBe(9300);
  });
  it("adds the running time to today, the week and the running project only", () => {
    const l = live(s, NOW + 90_000);
    expect(l.elapsed).toBe(3090);
    expect(l.todayTracked).toBe(25890);
    expect(l.weekLeft).toBe(8310);
    expect(l.projectToday("p-calm")).toBe(9390);
    expect(l.projectToday("p-fjord")).toBe(13800);
    expect(l.shiftLeft).toBe(11430);
  });
  it("measures elapsed from timer.start, not the server's elapsed", () => {
    const t = { ...s, timer: { ...s.timer!, elapsed: 99999 } };
    expect(live(t, NOW).elapsed).toBe(3000);
  });
  it("stands still with no timer", () => {
    const idle = fixture("idle")!;
    const l = live(idle, NOW + 600_000);
    expect(l.elapsed).toBe(0);
    expect(l.todayTracked).toBe(22800);
    expect(l.goalLeft).toBe(6000);
  });
  it("never goes below zero left", () => {
    expect(live(s, NOW + 5 * 3600_000).goalLeft).toBe(0);
    expect(live(s, NOW + 5 * 3600_000).shiftLeft).toBe(0);
  });
});

describe("shift axis", () => {
  const s = fixture("friday")!;
  it("runs from the active start to the shift end", () => {
    const a = shiftAxis(s);
    expect(a.from).toBe(ms("2026-12-11T13:30:00+11:00"));
    expect(a.to).toBe(ms("2026-12-12T06:00:00+11:00"));
  });
  it("rounds the start down to the half hour and falls back to the shift start", () => {
    expect(shiftAxis({ ...s, shift: { ...s.shift, active_start: "2026-12-11T13:42:00+11:00" } }).from).toBe(
      ms("2026-12-11T13:30:00+11:00"),
    );
    expect(shiftAxis({ ...s, shift: { ...s.shift, active_start: null } }).from).toBe(ms("2026-12-11T06:00:00+11:00"));
  });
  it("maps instants to pixels, clamped", () => {
    const a = shiftAxis(s);
    expect(xOf(a.from, a, 990)).toBe(0);
    expect(xOf(ms("2026-12-12T00:00:00+11:00"), a, 990)).toBeCloseTo(630);
    expect(xOf(a.to + 3600_000, a, 990)).toBe(990);
  });
  it("lists local whole hours and finds midnight", () => {
    const a = shiftAxis(s);
    const t = hourTicks(a, "Australia/Sydney");
    expect(t[0].hour).toBe(14);
    expect(t.at(-1)!.hour).toBe(5);
    expect(t).toHaveLength(16);
    expect(midnightIn(a, "Australia/Sydney")).toBe(ms("2026-12-12T00:00:00+11:00"));
  });
  it("finds whole hours in half-hour zones", () => {
    const a = { from: ms("2026-12-11T10:00:00Z"), to: ms("2026-12-11T13:00:00Z") };
    const t = hourTicks(a, "Asia/Kolkata"); // +05:30
    expect(t.map((x) => x.hour)).toEqual([16, 17, 18]);
    expect(new Date(t[0].at).toISOString()).toBe("2026-12-11T10:30:00.000Z");
  });
});
