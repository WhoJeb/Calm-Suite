import { describe, expect, it } from "vitest";
import { breakdown, dayBars, makeLookup, monthBars, rankProjects, timesheet, toCsv, totals } from "./report";
import type { Client, EntryView, Project, Tag, Task } from "./types";

const meta = { version: 1, created_at: "", updated_at: "", deleted_at: null };
const project = (id: string, name: string, glyph: string, client_id: string | null = null): Project => ({
  id, name, glyph, colour: "#000", client_id, billable_default: true, fee_type: "hourly", rate_cents: null,
  fixed_fee_cents: null, estimate_minutes: null, active: true, tracked_seconds: 0, ...meta,
});
const projects = [project("p1", "Calm Time", "■", "c1"), project("p2", "Work", "▲")];
const tasks: Task[] = [{ id: "t1", project_id: "p1", name: "Sync", rate_cents: null, estimate_minutes: null, done: false, tracked_seconds: 0, ...meta }];
const tags: Tag[] = [{ id: "g1", name: "dev", colour: null, ...meta }, { id: "g2", name: "design", colour: null, ...meta }];
const clients: Client[] = [{ id: "c1", name: "Acme, Inc", rate_cents: null, archived: false, ...meta }];
const lookup = makeLookup(projects, tasks, tags, clients);

let n = 0;
function entry(day: string, seconds: number, p: string | null, extra: Partial<EntryView> = {}): EntryView {
  return {
    id: `e${++n}`, start_at: `${day}T01:00:00Z`, stop_at: `${day}T02:00:00Z`, timezone: "UTC", description: "Work, \"quoted\"",
    project_id: p, task_id: null, tag_ids: [], billable: true, rate_cents_snapshot: 10000, source: "manual", device_id: null,
    stopped_by: null, running: false, duration_seconds: seconds, rate_cents: 10000, earnings_cents: seconds * 10000 / 3600,
    rounded_seconds: seconds, rounded_earnings_cents: Math.round(seconds * 10000 / 3600), day, overlaps_with: [], ...meta, ...extra,
  };
}

const entries = [
  entry("2026-12-07", 3600, "p1", { task_id: "t1", tag_ids: ["g1", "g2"] }),
  entry("2026-12-07", 1800, "p2", { billable: false, rounded_earnings_cents: 0 }),
  entry("2026-12-08", 7200, "p1"),
  entry("2026-12-09", 900, null, { billable: false, rounded_earnings_cents: 0 }),
];

describe("report sums", () => {
  it("totals use the rounded numbers", () => {
    expect(totals(entries)).toEqual({ seconds: 13500, billable_seconds: 10800, earnings_cents: 30000 });
  });
  it("ranks projects with 'no project' last", () => {
    expect(rankProjects(entries)).toEqual(["p1", "p2", ""]);
  });
  it("makes one bar per day", () => {
    const bars = dayBars(entries, "2026-12-07", "2026-12-13", rankProjects(entries));
    expect(bars).toHaveLength(7);
    expect(bars[0]).toEqual({ day: "2026-12-07", total: 5400, segments: [{ project_id: "p1", seconds: 3600 }, { project_id: "p2", seconds: 1800 }] });
    expect(bars[6].total).toBe(0);
  });
  it("makes one bar per month for a year", () => {
    const bars = monthBars(entries, "2026", rankProjects(entries));
    expect(bars).toHaveLength(12);
    expect(bars[11]).toEqual({ day: "2026-12-01", total: 13500, segments: [{ project_id: "p1", seconds: 10800 }, { project_id: "p2", seconds: 1800 }, { project_id: "", seconds: 900 }] });
    expect(bars[0].total).toBe(0);
  });
  it("breaks down by project with tasks, by tag and by client", () => {
    const byProject = breakdown(entries, "project", lookup);
    expect(byProject.map((r) => [r.label, r.seconds])).toEqual([["Calm Time", 10800], ["Work", 1800], ["No project", 900]]);
    expect(byProject[0].children.map((c) => c.label)).toEqual(["Sync", "No task"]);
    expect(byProject[1].children).toEqual([]);
    expect(breakdown(entries, "tag", lookup).map((r) => r.label)).toEqual(["#dev", "#design", "No tags"]);
    expect(breakdown(entries, "client", lookup).map((r) => [r.label, r.seconds])).toEqual([["Acme, Inc", 10800], ["No client", 2700]]);
  });
  it("builds the weekly timesheet grid", () => {
    const ts = timesheet(entries, "2026-12-07", lookup);
    expect(ts.rows.map((r) => r.label)).toEqual(["Calm Time", "Calm Time / Sync", "No project", "Work"]);
    expect(ts.dayTotals).toEqual([5400, 7200, 900, 0, 0, 0, 0]);
    expect(ts.total).toBe(13500);
  });
  it("exports CSV with quoting", () => {
    const csv = toCsv(entries.slice(0, 1), lookup).split("\n");
    expect(csv[0]).toMatch(/^date,start,stop,description,project/);
    expect(csv[1]).toContain('"Work, ""quoted"""');
    expect(csv[1]).toContain('"Acme, Inc"');
    expect(csv[1]).toContain(",dev design,yes,1.00,1:00,1.00,100.00,100.00,UTC,");
  });
});
