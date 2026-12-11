// What the Lantern columns say, worked out from the snapshot as plain data so
// it can be unit-tested. The layout only draws these. Every string is a fact or
// a number, one short line, never advice.

import {
  change,
  clock,
  clockRange,
  dateLabel,
  daysBetween,
  eventShortTitle,
  hm,
  localDate,
  minutesShort,
  plural,
  weekdayShort,
} from "../../format";
import type { CalendarEvent, Gap, ProjectRef, Snapshot } from "../../snapshot";
import type { Live } from "../../time";

/** A run of text; `b` runs are set in the main ink, the rest in the secondary ink. */
export type Part = string | { b: string; tone?: "red" };

export interface Fact {
  key: string;
  red: boolean;
  parts: Part[];
}

const MAX_FACTS = 5;

function overlapText(g: Gap): Part[] {
  const screen = g.overlaps.filter((o) => o.kind === "screen").sort((a, b) => b.seconds - a.seconds)[0];
  if (screen && screen.seconds >= 300) return [` ${screen.label} ran ${minutesShort(screen.seconds)} inside it.`];
  const cal = g.overlaps.filter((o) => o.kind === "calendar").sort((a, b) => b.seconds - a.seconds)[0];
  if (cal && cal.seconds >= 600) return [" ", { b: cal.label }, " was on the calendar."];
  return [];
}

function gapFact(g: Gap, tz: string): Fact {
  const parts: Part[] = ["Untracked, ", { b: clockRange(g.start, g.end, tz) }, g.longest ? ". Longest tonight." : "."];
  return { key: hm(g.seconds), red: g.longest, parts: [...parts, ...overlapText(g)] };
}

/** The Gaps column: the longest gap, missed plans, long timers, screen time, then the other gaps. */
export function gapFacts(s: Snapshot): Fact[] {
  const tz = s.tz;
  const facts: Fact[] = [];
  const longest = s.gaps.find((g) => g.longest);
  if (longest) facts.push(gapFact(longest, tz));

  const events = new Map<string, CalendarEvent>(s.calendar.today.map((e) => [e.id, e]));
  for (const c of s.commitments) {
    for (const id of c.missed_event_ids) {
      const ev = events.get(id);
      if (!ev) continue;
      const parts: Part[] = [`${c.name} tracked at the ${clock(ev.start, tz)} `, { b: eventShortTitle(ev.title, c.name) }, " slot."];
      if (c.planned != null) {
        const when = c.period === "week" ? "This week" : "Today";
        parts.push(` ${when} planned `, { b: hm(c.planned) }, ", tracked ", { b: hm(c.tracked) }, ".");
      }
      facts.push({ key: "0:00", red: false, parts });
    }
  }

  for (const f of s.flags) {
    if (f.kind !== "long_timer") continue;
    const startDay = localDate(f.start, tz);
    const name = f.project ? `${f.project.name} · ${f.description}` : f.description;
    const parts: Part[] = [`${weekdayShort(startDay)} `, { b: name }];
    if (f.running) {
      parts.push(" timer, still running.");
    } else if (f.end) {
      const endDay = localDate(f.end, tz);
      const overnight = endDay !== startDay;
      parts.push(overnight ? " timer, overnight to " : " timer, to ", clock(f.end, tz), overnight ? ` ${weekdayShort(endDay)}.` : ".");
    }
    if (f.held_out) parts.push(" Flagged, held out of totals.");
    else parts.push(" Flagged.");
    facts.push({ key: hm(f.seconds), red: true, parts });
  }

  if (s.screen && s.screen.apps.length) {
    const byToday = [...s.screen.apps].sort((a, b) => b.today - a.today);
    const top = byToday[0];
    if (top.today > 0) {
      const parts: Part[] = [`${top.name} today, `, { b: hm(top.after_midnight) }, " after midnight."];
      const second = byToday[1];
      if (second && second.today > 0) parts.push(` ${second.name} `, { b: hm(second.today) }, ".");
      facts.push({ key: hm(top.today), red: false, parts });
    }
    const byWeek = [...s.screen.apps].sort((a, b) => b.week - a.week)[0];
    const delta = byWeek ? change(byWeek.week, byWeek.last_week) : null;
    if (byWeek && delta) {
      facts.push({
        key: delta,
        red: false,
        parts: [`${byWeek.name} week `, { b: hm(byWeek.week) }, ` vs ${hm(byWeek.last_week)}. After midnight this week: `, { b: hm(s.totals.week.after_midnight) }, " work."],
      });
    }
  } else if (s.totals.week.after_midnight > 0) {
    facts.push({
      key: hm(s.totals.today.after_midnight),
      red: false,
      parts: ["Tracked after midnight tonight. This week, ", { b: hm(s.totals.week.after_midnight) }, " after midnight."],
    });
  }

  const rest = s.gaps.filter((g) => !g.longest).sort((a, b) => b.seconds - a.seconds);
  for (const g of rest) {
    if (facts.length >= MAX_FACTS) break;
    facts.push(gapFact(g, tz));
  }
  return facts.slice(0, MAX_FACTS);
}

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
    if (c.streak_days > 0) {
      going.push({ label: c.name, value: plural(c.streak_days, "day"), tone: "plain", sub: null });
    } else if (c.last_tracked_day) {
      const days = Math.max(1, daysBetween(c.last_tracked_day, s.shift.day));
      off.push({ label: c.name, value: `${plural(days, "day")} off`, tone: "red", sub: `last tracked ${dateLabel(c.last_tracked_day)}` });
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
