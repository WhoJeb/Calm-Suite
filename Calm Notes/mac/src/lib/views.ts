// Database views: which rows, in what order, grouped how, and how each value
// reads (pure functions, unit-tested; the Svelte views only draw the result).
//
// Filtering and sorting use the editor package's `queryRows` — the same engine
// Android uses and the server mirrors in Python, checked against the shared
// `query.json` vectors — so a view shows the same rows on every device.

import {
  formatFormulaResult, evaluateFormula, queryRows, RowValues, localDateTime, daySpan, rescheduleDate,
  type CalendarItem, type PropertyDef, type QueryRow, type TimelineItem,
} from "@calm/notes-editor";
import type { DatabaseData, Page, Property, RowPatch, SelectOption, View, ViewConfig } from "./types";
import { options } from "./filters";
import { isReverse, reverseProperties, rollupText, rollupValue, withReverseValues, type Related } from "./relations";

export interface ViewContext {
  /** Local date "YYYY-MM-DD" (relative date filters, formulas). */
  today: string;
  titleOf?: (id: string) => string;
  /** Other databases (relations, reverse columns, rollups); see relations.ts. */
  related?: Related;
}

/**
 * The database as views see it: its own properties plus the computed reverse
 * columns, and rows carrying those columns' values (so filters, sorts and
 * cells treat them like stored ones). Writes still go to the real rows by id.
 */
export function effectiveDb<T extends Pick<DatabaseData, "page" | "rows" | "properties">>(db: T, related: Related | undefined): T {
  if (!related?.incoming.length) return db;
  return { ...db, properties: [...db.properties, ...reverseProperties(related.incoming, db.page.id)], rows: withReverseValues(db.rows, related.incoming) };
}

/** Values a person can't type into: computed columns. */
export function isReadOnly(p: Property): boolean {
  return ["created_time", "last_edited_time", "formula", "rollup"].includes(p.type) || isReverse(p);
}

export function toQueryRow(p: Page): QueryRow {
  return { id: p.id, title: p.title, created_at: p.created_at, updated_at: p.updated_at, props: p.props ?? {} };
}

function defs(props: Property[]): PropertyDef[] {
  return props.map((p) => ({ id: p.id, name: p.name, type: p.type, config: p.config }));
}

/** The rows a view shows, in order. */
export function viewRows(db: Pick<DatabaseData, "rows" | "properties">, config: ViewConfig, ctx: ViewContext): Page[] {
  const byId = new Map(db.rows.map((r) => [r.id, r]));
  const out = queryRows(db.rows.map(toQueryRow), defs(db.properties), { filter: config.filter ?? null, sorts: config.sorts ?? [] }, {
    today: ctx.today,
    titleOf: ctx.titleOf,
    // Rollups read other databases; the engine asks us for their values.
    rollup: (qr, p) => (ctx.related ? rollupValue(byId.get(qr.id)!, p as Property, db.properties, ctx.related, ctx) : null),
  });
  return out.map((r) => byId.get(r.id)!).filter(Boolean);
}

/** The title column (every database has one, spec §4). */
export function titleProperty(props: Property[]): Property | undefined {
  return props.find((p) => p.type === "title");
}

/** Columns to show, in order: the title first, then `visible` (or every property). */
export function visibleProperties(props: Property[], config: ViewConfig): Property[] {
  const title = titleProperty(props);
  const rest = props.filter((p) => p.type !== "title");
  const shown = config.visible ? config.visible.map((id) => rest.find((p) => p.id === id)).filter((p): p is Property => !!p) : rest;
  return title ? [title, ...shown] : shown;
}

/** The property a board groups by: board_property, else group_by, else the first status/select. */
export function boardProperty(props: Property[], config: ViewConfig): Property | undefined {
  const pick = (id: string | null | undefined) => (id ? props.find((p) => p.id === id) : undefined);
  return pick(config.board_property) ?? pick(config.group_by) ?? props.find((p) => p.type === "status") ?? props.find((p) => p.type === "select");
}

export function groupable(props: Property[]): Property[] {
  return props.filter((p) => p.type === "select" || p.type === "status" || p.type === "checkbox");
}

export interface Group {
  /** Option id, "true"/"false" for checkboxes, or "" for "no value". */
  key: string;
  label: string;
  option: SelectOption | null;
  rows: Page[];
}

