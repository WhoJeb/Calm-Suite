// Time maths shared by every theme: the ticking "now", live totals while a
// timer runs, and the shift timeline's scale and hour ticks. Pure functions.

import { localParts } from "./format";
import type { Instant, Snapshot } from "./snapshot";

export const ms = (at: Instant) => Date.parse(at);

/**
 * The page's "now", in ms: the snapshot's `generated_at` plus however long the
 * client has held it. Working from `generated_at` (not the client clock) means
 * a fake `now` from the backend or a fixture keeps ticking from where it was.
 */
export function liveNow(generatedAt: Instant, receivedAtMs: number, clientNowMs: number): number {
  return ms(generatedAt) + Math.max(0, clientNowMs - receivedAtMs);
}

/** The numbers that move while a timer runs, at `now`. */
export interface Live {
  now: number;
  /** Seconds since the snapshot was generated (0 when nothing is running). */
  extra: number;
  /** Running timer's elapsed seconds, or 0. */
  elapsed: number;
  todayTracked: number;
  goalLeft: number;
  weekTracked: number;
  weekLeft: number;
  /** Seconds until the shift ends. */
  shiftLeft: number;
  /** Today's seconds for a project, including the running timer. */
  projectToday: (projectId: string) => number;
  projectWeek: (projectId: string) => number;
}

export function live(s: Snapshot, now: number): Live {
  const since = Math.max(0, Math.floor((now - ms(s.generated_at)) / 1000));
  const running = s.timer;
  const extra = running ? since : 0;
  const elapsed = running ? Math.max(0, Math.floor((now - ms(running.start)) / 1000)) : 0;
  const runningProject = running?.project?.id ?? null;
  const today = s.totals.today;
  const week = s.totals.week;
  const todayTracked = today.tracked + extra;
  const weekTracked = week.tracked + extra;
  return {
    now,
    extra,
    elapsed,
    todayTracked,
    goalLeft: Math.max(0, today.goal - todayTracked),
    weekTracked,
    weekLeft: Math.max(0, week.goal - weekTracked),
    shiftLeft: Math.max(0, Math.floor((ms(s.shift.end) - now) / 1000)),
    projectToday: (id) => (s.projects.find((p) => p.project.id === id)?.today ?? 0) + (id === runningProject ? extra : 0),
    projectWeek: (id) => (s.projects.find((p) => p.project.id === id)?.week ?? 0) + (id === runningProject ? extra : 0),
  };
}

// ---- the shift timeline -------------------------------------------------------

export interface Axis {
  from: number;
  to: number;
}

/**
 * The span the timeline draws: from the active window's start (rounded down to
 * the half hour) to the shift's end. With no active window it starts at the
 * shift's start.
 */
export function shiftAxis(s: Snapshot): Axis {
  const to = ms(s.shift.end);
  const start = s.shift.active_start ? ms(s.shift.active_start) : ms(s.shift.start);
  const half = 30 * 60_000;
  const from = Math.max(ms(s.shift.start), Math.floor(start / half) * half);
  return { from, to: Math.max(to, from + half) };
}

/** Pixel x of an instant on an axis drawn `width` wide (clamped to the axis). */
export function xOf(at: number, axis: Axis, width: number): number {
  const t = Math.min(axis.to, Math.max(axis.from, at));
  return ((t - axis.from) / (axis.to - axis.from)) * width;
}

export interface HourTick {
  at: number;
  hour: number;
  midnight: boolean;
}

/** Every local whole hour strictly inside the axis, in the zone. */
export function hourTicks(axis: Axis, tz: string): HourTick[] {
  const ticks: HourTick[] = [];
  const startMin = Math.ceil(axis.from / 60_000) * 60_000;
  const p = localParts(startMin, tz);
  let t = startMin + ((60 - p.minute) % 60) * 60_000;
  if (t === axis.from) t += 3_600_000;
  for (; t < axis.to; t += 3_600_000) {
    const hour = localParts(t, tz).hour;
    ticks.push({ at: t, hour, midnight: hour === 0 });
  }
  return ticks;
}

/** The local midnight inside the axis, if any (the start of "after midnight"). */
export function midnightIn(axis: Axis, tz: string): number | null {
  return hourTicks(axis, tz).find((t) => t.midnight)?.at ?? null;
}
