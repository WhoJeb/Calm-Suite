// Browser-only stand-in for the Rust commands, used when the UI runs outside
// Tauri (plain `npm run dev`). Keeps data in memory with some sample entries.
// It approximates the rules (no time zones: an entry's day is its local date;
// no sync). Never used inside the real app, where Rust does all of this.

import { addDays, localDate, today } from "./format";
import type {
  Client, Entry, EntryInput, EntryView, Favourite, Project, ProjectInput, Recent, Settings, SyncStatus, Tag, Task, TimerInput,
} from "./types";

const now = () => new Date().toISOString().replace(/\.\d{3}Z$/, "Z");
const meta = () => ({ version: 0, created_at: now(), updated_at: now(), deleted_at: null as string | null });
let nextId = 1;
const id = () => `mock-${nextId++}`;

const settings: Settings = {
  id: "settings", currency: "AUD", default_rate_cents: 10000, week_start: 1, home_timezone: "Australia/Sydney",
  idle_minutes: 5, rounding_minutes: 0, long_timer_hours: 3, daily_goal_minutes: 480, weekly_goal_minutes: 2400, ...meta(),
};

const clients: Client[] = [{ id: "c1", name: "Acme", rate_cents: 12000, archived: false, ...meta() }];
type ProjectRow = Omit<Project, "tracked_seconds">;
const proj = (pid: string, name: string, glyph: string, colour: string, billable: boolean, extra: Partial<ProjectRow> = {}): ProjectRow => ({
  id: pid, name, glyph, colour, client_id: null, billable_default: billable, fee_type: "hourly", rate_cents: null,
  fixed_fee_cents: null, estimate_minutes: null, active: true, ...meta(), ...extra,
});
const projects: ProjectRow[] = [
  proj("p1", "Calm Time", "■", "#CF6A50", false, { estimate_minutes: 40 * 60 }),
  proj("p2", "Work", "▲", "#3D8BD8", true, { client_id: "c1", estimate_minutes: 30 * 60 }),
  proj("p3", "Personal", "●", "#27916D", false),
  proj("p4", "Reading", "◆", "#B36AD6", false),
];
type TaskRow = Omit<Task, "tracked_seconds">;
const tasks: TaskRow[] = [
  { id: "t1", project_id: "p1", name: "Sync", rate_cents: null, estimate_minutes: 600, done: false, ...meta() },
  { id: "t2", project_id: "p1", name: "Reports", rate_cents: null, estimate_minutes: null, done: false, ...meta() },
];
const tags: Tag[] = ["dev", "design", "admin", "ops"].map((name, i) => ({ id: `g${i + 1}`, name, colour: null, ...meta() }));
const favourites: Favourite[] = [
  { id: "f1", description: "Norwegian lesson", project_id: "p3", task_id: null, tag_ids: [], billable: false, sort_order: 0, ...meta() },
];

