// Browser-only stand-in for the Rust commands, used when the UI runs outside
// Tauri (plain `npm run dev`). Keeps data in memory and ignores time zones.
// Repeat rules get a SIMPLIFIED expansion (FREQ + INTERVAL + COUNT/UNTIL; BY*
// parts are ignored) and scopes are approximated ("following" is treated like
// "all"). Never used inside the real app, where Rust does all of this properly.

import { addDays, today } from "./dates";
import type { CalEvent, Calendar, EventChanges, Label, Occurrence, OccurrenceDetail, SearchResult, SyncStatus } from "./types";

const stamp = { created_at: "", updated_at: "", version: 1, deleted_at: null };
const cal = (id: string, name: string, glyph: string, colour: string, sort_order: number): Calendar => ({
  id, name, glyph, colour, sort_order, default_reminders: [10], hidden: false, ...stamp,
});
const calendars: Calendar[] = [
  cal("p", "Personal", "●", "#D9607F", 0),
  cal("w", "Work", "■", "#3D8BD8", 1),
  cal("h", "Health", "▲", "#27916D", 2),
];
const labels: Label[] = [
  { id: "l1", name: "Family", colour: "#7A5C8C", ...stamp },
  { id: "l2", name: "Focus", colour: "#5E584D", ...stamp },
];

let nextId = 1;
const t = today();
const ev = (calendar_id: string, title: string, start: string, end: string, all_day = false, rrule: string | null = null): CalEvent => ({
  id: `m${nextId++}`, calendar_id, title, description: "", location: "", all_day, start, end,
  timezone: all_day ? null : "UTC", rrule, exdates: [], label_ids: [], attendees: [], reminders: [], ...stamp,
});
const events: CalEvent[] = [
  ev("w", "Project review", `${t}T15:00:00`, `${t}T16:00:00`),
  ev("w", "Weekly planning", `${t}T09:30:00`, `${t}T10:15:00`, false, "FREQ=WEEKLY"),
  ev("p", "Lunch with Sam", `${t}T12:30:00`, `${t}T13:30:00`),
  ev("h", "Yoga", `${t}T18:00:00`, `${t}T19:00:00`),
  ev("p", "Call the plumber", `${t}T19:30:00`, `${t}T19:45:00`),
  ev("h", "Dentist", `${addDays(t, 5)}T08:45:00`, `${addDays(t, 5)}T09:30:00`),
  ev("p", "Weekend away", addDays(t, 3), addDays(t, 6), true),
  ev("p", "Mum's birthday", addDays(t, 9), addDays(t, 10), true),
];

/** Overrides: changed fields per occurrence, keyed "eventId|recurrenceId". */
const overrides = new Map<string, EventChanges>();

// ---- tiny naive-time helpers (no zones) ----
const ms = (s: string) => Date.parse(s.length === 10 ? `${s}T00:00:00Z` : `${s.slice(0, 19)}Z`);
const fmt = (n: number, allDay: boolean) => new Date(n).toISOString().slice(0, allDay ? 10 : 19);
const DAY = 86_400_000;

function ruleParts(rule: string): Record<string, string> {
  return Object.fromEntries(rule.split(";").map((p) => p.split("=") as [string, string]));
}

/** Nominal starts of a series between `from` and `to` (simplified). */
function starts(e: CalEvent, from: number, to: number): string[] {
  if (!e.rrule) return [e.start];
  const r = ruleParts(e.rrule);
  const step = Number(r.INTERVAL ?? 1);
  const count = r.COUNT ? Number(r.COUNT) : Infinity;
  const until = r.UNTIL ? ms(`${r.UNTIL.slice(0, 4)}-${r.UNTIL.slice(4, 6)}-${r.UNTIL.slice(6, 8)}`) + DAY : Infinity;
  const first = new Date(ms(e.start));
  const out: string[] = [];
  for (let i = 0; i < 2000 && i < count; i++) {
    const d = new Date(first);
    if (r.FREQ === "DAILY") d.setUTCDate(d.getUTCDate() + i * step);
    else if (r.FREQ === "WEEKLY") d.setUTCDate(d.getUTCDate() + 7 * i * step);
    else if (r.FREQ === "MONTHLY") d.setUTCMonth(d.getUTCMonth() + i * step);
    else d.setUTCFullYear(d.getUTCFullYear() + i * step);
    const n = d.getTime();
    if (n > to || n >= until) break;
    if (n >= from - 40 * DAY) out.push(fmt(n, e.all_day));
  }
  return out.filter((s) => !e.exdates.includes(s));
}

