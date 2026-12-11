// Turns occurrences into per-day segments: "what touches this day, and how".
// Shared by every view (Month now; Week, Day and Agenda later), so the rules
// about which days an event covers live in exactly one place.
//
// Inputs are local wall-clock strings in the viewer's time zone, as returned by
// `get_occurrences` ("YYYY-MM-DD" for all-day, "YYYY-MM-DDTHH:MM[:SS]" for timed).
// Because they are plain strings, DST-day lengths (23 h / 25 h) never matter
// here: a day is simply the span from "DT00:00" to "D+1T00:00".
//
// Exclusive ends:
//   - All-day: `end` is the day AFTER the last day. start 04, end 05 covers only
//     the 4th. An all-day event whose end is not after its start covers its start day.
//   - Timed: an event ending exactly at 00:00 does not cover that day
//     (22:00 → 00:00 covers one day). A zero-length or inverted event covers
//     its start day only.
//
// How the Month view draws these (see `monthKind`):
//   - All-day events: banners (ruled bands spanning their days, lane-packed).
//   - Timed events that cover 3+ days, or last 24 hours or more: also banners,
//     with the start time as a prefix on the first day. A multi-day trip or
//     conference reads as one span, not a stack of repeated lines.
//   - Other timed events: one line per day they touch. An overnight event
//     (crossing one midnight, under 24 h) shows on both days: "22:00 →" on the
//     first day and "← 02:00" (ends at) on the second.

import { addDays, daysBetween, naiveMinutes } from "./dates";
import type { ISODate, LocalDateTime, Occurrence } from "./types";

type Span = Pick<Occurrence, "all_day" | "start" | "end">;

/** One occurrence as seen on one viewer day. */
export interface DaySegment<O extends Span = Occurrence> {
  occ: O;
  date: ISODate;
  allDay: boolean;
  /** Start/end clipped to this day, "YYYY-MM-DDTHH:MM:SS". For all-day: the whole day. */
  start: LocalDateTime;
  end: LocalDateTime;
  /** The occurrence also covers the previous / next day. */
  continuesBefore: boolean;
  continuesAfter: boolean;
}

/** First and last day (both inclusive) an occurrence covers. */
export function coverage(o: Span): { first: ISODate; last: ISODate; days: number } {
  const first = o.start.slice(0, 10);
  let last: ISODate;
  if (o.all_day) {
    const endDay = o.end.slice(0, 10);
    last = endDay > first ? addDays(endDay, -1) : first;
  } else {
    const s = naiveMinutes(o.start);
    const e = naiveMinutes(o.end);
    if (e <= s) {
      last = first;
    } else {
      // Ending exactly at midnight does not touch the day that midnight starts.
      last = fromMinutesDate(e - 1);
    }
  }
  return { first, last, days: daysBetween(first, last) + 1 };
}

function fromMinutesDate(mins: number): ISODate {
  return new Date(mins * 60_000).toISOString().slice(0, 10);
}

function minutesToLocal(mins: number): LocalDateTime {
  return new Date(mins * 60_000).toISOString().slice(0, 19);
}

/** Does the occurrence touch `date`? */
export function touches(o: Span, date: ISODate): boolean {
  const { first, last } = coverage(o);
  return first <= date && date <= last;
}

/** How the Month view draws an occurrence. See the header comment. */
export function monthKind(o: Span): "banner" | "line" {
  if (o.all_day) return "banner";
  const { days } = coverage(o);
  const long = naiveMinutes(o.end) - naiveMinutes(o.start) >= 24 * 60;
  return days >= 3 || long ? "banner" : "line";
}

/** Order within a day: all-day first, then by start, then longer first, then title. */
export function compareSegments(a: DaySegment<Span & { title?: string }>, b: DaySegment<Span & { title?: string }>) {
  if (a.allDay !== b.allDay) return a.allDay ? -1 : 1;
  return (
    a.start.localeCompare(b.start) ||
    b.end.localeCompare(a.end) ||
    (a.occ.title ?? "").localeCompare(b.occ.title ?? "")
  );
}

/**
 * Segments for each of `days` (in the same order). `days` need not be
 * contiguous, but usually is (a week, a month grid, an agenda range).
 * Occurrences that started before the first day are included on the days they
 * still cover, with `continuesBefore` set.
 */
export function daySegments<O extends Span & { title?: string }>(occurrences: O[], days: ISODate[]): DaySegment<O>[][] {
  const out: DaySegment<O>[][] = days.map(() => []);
  if (days.length === 0) return out;
  const index = new Map(days.map((d, i) => [d, i]));
  const sorted = [...days].sort();
  const lo = sorted[0];
  const hi = sorted[sorted.length - 1];

  for (const occ of occurrences) {
    const { first, last } = coverage(occ);
    if (last < lo || first > hi) continue;
    const s = occ.all_day ? null : naiveMinutes(occ.start);
    const e = occ.all_day ? null : naiveMinutes(occ.end);
    for (let d = first < lo ? lo : first; d <= last && d <= hi; d = addDays(d, 1)) {
      const i = index.get(d);
      if (i === undefined) continue;
      const dayStart = naiveMinutes(d);
      const dayEnd = dayStart + 24 * 60;
      let start: LocalDateTime;
      let end: LocalDateTime;
      if (s === null || e === null) {
        start = minutesToLocal(dayStart);
        end = minutesToLocal(dayEnd);
      } else {
        start = minutesToLocal(Math.max(s, dayStart));
        end = minutesToLocal(Math.max(Math.min(e, dayEnd), Math.max(s, dayStart)));
      }
      out[i].push({
        occ,
        date: d,
        allDay: occ.all_day,
        start,
        end,
        continuesBefore: d > first,
        continuesAfter: d < last,
      });
    }
  }
  for (const list of out) list.sort(compareSegments);
  return out;
}

/** Segments for a single day. */
export function segmentsOn<O extends Span & { title?: string }>(occurrences: O[], date: ISODate): DaySegment<O>[] {
  return daySegments(occurrences, [date])[0];
}
