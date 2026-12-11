import { describe, expect, it } from "vitest";
import { boardProperty, calendarItems, datePatches, display, timelineItems, groupRows, newRowValues, pickView, quickFilter, setValue, summary, viewRows, visibleProperties } from "./views";
import type { Page, Property, View } from "./types";

const meta = { version: 1, created_at: "2026-12-01T10:00:00Z", updated_at: "2026-12-11T10:00:00Z", deleted_at: null };
const prop = (id: string, name: string, type: Property["type"], config = {}, position = "a1"): Property => ({ ...meta, id, name, type, config, database_id: "db", position });
const status = prop("st", "Status", "status", { options: [{ id: "todo", name: "Todo" }, { id: "doing", name: "Doing" }, { id: "done", name: "Done" }], groups: { todo: ["todo"], doing: ["doing"], done: ["done"] } });
const effort = prop("ef", "Effort", "number");
const due = prop("due", "Due", "date");
const title = prop("ti", "Name", "title", {}, "a0");
const props = [title, status, effort, due];
const row = (id: string, t: string, p: Record<string, unknown>): Page => ({ ...meta, id, title: t, icon: null, cover: null, cover_position: 50, database_id: "db", is_database: false, is_template: false, template_of: null, journal_date: null, full_width: false, source: "mac", ada_unreviewed: false, props: p });
const rows = [
  row("1", "Alpha", { st: "doing", ef: 3, due: { start: "2026-12-12" } }),
  row("2", "Beta", { st: "todo", ef: 1, due: { start: "2026-12-10" } }),
  row("3", "Gamma", { st: "done", ef: 2 }),
  row("4", "Delta", { st: "gone" }),
];
const ctx = { today: "2026-12-11" };

describe("viewRows", () => {
  it("filters and sorts with the shared engine", () => {
    const out = viewRows({ rows, properties: props }, { filter: { property: "st", op: "is_not", value: "done" }, sorts: [{ property: "ef", direction: "desc" }] }, ctx);
    expect(out.map((r) => r.title)).toEqual(["Alpha", "Beta", "Delta"]);
  });
});

describe("columns and groups", () => {
  it("puts the title first, then the visible list", () => {
    expect(visibleProperties(props, { visible: ["due", "st"] }).map((p) => p.id)).toEqual(["ti", "due", "st"]);
    expect(visibleProperties(props, {}).map((p) => p.id)).toEqual(["ti", "st", "ef", "due"]);
  });
  it("groups by option order with deleted options under No <name>", () => {
    const g = groupRows(rows, status);
    expect(g.map((x) => [x.label, x.rows.map((r) => r.id)])).toEqual([["Todo", ["2"]], ["Doing", ["1"]], ["Done", ["3"]], ["No Status", ["4"]]]);
    expect(groupRows(rows.slice(0, 1), status, false).map((x) => x.label)).toEqual(["Doing"]);
  });
  it("finds the board property", () => {
    expect(boardProperty(props, {})?.id).toBe("st");
    expect(boardProperty(props, { board_property: "ef" })?.id).toBe("ef");
  });
});

describe("display and summary", () => {
  it("shows chips, numbers and overdue dates", () => {
    expect(display(status, rows[0], props, ctx)).toMatchObject({ kind: "chips", chips: [{ text: "Doing", cls: "c-doing" }] });
    expect(display(effort, rows[0], props, ctx)).toMatchObject({ text: "3", right: true });
    expect(display(due, rows[1], props, ctx)).toMatchObject({ text: "2026-12-10", overdue: true });
    expect(display(title, row("x", "", {}), props, ctx)).toMatchObject({ text: "Untitled" });
  });
  it("evaluates formulas", () => {
    const f = prop("f", "Double", "formula", { expression: 'prop("Effort") * 2' });
    expect(display(f, rows[0], [...props, f], ctx)).toMatchObject({ text: "6" });
  });
  it("sums and counts", () => {
    expect(summary(title, rows)).toBe("4 rows");
    expect(summary(effort, rows)).toBe("Σ 6");
    expect(summary(status, rows)).toBe("1 todo · 1 doing · 1 done");
    expect(summary(due, rows)).toBe("earliest 12-10");
  });
});

describe("writing values", () => {
  it("uses prop:<id> fields, null to clear", () => {
    expect(setValue({ id: "1" }, effort, 5).fields).toEqual({ "prop:ef": 5 });
    expect(setValue({ id: "1" }, effort, null).fields).toEqual({ "prop:ef": null });
    expect(setValue({ id: "1" }, title, "New").fields).toEqual({ title: "New" });
  });
  it("gives new rows the values that keep them in the view", () => {
    expect(newRowValues(props, { filter: { and: [{ property: "st", op: "is", value: "todo" }, { property: "ef", op: ">", value: 1 }] } })).toEqual({ "prop:st": "todo" });
    expect(newRowValues(props, {}, { prop: status, key: "doing" })).toEqual({ "prop:st": "doing" });
  });
  it("remembers the picked view, else the first", () => {
    const v = (id: string) => ({ id }) as View;
    expect(pickView([v("a"), v("b")], "b")?.id).toBe("b");
    expect(pickView([v("a"), v("b")], "zz")?.id).toBe("a");
  });
  it("quick-filters by title", () => {
    expect(quickFilter(rows, "ta").map((r) => r.title)).toEqual(["Beta", "Delta"]);
  });
});

describe("calendar and timeline rows", () => {
  const end = prop("end", "End", "date", {}, "a5");
  const withTimes = [
    row("a", "Timed", { due: { start: "2026-12-14T09:30", end: null, tz: "Australia/Adelaide" }, st: "doing" }),
    row("b", "Trip", { due: { start: "2026-12-20", end: "2026-12-22" }, end: { start: "2026-12-25" } }),
    row("c", "Someday", {}),
  ];
  it("maps rows to chips and bars", () => {
    expect(calendarItems(withTimes, props, {})).toEqual([
      { id: "a", title: "Timed", start: "2026-12-14", end: null, time: "09:30", glyph: null, ada: false },
      { id: "b", title: "Trip", start: "2026-12-20", end: "2026-12-22", time: null, glyph: null, ada: false },
    ]);
    expect(timelineItems(withTimes, [...props, end], {}).map((i) => [i.id, i.start, i.end])).toEqual([["a", "2026-12-14", "2026-12-14"], ["b", "2026-12-20", "2026-12-22"], ["c", null, null]]);
    expect(timelineItems(withTimes, [...props, end], { end_property: "end" })[1].end).toBe("2026-12-25");
  });
  it("turns a move into date patches that keep times and zone", () => {
    expect(datePatches(withTimes[0], props, {}, "2026-12-16", null)).toEqual([
      { table: "pages", row_id: "a", op: "upsert", fields: { "prop:due": { start: "2026-12-16T09:30", end: null, tz: "Australia/Adelaide" } } },
    ]);
    expect(datePatches(withTimes[1], [...props, end], { end_property: "end" }, "2026-12-21", "2026-12-28").map((p) => p.fields)).toEqual([
      { "prop:due": { start: "2026-12-21", end: null, tz: null } },
      { "prop:end": { start: "2026-12-28", end: null, tz: null } },
    ]);
  });
});
