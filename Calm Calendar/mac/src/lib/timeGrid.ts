// Where things go in the Week and Day views (TimeGrid.svelte), separate from
// how they look. Pure functions: occurrences in, a layout description out.
//
// Which days an occurrence touches, and how it is clipped to each day, comes
// from $lib/daySpans (shared with Month and Agenda). This module adds:
//   - which occurrences go in the all-day banner row (all-day events, and
//     timed events of 24 h or more / 3+ days: the same rule as Month's banners)
//     and which go in the hour grid
//   - banner lane packing across a run of days
//   - side-by-side column packing of overlapping timed segments in one day
//   - the drag maths: snapping to 15 minutes, moving and resizing, and the
//     edit that results (in the event's own time zone)
//
// Positions are in MINUTES from the start of the day (0..1440); the component
// turns minutes into pixels.

import { addDays, daysBetween, fromNaiveMinutes, naiveMinutes } from "./dates";
import { coverage, monthKind, type DaySegment } from "./daySpans";
import type { EventChanges, ISODate, Occurrence } from "./types";

type Span = Pick<Occurrence, "all_day" | "start" | "end">;

export const DAY_MINUTES = 24 * 60;
/** Drag and click-to-create snap to this many minutes. */
export const SNAP_MINUTES = 15;

/** Does this occurrence sit in the all-day row (true) or the hour grid (false)? */
export function inBannerRow(o: Span): boolean {
  return monthKind(o) === "banner";
}

/** Round to the nearest multiple of `step`. */
export function snap(minutes: number, step = SNAP_MINUTES): number {
  return Math.round(minutes / step) * step;
}

/** Round down to a multiple of `step` (for "which slot did I click"). */
export function snapDown(minutes: number, step = SNAP_MINUTES): number {
  return Math.floor(minutes / step) * step;
}

/** Minutes since the start of `date` for a local wall-clock string (may be < 0 or > 1440). */
export function minutesInto(date: ISODate, local: string): number {
  return naiveMinutes(local) - naiveMinutes(date);
}

/** "YYYY-MM-DDTHH:MM:00" for `minutes` after the start of `date` (may roll over days). */
export function atMinutes(date: ISODate, minutes: number): string {
  return fromNaiveMinutes(naiveMinutes(date) + minutes);
}

// ---------------------------------------------------------------------------
// Hour grid: column packing
// ---------------------------------------------------------------------------

export interface PlacedSegment<O extends Span = Occurrence> {
  seg: DaySegment<O>;
  /** Minutes from the start of the day. */
  top: number;
  /** Real end, minutes from the start of the day (up to 1440). */
  bottom: number;
  /** Drawn end: at least `minMinutes` after top so very short events stay readable. */
  drawnBottom: number;
  /** 0-based column within its overlap cluster, number of columns, and how many it may span. */
  col: number;
  cols: number;
  span: number;
}

/**
 * Lays out one day's timed segments side by side.
 *
 * Segments that overlap (transitively) form a cluster; within a cluster each
 * segment takes the first column that is free at its start, and the cluster's
 * width is shared equally between its columns. A segment then widens to the
 * right over columns that stay free for its whole time. Short events count as
 * `minMinutes` long, so their drawn boxes never cover each other.
 */
