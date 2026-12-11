// @vitest-environment happy-dom
// Calendar and timeline views: the day arithmetic, bar geometry, and the
// drag interactions driven with real pointer events in a fake DOM.
import { afterEach, describe, expect, it, vi } from "vitest";
import { addDays, addMonths, daySpan, daysBetween, monthGrid, rescheduleDate, weekDays, weekStart, weekday } from "../src/dates";
import { createCalendarView, type CalendarItem } from "../src/calendar";
import { barGeometry, createTimelineView, dragResult, PX_PER_DAY, timelineRange } from "../src/timeline";

describe("dates", () => {
  it("adds days across months, years and DST changes", () => {
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
    expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
    expect(addDays("2026-10-03", 2)).toBe("2026-10-05"); // Adelaide DST starts 4 Oct 2026
    expect(daysBetween("2026-12-01", "2026-12-11")).toBe(10);
    expect(daysBetween("2026-12-11", "2026-12-01")).toBe(-10);
  });
  it("weeks start on Monday", () => {
    expect(weekday("2026-12-14")).toBe(0); // Monday
    expect(weekday("2026-12-13")).toBe(6); // Sunday
    expect(weekStart("2026-12-13")).toBe("2026-12-07");
    expect(weekDays("2026-12-11")).toEqual(["2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13"]);
  });
  it("month grid covers whole weeks", () => {
    const g = monthGrid("2026-12-11");
    expect(g[0]).toBe("2026-11-30");
    expect(g.at(-1)).toBe("2027-01-03");
    expect(g.length % 7).toBe(0);
    expect(monthGrid("2027-02-10").length).toBe(28); // Feb 2027 starts on a Monday, 4 rows
  });
  it("clamps month adds", () => {
    expect(addMonths("2026-01-31", 1)).toBe("2026-02-28");
    expect(addMonths("2026-12-15", 1)).toBe("2027-01-15");
    expect(addMonths("2026-01-15", -2)).toBe("2025-11-15");
  });
  it("reads a date value's span", () => {
    expect(daySpan(null)).toBeNull();
    expect(daySpan({ start: "2026-12-11T09:30", end: null })).toEqual({ start: "2026-12-11", end: "2026-12-11" });
    expect(daySpan({ start: "2026-12-11", end: "2026-12-13" })).toEqual({ start: "2026-12-11", end: "2026-12-13" });
  });
  it("reschedules keeping times and zone", () => {
    expect(rescheduleDate({ start: "2026-12-11", end: null, tz: null }, "2026-12-14", null)).toEqual({ start: "2026-12-14", end: null, tz: null });
    expect(rescheduleDate({ start: "2026-12-11T09:30", end: null, tz: "Australia/Adelaide" }, "2026-12-14", null)).toEqual({
      start: "2026-12-14T09:30", end: null, tz: "Australia/Adelaide",
    });
    // A resize gives a single-day value an end.
    expect(rescheduleDate({ start: "2026-12-11", end: null, tz: null }, "2026-12-11", "2026-12-13")).toEqual({ start: "2026-12-11", end: "2026-12-13", tz: null });
    expect(rescheduleDate({ start: "2026-12-11T09:00", end: "2026-12-12T17:00", tz: null }, "2026-12-15", "2026-12-16")).toEqual({
      start: "2026-12-15T09:00", end: "2026-12-16T17:00", tz: null,
    });
    expect(rescheduleDate(null, "2026-12-15", "2026-12-15")).toEqual({ start: "2026-12-15", end: null, tz: null });
  });
});

describe("timeline geometry", () => {
  it("places bars by days × px per day", () => {
    const { from } = timelineRange("day", "2026-12-11");
    expect(from).toBe("2026-11-30");
    expect(barGeometry({ start: "2026-12-01", end: "2026-12-03" }, from, "day")).toEqual({ left: PX_PER_DAY.day, width: 3 * PX_PER_DAY.day });
    expect(barGeometry({ start: "2026-12-01", end: null }, from, "week")).toEqual({ left: PX_PER_DAY.week, width: PX_PER_DAY.week });
  });
  it("turns a drag into whole days", () => {
    const item = { start: "2026-12-10", end: "2026-12-12" };
    expect(dragResult(item, "move", 2 * PX_PER_DAY.day + 5, "day")).toEqual({ start: "2026-12-12", end: "2026-12-14" });
    expect(dragResult(item, "end", PX_PER_DAY.day * 3, "day")).toEqual({ start: "2026-12-10", end: "2026-12-15" });
    expect(dragResult(item, "start", -PX_PER_DAY.day, "day")).toEqual({ start: "2026-12-09", end: "2026-12-12" });
    // Never shorter than one day.
    expect(dragResult(item, "start", PX_PER_DAY.day * 10, "day")).toEqual({ start: "2026-12-12", end: "2026-12-12" });
    expect(dragResult(item, "end", -PX_PER_DAY.day * 10, "day")).toEqual({ start: "2026-12-10", end: "2026-12-10" });
  });
});

function pointer(type: string, target: EventTarget, x: number, y: number) {
  const e = new (globalThis as any).PointerEvent(type, { bubbles: true, cancelable: true, clientX: x, clientY: y, pointerId: 1, button: 0 });
  target.dispatchEvent(e);
}

afterEach(() => {
  document.body.innerHTML = "";
  vi.restoreAllMocks();
});