function detail(e: CalEvent, rid: string | null): OccurrenceDetail {
  const o = (rid && overrides.get(`${e.id}|${rid}`)) || {};
  const dur = ms(e.end) - ms(e.start);
  const start = o.start ?? rid ?? e.start;
  const allDay = o.all_day ?? e.all_day;
  return {
    event_id: e.id, recurrence_id: rid, calendar_id: o.calendar_id ?? e.calendar_id, title: o.title ?? e.title,
    description: o.description ?? e.description, location: o.location ?? e.location, all_day: allDay,
    start, end: o.end ?? fmt(ms(start) + dur, allDay), timezone: allDay ? null : (o.timezone ?? e.timezone),
    rrule: e.rrule, label_ids: o.label_ids ?? e.label_ids, attendees: o.attendees ?? e.attendees,
    reminders: o.reminders ?? e.reminders, is_recurring: !!e.rrule, is_first: !rid || rid === e.start,
    overridden: Object.keys(o).length > 0,
  };
}

function occurrences(from: string, to: string): Occurrence[] {
  const hidden = new Set(calendars.filter((c) => c.hidden).map((c) => c.id));
  const out: Occurrence[] = [];
  for (const e of events) {
    for (const s of starts(e, ms(from), ms(to))) {
      const d = detail(e, e.rrule ? s : null);
      if (hidden.has(d.calendar_id) || d.start >= to || d.end.slice(0, 10) < from) continue;
      out.push({
        event_id: e.id, calendar_id: d.calendar_id, recurrence_id: d.recurrence_id, title: d.title,
        description: d.description, location: d.location, all_day: d.all_day, start: d.start, end: d.end,
        event_start: d.start, event_end: d.end, timezone: d.timezone, is_recurring: d.is_recurring,
        overridden: d.overridden, label_ids: d.label_ids,
      });
    }
  }
  return out;
}

/** Simplified search: next occurrence within two years, else the series start. */
export function search(query: string, limit: number, now = new Date().toISOString().slice(0, 19)): SearchResult[] {
  const q = query.trim().toLowerCase();
  if (!q) return [];
  const live = new Set(calendars.map((c) => c.id));
  const hits: { past: boolean; key: string; r: SearchResult }[] = [];
  for (const e of events) {
    if (!live.has(e.calendar_id)) continue;
    if (![e.title, e.location, e.description].some((f) => f.toLowerCase().includes(q))) continue;
    const all = starts(e, ms(e.start), ms(now) + 730 * DAY);
    const next = all.find((s) => detail(e, e.rrule ? s : null).end > now);
    const s = next ?? all[all.length - 1] ?? e.start;
    const d = detail(e, e.rrule ? s : null);
    hits.push({
      past: !next,
      key: d.start,
      r: {
        event_id: e.id, recurrence_id: d.recurrence_id, title: d.title, location: d.location, start: d.start,
        end: d.end, all_day: d.all_day, calendar_id: d.calendar_id, timezone: d.timezone,
      },
    });
  }
  hits.sort((a, b) => (a.past !== b.past ? (a.past ? 1 : -1) : a.past ? b.key.localeCompare(a.key) : a.key.localeCompare(b.key)));
  return hits.slice(0, limit).map((h) => h.r);
}

// ---- sync (pretend: pairing accepts any code, a round takes a moment) ----
let syncStatus: SyncStatus = {
  state: "unpaired", last_synced_at: null, pending_count: 0, message: null,
  server_url: "http://127.0.0.1:8787", device_name: null, device_id: null, paired: false,
};
const syncListeners = new Set<(s: SyncStatus) => void>();
function setSync(patch: Partial<SyncStatus>) {
  syncStatus = { ...syncStatus, ...patch };
  for (const l of syncListeners) l(structuredClone(syncStatus));
}
export function onSyncStatus(cb: (s: SyncStatus) => void): () => void {
  syncListeners.add(cb);
  return () => syncListeners.delete(cb);
}
function fakeRound() {
  if (!syncStatus.paired) return;
  setSync({ state: "syncing" });
  setTimeout(() => setSync({ state: "idle", last_synced_at: new Date().toISOString(), pending_count: 0, message: null }), 600);
}

function findCalendar(id: string): Calendar {
  const c = calendars.find((x) => x.id === id);
  if (!c) throw { kind: "not_found", message: `not found: calendar ${id}` };
  return c;
}
function findLabel(id: string): Label {
  const l = labels.find((x) => x.id === id);
  if (!l) throw { kind: "not_found", message: `not found: label ${id}` };
  return l;
}

function find(id: string): CalEvent {
  const e = events.find((x) => x.id === id);
  if (!e) throw { kind: "not_found", message: `not found: event ${id}` };
  return e;
}

function editSeries(e: CalEvent, rid: string | null, c: EventChanges) {
  const { start, end, rrule, ...rest } = c;
  const eff = detail(e, rid);
  const allDay = c.all_day ?? e.all_day;
  if (start !== undefined) {
    const shift = ms(start) - ms(eff.start);
    const dur = ms(end ?? eff.end) - ms(start);
    e.start = fmt(ms(e.start) + shift, allDay);
    e.end = fmt(ms(e.start) + dur, allDay);
  } else if (end !== undefined) {
    e.end = fmt(ms(e.start) + (ms(end) - ms(eff.start)), allDay);
  }
  if (rrule !== undefined) e.rrule = rrule;
  Object.assign(e, rest);
  if (e.all_day) e.timezone = null;
}

