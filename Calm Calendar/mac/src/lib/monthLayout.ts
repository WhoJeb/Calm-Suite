// Works out WHERE things go in the month grid, separate from HOW they look
// (MonthGrid.svelte). Pure functions: occurrences in, a layout description out.
//
// Which days an occurrence covers comes from $lib/daySpans (shared by all
// views). Each week row has:
//   - banner lanes: all-day events, and long timed events (3+ days or 24 h+),
//     drawn as ruled bands spanning their days
//   - per-day lists of timed-event lines (an overnight event appears on both days)
//   - a "+ N more" count when a day has more than fits

import { addDays, daysBetween, weekday } from "./dates";
import { coverage, daySegments, monthKind, type DaySegment } from "./daySpans";
import type { ISODate, Occurrence } from "./types";

export interface Banner {
  occ: Occurrence;
  lane: number;
  /** 0-based first column and exclusive end column within the week */
  startCol: number;
  endCol: number;
  /** true if the event continues from the previous / into the next week */
  continuesBefore: boolean;
  continuesAfter: boolean;
  /** Timed banner whose first day is in this week: show its start time. */
  showTime: boolean;
}

export interface DayCell {
  date: ISODate;
  inMonth: boolean;
  isToday: boolean;
  isWeekend: boolean;
  /** Timed-event lines shown under the date (already cut to what fits). */
  timed: DaySegment[];
  /** Every segment on this day (banners included), for the "+ N more" list. */
  all: DaySegment[];
  more: number;
}

export interface WeekLayout {
  days: DayCell[];
  banners: Banner[];
  lanes: number;
}

/**
 * @param maxLines how many event lines fit under a date number (banners + timed + "more").
 *                 Pass Infinity to show everything.
 */
export function layoutWeek(
  week: ISODate[],
  occurrences: Occurrence[],
  opts: { month: number; today: ISODate; maxLines: number },
): WeekLayout {
  const weekStart = week[0];
  const weekLast = addDays(weekStart, 6);
  const segments = daySegments(occurrences, week);

  // 1. Banner-kind occurrences overlapping this week, earliest first, then longest,
  //    so long spans get the top lanes.
  const bannerOccs = occurrences
    .filter((o) => monthKind(o) === "banner")
    .map((o) => ({ o, c: coverage(o) }))
    .filter(({ c }) => c.first <= weekLast && c.last >= weekStart)
    .sort(
      (a, b) =>
        a.c.first.localeCompare(b.c.first) ||
        b.c.last.localeCompare(a.c.last) ||
        Number(b.o.all_day) - Number(a.o.all_day) ||
        a.o.start.localeCompare(b.o.start) ||
        a.o.title.localeCompare(b.o.title),
    );

  const laneEnds: number[] = []; // per lane: first free column
  const placed: Banner[] = [];
  for (const { o: occ, c } of bannerOccs) {
    const startCol = Math.max(0, daysBetween(weekStart, c.first));
    const endCol = Math.min(7, daysBetween(weekStart, c.last) + 1);
    let lane = laneEnds.findIndex((free) => free <= startCol);
    if (lane === -1) lane = laneEnds.length;
    laneEnds[lane] = endCol;
    placed.push({
      occ, lane, startCol, endCol,
      continuesBefore: c.first < weekStart,
      continuesAfter: c.last > weekLast,
      showTime: !occ.all_day && c.first >= weekStart,
    });
  }

  // 2. How many banner lanes we can show, leaving room for at least one other line.
  const maxLanes = opts.maxLines === Infinity ? Infinity : Math.max(0, opts.maxLines - 1);
  const lanes = Math.min(laneEnds.length, maxLanes);
  const banners = placed.filter((b) => b.lane < lanes);
  const hiddenBanners = placed.filter((b) => b.lane >= lanes);

  // 3. Timed lines per day, plus overflow.
  const days: DayCell[] = week.map((date, col) => {
    const all = segments[col];
    const timed = all.filter((s) => monthKind(s.occ) === "line");
    const hiddenHere = hiddenBanners.filter((b) => b.startCol <= col && col < b.endCol).length;
    const slots = opts.maxLines - lanes;
    let shown = timed;
    let more = hiddenHere;
    if (timed.length + hiddenHere > slots) {
      const fit = Math.max(0, slots - 1); // one line goes to "+ N more"
      shown = timed.slice(0, fit);
      more = timed.length - fit + hiddenHere;
    }
    const wd = weekday(date);
    return {
      date,
      inMonth: Number(date.slice(5, 7)) === opts.month,
      isToday: date === opts.today,
      isWeekend: wd === 0 || wd === 6,
      timed: shown,
      all,
      more,
    };
  });

  return { days, banners, lanes };
}
