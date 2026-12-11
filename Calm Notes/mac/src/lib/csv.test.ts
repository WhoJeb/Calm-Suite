import { describe, expect, it } from "vitest";
import { buildImport, cellValue, databaseCsv, detectDelimiter, guessType, parseCsv, parseDate, planImport, toCsv } from "./csv";
import type { Page, Property } from "./types";

const meta = { version: 1, created_at: "2026-12-01T10:00:00Z", updated_at: "2026-12-11T10:00:00Z", deleted_at: null };
const prop = (id: string, name: string, type: Property["type"], config = {}, position = "a1"): Property => ({ ...meta, id, name, type, config, database_id: "db", position });

describe("parseCsv", () => {
  it("handles quotes, doubled quotes, line breaks in cells, CRLF, BOM and blank lines", () => {
    const text = '﻿Name,Note\r\n"Prune, roses","said ""now""\nand later"\r\n\r\nBasil,\n';
    expect(parseCsv(text)).toEqual([["Name", "Note"], ["Prune, roses", 'said "now"\nand later'], ["Basil", ""]]);
  });
  it("detects ; and tab", () => {
    expect(detectDelimiter("a;b;c\n1;2;3")).toBe(";");
    expect(parseCsv("a\tb\n1\t2")).toEqual([["a", "b"], ["1", "2"]]);
  });
  it("round-trips through toCsv", () => {
    const rows = [["Name", "Note"], ["A, B", 'q"q'], ["x", " lead"]];
    const out = toCsv(rows);
    expect(out.startsWith("﻿")).toBe(true);
    expect(parseCsv(out)).toEqual(rows);
  });
});

describe("guessing", () => {
  it("guesses types", () => {
    expect(guessType(["1", "2.5", "1,200", ""])).toBe("number");
    expect(guessType(["$12.00", "40%"])).toBe("number");
    expect(guessType(["yes", "no", ""])).toBe("checkbox");
    expect(guessType(["2026-12-14", "14/12/2026", "December 14, 2026"])).toBe("date");
    expect(guessType(["https://a.com", "http://b.org/x"])).toBe("url");
    expect(guessType(["a@b.co", "c@d.org"])).toBe("email");
    expect(guessType(["Todo", "Doing", "Todo", "Done", "Todo", "Doing"])).toBe("select");
    expect(guessType(["design, sync", "sync", "design, data", "data, sync", "design"])).toBe("multi_select");
    expect(guessType(["The quick brown fox", "jumps over", "the lazy dog"])).toBe("text");
    expect(guessType([])).toBe("text");
  });
  it("reads dates day-first and Notion's long form", () => {
    expect(parseDate("3/4/2026")).toBe("2026-04-03");
    expect(parseDate("December 14, 2026 9:30 PM")).toBe("2026-12-14T21:30");
    expect(parseDate("31/02/2026")).toBeNull();
    expect(cellValue("date", "December 14, 2026 → December 16, 2026", (n) => n)).toEqual({ start: "2026-12-14", end: "2026-12-16", tz: null });
  });
  it("turns cells into stored values", () => {
    expect(cellValue("number", "1,234.5", (n) => n)).toBe(1234.5);
    expect(cellValue("number", "40%", (n) => n)).toBe(0.4);
    expect(cellValue("checkbox", "Yes", (n) => n)).toBe(true);
    expect(cellValue("text", "hi", (n) => n)).toEqual([{ t: "hi", m: {} }]);
    expect(cellValue("multi_select", "a; b", (n) => `id-${n}`)).toEqual(["id-a", "id-b"]);
    expect(cellValue("select", "", (n) => n)).toBeNull();
  });
});

describe("import", () => {
  const table = [["Task", "Name", "Status", "Effort", "Tags"], ["x", "Prune", "Todo", "2", "garden, outside"], ["y", "Sow", "Doing", "1", "garden"], ["z", "Water", "Todo", "", ""]];
  it("plans: the Name column is the title, matching names fill existing properties", () => {
    const status = prop("st", "status", "select", { options: [{ id: "o1", name: "Todo" }] });
    const plan = planImport(table, [prop("ti", "Name", "title", {}, "a0"), status]);
    expect(plan.map((c) => [c.header, c.type, c.propertyId])).toEqual([
      ["Task", "text", null], ["Name", "title", "ti"], ["Status", "select", "st"], ["Effort", "number", null], ["Tags", "multi_select", null],
    ]);
  });
  it("builds property, option and row patches with source import", () => {
    const status = prop("st", "Status", "select", { options: [{ id: "o1", name: "Todo" }] }, "a1");
    const plan = planImport(table, [status]);
    plan[0].include = false;
    let n = 0;
    const r = buildImport(table, plan, "db", [status], () => `id${++n}`);
    expect(r.rows).toBe(3);
    expect(r.newProperties).toBe(2);
    const props = r.patches.filter((p) => p.table === "properties");
    const effort = props.find((p) => p.fields.name === "Effort")!;
    expect(effort.fields).toMatchObject({ type: "number", database_id: "db" });
    expect(String(effort.fields.position) > "a1").toBe(true);
    const st = props.find((p) => p.row_id === "st")!;
    expect((st.fields.config as { options: { name: string }[] }).options.map((o) => o.name)).toEqual(["Todo", "Doing"]);
    const rows = r.patches.filter((p) => p.table === "pages");
    expect(rows[0].fields).toMatchObject({ title: "Prune", database_id: "db", source: "import", "prop:st": "o1", [`prop:${effort.row_id}`]: 2 });
    expect(rows[2].fields[`prop:${effort.row_id}`]).toBeNull();
    // properties come before the rows that use them
    expect(r.patches.findIndex((p) => p.table === "pages")).toBe(props.length);
  });
});

describe("export", () => {
  it("writes the view's columns as people read them", () => {
    const status = prop("st", "Status", "select", { options: [{ id: "o1", name: "Todo" }] });
    const done = prop("dn", "Done", "checkbox");
    const due = prop("du", "Due", "date");
    const props = [prop("ti", "Name", "title", {}, "a0"), status, done, due];
    const row: Page = { ...meta, id: "r1", title: "Prune, roses", icon: null, cover: null, cover_position: 50, database_id: "db", is_database: false, is_template: false, template_of: null, journal_date: null, full_width: false, source: "mac", ada_unreviewed: false, props: { st: "o1", dn: true, du: { start: "2026-12-14", end: "2026-12-16" } } };
    const csv = databaseCsv({ properties: props }, {}, [row], { today: "2026-12-11" });
    expect(csv).toBe('﻿Name,Status,Done,Due\r\n"Prune, roses",Todo,Yes,2026-12-14 → 2026-12-16\r\n');
  });
});