export async function handle<T>(cmd: string, args: Record<string, any>): Promise<T> {
  // JSON round-trip copies plain data (and unwraps Svelte state proxies).
  args = JSON.parse(JSON.stringify(args));
  const r = (v: unknown) => (v === undefined ? v : JSON.parse(JSON.stringify(v))) as T;
  switch (cmd) {
    case "list_calendars": return r(calendars);
    case "list_labels": return r(labels);
    case "create_calendar": {
      const c: Calendar = { ...stamp, ...args.input, id: `c${nextId++}`, sort_order: args.input.sort_order ?? calendars.length };
      calendars.push(c);
      return r(c);
    }
    case "update_calendar": {
      const c = findCalendar(args.id);
      Object.assign(c, args.input, { sort_order: args.input.sort_order ?? c.sort_order });
      return r(c);
    }
    case "delete_calendar": {
      calendars.splice(calendars.indexOf(findCalendar(args.id)), 1);
      for (let i = events.length - 1; i >= 0; i--) if (events[i].calendar_id === args.id) events.splice(i, 1);
      return r(null);
    }
    case "create_label": {
      const l: Label = { ...stamp, id: `l${nextId++}`, name: args.name, colour: args.colour };
      labels.push(l);
      return r(l);
    }
    case "update_label": {
      const l = findLabel(args.id);
      Object.assign(l, { name: args.name, colour: args.colour });
      return r(l);
    }
    case "delete_label": {
      labels.splice(labels.indexOf(findLabel(args.id)), 1);
      for (const e of events) e.label_ids = e.label_ids.filter((x) => x !== args.id);
      return r(null);
    }
    case "get_sync_status": return r(syncStatus);
    case "pair_device": {
      if (!String(args.pairingCode ?? "").trim()) throw { kind: "invalid", message: "enter the pairing code from the server" };
      setSync({ paired: true, state: "idle", server_url: args.serverUrl, device_name: "this-mac", device_id: "mock-device" });
      fakeRound();
      return r(syncStatus);
    }
    case "unpair_device": {
      setSync({ paired: false, state: "unpaired", device_name: null, device_id: null });
      return r(syncStatus);
    }
    case "set_server_url": {
      setSync({ server_url: args.serverUrl });
      return r(syncStatus);
    }
    case "sync_now": {
      fakeRound();
      return r(syncStatus);
    }
    case "toggle_calendar_hidden": {
      const c = calendars.find((c) => c.id === args.id)!;
      c.hidden = !c.hidden;
      return r(c);
    }
    case "get_event": return r(find(args.id));
    case "create_event": {
      const e = { ...args.input, id: `m${nextId++}`, exdates: [], ...stamp };
      events.push(e);
      return r(e);
    }
    case "update_event": {
      const e = find(args.id);
      Object.assign(e, args.input);
      return r(e);
    }
    case "delete_event": {
      events.splice(events.indexOf(find(args.id)), 1);
      return r(null);
    }
    case "get_occurrence": return r(detail(find(args.eventId), args.recurrenceId ?? null));
    case "edit_occurrence": {
      const e = find(args.eventId);
      const rid: string | null = args.recurrenceId ?? null;
      if (args.scope === "this" && rid) {
        const key = `${e.id}|${rid}`;
        overrides.set(key, { ...overrides.get(key), ...args.changes });
      } else {
        editSeries(e, rid, args.changes);
      }
      return r({ event_id: e.id });
    }
    case "delete_occurrence": {
      const e = find(args.eventId);
      const rid: string | null = args.recurrenceId ?? null;
      if (!rid || args.scope === "all" || (args.scope === "following" && rid === e.start)) {
        events.splice(events.indexOf(e), 1);
      } else if (args.scope === "this") {
        e.exdates.push(rid);
      } else {
        const before = fmt(ms(rid) - DAY, true).replaceAll("-", "");
        e.rrule = `${(e.rrule ?? "").replace(/;?(UNTIL|COUNT)=[^;]*/g, "")};UNTIL=${before}`;
      }
      return r(null);
    }
    case "get_occurrences": return r(occurrences(args.from, args.to));
    case "search_events": return r(search(String(args.query ?? ""), Number(args.limit ?? 50)));
    // Undo, trash and reminders exist only in the app; the mock has nothing to offer.
    case "undo_status": return r({ can_undo: false, can_redo: false, undo_label: null, redo_label: null });
    case "undo_last":
    case "redo_last":
      return r({ done: false, label: null, info: { can_undo: false, can_redo: false, undo_label: null, redo_label: null } });
    case "list_trash": return r([]);
    case "empty_trash": return r({ removed: 0, kept_pending: 0 });
    case "upcoming_reminders": return r([]);
    default:
      throw { kind: "internal", message: `"${cmd}" is only available in the Calm Calendar app` };
  }
}
