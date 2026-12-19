// Adding entries up for the Reports screen: totals, a bar per day, a
// breakdown table, the weekly timesheet and the CSV export.
//
// The RULES (duration, rounding R6, earnings R3/R4, which day an entry
// belongs to R5) are applied in Rust; every entry arrives with
// `rounded_seconds`, `rounded_earnings_cents` and `day` already worked out.
// This file only sums and groups them. Pure functions: tested in report.test.ts.

import { addDays, clock, daysBetween } from "./format";
import type { Client, EntryView, Project, Tag, Task } from "./types";

export interface Lookup {
  projects: Map<string, Project>;
  tasks: Map<string, Task>;
  tags: Map<string, Tag>;
  clients: Map<string, Client>;
}

export function makeLookup(projects: Project[], tasks: Task[], tags: Tag[], clients: Client[]): Lookup {
  const by = <T extends { id: string }>(list: T[]) => new Map(list.map((x) => [x.id, x]));
  return { projects: by(projects), tasks: by(tasks), tags: by(tags), clients: by(clients) };
}

export interface Totals {
  seconds: number;
  billable_seconds: number;
  earnings_cents: number;
}

/** Totals with R6 rounding applied per entry (Rust already rounded each one). */
export function totals(entries: EntryView[]): Totals {
  const t: Totals = { seconds: 0, billable_seconds: 0, earnings_cents: 0 };
  for (const e of entries) {
    t.seconds += e.rounded_seconds;
    if (e.billable) t.billable_seconds += e.rounded_seconds;
    t.earnings_cents += e.rounded_earnings_cents;
  }
  return t;
}

/** Project ids by time tracked, most first; entries without a project are "" (always last). */
export function rankProjects(entries: EntryView[]): string[] {
  const sums = new Map<string, number>();
  for (const e of entries) sums.set(e.project_id ?? "", (sums.get(e.project_id ?? "") ?? 0) + e.rounded_seconds);
  return [...sums.entries()]
    .sort((a, b) => (a[0] === "" ? 1 : b[0] === "" ? -1 : b[1] - a[1] || a[0].localeCompare(b[0])))
    .map(([id]) => id);
}

export interface DayBar {
  day: string;
  total: number;
  /** In project-rank order; `project_id` "" = no project. */
  segments: { project_id: string; seconds: number }[];
}

/** One bar per day from `from` to `to`, split by project in rank order. */
export function dayBars(entries: EntryView[], from: string, to: string, rank: string[]): DayBar[] {
  return daysBetween(from, to).map((day) => {
    const sums = new Map<string, number>();
    for (const e of entries) if (e.day === day) sums.set(e.project_id ?? "", (sums.get(e.project_id ?? "") ?? 0) + e.rounded_seconds);
    const segments = rank.filter((p) => sums.has(p)).map((p) => ({ project_id: p, seconds: sums.get(p)! }));
    return { day, total: segments.reduce((s, x) => s + x.seconds, 0), segments };
  });
}

/** One bar per month of `year` (YYYY), split by project in rank order; `day` is the month's first day. */
export function monthBars(entries: EntryView[], year: string, rank: string[]): DayBar[] {
  return Array.from({ length: 12 }, (_, i) => {
    const month = `${year}-${String(i + 1).padStart(2, "0")}`;
    const sums = new Map<string, number>();
    for (const e of entries) if (e.day.startsWith(month)) sums.set(e.project_id ?? "", (sums.get(e.project_id ?? "") ?? 0) + e.rounded_seconds);
    const segments = rank.filter((p) => sums.has(p)).map((p) => ({ project_id: p, seconds: sums.get(p)! }));
    return { day: `${month}-01`, total: segments.reduce((s, x) => s + x.seconds, 0), segments };
  });
}

export type GroupBy = "project" | "tag" | "client";

export interface BreakdownRow {
  key: string;
  label: string;
  glyph: string | null;
  seconds: number;
  earnings_cents: number;
  /** Second level (tasks under a project). */
  children: { key: string; label: string; seconds: number; earnings_cents: number }[];
}

/**
 * Time and money grouped by project (→ task), tag or client. An entry with
 * two tags counts under both tags, so tag rows can add up to more than the total.
 */