function at(day: string, hm: string): string {
  const [y, m, d] = day.split("-").map(Number);
  const [h, min] = hm.split(":").map(Number);
  return new Date(y, m - 1, d, h, min).toISOString().replace(/\.\d{3}Z$/, "Z");
}
const tz = Intl.DateTimeFormat().resolvedOptions().timeZone;
function entry(day: string, a: string, b: string | null, description: string, project_id: string | null, extra: Partial<Entry> = {}): Entry {
  const p = projects.find((x) => x.id === project_id);
  return {
    id: id(), start_at: at(day, a), stop_at: b ? at(day, b) : null, timezone: tz, description, project_id, task_id: null,
    tag_ids: [], billable: p?.billable_default ?? false, rate_cents_snapshot: null, source: "mac_timer", device_id: "mock",
    stopped_by: b ? "user" : null, ...meta(), ...extra,
  };
}
const t = today();
const runningStart = new Date(Date.now() - 50 * 60_000 - 12_000);
const entries: Entry[] = [
  { ...entry(t, "00:00", null, "Dashboard design read", "p1", { tag_ids: ["g2"] }), start_at: runningStart.toISOString().replace(/\.\d{3}Z$/, "Z") },
  entry(t, "11:45", "13:30", "Tower deploy fix", "p1", { tag_ids: ["g4"] }),
  entry(t, "10:00", "11:30", "Review + deploy", "p2", { task_id: null }),
  entry(t, "08:50", "10:00", "Invoice export endpoint", "p2"),
  entry(t, "08:00", "08:45", "Norwegian lesson", "p3"),
  entry(addDays(t, -1), "08:00", "08:40", "Norwegian lesson", "p3"),
  entry(addDays(t, -1), "09:00", "12:30", "Calm Time API", "p1", { task_id: "t1", tag_ids: ["g1"] }),
  entry(addDays(t, -1), "13:30", "15:45", "Client call + notes", "p2"),
  entry(addDays(t, -2), "08:15", "09:00", "Norwegian lesson", "p3"),
  entry(addDays(t, -2), "09:15", "11:00", "Client call", "p2"),
  entry(addDays(t, -2), "11:30", "15:00", "Support queue", "p2", { tag_ids: ["g3"] }),
  entry(addDays(t, -2), "15:30", "17:10", "Report screens", "p1", { task_id: "t2", tag_ids: ["g2"] }),
  entry(addDays(t, -3), "08:30", "11:00", "Sync protocol", "p1", { tag_ids: ["g1"] }),
  entry(addDays(t, -3), "11:00", "13:20", "Invoice export", "p2"),
  entry(addDays(t, -3), "20:00", "20:45", "Reading", "p4"),
  entry(addDays(t, -4), "08:00", "08:45", "Norwegian lesson", "p3"),
  entry(addDays(t, -4), "09:00", "12:00", "Planning", "p2"),
  entry(addDays(t, -4), "13:00", "15:00", "Release notes", "p1", { tag_ids: ["g3"] }),
  entry(addDays(t, -6), "09:00", "15:20", "Planning", "p2"),
  entry(addDays(t, -8), "10:00", "11:00", "Gym", "p3"),
  entry(addDays(t, -9), "09:00", "12:30", "Sync protocol", "p1", { tag_ids: ["g1"] }),
];

// ---- the rules, roughly ----

function rateFor(project_id: string | null, task_id: string | null): number | null {
  const p = projects.find((x) => x.id === project_id);
  if (p?.fee_type === "fixed") return null;
  const task = tasks.find((x) => x.id === task_id);
  const client = clients.find((c) => c.id === p?.client_id);
  return task?.rate_cents ?? p?.rate_cents ?? client?.rate_cents ?? settings.default_rate_cents;
}

function seconds(e: Entry): number {
  const end = e.stop_at ? Date.parse(e.stop_at) : Date.now();
  return Math.max(0, Math.floor((end - Date.parse(e.start_at)) / 1000));
}

function view(e: Entry, all: Entry[] = []): EntryView {
  const d = seconds(e);
  const rate = e.rate_cents_snapshot ?? rateFor(e.project_id, e.task_id);
  const step = settings.rounding_minutes * 60;
  const rounded = step > 0 ? Math.floor((d + step / 2) / step) * step : d;
  const earn = (s: number) => (e.billable && rate ? Math.floor((2 * s * rate + 3600) / 7200) : 0);
  const end = (x: Entry) => (x.stop_at ? Date.parse(x.stop_at) : Date.now());
  const overlaps = all
    .filter((o) => o.id !== e.id && Date.parse(o.start_at) < end(e) && Date.parse(e.start_at) < end(o))
    .map((o) => o.id);
  return {
    ...e, running: e.stop_at === null, duration_seconds: d, rate_cents: rate, earnings_cents: earn(d), rounded_seconds: rounded,
    rounded_earnings_cents: earn(rounded), day: localDate(new Date(e.start_at)), overlaps_with: overlaps,
  };
}

const live = () => entries.filter((e) => !e.deleted_at);
const running = () => live().find((e) => e.stop_at === null) ?? null;
const notFound = (what: string) => ({ kind: "not_found", message: `not found: ${what}` });

function stopRunning(by: Entry["stopped_by"] = "user", atIso = now()) {
  for (const e of live().filter((x) => x.stop_at === null)) {
    e.stop_at = atIso < e.start_at ? e.start_at : atIso;
    e.stopped_by = by;
    e.rate_cents_snapshot ??= rateFor(e.project_id, e.task_id);
  }
}