export function layoutDay<O extends Span>(segments: DaySegment<O>[], minMinutes = 20): PlacedSegment<O>[] {
  const items = segments
    .filter((s) => !s.allDay)
    .map((seg) => {
      const top = Math.max(0, minutesInto(seg.date, seg.start));
      const bottom = Math.min(DAY_MINUTES, Math.max(top, minutesInto(seg.date, seg.end)));
      const drawnBottom = Math.min(DAY_MINUTES, Math.max(bottom, top + minMinutes));
      // An event starting at 23:55 still gets a readable box: pull it up.
      const drawnTop = Math.min(top, Math.max(0, drawnBottom - minMinutes));
      return { seg, top, bottom, drawnTop, drawnBottom, col: 0, cols: 1, span: 1 };
    })
    .sort((a, b) => a.drawnTop - b.drawnTop || b.drawnBottom - a.drawnBottom || a.seg.start.localeCompare(b.seg.start));

  const finish = (cluster: typeof items, columnEnds: number[]) => {
    const cols = columnEnds.length;
    for (const it of cluster) {
      it.cols = cols;
      let span = 1;
      for (let c = it.col + 1; c < cols; c++) {
        const blocked = cluster.some(
          (o) => o.col === c && o.drawnTop < it.drawnBottom && it.drawnTop < o.drawnBottom,
        );
        if (blocked) break;
        span++;
      }
      it.span = span;
    }
  };

  let cluster: typeof items = [];
  let columnEnds: number[] = [];
  let clusterEnd = -1;
  for (const it of items) {
    if (cluster.length && it.drawnTop >= clusterEnd) {
      finish(cluster, columnEnds);
      cluster = [];
      columnEnds = [];
      clusterEnd = -1;
    }
    let col = columnEnds.findIndex((end) => end <= it.drawnTop);
    if (col === -1) col = columnEnds.length;
    columnEnds[col] = it.drawnBottom;
    it.col = col;
    cluster.push(it);
    clusterEnd = Math.max(clusterEnd, it.drawnBottom);
  }
  if (cluster.length) finish(cluster, columnEnds);

  // `top` is where the box is drawn; the real start stays available as seg.start.
  return items.map(({ seg, bottom, drawnTop, drawnBottom, col, cols, span }) => ({
    seg, top: drawnTop, bottom, drawnBottom, col, cols, span,
  }));
}

// ---------------------------------------------------------------------------
// All-day row: banner lanes over a run of consecutive days
// ---------------------------------------------------------------------------

export interface RowBanner<O extends Span = Occurrence> {
  occ: O;
  lane: number;
  /** 0-based first column and exclusive end column within `days`. */
  startCol: number;
  endCol: number;
  continuesBefore: boolean;
  continuesAfter: boolean;
}

/** Packs banner-row occurrences into lanes across `days` (consecutive dates). */
export function layoutBanners<O extends Span & { title?: string }>(
  days: ISODate[],
  occurrences: O[],
): { banners: RowBanner<O>[]; lanes: number } {
  if (days.length === 0) return { banners: [], lanes: 0 };
  const first = days[0];
  const last = days[days.length - 1];
  const list = occurrences
    .filter(inBannerRow)
    .map((o) => ({ o, c: coverage(o) }))
    .filter(({ c }) => c.first <= last && c.last >= first)
    .sort(
      (a, b) =>
        a.c.first.localeCompare(b.c.first) ||
        b.c.last.localeCompare(a.c.last) ||
        Number(b.o.all_day) - Number(a.o.all_day) ||
        a.o.start.localeCompare(b.o.start) ||
        (a.o.title ?? "").localeCompare(b.o.title ?? ""),
    );
  const laneEnds: number[] = [];
  const banners: RowBanner<O>[] = [];
  for (const { o, c } of list) {
    const startCol = Math.max(0, daysBetween(first, c.first));
    const endCol = Math.min(days.length, daysBetween(first, c.last) + 1);
    let lane = laneEnds.findIndex((free) => free <= startCol);
    if (lane === -1) lane = laneEnds.length;
    laneEnds[lane] = endCol;
    banners.push({ occ: o, lane, startCol, endCol, continuesBefore: c.first < first, continuesAfter: c.last > last });
  }
  return { banners, lanes: laneEnds.length };
}

// ---------------------------------------------------------------------------
// Dragging
// ---------------------------------------------------------------------------

export type DragMode = "move" | "resize";

/** How far a drag moved an occurrence's start and end, in minutes. */
export interface TimeShift {
  startDelta: number;
  endDelta: number;
}

