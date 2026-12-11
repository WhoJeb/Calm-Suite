// Fixture snapshots for development and tests: the mockups' Friday (now
// Sat 12 Dec 2026 02:48, Sydney; spec §11) and variants for the states a theme must draw.
// Open the page with `?fixture=<name>` under `npm run dev` (see routes/+page.svelte).

import type { Snapshot } from "../snapshot";
import friday from "./friday.json";

const clone = (): Snapshot => structuredClone(friday as Snapshot);

/** Phase 1 as it will really ship: calendar and notes not connected yet, no screen time. */
function phase1(): Snapshot {
  const s = clone();
  s.sources.calendar = { state: "not_connected", as_of: null, error: null };
  s.sources.notes = { state: "not_connected", as_of: null, error: null };
  s.sources.screen = { state: "not_connected", as_of: null, error: null };
  s.calendar = { today: [], next: null, tomorrow: [] };
  s.notes = { items: [] };
  s.screen = null;
  s.hours = null; // the week-by-hour grid arrives in Phase 4
  s.gaps = s.gaps.map((g) => ({ ...g, overlaps: [] }));
  s.commitments = s.commitments.map((c) => ({ ...c, planned: null, missed_event_ids: [] }));
  return s;
}

/** Friday with screen time not collected yet (the phone lane hides), calendar and notes as in the mockup. */
function noScreen(): Snapshot {
  const s = clone();
  s.sources.screen = { state: "not_connected", as_of: null, error: null };
  s.screen = null;
  s.gaps = s.gaps.map((g) => ({ ...g, overlaps: g.overlaps.filter((o) => o.kind !== "screen") }));
  return s;
}

/** Every source stale: calm-server unreachable since 02:31, the dashboard shows its cache. */
function allStale(): Snapshot {
  const s = clone();
  for (const k of ["time", "calendar", "notes", "screen"] as const) {
    s.sources[k] = { state: "stale", as_of: "2026-12-12T02:31:00+11:00", error: "couldn't reach calm-server" };
  }
  return s;
}

/** Nothing running: the last entry stopped at 23:55, the night since is one long gap. */
function idle(): Snapshot {
  const s = clone();
  const run = 3000;
  s.timer = null;
  s.entries = s.entries.filter((e) => !e.running);
  s.gaps = s.gaps.map((g) => ({ ...g, longest: false }));
  const last = s.gaps[s.gaps.length - 1];
  s.gaps[s.gaps.length - 1] = { ...last, end: s.generated_at, seconds: 10380, longest: true };
  const t = s.totals.today;
  s.totals.today = { ...t, tracked: t.tracked - run, untracked: t.untracked + run, after_midnight: 0, goal_left: t.goal_left + run };
  const w = s.totals.week;
  s.totals.week = {
    ...w,
    tracked: w.tracked - run,
    goal_left: w.goal_left + run,
    after_midnight: w.after_midnight - run,
    days: w.days.map((d) => (d.is_today ? { ...d, tracked: d.tracked - run } : d)),
  };
  s.projects = s.projects.map((p) => (p.project.id === "p-calm" ? { ...p, today: p.today - run, week: p.week - run } : p));
  s.goals.daily.tracked -= run;
  s.goals.weekly.tracked -= run;
  if (s.hours) s.hours[5] = s.hours[5].map(() => 0); // the running 01:58–02:48 was Saturday's only time
  return s;
}

/** Calendar source failing with no cache yet. */
function calendarUnavailable(): Snapshot {
  const s = clone();
  s.sources.calendar = { state: "unavailable", as_of: null, error: "couldn't reach calm-server" };
  s.calendar = { today: [], next: null, tomorrow: [] };
  return s;
}

export const FIXTURES: Record<string, () => Snapshot> = {
  friday: clone,
  "no-screen": noScreen,
  phase1,
  stale: allStale,
  idle,
  "calendar-unavailable": calendarUnavailable,
};

export function fixture(name: string): Snapshot | null {
  return FIXTURES[name]?.() ?? null;
}
