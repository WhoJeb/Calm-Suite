// The range a report covers: a day, week, month or year around an "anchor"
// date, stepped with ‹ ›; or a custom from–to. Pure, tested in period.test.ts.

import { addDays, monthEndOf, monthStartOf, weekStartOf } from "./format";

export type Period = "day" | "week" | "month" | "year";

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const MONTHS_LONG = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
const WEEKDAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

/** First and last day (inclusive) of the period containing `anchor`. */
export function periodRange(period: Period, anchor: string, weekStart = 1): [string, string] {
  switch (period) {
    case "day":
      return [anchor, anchor];
    case "week": {
      const ws = weekStartOf(anchor, weekStart);
      return [ws, addDays(ws, 6)];
    }
    case "month":
      return [monthStartOf(anchor), monthEndOf(anchor)];
    case "year":
      return [`${anchor.slice(0, 4)}-01-01`, `${anchor.slice(0, 4)}-12-31`];
  }
}

/** The anchor one period earlier (step -1) or later (+1). Months keep to valid days. */
export function shiftAnchor(period: Period, anchor: string, step: number): string {
  if (period === "day") return addDays(anchor, step);
  if (period === "week") return addDays(anchor, 7 * step);
  const [y, m] = anchor.split("-").map(Number);
  if (period === "year") return `${y + step}-01-01`;
  const total = y * 12 + (m - 1) + step;
  return `${Math.floor(total / 12)}-${String((total % 12) + 1).padStart(2, "0")}-01`;
}

/** ISO 8601 week number of a date. */
export function isoWeek(date: string): number {
  const [y, m, d] = date.split("-").map(Number);
  const t = new Date(Date.UTC(y, m - 1, d));
  const wd = t.getUTCDay() || 7;
  t.setUTCDate(t.getUTCDate() + 4 - wd);
  const y0 = new Date(Date.UTC(t.getUTCFullYear(), 0, 1));
  return Math.ceil(((t.getTime() - y0.getTime()) / 86_400_000 + 1) / 7);
}

const parts = (date: string) => date.split("-").map(Number);

/**
 * A short title for a range: "Sat 19 Dec", "14–20 Dec", "29 Dec – 4 Jan",
 * "December", "2026", or "1 Nov – 19 Dec". The year is added when it isn't `today`'s.
 */
export function rangeTitle(period: Period | "custom", from: string, to: string, today: string): string {
  const [fy, fm, fd] = parts(from);
  const [ty, tm, td] = parts(to);
  const thisYear = Number(today.slice(0, 4));
  const yr = (y: number) => (y === thisYear ? "" : ` ${y}`);
  if (period === "year") return String(fy);
  if (period === "month") return `${MONTHS_LONG[fm - 1]}${yr(fy)}`;
  if (from === to) {
    const wd = WEEKDAYS[new Date(Date.UTC(fy, fm - 1, fd)).getUTCDay()];
    return `${wd} ${fd} ${MONTHS[fm - 1]}${yr(fy)}`;
  }
  if (fy === ty && fm === tm) return `${fd}–${td} ${MONTHS[fm - 1]}${yr(fy)}`;
  if (fy === ty) return `${fd} ${MONTHS[fm - 1]} – ${td} ${MONTHS[tm - 1]}${yr(fy)}`;
  return `${fd} ${MONTHS[fm - 1]} ${fy} – ${td} ${MONTHS[tm - 1]} ${ty}`;
}

/** The eyebrow over a report: "Week 51", "Today", "2026", "Custom range". */
export function rangeEyebrow(period: Period | "custom", from: string, today: string): string {
  switch (period) {
    case "day":
      return from === today ? "Today" : from === addDays(today, -1) ? "Yesterday" : "Day";
    case "week":
      return `Week ${isoWeek(from)}`;
    case "month":
      return from.slice(0, 4);
    case "year":
      return "Year";
    case "custom":
      return "Custom range";
  }
}
