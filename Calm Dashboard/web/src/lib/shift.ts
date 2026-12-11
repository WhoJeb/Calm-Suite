// Derived views of the shift that more than one theme draws: the ledger (entries,
// calendar events and gaps in time order), the week by day, projects with their
// estimates and plans, commitment streaks, and the week-by-hour grid. Pure
// functions over the snapshot (and the page's ticking `now`), unit-tested, so no
// theme works out its own numbers.

import { daysBetween, localDate, localParts, weekdayShort } from "./format";
import { gapOverlap } from "./facts";
import type {
  CalendarEvent,
  Commitment,
  Estimate,
  EventStatus,
  GapOverlap,
  ISODate,
  ProjectRef,
  Snapshot,
} from "./snapshot";
import { ms, type Live } from "./time";

// ---- the ledger ---------------------------------------------------------------

export interface LedgerEntry {
  kind: "entry";
  key: string;
  start: number;
  /** null while running */
  end: number | null;
  running: boolean;
  /** Live for the running entry. */
  seconds: number;
  description: string;
  project: ProjectRef | null;
  billable: boolean;
  earnings_cents: number;
  flagged: boolean;
}

export interface LedgerGap {
  kind: "gap";
  key: string;
  start: number;
  end: number;
  seconds: number;
  longest: boolean;
  /** The one overlap worth naming (see facts.gapOverlap), or null. */
  overlap: GapOverlap | null;
  /** Commitment slots on the calendar that fell inside this gap and were missed. */
  missed: CalendarEvent[];
}

export interface LedgerEvent {
  kind: "event";
  key: string;
  start: number;
  end: number;
  title: string;
  status: EventStatus;
  missed: boolean;
  /** The commitment's name when the event is one of its planned slots. */
  commitment: string | null;
}

export type LedgerRow = LedgerEntry | LedgerGap | LedgerEvent;

const ORDER: Record<LedgerRow["kind"], number> = { event: 0, entry: 1, gap: 2 };

/**
 * The shift in time order: entries, gaps and (with `events`) today's timed
 * calendar events. A tie at the same start puts the event first, then the entry.
 */
export function ledger(s: Snapshot, now: number, opts: { events?: boolean } = {}): LedgerRow[] {
  const withEvents = opts.events ?? true;
  const names = new Map(s.commitments.map((c) => [c.id, c.name]));
  const timed = s.calendar.today.filter((e) => !e.all_day);
  const rows: LedgerRow[] = [];
  for (const e of s.entries) {
    rows.push({
      kind: "entry",
      key: `e:${e.id}`,
      start: ms(e.start),
      end: e.running || !e.end ? null : ms(e.end),
      running: e.running,
      seconds: e.running ? Math.max(0, Math.floor((now - ms(e.start)) / 1000)) : e.seconds,
      description: e.description,
      project: e.project,
      billable: e.billable,
      earnings_cents: e.earnings_cents,
      flagged: isHeldOut(s, e),
    });
  }
  for (const g of s.gaps) {
    const a = ms(g.start);
    const b = ms(g.end);
    rows.push({
      kind: "gap",
      key: `g:${g.start}`,
      start: a,
      end: b,
      seconds: g.seconds,
      longest: g.longest,
      overlap: gapOverlap(g),
      missed: timed.filter((e) => e.missed && ms(e.start) < b && ms(e.end) > a),
    });
  }
  if (withEvents) {
    for (const e of timed) {
      rows.push({
        kind: "event",
        key: `c:${e.id}`,
        start: ms(e.start),
        end: ms(e.end),
        title: e.title,
        status: e.status,
        missed: e.missed,
        commitment: e.commitment_id ? (names.get(e.commitment_id) ?? null) : null,
      });
    }
  }
  return rows.sort((a, b) => a.start - b.start || ORDER[a.kind] - ORDER[b.kind]);
}

// ---- the week by day -----------------------------------------------------------

export interface DayRow {
  day: ISODate;
  weekday: number;
  /** "Mon" */
  label: string;
  /** Live for today. */
  seconds: number;
  /** seconds / the daily goal (not capped). */
  ofGoal: number;
  today: boolean;
  future: boolean;
  met: boolean;
}

/** All seven shift days of the week, today's growing with the running timer. */
export function weekDays(s: Snapshot, l: Live): DayRow[] {
  const goal = s.goals.daily.goal || s.totals.today.goal;
  return s.totals.week.days.map((d) => {
    const seconds = d.is_today ? l.todayTracked : d.tracked;
    return {
      day: d.day,
      weekday: d.weekday,
      label: weekdayShort(d.day),
      seconds,
      ofGoal: goal > 0 ? seconds / goal : 0,
      today: d.is_today,
      future: d.day > s.shift.day,
      met: d.goal_met || (d.is_today && goal > 0 && seconds >= goal),
    };
  });
}