/**
 * The shift for a drag, snapped so the dragged edge lands on a 15-minute line.
 *  - move:   `minutes` is the raw vertical movement, `days` the columns crossed;
 *            the new START is snapped, and the duration is kept.
 *  - resize: `minutes` is the raw movement of the bottom edge; the new END is
 *            snapped and kept at least one snap step after the start.
 * `occ` holds viewer-zone times (what the grid draws).
 */
export function dragShift(occ: Span, mode: DragMode, minutes: number, days = 0, step = SNAP_MINUTES): TimeShift {
  const s = naiveMinutes(occ.start);
  const e = naiveMinutes(occ.end);
  // Less than half a step of vertical movement keeps the time as it is (so a
  // purely sideways move of a 09:10 event stays at 09:10).
  const still = Math.abs(minutes) < step / 2;
  if (mode === "move") {
    const d = days * DAY_MINUTES + (still ? 0 : snap(s + minutes, step) - s);
    return { startDelta: d, endDelta: d };
  }
  if (still) return { startDelta: 0, endDelta: 0 };
  const end = Math.max(s + step, snap(e + minutes, step));
  return { startDelta: 0, endDelta: end - e };
}

/** A shift for keyboard nudging: whole steps, no snapping of the existing time. */
export function nudgeShift(mode: DragMode, minutes: number): TimeShift {
  return mode === "move" ? { startDelta: minutes, endDelta: minutes } : { startDelta: 0, endDelta: minutes };
}

export const isNoShift = (s: TimeShift) => s.startDelta === 0 && s.endDelta === 0;

/** Apply a shift to a pair of wall-clock strings ("YYYY-MM-DDTHH:MM[:SS]"). */
export function shiftTimes(times: { start: string; end: string }, shift: TimeShift): { start: string; end: string } {
  // Dates stay dates (all-day events move by whole days).
  const move = (t: string, d: number) => {
    if (!d) return t;
    const moved = fromNaiveMinutes(naiveMinutes(t) + d);
    return t.length === 10 ? moved.slice(0, 10) : moved;
  };
  return { start: move(times.start, shift.startDelta), end: move(times.end, shift.endDelta) };
}

/** A whole-day move (Month view drag, or Alt+←/→). */
export const dayShift = (days: number): TimeShift => ({ startDelta: days * DAY_MINUTES, endDelta: days * DAY_MINUTES });

/**
 * The `edit_occurrence` changes for a shift: only start and/or end, in the
 * event's own zone (`event_start` / `event_end`). Wall-clock shifts are the
 * same in both zones except across a DST change, which the user then sees and
 * can correct; the alternative (converting zones here) belongs in Rust.
 */
export function shiftChanges(occ: Pick<Occurrence, "event_start" | "event_end">, shift: TimeShift): EventChanges {
  const next = shiftTimes({ start: occ.event_start, end: occ.event_end }, shift);
  const c: EventChanges = {};
  if (shift.startDelta) c.start = next.start;
  if (shift.endDelta) c.end = next.end;
  return c;
}

/** The occurrence as it will look after the shift (for an optimistic redraw / drag preview). */
export function shiftedOccurrence<O extends Occurrence>(occ: O, shift: TimeShift): O {
  const viewer = shiftTimes(occ, shift);
  const own = shiftTimes({ start: occ.event_start, end: occ.event_end }, shift);
  return { ...occ, start: viewer.start, end: viewer.end, event_start: own.start, event_end: own.end };
}

/** The opposite shift (for undo). */
export const invertShift = (s: TimeShift): TimeShift => ({ startDelta: -s.startDelta, endDelta: -s.endDelta });

/** Days in the week containing `date`, starting on `weekStartsOn` (0 = Sunday). */
export function weekDays(date: ISODate, weekStartsOn: number): ISODate[] {
  const wd = new Date(`${date}T00:00:00Z`).getUTCDay();
  const start = addDays(date, -((wd - weekStartsOn + 7) % 7));
  return Array.from({ length: 7 }, (_, i) => addDays(start, i));
}
