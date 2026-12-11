// The shift snapshot (spec §6): the one JSON object the backend computes and
// every theme draws. Durations are integer seconds, instants ISO 8601 with an
// offset, dates YYYY-MM-DD. Themes format everything with format.ts.

export type ISODate = string;
export type Instant = string;
export type Seconds = number;

export type SourceName = "time" | "calendar" | "notes" | "screen";
export type SourceStateName = "live" | "stale" | "unavailable" | "not_connected";

export interface SourceState {
  state: SourceStateName;
  as_of: Instant | null;
  error: string | null;
}

export interface ProjectRef {
  id: string;
  name: string;
  colour: string;
  glyph: string;
}

export interface Shift {
  day: ISODate;
  start: Instant;
  end: Instant;
  rollover_hour: number;
  active_start: Instant | null;
  left: Seconds;
}

export interface Timer {
  entry_id: string;
  description: string;
  project: ProjectRef | null;
  task: ProjectRef | null;
  billable: boolean;
  start: Instant;
  elapsed: Seconds;
}

export interface Flag {
  kind: "long_timer";
  entry_id: string;
  description: string;
  project: ProjectRef | null;
  start: Instant;
  end: Instant | null;
  seconds: Seconds;
  held_out: boolean;
  running: boolean;
}

export interface Entry {
  id: string;
  start: Instant;
  end: Instant | null;
  running: boolean;
  seconds: Seconds;
  description: string;
  project: ProjectRef | null;
  task: ProjectRef | null;
  billable: boolean;
  earnings_cents: number;
  flag: Flag["kind"] | null;
}

export interface GapOverlap {
  kind: "calendar" | "screen";
  label: string;
  seconds: Seconds;
}

export interface Gap {
  start: Instant;
  end: Instant;
  seconds: Seconds;
  longest: boolean;
  overlaps: GapOverlap[];
}

export type EventStatus = "past" | "now" | "next" | "later";

export interface CalendarEvent {
  id: string;
  title: string;
  start: Instant;
  end: Instant;
  all_day: boolean;
  calendar: { name: string; colour: string; glyph: string };
  status: EventStatus;
  commitment_id: string | null;
  missed: boolean;
}

export interface DayTotals {
  tracked: Seconds;
  untracked: Seconds;
  billable: Seconds;
  earnings_cents: number;
  after_midnight: Seconds;
  goal: Seconds;
  goal_left: Seconds;
}

export interface WeekDay {
  day: ISODate;
  weekday: number; // 1 = Monday … 7 = Sunday
  tracked: Seconds;
  goal_met: boolean;
  is_today: boolean;
}

export interface WeekTotals {
  start: ISODate;
  end: ISODate;
  tracked: Seconds;
  goal: Seconds;
  goal_left: Seconds;
  billable: Seconds;
  earnings_cents: number;
  after_midnight: Seconds;
  days: WeekDay[];
}

export interface ProjectTotals {
  project: ProjectRef;
  client: string | null;
  today: Seconds;
  week: Seconds;
  billable_week: Seconds;
  earnings_week_cents: number;
}

export interface Estimate {
  kind: "project" | "task";
  label: string;
  project: ProjectRef | null;
  task?: { id: string; name: string } | null;
  estimate: Seconds;
  actual: Seconds;
  ratio: number;
}

export interface Goal {
  goal: Seconds;
  tracked: Seconds;
  met: boolean;
}

export interface Goals {
  daily: Goal;
  weekly: Goal;
  streak: { current: number; best: number; met_days: ISODate[] };
}

export interface Commitment {
  id: string;
  name: string;
  project?: ProjectRef | null;
  period: "day" | "week";
  target: Seconds;
  tracked: Seconds;
  planned: Seconds | null;
  streak_days: number;
  last_tracked_day: ISODate | null;
  missed_event_ids: string[];
}

export interface NoteItem {
  id: string;
  title: string;
  kind: "pinned" | "recent";
  edited_at: Instant;
  url: string | null;
}