function start(input: TimerInput): EntryView {
  stopRunning();
  const task = tasks.find((x) => x.id === input.task_id);
  const project_id = input.project_id ?? task?.project_id ?? null;
  const p = projects.find((x) => x.id === project_id);
  const e: Entry = {
    id: id(), start_at: input.start_at ?? now(), stop_at: null, timezone: tz, description: (input.description ?? "").trim(),
    project_id, task_id: input.task_id ?? null, tag_ids: input.tag_ids ?? [], billable: input.billable ?? p?.billable_default ?? false,
    rate_cents_snapshot: null, source: "mac_timer", device_id: "mock", stopped_by: null, ...meta(),
  };
  entries.push(e);
  return view(e);
}

function tracked(filter: (e: Entry) => boolean): number {
  return live().filter(filter).reduce((s, e) => s + seconds(e), 0);
}

function recent(): Recent[] {
  const seen = new Set<string>();
  const out: Recent[] = [];
  for (const e of [...live()].sort((a, b) => b.start_at.localeCompare(a.start_at))) {
    const key = JSON.stringify([e.description.toLowerCase(), e.project_id, e.task_id, [...e.tag_ids].sort(), e.billable]);
    if (seen.has(key)) continue;
    seen.add(key);
    out.push({ description: e.description, project_id: e.project_id, task_id: e.task_id, tag_ids: e.tag_ids, billable: e.billable, last_start_at: e.start_at });
    if (out.length === 10) break;
  }
  return out;
}

function patch<T extends object>(row: T | undefined, changes: Record<string, unknown>, what: string): T {
  if (!row) throw notFound(what);
  Object.assign(row, changes, { updated_at: now() });
  return row;
}

const status = (): SyncStatus => ({ mode: "local", last_synced_at: null, pending: 0, error: null, rejected: null, server_url: null, paired: false, device_name: null });

type Args = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

