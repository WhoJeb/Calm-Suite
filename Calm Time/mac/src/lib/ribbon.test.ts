import { describe, expect, it } from "vitest";
import { dayBounds, ribbonBlocks, ribbonNow, ribbonTicks, ribbonWindow } from "./ribbon";

const DAY = "2026-12-11";
/** Local time on DAY (or another day) as an ISO instant. */
const at = (hm: string, day = DAY) => {
  const [y, m, d] = day.split("-").map(Number);
  const [h, min] = hm.split(":").map(Number);
  return new Date(y, m - 1, d, h, min).toISOString();
};
const ms = (hm: string, day = DAY) => Date.parse(at(hm, day));
const e = (id: string, a: string, b: string | null, day = DAY) => ({ id, start_at: at(a, day), stop_at: b ? at(b, day) : null });

describe("dayBounds", () => {
  it("is local midnight to local midnight", () => {
    const [s, t] = dayBounds(DAY);
    expect(new Date(s).getHours()).toBe(0);
    expect(new Date(t).getDate()).toBe(12);
  });
});

describe("ribbonWindow", () => {
  it("is 08:00–20:00 for an ordinary day", () => {
    expect(ribbonWindow([e("a", "09:00", "10:00")], DAY, ms("15:00"))).toEqual({ from: 8, to: 20 });
  });

  it("widens to even hours around early and late entries", () => {
    expect(ribbonWindow([e("a", "06:30", "07:00"), e("b", "20:10", "21:05")], DAY, ms("15:00"))).toEqual({ from: 6, to: 22 });
  });

  it("includes now when it is on that day", () => {
    expect(ribbonWindow([], DAY, ms("23:10"))).toEqual({ from: 8, to: 24 });
    expect(ribbonWindow([], DAY, ms("23:10", "2026-12-12"))).toEqual({ from: 8, to: 20 });
  });

  it("counts a running entry up to now, and clips at midnight", () => {
    expect(ribbonWindow([e("a", "22:00", null, "2026-12-10")], DAY, ms("09:00"))).toEqual({ from: 0, to: 20 });
  });
});

describe("ribbonBlocks", () => {
  const win = { from: 8, to: 20 };
  it("places blocks as percentages of the band, sorted", () => {
    expect(ribbonBlocks([e("b", "14:00", "17:00"), e("a", "08:00", "11:00")], DAY, ms("18:00"), win)).toEqual([
      { id: "a", left: 0, width: 25, running: false },
      { id: "b", left: 50, width: 25, running: false },
    ]);
  });

  it("ends a running entry at now and drops other days", () => {
    expect(ribbonBlocks([e("r", "12:00", null), e("x", "09:00", "10:00", "2026-12-10")], DAY, ms("14:00"), win)).toEqual([
      { id: "r", left: 33.33, width: 16.67, running: true },
    ]);
  });

  it("clips to the band", () => {
    expect(ribbonBlocks([e("a", "07:00", "09:00")], DAY, ms("18:00"), win)).toEqual([{ id: "a", left: 0, width: 8.33, running: false }]);
  });
});

describe("ribbonNow / ribbonTicks", () => {
  it("puts now on the band only on its day", () => {
    expect(ribbonNow(DAY, ms("14:00"), { from: 8, to: 20 })).toBe(50);
    expect(ribbonNow(DAY, ms("14:00", "2026-12-12"), { from: 8, to: 20 })).toBeNull();
  });

  it("labels every 2 hours, or 4 on a wide band", () => {
    expect(ribbonTicks({ from: 8, to: 20 }).map((t) => t.label)).toEqual(["08:00", "10:00", "12:00", "14:00", "16:00", "18:00", "20:00"]);
    expect(ribbonTicks({ from: 0, to: 24 }).map((t) => t.at)).toEqual([0, 16.67, 33.33, 50, 66.67, 83.33, 100]);
  });
});