// ---- projects, estimates, plans ---------------------------------------------------

export interface PlanLine {
  commitment: string;
  period: "day" | "week";
  planned: number;
  tracked: number;
}

export interface ProjectLine {
  project: ProjectRef;
  client: string | null;
  today: number;
  week: number;
  earningsWeekCents: number;
  /** The project's own estimate, else its first task's. */
  estimate: EstimateLine | null;
  /** A commitment on this project with a plan side. */
  plan: PlanLine | null;
}

export interface EstimateLine {
  kind: Estimate["kind"];
  /** "Invoice export": the task's name, or the project's for a project estimate. */
  short: string;
  /** "Fjord Labs · Invoice export" */
  label: string;
  project: ProjectRef | null;
  actual: number;
  estimate: number;
  ratio: number;
  /** Seconds left on the estimate (0 when over). */
  left: number;
  /** Seconds over the estimate (0 when under). */
  over: number;
  /** actual and estimate as fractions of the largest of either across all lines (one scale for every bar). */
  actualOfScale: number;
  estimateOfScale: number;
}

function commitmentProject(c: Commitment, projects: ProjectRef[]): string | null {
  if (c.project) return c.project.id;
  return projects.find((p) => p.name.toLowerCase() === c.name.toLowerCase())?.id ?? null;
}

/** Every estimate, with what's left or over and a shared bar scale. */
export function estimateLines(s: Snapshot): EstimateLine[] {
  const scale = Math.max(1, ...s.estimates.map((e) => Math.max(e.actual, e.estimate)));
  return s.estimates.map((e) => {
    const parts = e.label.split(" · ");
    const short = e.task?.name ?? (e.kind === "task" && parts.length > 1 ? parts[parts.length - 1] : (e.project?.name ?? e.label));
    return {
      kind: e.kind,
      short,
      label: e.label,
      project: e.project,
      actual: e.actual,
      estimate: e.estimate,
      ratio: e.ratio,
      left: Math.max(0, e.estimate - e.actual),
      over: Math.max(0, e.actual - e.estimate),
      actualOfScale: e.actual / scale,
      estimateOfScale: e.estimate / scale,
    };
  });
}

/** Projects with time this week (or today), most this week first, with their estimate and plan. */
export function projectLines(s: Snapshot, l: Live): ProjectLine[] {
  const estimates = estimateLines(s);
  const refs = s.projects.map((p) => p.project);
  return s.projects
    .map((p) => {
      const id = p.project.id;
      const own = estimates.filter((e) => e.project?.id === id);
      const c = s.commitments.find((x) => x.planned != null && commitmentProject(x, refs) === id);
      return {
        project: p.project,
        client: p.client,
        today: l.projectToday(id),
        week: l.projectWeek(id),
        earningsWeekCents: p.earnings_week_cents,
        estimate: own.find((e) => e.kind === "project") ?? own[0] ?? null,
        plan: c ? { commitment: c.name, period: c.period, planned: c.planned ?? 0, tracked: c.tracked } : null,
      };
    })
    .filter((p) => p.week > 0 || p.today > 0)
    .sort((a, b) => b.week - a.week || b.today - a.today);
}

// ---- commitments and streaks ---------------------------------------------------------

export type CommitmentState =
  | { kind: "going"; days: number }
  | { kind: "off"; days: number; since: ISODate }
  | { kind: "never" };

/** A commitment's streak: running, lapsed (whole days since it was last tracked), or never tracked. */
export function commitmentState(c: Commitment, shiftDay: ISODate): CommitmentState {
  if (c.streak_days > 0) return { kind: "going", days: c.streak_days };
  if (c.last_tracked_day) return { kind: "off", days: Math.max(1, daysBetween(c.last_tracked_day, shiftDay)), since: c.last_tracked_day };
  return { kind: "never" };
}

/** `n` cells, the last `days` of them on: a streak drawn as dots, oldest first. */
export function streakCells(days: number, n = 30): boolean[] {
  const on = Math.max(0, Math.min(n, days));
  return Array.from({ length: n }, (_, i) => i >= n - on);
}

export type DayMark = "met" | "open" | "missed" | "future";