export function breakdown(entries: EntryView[], by: GroupBy, lookup: Lookup): BreakdownRow[] {
  const rows = new Map<string, BreakdownRow>();
  const row = (key: string, label: string, glyph: string | null) => {
    let r = rows.get(key);
    if (!r) rows.set(key, (r = { key, label, glyph, seconds: 0, earnings_cents: 0, children: [] }));
    return r;
  };
  for (const e of entries) {
    const project = e.project_id ? lookup.projects.get(e.project_id) : undefined;
    let keys: [string, string, string | null][];
    if (by === "project") keys = [[e.project_id ?? "", project?.name ?? "No project", project?.glyph ?? null]];
    else if (by === "client") {
      const client = project?.client_id ? lookup.clients.get(project.client_id) : undefined;
      keys = [[client?.id ?? "", client?.name ?? "No client", null]];
    } else {
      const tags = e.tag_ids.filter((id) => lookup.tags.has(id));
      keys = tags.length ? tags.map((id) => [id, `#${lookup.tags.get(id)!.name}`, null]) : [["", "No tags", null]];
    }
    for (const [key, label, glyph] of keys) {
      const r = row(key, label, glyph);
      r.seconds += e.rounded_seconds;
      r.earnings_cents += e.rounded_earnings_cents;
      if (by === "project") {
        const tkey = e.task_id ?? "";
        let c = r.children.find((x) => x.key === tkey);
        if (!c) r.children.push((c = { key: tkey, label: e.task_id ? lookup.tasks.get(e.task_id)?.name ?? "Task" : "No task", seconds: 0, earnings_cents: 0 }));
        c.seconds += e.rounded_seconds;
        c.earnings_cents += e.rounded_earnings_cents;
      }
    }
  }
  const sorted = [...rows.values()].sort((a, b) => (a.key === "" ? 1 : b.key === "" ? -1 : b.seconds - a.seconds));
  for (const r of sorted) r.children.sort((a, b) => (a.key === "" ? 1 : b.key === "" ? -1 : b.seconds - a.seconds));
  // Only show the task level when there's more than "No task".
  for (const r of sorted) if (r.children.length === 1 && r.children[0].key === "") r.children = [];
  return sorted;
}

export interface TimesheetRow {
  key: string;
  project_id: string | null;
  task_id: string | null;
  label: string;
  glyph: string | null;
  /** Seconds for each of the 7 days, from the week's first day. */
  days: number[];
  total: number;
}

export interface Timesheet {
  days: string[];
  rows: TimesheetRow[];
  dayTotals: number[];
  total: number;
}

/** Weekly grid: rows = project/task, columns = the 7 days from `weekStart`. */
export function timesheet(entries: EntryView[], weekStart: string, lookup: Lookup): Timesheet {
  const days = Array.from({ length: 7 }, (_, i) => addDays(weekStart, i));
  const rows = new Map<string, TimesheetRow>();
  for (const e of entries) {
    const col = days.indexOf(e.day);
    if (col < 0) continue;
    const key = `${e.project_id ?? ""}/${e.task_id ?? ""}`;
    let r = rows.get(key);
    if (!r) {
      const p = e.project_id ? lookup.projects.get(e.project_id) : undefined;
      const t = e.task_id ? lookup.tasks.get(e.task_id) : undefined;
      const label = p ? (t ? `${p.name} / ${t.name}` : p.name) : t ? t.name : "No project";
      rows.set(key, (r = { key, project_id: e.project_id, task_id: e.task_id, label, glyph: p?.glyph ?? null, days: [0, 0, 0, 0, 0, 0, 0], total: 0 }));
    }
    r.days[col] += e.rounded_seconds;
    r.total += e.rounded_seconds;
  }
  const list = [...rows.values()].sort((a, b) => a.label.localeCompare(b.label));
  const dayTotals = days.map((_, i) => list.reduce((s, r) => s + r.days[i], 0));
  return { days, rows: list, dayTotals, total: dayTotals.reduce((a, b) => a + b, 0) };
}

/** Quote a CSV field when it needs it. */
function csvField(v: string | number): string {
  const s = String(v);
  return /[",\n\r]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

/**
 * Entries as CSV (one row each, oldest first). Durations are in hours with
 * two decimals and as h:mm; money in dollars. Rounded columns follow R6.
 */
export function toCsv(entries: EntryView[], lookup: Lookup): string {
  const head = ["date", "start", "stop", "description", "project", "task", "client", "tags", "billable",
    "duration_hours", "duration", "rounded_hours", "rate_aud", "earnings_aud", "timezone", "id"];
  const lines = [head.join(",")];
  const sorted = [...entries].sort((a, b) => a.start_at.localeCompare(b.start_at));
  for (const e of sorted) {
    const p = e.project_id ? lookup.projects.get(e.project_id) : undefined;
    const c = p?.client_id ? lookup.clients.get(p.client_id) : undefined;
    const hm = `${Math.floor(e.duration_seconds / 3600)}:${String(Math.floor((e.duration_seconds % 3600) / 60)).padStart(2, "0")}`;
    lines.push(
      [
        e.day, clock(e.start_at), e.stop_at ? clock(e.stop_at) : "", e.description, p?.name ?? "",
        e.task_id ? lookup.tasks.get(e.task_id)?.name ?? "" : "", c?.name ?? "",
        e.tag_ids.map((id) => lookup.tags.get(id)?.name).filter(Boolean).join(" "), e.billable ? "yes" : "no",
        (e.duration_seconds / 3600).toFixed(2), hm, (e.rounded_seconds / 3600).toFixed(2),
        e.rate_cents === null ? "" : (e.rate_cents / 100).toFixed(2), (e.rounded_earnings_cents / 100).toFixed(2),
        e.timezone, e.id,
      ].map(csvField).join(","),
    );
  }
  return lines.join("\n") + "\n";
}
