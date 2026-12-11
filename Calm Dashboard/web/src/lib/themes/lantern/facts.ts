// What the Lantern columns say, worked out from the snapshot as plain data so
// it can be unit-tested. The layout only draws these. Every string is a fact or
// a number, one short line, never advice.

import { dateLabel, plural, weekdayShort } from "../../format";
import { commitmentState } from "../../shift";
import type { ProjectRef, Snapshot } from "../../snapshot";
import type { Live } from "../../time";

export { gapFacts, type Fact, type Part } from "../../facts";

// ---- Streaks -------------------------------------------------------------------

export interface StreakRow {
  label: string;
  value: string;
  tone: "plain" | "red" | "dim";
  sub: string | null;
}

export function streakRows(s: Snapshot): StreakRow[] {
  const going: StreakRow[] = [];
  const off: StreakRow[] = [];
  for (const c of s.commitments) {
    const st = commitmentState(c, s.shift.day);
    if (st.kind === "going") {
      going.push({ label: c.name, value: plural(st.days, "day"), tone: "plain", sub: null });
    } else if (st.kind === "off") {
      off.push({ label: c.name, value: `${plural(st.days, "day")} off`, tone: "red", sub: `last tracked ${dateLabel(st.since)}` });
    } else {
      off.push({ label: c.name, value: "not started", tone: "dim", sub: null });
    }
  }
  const st = s.goals.streak;
  const daily: StreakRow = { label: "Daily goal", value: `${st.current} · best ${st.best}`, tone: "plain", sub: null };
  return [...going, daily, ...off];
}

// ---- Tonight by project ---------------------------------------------------------

export interface ProjectRow {
  project: ProjectRef;
  seconds: number;
  dim: boolean;
}

/** Projects with time tonight, then commitment projects still at zero (matched by name). */
export function tonightRows(s: Snapshot, l: Live): ProjectRow[] {
  const names = new Set(s.commitments.map((c) => c.name.toLowerCase()));
  return s.projects
    .map((p) => ({ project: p.project, seconds: l.projectToday(p.project.id) }))
    .filter((p) => p.seconds > 0 || names.has(p.project.name.toLowerCase()))
    .sort((a, b) => b.seconds - a.seconds)
    .map((p) => ({ ...p, dim: p.seconds === 0 }));
}

/** Goal bar segments, as fractions of max(goal, tracked). */
export function goalSegments(rows: ProjectRow[], goal: number): { colour: string; fraction: number }[] {
  const total = rows.reduce((n, r) => n + r.seconds, 0);
  const scale = Math.max(goal, total, 1);
  return rows.filter((r) => r.seconds > 0).map((r) => ({ colour: r.project.colour, fraction: r.seconds / scale }));
}

// ---- Nights -------------------------------------------------------------------

export interface NightRow {
  day: string;
  label: string;
  seconds: number;
  fraction: number;
  today: boolean;
  met: boolean;
}

/**
 * Weekday bars (plus a weekend day that has time or is today). The bar's full
 * width is the daily goal / 0.8, so the goal tick sits at 80% as in the mockup.
 */
export function nightRows(s: Snapshot, l: Live): { rows: NightRow[]; tick: number } {
  const goal = s.goals.daily.goal || s.totals.today.goal;
  const days = s.totals.week.days
    .map((d) => ({ ...d, tracked: d.is_today ? l.todayTracked : d.tracked }))
    .filter((d) => d.weekday <= 5 || d.tracked > 0 || d.is_today);
  const scale = Math.max(goal / 0.8, ...days.map((d) => d.tracked), 1);
  return {
    tick: goal / scale,
    rows: days.map((d) => ({
      day: d.day,
      label: weekdayShort(d.day),
      seconds: d.tracked,
      fraction: d.tracked / scale,
      today: d.is_today,
      met: d.goal_met,
    })),
  };
}
