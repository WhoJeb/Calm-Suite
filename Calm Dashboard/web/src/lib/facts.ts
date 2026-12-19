// Facts about the shift that more than one theme states: the longest gap and
// what overlapped it, missed plans, long timers, screen time, after midnight.
// Worked out from the snapshot as plain data (unit-tested); each theme only
// lays the parts out. Every string is a fact or a number, never advice.

import { change, clock, clockRange, eventShortTitle, hm, localDate, minutesShort, weekdayShort } from "./format";
import type { CalendarEvent, Gap, GapOverlap, Snapshot } from "./snapshot";

/** A run of text; `b` runs are set in the main ink, the rest in the secondary ink. */
export type Part = string | { b: string; tone?: "red" };

export interface Fact {
  key: string;
  red: boolean;
  /** What the fact is about, for themes that colour by kind. */
  kind: "gap" | "missed" | "flag" | "screen" | "midnight";
  parts: Part[];
}

const MAX_FACTS = 5;

/**
 * The one overlap worth naming for a gap: the biggest screen-time app if it ran
 * 5 min or more, else the longest calendar event if it covered 10 min or more.
 */
export function gapOverlap(g: Gap): GapOverlap | null {
  const screen = g.overlaps.filter((o) => o.kind === "screen").sort((a, b) => b.seconds - a.seconds)[0];
  if (screen && screen.seconds >= 300) return screen;
  const cal = g.overlaps.filter((o) => o.kind === "calendar").sort((a, b) => b.seconds - a.seconds)[0];
  if (cal && cal.seconds >= 600) return cal;
  return null;
}

function overlapText(g: Gap): Part[] {
  const o = gapOverlap(g);
  if (!o) return [];
  if (o.kind === "screen") return [` ${o.label} ran ${minutesShort(o.seconds)} inside it.`];
  return [" ", { b: o.label }, " was on the calendar."];
}

function gapFact(g: Gap, tz: string): Fact {
  const parts: Part[] = ["Untracked, ", { b: clockRange(g.start, g.end, tz) }, g.longest ? ". Longest tonight." : "."];
  return { key: hm(g.seconds), red: g.longest, kind: "gap", parts: [...parts, ...overlapText(g)] };
}

/**
 * The Gaps facts: the longest gap, missed plans, long timers, screen time, then
 * the other gaps, at most five. `gaps: false` leaves the gaps themselves out
 * (for a theme that lists them elsewhere, like Logbook's ledger).
 */
export function gapFacts(s: Snapshot, opts: { gaps?: boolean; max?: number } = {}): Fact[] {
  const tz = s.tz;
  const withGaps = opts.gaps ?? true;
  const max = opts.max ?? MAX_FACTS;
  const facts: Fact[] = [];
  const longest = withGaps ? s.gaps.find((g) => g.longest) : undefined;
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
      facts.push({ key: "0:00", red: false, kind: "missed", parts });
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
    facts.push({ key: hm(f.seconds), red: true, kind: "flag", parts });
  }

  if (s.screen && s.screen.apps.length) {
    const byToday = [...s.screen.apps].sort((a, b) => b.today - a.today);
    const top = byToday[0];
    if (top.today > 0) {
      const parts: Part[] = [`${top.name} today, `, { b: hm(top.after_midnight) }, " after midnight."];
      const second = byToday[1];
      if (second && second.today > 0) parts.push(` ${second.name} `, { b: hm(second.today) }, ".");
      facts.push({ key: hm(top.today), red: false, kind: "screen", parts });
    }
    const byWeek = [...s.screen.apps].sort((a, b) => b.week - a.week)[0];
    const delta = byWeek ? change(byWeek.week, byWeek.last_week) : null;
    if (byWeek && delta) {
      facts.push({
        key: delta,
        red: false,
        kind: "screen",
        parts: [`${byWeek.name} week `, { b: hm(byWeek.week) }, ` vs ${hm(byWeek.last_week)}. After midnight this week: `, { b: hm(s.totals.week.after_midnight) }, " work."],
      });
    }
  } else if (s.totals.week.after_midnight > 0) {
    facts.push({
      key: hm(s.totals.today.after_midnight),
      red: false,
      kind: "midnight",
      parts: ["Tracked after midnight tonight. This week, ", { b: hm(s.totals.week.after_midnight) }, " after midnight."],
    });
  }

  const rest = withGaps ? s.gaps.filter((g) => !g.longest).sort((a, b) => b.seconds - a.seconds) : [];
  for (const g of rest) {
    if (facts.length >= max) break;
    facts.push(gapFact(g, tz));
  }
  return facts.slice(0, max);
}