/**
 * Rows split by a property's value, groups in option order, "No <name>" last.
 * Every option gets a group even when empty (a board shows empty columns to
 * drop into); `keepEmpty = false` drops them (table grouping).
 */
export function groupRows(rows: Page[], prop: Property, keepEmpty = true): Group[] {
  let groups: Group[];
  if (prop.type === "checkbox") {
    groups = [
      { key: "true", label: "Checked", option: null, rows: [] },
      { key: "false", label: "Unchecked", option: null, rows: [] },
    ];
    for (const r of rows) groups[r.props?.[prop.id] ? 0 : 1].rows.push(r);
  } else {
    const opts = options(prop);
    groups = opts.map((o) => ({ key: o.id, label: o.name, option: o, rows: [] as Page[] }));
    const none: Group = { key: "", label: `No ${prop.name}`, option: null, rows: [] };
    for (const r of rows) {
      const v = r.props?.[prop.id];
      const g = typeof v === "string" ? groups.find((x) => x.key === v) : undefined;
      (g ?? none).rows.push(r); // a deleted option counts as empty (spec decision)
    }
    groups.push(none);
  }
  return groups.filter((g) => keepEmpty ? g.key !== "" || g.rows.length > 0 : g.rows.length > 0);
}

/** A select/status option's tint as the CSS class the chips use. */
export function chipClass(o: SelectOption | null | undefined, prop?: Property): string {
  if (!o) return "c-todo";
  if (prop?.type === "status") {
    const groups = (prop.config.groups ?? {}) as Record<string, string[]>;
    if (groups.doing?.includes(o.id)) return "c-doing";
    if (groups.done?.includes(o.id)) return "c-done";
    if (groups.todo?.includes(o.id)) return "c-todo";
  }
  return o.colour ? `c-${o.colour}` : "c-todo";
}

export type Display =
  | { kind: "text"; text: string; mono?: boolean; overdue?: boolean; right?: boolean }
  | { kind: "chips"; chips: { text: string; glyph?: string; cls: string }[] }
  | { kind: "check"; checked: boolean }
  | { kind: "link"; text: string; href: string };

const WEEKDAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

/** "13:58" today, "Wed" this week, else "12-03". */
export function shortTime(iso: string, today: string, now = new Date()): string {
  const local = localDateTime(iso);
  if (!local) return "";
  const day = local.slice(0, 10);
  if (day === today) return local.slice(11, 16);
  const d = new Date(`${day}T12:00:00`);
  const diff = (new Date(`${today}T12:00:00`).getTime() - d.getTime()) / 86_400_000;
  if (diff > 0 && diff < 7) return WEEKDAYS[d.getDay()];
  void now;
  return day.slice(5);
}