describe("calendar view", () => {
  const items: CalendarItem[] = [
    { id: "a", title: "Prune the roses", start: "2026-12-14" },
    { id: "b", title: "Trip", start: "2026-12-20", end: "2026-12-22" },
  ];

  it("draws the month with chips on every day they span, today marked", () => {
    const el = document.createElement("div");
    document.body.append(el);
    const v = createCalendarView(el, { items, today: "2026-12-11" });
    expect(el.querySelector(".calm-cal-title")!.textContent).toBe("December 2026");
    expect(el.querySelectorAll('.calm-cal-chip[data-id="b"]').length).toBe(3);
    expect(el.querySelector(".calm-cal-day.is-today")!.getAttribute("data-day")).toBe("2026-12-11");
    v.destroy();
    expect(el.children.length).toBe(0);
  });

  it("a click opens, a drag moves (keeping a multi-day row's length)", () => {
    const el = document.createElement("div");
    document.body.append(el);
    const onOpen = vi.fn();
    const onMove = vi.fn();
    createCalendarView(el, { items, today: "2026-12-11", onOpen, onMove });
    const chip = el.querySelector<HTMLElement>('.calm-cal-chip[data-id="a"]')!;
    pointer("pointerdown", chip, 10, 10);
    pointer("pointerup", window, 10, 10);
    expect(onOpen).toHaveBeenCalledWith("a");

    // Drag the trip's middle day (21st) onto the 24th: it moves 3 days.
    const target = el.querySelector<HTMLElement>('[data-day="2026-12-24"]')!;
    vi.spyOn(document, "elementFromPoint").mockReturnValue(target);
    const mid = el.querySelector<HTMLElement>('[data-day="2026-12-21"] .calm-cal-chip[data-id="b"]')!;
    pointer("pointerdown", mid, 10, 10);
    pointer("pointermove", window, 60, 40);
    expect(target.classList.contains("is-drop")).toBe(true);
    pointer("pointerup", window, 60, 40);
    expect(onMove).toHaveBeenCalledWith("b", "2026-12-23", "2026-12-25");
    // Shown at once, before the host answers.
    expect(el.querySelectorAll('[data-day="2026-12-25"] .calm-cal-chip[data-id="b"]').length).toBe(1);
  });

  it("switches to week and navigates", () => {
    const el = document.createElement("div");
    document.body.append(el);
    const onNavigate = vi.fn();
    createCalendarView(el, { items, today: "2026-12-11", onNavigate });
    [...el.querySelectorAll<HTMLButtonElement>(".calm-seg button")].find((b) => b.textContent === "week")!.click();
    expect(el.querySelectorAll(".calm-cal-day").length).toBe(7);
    expect(onNavigate).toHaveBeenLastCalledWith("week", "2026-12-11");
    el.querySelector<HTMLButtonElement>(".calm-cal-bar .calm-vbtn")!.click(); // ‹
    expect(onNavigate).toHaveBeenLastCalledWith("week", "2026-12-04");
  });

  it("double-click on a day creates", () => {
    const el = document.createElement("div");
    document.body.append(el);
    const onCreate = vi.fn();
    createCalendarView(el, { items, today: "2026-12-11", onCreate });
    el.querySelector<HTMLElement>('[data-day="2026-12-03"]')!.dispatchEvent(new MouseEvent("dblclick", { bubbles: true }));
    expect(onCreate).toHaveBeenCalledWith("2026-12-03");
  });
});

describe("timeline view", () => {
  const items = [
    { id: "a", title: "Design", start: "2026-12-10", end: "2026-12-12" },
    { id: "b", title: "Someday", start: null, end: null },
  ];

  it("resizes from the end handle and moves the bar", () => {
    const el = document.createElement("div");
    document.body.append(el);
    const onChange = vi.fn();
    const onOpen = vi.fn();
    createTimelineView(el, { items, today: "2026-12-11", scale: "day", onChange, onOpen });
    expect(el.querySelector(".calm-tl-today")).not.toBeNull();
    const bar = () => el.querySelector<HTMLElement>('.calm-tl-bar[data-id="a"]')!;
    pointer("pointerdown", bar().querySelector(".calm-tl-handle.is-end")!, 100, 10);
    pointer("pointermove", window, 100 + 2 * PX_PER_DAY.day, 10);
    expect(bar().dataset.preview).toBe("2026-12-10 → 2026-12-14");
    pointer("pointerup", window, 100 + 2 * PX_PER_DAY.day, 10);
    expect(onChange).toHaveBeenLastCalledWith("a", "2026-12-10", "2026-12-14");

    pointer("pointerdown", bar(), 100, 10);
    pointer("pointermove", window, 100 - PX_PER_DAY.day, 10);
    pointer("pointerup", window, 100 - PX_PER_DAY.day, 10);
    expect(onChange).toHaveBeenLastCalledWith("a", "2026-12-09", "2026-12-13");

    pointer("pointerdown", bar(), 100, 10);
    pointer("pointerup", window, 100, 10);
    expect(onOpen).toHaveBeenCalledWith("a");
  });

  it("switches scale and places a dateless row with a click", () => {
    const el = document.createElement("div");
    document.body.append(el);
    const onChange = vi.fn();
    const onScale = vi.fn();
    createTimelineView(el, { items, today: "2026-12-11", scale: "week", onChange, onScale });
    [...el.querySelectorAll<HTMLButtonElement>(".calm-seg button")].find((b) => b.textContent === "month")!.click();
    expect(onScale).toHaveBeenCalledWith("month");
    expect(el.querySelector(".calm-tl")!.classList.contains("is-month")).toBe(true);
    const track = el.querySelector<HTMLElement>('.calm-tl-track[data-id="b"]')!;
    vi.spyOn(track, "getBoundingClientRect").mockReturnValue({ left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0, x: 0, y: 0, toJSON() {} } as DOMRect);
    track.dispatchEvent(new MouseEvent("click", { bubbles: true, clientX: PX_PER_DAY.month * 31 + 1 }));
    const { from } = timelineRange("month", "2026-12-11");
    expect(onChange).toHaveBeenCalledWith("b", addDays(from, 31), addDays(from, 31));
  });
});