/** The daily goal over the week: met, today still open, missed, or still to come. */
export function goalMarks(s: Snapshot, l: Live): { day: ISODate; letter: string; mark: DayMark }[] {
  return weekDays(s, l).map((d) => ({
    day: d.day,
    letter: d.label[0],
    mark: d.met ? "met" : d.today ? "open" : d.future ? "future" : "missed",
  }));
}

// ---- the week by hour (Telemetry) ---------------------------------------------------

export interface HourRow {
  day: ISODate;
  label: string;
  /** Tracked minutes (0–60) per column; column 0 is the rollover hour. */
  cells: number[];
  /** The shift day's tracked seconds (live for today). */
  seconds: number;
  today: boolean;
  future: boolean;
}

export interface HourGrid {
  /** Local clock hour of each column: rollover, rollover+1, … (24 columns). */
  hours: number[];
  rows: HourRow[];
  /** Held-out long timers, as [from, to) in columns (fractional) on a row. */
  held: { row: number; from: number; to: number }[];
  /** Where now falls (row, fractional column), if inside the week. */
  now: { row: number; at: number } | null;
}

/** Where an instant falls on the grid: the shift day's row and the fractional column from the rollover hour. */
function gridPos(at: number, weekStart: ISODate, rollover: number, tz: string): { row: number; col: number } {
  const p = localParts(at, tz);
  const date = localDate(at, tz);
  const row = daysBetween(weekStart, date) - (p.hour < rollover ? 1 : 0);
  const col = ((p.hour - rollover + 24) % 24) + p.minute / 60;
  return { row, col };
}

/**
 * The snapshot's `hours` (calendar days × clock hours, spec §5 rule 11) laid out
 * by shift day, so a night reads as one row: row i is the week's i-th shift day,
 * from its rollover hour to the next day's. Minutes after `generated_at` on the
 * running timer are added where they fall. Null when the snapshot has no grid.
 */
export function hourGrid(s: Snapshot, l: Live): HourGrid | null {
  if (!s.hours) return null;
  const now = l.now;
  const R = s.shift.rollover_hour;
  const tz = s.tz;
  const weekStart = s.totals.week.start;
  const minutes = s.hours.map((r) => [...r]);
  // calendar day index of the instant (0 = the week's first day)
  const cal = (at: number) => daysBetween(weekStart, localDate(at, tz));

  if (s.timer) {
    const from = Math.max(ms(s.generated_at), ms(s.timer.start));
    // minute by minute, at most a day's worth (refreshes come every 30 s)
    for (let t = from; t + 60_000 <= now && t < from + 86_400_000; t += 60_000) {
      const d = cal(t);
      if (d < 0 || d >= minutes.length) continue;
      const h = localParts(t, tz).hour;
      minutes[d][h] = Math.min(60, (minutes[d][h] ?? 0) + 1);
    }
  }

  const hours = Array.from({ length: 24 }, (_, j) => (R + j) % 24);
  const days = s.totals.week.days;
  const rows: HourRow[] = days.map((d, i) => ({
    day: d.day,
    label: weekdayShort(d.day),
    cells: hours.map((h, j) => {
      const idx = i + (R + j >= 24 ? 1 : 0);
      return minutes[idx]?.[h] ?? 0;
    }),
    seconds: d.is_today ? l.todayTracked : d.tracked,
    today: d.is_today,
    future: d.day > s.shift.day,
  }));

  const held: HourGrid["held"] = [];
  for (const f of s.flags) {
    if (!f.held_out || !f.end) continue;
    const a = gridPos(ms(f.start), weekStart, R, tz);
    const b = gridPos(ms(f.end), weekStart, R, tz);
    for (let r = Math.max(0, a.row); r <= Math.min(rows.length - 1, b.row); r++) {
      const from = r === a.row ? a.col : 0;
      const to = r === b.row ? b.col : 24;
      if (to > from) held.push({ row: r, from, to });
    }
  }

  const n = gridPos(now, weekStart, R, tz);
  return { hours, rows, held, now: n.row >= 0 && n.row < rows.length ? { row: n.row, at: n.col } : null };
}


/**
 * Held out of totals (spec §5.5): a *stopped* long timer that hasn't been
 * acknowledged. A running long timer is flagged but still counts, so it is
 * drawn and listed like any other entry.
 */
export function isHeldOut(s: Snapshot, e: { id: string; flag: string | null; running: boolean }): boolean {
  if (!e.flag || e.running) return false;
  const f = s.flags.find((x) => x.entry_id === e.id);
  return f ? f.held_out : true;
}