export async function handle<T>(cmd: string, a: Args): Promise<T> {
  const r = (v: unknown) => structuredClone(v) as T;
  switch (cmd) {
    case "get_running": {
      const e = running();
      return r(e ? view(e, live()) : null);
    }
    case "list_entries":
      return r(
        live()
          .map((e) => view(e, live()))
          .filter((v) => v.day >= a.from && v.day <= a.to)
          .sort((x, y) => y.start_at.localeCompare(x.start_at)),
      );
    case "list_recent":
      return r(recent());
    case "start_timer":
      return r(start(a.input));
    case "stop_timer": {
      const e = running();
      stopRunning("user", a.at ?? now());
      return r(e ? view(e) : null);
    }
    case "continue_entry": {
      const e = entries.find((x) => x.id === a.id);
      if (!e) throw notFound(`entry ${a.id}`);
      return r(start({ description: e.description, project_id: e.project_id, task_id: e.task_id, tag_ids: e.tag_ids, billable: e.billable }));
    }
    case "create_entry": {
      const i = a.input as EntryInput;
      if (i.stop_at < i.start_at) throw { kind: "invalid", message: "invalid input: the stop time is before the start time" };
      const p = projects.find((x) => x.id === i.project_id);
      const e: Entry = {
        id: id(), start_at: i.start_at, stop_at: i.stop_at, timezone: tz, description: i.description.trim(), project_id: i.project_id,
        task_id: i.task_id, tag_ids: i.tag_ids, billable: i.billable ?? p?.billable_default ?? false,
        rate_cents_snapshot: rateFor(i.project_id, i.task_id), source: "manual", device_id: "mock", stopped_by: null, ...meta(),
      };
      entries.push(e);
      return r(view(e));
    }
    case "update_entry": {
      const e = live().find((x) => x.id === a.id);
      const c = a.changes as Partial<Entry>;
      const startAt = c.start_at ?? e?.start_at ?? "";
      const stopAt = "stop_at" in c ? c.stop_at : e?.stop_at;
      if (stopAt && stopAt < startAt) throw { kind: "invalid", message: "invalid input: the stop time is before the start time" };
      if (e && e.stop_at === null && stopAt) c.stopped_by = "user";
      return r(view(patch(e, c, `entry ${a.id}`)));
    }
    case "delete_entry": {
      const e = patch(live().find((x) => x.id === a.id), { deleted_at: now() }, `entry ${a.id}`);
      return r({ ...e, deleted_at: null });
    }
    case "restore_entry": {
      const e: Entry = { ...(a.entry as Entry), id: id(), deleted_at: null };
      if (e.stop_at === null) stopRunning("conflict", e.start_at);
      entries.push(e);
      return r(view(e));
    }
    case "split_entry": {
      const e = live().find((x) => x.id === a.id);
      if (!e) throw notFound(`entry ${a.id}`);
      if (a.at <= e.start_at || (e.stop_at && a.at >= e.stop_at)) throw { kind: "invalid", message: "invalid input: the split time must be inside the entry" };
      const second: Entry = { ...e, id: id(), start_at: a.at, source: "split" };
      e.stop_at = a.at;
      entries.push(second);
      return r([view(e), view(second)]);
    }
    case "list_projects":
      return r(
        projects.filter((p) => !p.deleted_at).sort((x, y) => Number(y.active) - Number(x.active) || x.name.localeCompare(y.name))
          .map((p) => ({ ...p, tracked_seconds: tracked((e) => e.project_id === p.id) })),
      );
    case "create_project": {
      const p: ProjectRow = { id: id(), ...(a.input as ProjectInput), ...meta() };
      projects.push(p);
      return r({ ...p, tracked_seconds: 0 });
    }
    case "update_project":
      return r({ ...patch(projects.find((p) => p.id === a.id), a.changes, `project ${a.id}`), tracked_seconds: tracked((e) => e.project_id === a.id) });
    case "delete_project":
      patch(projects.find((p) => p.id === a.id), { deleted_at: now() }, `project ${a.id}`);
      return r(null);
    case "list_tasks":
      return r(tasks.filter((x) => !x.deleted_at).map((x) => ({ ...x, tracked_seconds: tracked((e) => e.task_id === x.id) })));
    case "create_task": {
      const x: TaskRow = { id: id(), rate_cents: null, estimate_minutes: null, done: false, ...a.input, ...meta() };
      tasks.push(x);
      return r(x);
    }
    case "update_task":
      return r(patch(tasks.find((x) => x.id === a.id), a.changes, `task ${a.id}`));
    case "delete_task":
      patch(tasks.find((x) => x.id === a.id), { deleted_at: now() }, `task ${a.id}`);
      return r(null);
    case "list_clients":
      return r(clients.filter((c) => !c.deleted_at));
    case "create_client": {
      const c: Client = { id: id(), name: a.input.name, rate_cents: a.input.rate_cents ?? null, archived: false, ...meta() };
      clients.push(c);
      return r(c);
    }
    case "update_client":
      return r(patch(clients.find((c) => c.id === a.id), a.changes, `client ${a.id}`));
    case "list_tags":
      return r(tags.filter((x) => !x.deleted_at).sort((x, y) => x.name.localeCompare(y.name)));
    case "create_tag": {
      const name = String(a.input.name).trim().replace(/^#/, "");
      if (tags.some((x) => !x.deleted_at && x.name.toLowerCase() === name.toLowerCase())) throw { kind: "invalid", message: `invalid input: there is already a tag #${name}` };
      const x: Tag = { id: id(), name, colour: a.input.colour ?? null, ...meta() };
      tags.push(x);
      return r(x);
    }
    case "update_tag":
      return r(patch(tags.find((x) => x.id === a.id), a.changes, `tag ${a.id}`));
    case "delete_tag":
      patch(tags.find((x) => x.id === a.id), { deleted_at: now() }, `tag ${a.id}`);
      return r(null);
    case "list_favourites":
      return r(favourites.filter((f) => !f.deleted_at));
    case "create_favourite": {
      const f: Favourite = { id: id(), sort_order: favourites.length, ...a.input, ...meta() };
      favourites.push(f);
      return r(f);
    }
    case "delete_favourite":
      patch(favourites.find((f) => f.id === a.id), { deleted_at: now() }, `favourite ${a.id}`);
      return r(null);
    case "get_settings":
      return r(settings);
    case "update_settings":
      return r(patch(settings, a.changes, "settings"));
    case "sync_status":
    case "sync_now":
    case "pair_device":
      return r(status());
    case "unpair_device":
      return r([status(), null]);
    case "get_pending_away":
      return r(null);
    case "resolve_away":
      return r(null);
    default:
      throw { kind: "internal", message: `mock: no command ${cmd}` };
  }
}
