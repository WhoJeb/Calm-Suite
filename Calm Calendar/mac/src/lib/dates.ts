// Small date helpers that work on plain strings ("2027-01-04").
//
// Why strings? JavaScript's Date always carries the computer's time zone and
// silently shifts things around midnight and DST. Calendar dates don't have a
// time zone, so we keep them as text and only use Date.UTC for arithmetic.

import type { ISODate } from "./types";

export const pad = (n: number) => String(n).padStart(2, "0");

export function isoDate(year: number, month: number, day: number): ISODate {
  // month is 1-12. Date.UTC normalises overflow (e.g. day 32 → next month).
  const d = new Date(Date.UTC(year, month - 1, day));
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`;
}

export function parts(date: string): { year: number; month: number; day: number } {
  const [year, month, day] = date.slice(0, 10).split("-").map(Number);
  return { year, month, day };
}

export function addDays(date: ISODate, n: number): ISODate {
  const { year, month, day } = parts(date);
  return isoDate(year, month, day + n);
}

/** Whole days from a to b (b - a). */
export function daysBetween(a: ISODate, b: ISODate): number {
  const ms = (s: string) => {
    const { year, month, day } = parts(s);
    return Date.UTC(year, month - 1, day);
  };
  return Math.round((ms(b) - ms(a)) / 86_400_000);
}

/** 0 = Sunday ... 6 = Saturday */
export function weekday(date: ISODate): number {
  const { year, month, day } = parts(date);
  return new Date(Date.UTC(year, month - 1, day)).getUTCDay();
}

export function daysInMonth(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/** Today's date on this computer. */
export function today(): ISODate {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

export function viewerTimeZone(): string {
  return Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC";
}

/** {year, month} shifted by n months. */
export function shiftMonth(year: number, month: number, n: number) {
  const total = year * 12 + (month - 1) + n;
  return { year: Math.floor(total / 12), month: (total % 12) + 1 };
}

/**
 * The weeks shown for a month: always 6 weeks of 7 dates, starting on
 * `weekStartsOn` (0 = Sunday, 1 = Monday). Six rows cover every month, so row
 * heights don't jump between months; the spare days come from the
 * neighbouring months.
 */
export function monthWeeks(year: number, month: number, weekStartsOn: number): ISODate[][] {
  const first = isoDate(year, month, 1);
  const lead = (weekday(first) - weekStartsOn + 7) % 7;
  const start = addDays(first, -lead);
  return Array.from({ length: 6 }, (_, w) => Array.from({ length: 7 }, (_, i) => addDays(start, w * 7 + i)));
}

export function monthName(month: number, style: "long" | "short" = "long"): string {
  return new Intl.DateTimeFormat(undefined, { month: style, timeZone: "UTC" }).format(
    new Date(Date.UTC(2000, month - 1, 1)),
  );
}

/** Short weekday names in display order, e.g. ["Mon", ..., "Sun"]. */
export function weekdayNames(weekStartsOn: number, style: "short" | "narrow" = "short"): string[] {
  const fmt = new Intl.DateTimeFormat(undefined, { weekday: style, timeZone: "UTC" });
  // 2023-01-01 was a Sunday.
  return Array.from({ length: 7 }, (_, i) => fmt.format(new Date(Date.UTC(2023, 0, 1 + ((i + weekStartsOn) % 7)))));
}

/** Always 24-hour, e.g. "09:30". Input: "YYYY-MM-DDTHH:MM[:SS]". */
export function formatTime(local: string): string {
  return local.slice(11, 16);
}

/** Long readable date, e.g. "Monday 4 January 2027". */
export function formatLongDate(date: ISODate): string {
  const { year, month, day } = parts(date);
  return new Intl.DateTimeFormat(undefined, {
    weekday: "long",
    day: "numeric",
    month: "long",
    year: "numeric",
    timeZone: "UTC",
  }).format(new Date(Date.UTC(year, month - 1, day)));
}

/** Minutes since epoch for a local wall-clock string, ignoring time zones (for differences). */
export function naiveMinutes(local: string): number {
  const { year, month, day } = parts(local);
  const h = Number(local.slice(11, 13) || 0);
  const m = Number(local.slice(14, 16) || 0);
  return Date.UTC(year, month - 1, day, h, m) / 60_000;
}

/** Inverse of naiveMinutes: "YYYY-MM-DDTHH:MM:SS". */
export function fromNaiveMinutes(mins: number): string {
  const d = new Date(mins * 60_000);
  return (
    `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}` +
    `T${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}:00`
  );
}

/** Day heading without the year, e.g. "Friday 11 December". */
export function formatDayHeading(date: ISODate, withYear = false): string {
  const { year, month, day } = parts(date);
  return new Intl.DateTimeFormat(undefined, {
    weekday: "long",
    day: "numeric",
    month: "long",
    ...(withYear ? { year: "numeric" } : {}),
    timeZone: "UTC",
  }).format(new Date(Date.UTC(year, month - 1, day)));
}

/** Short day label for column heads: weekday and day number, e.g. { name: "Mon", day: 22 }. */
export function dayLabel(date: ISODate): { name: string; day: number } {
  const { year, month, day } = parts(date);
  const name = new Intl.DateTimeFormat(undefined, { weekday: "short", timeZone: "UTC" }).format(
    new Date(Date.UTC(year, month - 1, day)),
  );
  return { name, day };
}

/**
 * Header text for a run of days: "22 – 28 March 2027", "29 March – 4 April 2027",
 * "28 December 2026 – 3 January 2027". Returns the main part and the year part
 * separately so the header can set the year in secondary ink.
 */
export function formatRange(first: ISODate, last: ISODate): { main: string; year: string } {
  const a = parts(first);
  const b = parts(last);
  const m = (n: number) => monthName(n);
  if (a.year !== b.year) return { main: `${a.day} ${m(a.month)} ${a.year} – ${b.day} ${m(b.month)}`, year: String(b.year) };
  if (a.month !== b.month) return { main: `${a.day} ${m(a.month)} – ${b.day} ${m(b.month)}`, year: String(b.year) };
  return { main: `${a.day} – ${b.day} ${m(b.month)}`, year: String(b.year) };
}

/** {year, month, day} moved by n months, the day clamped to the new month's length. */
export function addMonthsClamped(date: ISODate, n: number): ISODate {
  const { year, month, day } = parts(date);
  const t = shiftMonth(year, month, n);
  return isoDate(t.year, t.month, Math.min(day, daysInMonth(t.year, t.month)));
}

/** Current local time as minutes since midnight. */
export function nowMinutes(): number {
  const d = new Date();
  return d.getHours() * 60 + d.getMinutes();
}

/**
 * Tidies typed 24-hour times: "930" → "09:30", "9" → "09:00", "9.5" → "09:05", "14:3" → "14:03".
 * Returns null when it isn't a valid time.
 */
export function normalizeTime24(input: string): string | null {
  const s = input.trim();
  let h: number, m: number;
  let match = /^(\d{1,2})[:.](\d{1,2})$/.exec(s);
  if (match) {
    h = Number(match[1]);
    m = Number(match[2]);
  } else if ((match = /^(\d{1,4})$/.exec(s))) {
    const d = match[1];
    if (d.length <= 2) { h = Number(d); m = 0; }
    else { h = Number(d.slice(0, d.length - 2)); m = Number(d.slice(-2)); }
  } else return null;
  if (h > 23 || m > 59) return null;
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}