export interface ScreenApp {
  name: string;
  today: Seconds;
  after_midnight: Seconds;
  week: Seconds;
  last_week: Seconds;
}

export interface ScreenBucket {
  start: Instant;
  app: string;
  seconds: Seconds;
}

export interface Screen {
  apps: ScreenApp[];
  buckets: ScreenBucket[];
}

export interface Snapshot {
  version: number;
  generated_at: Instant;
  tz: string;
  currency: string;
  shift: Shift;
  sources: Record<SourceName, SourceState>;
  timer: Timer | null;
  entries: Entry[];
  gaps: Gap[];
  flags: Flag[];
  calendar: { today: CalendarEvent[]; next: CalendarEvent | null; tomorrow: CalendarEvent[] };
  totals: { today: DayTotals; week: WeekTotals };
  projects: ProjectTotals[];
  estimates: Estimate[];
  goals: Goals;
  commitments: Commitment[];
  notes: { items: NoteItem[] };
  screen: Screen | null;
  /** Phase 4: tracked minutes per local clock hour, [calendar day of the week][hour 0–23], 0–60. */
  hours: number[][] | null;
  links: { time: string | null; calendar: string | null; notes: string | null };
}

// ---- fetching -------------------------------------------------------------

export const REFRESH_MS = 30_000;

/** The browser's IANA zone, sent as `tz` so the shift is cut where the viewer is. */
export function browserZone(): string | null {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || null;
  } catch {
    return null;
  }
}

/** `/api/snapshot?tz=…&now=…` (`now` is honoured only when the backend allows a fake now). */
export function snapshotUrl(opts: { tz?: string | null; now?: string | null } = {}): string {
  const q = new URLSearchParams();
  if (opts.tz) q.set("tz", opts.tz);
  if (opts.now) q.set("now", opts.now);
  const s = q.toString();
  return s ? `/api/snapshot?${s}` : "/api/snapshot";
}

export async function fetchSnapshot(
  opts: { tz?: string | null; now?: string | null; fetch?: typeof fetch; signal?: AbortSignal } = {},
): Promise<Snapshot> {
  const f = opts.fetch ?? fetch;
  const res = await f(snapshotUrl(opts), { signal: opts.signal, headers: { Accept: "application/json" } });
  if (!res.ok) throw new Error(`snapshot ${res.status}`);
  const body = (await res.json()) as Snapshot;
  if (!body || typeof body !== "object" || !body.shift || !body.sources) throw new Error("snapshot: bad shape");
  return body;
}

/** What a page holds: the last good snapshot, when it arrived, and whether the last refresh failed. */
export interface FeedState {
  snapshot: Snapshot | null;
  /** Client clock (ms) when `snapshot` arrived: anchors the ticking clock. */
  receivedAt: number;
  /** True while the latest refresh failed and an older snapshot is shown. */
  unreachable: boolean;
}

/**
 * Refreshes every `intervalMs` and keeps the last good snapshot when a refresh
 * fails. `load` is injectable for tests and the fixture viewer. Returns a stop
 * function.
 */
export function startFeed(
  load: () => Promise<Snapshot>,
  onChange: (s: FeedState) => void,
  opts: { intervalMs?: number; now?: () => number; setInterval?: typeof setInterval; clearInterval?: typeof clearInterval } = {},
): () => void {
  const now = opts.now ?? Date.now;
  const si = opts.setInterval ?? setInterval;
  const ci = opts.clearInterval ?? clearInterval;
  let state: FeedState = { snapshot: null, receivedAt: 0, unreachable: false };
  let stopped = false;
  let inFlight = false;

  const tick = async () => {
    if (inFlight || stopped) return;
    inFlight = true;
    try {
      const s = await load();
      if (stopped) return;
      state = { snapshot: s, receivedAt: now(), unreachable: false };
    } catch {
      if (stopped) return;
      state = { ...state, unreachable: true };
    } finally {
      inFlight = false;
    }
    onChange(state);
  };

  void tick();
  const id = si(tick, opts.intervalMs ?? REFRESH_MS);
  return () => {
    stopped = true;
    ci(id);
  };
}