/** How a value reads in a cell or the inspector. */
export function display(prop: Property, row: Page, all: Property[], ctx: ViewContext): Display {
  const v = row.props?.[prop.id];
  switch (prop.type) {
    case "title":
      return { kind: "text", text: row.title || "Untitled" };
    case "number": {
      if (typeof v !== "number") return { kind: "text", text: "", right: true };
      return { kind: "text", text: formatNumber(v, String(prop.config.format ?? "plain")), mono: true, right: true };
    }
    case "select": case "status": {
      const o = options(prop).find((x) => x.id === v);
      return o ? { kind: "chips", chips: [{ text: o.name, glyph: o.glyph, cls: chipClass(o, prop) }] } : { kind: "chips", chips: [] };
    }
    case "multi_select": {
      const ids = Array.isArray(v) ? v : [];
      const opts = options(prop);
      const chosen = ids.map((id) => opts.find((o) => o.id === id)).filter((o): o is SelectOption => !!o);
      return { kind: "chips", chips: chosen.map((o) => ({ text: o.name, glyph: o.glyph, cls: chipClass(o, prop) })) };
    }
    case "date": {
      const d = v as { start?: string; end?: string | null } | null;
      if (!d?.start) return { kind: "text", text: "", mono: true };
      const text = d.end ? `${d.start} → ${d.end}` : d.start;
      return { kind: "text", text, mono: true, overdue: d.start.slice(0, 10) < ctx.today };
    }
    case "checkbox":
      return { kind: "check", checked: !!v };
    case "url":
      return typeof v === "string" && v ? { kind: "link", text: v.replace(/^https?:\/\//, ""), href: v } : { kind: "text", text: "" };
    case "email": case "phone": case "text":
      return { kind: "text", text: typeof v === "string" ? v : Array.isArray(v) ? (v as { t?: string }[]).map((r) => r.t ?? "").join("") : "" };
    case "relation": {
      const ids = Array.isArray(v) ? v : [];
      return { kind: "text", text: ids.map((id) => ctx.titleOf?.(String(id)) ?? "…").join(", ") };
    }
    case "rollup": {
      const value = ctx.related ? rollupValue(row, prop, all, ctx.related, ctx) : null;
      const fn = String(prop.config.function ?? "count");
      const numeric = typeof value === "number";
      return { kind: "text", text: rollupText(value, fn), mono: true, right: numeric };
    }
    case "created_time":
      return { kind: "text", text: shortTime(row.created_at, ctx.today), mono: true, right: true };
    case "last_edited_time":
      return { kind: "text", text: shortTime(row.updated_at, ctx.today), mono: true, right: true };
    case "formula": {
      // RowValues turns each property into what prop("Name") sees (spec §8).
      const values = new RowValues(defs(all), toQueryRow(row), {
        today: ctx.today,
        titleOf: ctx.titleOf,
        rollup: (_qr, p) => (ctx.related ? rollupValue(row, p as Property, all, ctx.related, ctx) : null),
      });
      const result = evaluateFormula(String(prop.config.expression ?? ""), { props: values.formulaProps(), today: ctx.today, now: `${ctx.today}T00:00` });
      return { kind: "text", text: formatFormulaResult(result), mono: true };
    }
    default:
      return { kind: "text", text: "" };
  }
}

export function formatNumber(n: number, format: string): string {
  switch (format) {
    case "integer": return String(Math.round(n));
    case "percent": return `${Math.round(n * 100)}%`;
    case "aud": case "usd": return `$${n.toFixed(2)}`;
    default: return String(n);
  }
}

/** The footer line under a column ("12 rows", "3 doing · 9 todo", "Σ 24", "earliest 12-10"). */
export function summary(prop: Property, rows: Page[]): string {
  const vals = rows.map((r) => r.props?.[prop.id]);
  switch (prop.type) {
    case "title":
      return `${rows.length} row${rows.length === 1 ? "" : "s"}`;
    case "number": {
      const nums = vals.filter((v): v is number => typeof v === "number");
      return nums.length ? `Σ ${Math.round(nums.reduce((a, b) => a + b, 0) * 100) / 100}` : "";
    }
    case "select": case "status": {
      const opts = options(prop);
      const counts = opts.map((o) => [o.name.toLowerCase(), vals.filter((v) => v === o.id).length] as const).filter(([, n]) => n > 0);
      return counts.map(([name, n]) => `${n} ${name}`).join(" · ");
    }
    case "date": {
      const starts = vals.map((v) => (v as { start?: string } | null)?.start).filter((s): s is string => !!s).sort();
      return starts.length ? `earliest ${starts[0].slice(5, 10)}` : "";
    }
    case "checkbox":
      return `${vals.filter(Boolean).length} of ${rows.length}`;
    default: {
      const filled = vals.filter((v) => v !== undefined && v !== null && v !== "" && !(Array.isArray(v) && !v.length)).length;
      return filled ? `${filled} filled` : "";
    }
  }
}

/** Set one property value on a row: a patch with the `prop:<id>` field (spec §4). */
export function setValue(row: Pick<Page, "id">, prop: Property, value: unknown): RowPatch {
  if (prop.type === "title") return { table: "pages", row_id: row.id, op: "upsert", fields: { title: String(value ?? "") } };
  return { table: "pages", row_id: row.id, op: "upsert", fields: { [`prop:${prop.id}`]: value ?? null } };
}

/**
 * Values for a new row so it shows in the view it was made in: each top-level
 * `is` condition on a select/status/checkbox, plus an explicit column (board).
 */
export function newRowValues(props: Property[], config: ViewConfig, column?: { prop: Property; key: string }): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  const filter = config.filter;
  const items = filter && "and" in filter ? filter.and : filter && !("or" in filter) ? [filter] : [];
  for (const c of items) {
    if ("and" in c || "or" in c) continue;
    const p = props.find((x) => x.id === c.property);
    if (p && c.op === "is" && (p.type === "select" || p.type === "status" || p.type === "checkbox") && c.value !== undefined) out[`prop:${p.id}`] = c.value;
  }
  if (column && column.key !== "") out[`prop:${column.prop.id}`] = column.prop.type === "checkbox" ? column.key === "true" : column.key;
  return out;
}

/** The selected view for a database: remembered per Mac (not synced, spec §2), else the first. */
export function pickView(views: View[], remembered: string | null | undefined): View | undefined {
  return views.find((v) => v.id === remembered) ?? views[0];
}

/** Rows whose title holds `q` (the quick filter box). */
export function quickFilter(rows: Page[], q: string): Page[] {
  const s = q.trim().toLowerCase();
  return s ? rows.filter((r) => r.title.toLowerCase().includes(s)) : rows;
}

// ---------------------------------------------------------------------------
// Calendar and timeline views (the drawing is the editor package's; this maps rows)
// ---------------------------------------------------------------------------

/** The date property a calendar/timeline uses: `date_property`, else the first date property. */
export function dateProperty(props: Property[], config: ViewConfig): Property | undefined {
  return props.find((p) => p.id === config.date_property && p.type === "date") ?? props.find((p) => p.type === "date");
}

/** The property holding a timeline's end, if the view names one (else the date's own `end`). */
export function endProperty(props: Property[], config: ViewConfig): Property | undefined {
  return config.end_property ? props.find((p) => p.id === config.end_property && p.type === "date") : undefined;
}

/** A small mark for a row on a calendar or a timeline: its status (else select) option's glyph. */
function glyphOf(row: Page, props: Property[]): string | null {
  const p = props.find((x) => x.type === "status") ?? props.find((x) => x.type === "select");
  return p ? (options(p).find((o) => o.id === row.props?.[p.id])?.glyph ?? null) : null;
}

/** Rows as calendar chips: each row with a date, on its days (time of day shown on the first). */
export function calendarItems(rows: Page[], props: Property[], config: ViewConfig): CalendarItem[] {
  const dp = dateProperty(props, config);
  if (!dp) return [];
  const out: CalendarItem[] = [];
  for (const r of rows) {
    const v = r.props?.[dp.id] as { start?: string } | undefined;
    const span = daySpan(v);
    if (!span) continue;
    const time = v?.start && v.start.length > 10 ? v.start.slice(11, 16) : null;
    out.push({ id: r.id, title: r.title, start: span.start, end: span.end > span.start ? span.end : null, time, glyph: glyphOf(r, props), ada: r.ada_unreviewed });
  }
  return out;
}

/** Rows as timeline bars: every row (dateless ones get an empty track to click). */
export function timelineItems(rows: Page[], props: Property[], config: ViewConfig): TimelineItem[] {
  const dp = dateProperty(props, config);
  const ep = endProperty(props, config);
  return rows.map((r) => {
    const span = dp ? daySpan(r.props?.[dp.id]) : null;
    let end = span?.end ?? null;
    if (span && ep) {
      const e = daySpan(r.props?.[ep.id]);
      end = e && e.start >= span.start ? e.start : span.start;
    }
    return { id: r.id, title: r.title, start: span?.start ?? null, end, glyph: glyphOf(r, props), ada: r.ada_unreviewed };
  });
}

/**
 * The patches for "this row now runs from `start` to `end`" (a calendar drag
 * passes end = null for a single day). With an end property the end goes
 * there; otherwise into the date value's own `end`. Times of day and the zone
 * the row had are kept (rescheduleDate).
 */
export function datePatches(row: Page, props: Property[], config: ViewConfig, start: string, end: string | null): RowPatch[] {
  const dp = dateProperty(props, config);
  if (!dp) return [];
  const ep = endProperty(props, config);
  if (ep) {
    // The end lives in its own property, so the start date becomes a single day
    // (a range left on it too would say two different things about the end).
    const out = [setValue(row, dp, rescheduleDate(row.props?.[dp.id], start, null))];
    if (end) out.push(setValue(row, ep, rescheduleDate(row.props?.[ep.id], end, null)));
    return out;
  }
  return [setValue(row, dp, rescheduleDate(row.props?.[dp.id], start, end))];
}
