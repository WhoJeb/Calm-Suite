// Calendar-day arithmetic for the calendar and timeline views.
//
// Views think in whole DAYS written as "YYYY-MM-DD" (the date part of a date
// property's `start`, spec §4). We do the maths on those strings through
// Date.UTC, never through local `new Date(...)`, because local midnight moves
// with daylight saving: in Adelaide "add one day" to 2026-10-04 00:00 local is
// 23 hours, and a bar would jump a day. UTC has no DST, so a day is always
// 86 400 000 ms here. Weeks start on Monday (spec §7).

const DAY_MS = 86_400_000;

function toUtc(day: string): number {
  const [y, m, d] = day.slice(0, 10).split("-").map(Number);
  return Date.UTC(y, m - 1, d);
}

function fromUtc(ms: number): string {
  return new Date(ms).toISOString().slice(0, 10);
}

/** Is this a "YYYY-MM-DD" (optionally followed by a time)? */
export function isDay(s: unknown): s is string {
  return typeof s === "string" && /^\d{4}-\d{2}-\d{2}/.test(s);
}

export function addDays(day: string, n: number): string {
  return fromUtc(toUtc(day) + n * DAY_MS);
}

/** Whole days from `a` to `b` (b − a): daysBetween("2026-12-01", "2026-12-03") = 2. */
export function daysBetween(a: string, b: string): number {
  return Math.round((toUtc(b) - toUtc(a)) / DAY_MS);
}

/** 0 = Monday … 6 = Sunday. */
export function weekday(day: string): number {
  return (new Date(toUtc(day)).getUTCDay() + 6) % 7;
}

/** The Monday on or before `day`. */
export function weekStart(day: string): string {
  return addDays(day, -weekday(day));
}

export function monthStart(day: string): string {
  return day.slice(0, 8) + "01";
}

/** Same day-of-month n months later, clamped to the month's last day (31 Jan + 1 → 28/29 Feb). */
export function addMonths(day: string, n: number): string {
  const [y, m, d] = day.slice(0, 10).split("-").map(Number);
  const first = new Date(Date.UTC(y, m - 1 + n, 1));
  const last = new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0)).getUTCDate();
  return fromUtc(Date.UTC(first.getUTCFullYear(), first.getUTCMonth(), Math.min(d, last)));
}

/**
 * The days a month view shows: whole weeks (Monday first) from the week of the
 * 1st to the week of the last day — 4 to 6 rows.
 */
export function monthGrid(anchor: string): string[] {
  const first = monthStart(anchor);
  const last = addDays(addMonths(first, 1), -1);
  const from = weekStart(first);
  const to = addDays(weekStart(last), 6);
  const out: string[] = [];
  for (let d = from; d <= to; d = addDays(d, 1)) out.push(d);
  return out;
}

/** The seven days (Monday first) of the week holding `anchor`. */
export function weekDays(anchor: string): string[] {
  const from = weekStart(anchor);
  return Array.from({ length: 7 }, (_, i) => addDays(from, i));
}

export const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
export const MONTHS_LONG = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
export const WEEKDAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

/** "December 2026". */
export function monthLabel(day: string): string {
  return `${MONTHS_LONG[Number(day.slice(5, 7)) - 1]} ${day.slice(0, 4)}`;
}

/** The time part ("THH:MM") of a date value's start/end, or "". */
function timePart(s: string | null | undefined): string {
  return s && s.length > 10 ? s.slice(10) : "";
}

export interface DateValue {
  start: string;
  end: string | null;
  tz: string | null;
}

/** A date property value's first and last day (end defaults to start), or null when empty. */
export function daySpan(value: unknown): { start: string; end: string } | null {
  const v = value as Partial<DateValue> | null | undefined;
  if (!v || !isDay(v.start)) return null;
  const start = v.start.slice(0, 10);
  const end = isDay(v.end) ? v.end.slice(0, 10) : start;
  return end < start ? { start, end: start } : { start, end };
}

/**
 * A date value moved to new days, keeping what the person set that a drag
 * doesn't speak to: the times of day ("09:30" stays 09:30) and the zone.
 * `endDay` null (or equal to `startDay` when there was no end) gives a single day.
 */
export function rescheduleDate(old: unknown, startDay: string, endDay: string | null): DateValue {
  const v = (old ?? {}) as Partial<DateValue>;
  const startTime = timePart(v.start);
  const endTime = timePart(v.end) || (v.end ? "" : startTime);
  const hadEnd = isDay(v.end);
  const end = endDay && (hadEnd || endDay !== startDay) ? endDay + endTime : null;
  return { start: startDay + startTime, end, tz: v.tz ?? null };
}
