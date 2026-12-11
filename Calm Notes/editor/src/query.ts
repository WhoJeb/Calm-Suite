// Database view queries: filters and sorts (spec §7), in TypeScript.
//
// Views on the Mac and on Android filter and sort rows locally with this file;
// Ada's REST API does the same on the server in Python. Both must agree on
// every case in `shared/test-vectors/query.json` (its header is the rulebook),
// otherwise a view would show different rows on different devices.
//
// The main idea: turn each property value into a small "comparable" form
// first (plain text, a number, an option index, a day string…), with a single
// notion of EMPTY, and then every filter op and sort key works on that form.

import {
  DateValue,
  evaluateFormulaValue,
  formulaToText,
  compareText,
  type FormulaValue,
} from "./formula";
import { plainText } from "./richtext";
import type { JsonObject, RichText } from "./types";

// ---------------------------------------------------------------------------
// Shapes
// ---------------------------------------------------------------------------

export type PropertyType =
  | "title"
  | "text"
  | "number"
  | "select"
  | "multi_select"
  | "status"
  | "date"
  | "checkbox"
  | "url"
  | "email"
  | "phone"
  | "relation"
  | "rollup"
  | "formula"
  | "created_time"
  | "last_edited_time";

export interface SelectOption {
  id: string;
  name: string;
  colour?: string;
  glyph?: string;
}

/** A row of the `properties` table (spec §2/§4). */
export interface PropertyDef {
  id: string;
  name: string;
  type: PropertyType;
  config: JsonObject;
}

/** A database row as views see it: a page with props keyed by property id. */
export interface QueryRow {
  id: string;
  title: string;
  created_at: string;
  updated_at: string;
  props: Record<string, unknown>;
}

export interface Condition {
  property: string;
  op: string;
  value?: unknown;
}
export type FilterNode = Condition | { and: FilterNode[] } | { or: FilterNode[] };

export interface Sort {
  property: string;
  direction: "asc" | "desc";
}

export interface QueryContext {
  /** Local date "YYYY-MM-DD" ("today" for relative filters and formulas). */
  today: string;
  /** Local wall clock "YYYY-MM-DDTHH:MM" for now() in formulas; defaults to today 00:00. */
  now?: string;
  /** IANA zone for turning created_at/updated_at into local time; default: the device's. */
  timeZone?: string;
  /** Page title by id, for relation values in formulas. */
  titleOf?: (pageId: string) => string;
  /** Value of a rollup (needs other databases, so the host computes it). */
  rollup?: (row: QueryRow, property: PropertyDef) => FormulaValue;
}

// ---------------------------------------------------------------------------
// Reading values
// ---------------------------------------------------------------------------

function options(p: PropertyDef): SelectOption[] {
  return (p.config.options as SelectOption[] | undefined) ?? [];
}

/** Empty = missing, null, "" or []. */
export function isEmptyValue(v: unknown): boolean {
  return v === undefined || v === null || v === "" || (Array.isArray(v) && v.length === 0);
}

function textOf(v: unknown): string {
  if (typeof v === "string") return v;
  if (Array.isArray(v)) return plainText(v as RichText);
  return "";
}

/** Convert a UTC timestamp "…Z" to local "YYYY-MM-DDTHH:MM" in `timeZone`. */
export function localDateTime(utc: string, timeZone?: string): string {
  const d = new Date(utc);
  if (Number.isNaN(d.getTime())) return "";
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  }).formatToParts(d);
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? "00";
  return `${get("year")}-${get("month")}-${get("day")}T${get("hour")}:${get("minute")}`;
}

/**
 * The value of property `p` on `row`, converted to a formula value (spec §8):
 * select/status -> option name, multi_select -> names joined with ", ", etc.
 * Used by prop("Name") and to filter/sort formula columns.
 */
export class RowValues {
  private byName = new Map<string, PropertyDef>();
  private formulaCache = new Map<string, FormulaValue>();
  private evaluating = new Set<string>();

  constructor(
    private properties: PropertyDef[],
    private row: QueryRow,
    private ctx: QueryContext,
  ) {
    for (const p of properties) this.byName.set(p.name, p);
  }

  /** prop("Name") lookups: a Proxy-free object with getters for every name. */
  formulaProps(): Record<string, FormulaValue> {
    const out: Record<string, FormulaValue> = {};
    for (const p of this.properties) {
      Object.defineProperty(out, p.name, { enumerable: true, get: () => this.formulaValue(p) });
    }
    return out;
  }

  formulaValue(p: PropertyDef): FormulaValue {
    const raw = this.row.props[p.id];
    switch (p.type) {
      case "title":
        return this.row.title || null;
      case "text":
      case "url":
      case "email":
      case "phone":
        return textOf(raw) || null;
      case "number":
        return typeof raw === "number" ? raw : null;
      case "select":
      case "status":
        return options(p).find((o) => o.id === raw)?.name ?? null;
      case "multi_select": {
        // Option names in the row's own order; ids of deleted options are dropped.
        const ids = Array.isArray(raw) ? (raw as string[]) : [];
        const names = ids
          .map((id) => options(p).find((o) => o.id === id)?.name)
          .filter((n): n is string => !!n);
        return names.join(", ") || null;
      }
      case "relation": {
        const ids = Array.isArray(raw) ? (raw as string[]) : [];
        const titleOf = this.ctx.titleOf ?? (() => "");
        return ids.map(titleOf).join(", ") || null;
      }
      case "checkbox":
        return raw === true;
      case "date": {
        const start = (raw as { start?: string } | null)?.start;
        return start ? DateValue.parse(start) : null;
      }
      case "created_time":
        return DateValue.parse(localDateTime(this.row.created_at, this.ctx.timeZone));
      case "last_edited_time":
        return DateValue.parse(localDateTime(this.row.updated_at, this.ctx.timeZone));
      case "rollup":
        return this.ctx.rollup ? this.ctx.rollup(this.row, p) : null;
      case "formula": {
        if (this.formulaCache.has(p.id)) return this.formulaCache.get(p.id)!;
        // A formula that (indirectly) refers to itself is an error, not a hang.
        if (this.evaluating.has(p.id)) throw new RangeError("formula cycle");
        this.evaluating.add(p.id);
        try {
          const value = evaluateFormulaValue(String(p.config.expression ?? ""), {
            props: this.formulaProps(),
            today: this.ctx.today,
            now: this.ctx.now ?? `${this.ctx.today}T00:00`,
          });
          this.formulaCache.set(p.id, value);
          return value;
        } finally {
          this.evaluating.delete(p.id);
        }
      }
    }
    return null;
  }
}

// ---------------------------------------------------------------------------
// Filtering
// ---------------------------------------------------------------------------

const NO_VALUE_OPS = new Set(["is_empty", "is_not_empty"]);
const NUMBER_OPS = new Set(["=", "!=", ">", ">=", "<", "<="]);
const DATE_OPS = new Set(["before", "after", "on_or_before", "on_or_after"]);

function addDays(day: string, n: number): string {
  const d = DateValue.parse(day)!;
  return DateValue.fromMinutes(d.toMinutes() + n * 1440, false).toString();
}

/** A filter date value -> an inclusive day range [lo, hi]. */
export function dayRange(value: unknown, today: string): [string, string] | null {
  if (typeof value === "string") {
    const day = value.slice(0, 10);
    return DateValue.parse(day) ? [day, day] : null;
  }
  const rel = (value as { relative?: string } | null)?.relative;
  if (!rel) return null;
  const t = DateValue.parse(today)!;
  const monday = addDays(today, -t.weekday());
  switch (rel) {
    case "today":
      return [today, today];
    case "tomorrow":
      return [addDays(today, 1), addDays(today, 1)];
    case "yesterday":
      return [addDays(today, -1), addDays(today, -1)];
    case "this_week":
      return [monday, addDays(monday, 6)];
    case "next_week":
      return [addDays(monday, 7), addDays(monday, 13)];
    case "past_7_days":
      return [addDays(today, -6), today];
    case "next_7_days":
      return [today, addDays(today, 6)];
    case "this_month": {
      const first = `${today.slice(0, 7)}-01`;
      const last = new Date(Date.UTC(t.year, t.month, 0)).getUTCDate();
      return [first, `${today.slice(0, 7)}-${String(last).padStart(2, "0")}`];
    }
  }
  return null;
}

function matchDay(day: string | null, op: string, value: unknown, today: string): boolean {
  if (op === "is_empty") return day === null;
  if (op === "is_not_empty") return day !== null;
  const range = dayRange(value, today);
  if (!range || day === null) return false; // empty dates match none of these
  const [lo, hi] = range;
  switch (op) {
    case "is":
      return lo <= day && day <= hi;
    case "before":
      return day < lo;
    case "after":
      return day > hi;
    case "on_or_before":
      return day <= hi;
    case "on_or_after":
      return day >= lo;
  }
  return false;
}

function matchText(text: string, op: string, value: unknown): boolean {
  const v = text.toLowerCase();
  const q = String(value ?? "").toLowerCase();
  switch (op) {
    case "is":
      return v === q;
    case "is_not":
      return v !== q; // matches empty values too
    case "contains":
      return v.includes(q);
    case "does_not_contain":
      return !v.includes(q);
    case "starts_with":
      return v.startsWith(q);
    case "ends_with":
      return v.endsWith(q);
    case "is_empty":
      return v === "";
    case "is_not_empty":
      return v !== "";
  }
  return true; // unknown op: ignore the condition
}

function matchNumber(n: number | null, op: string, value: unknown): boolean {
  if (op === "is_empty") return n === null;
  if (op === "is_not_empty") return n !== null;
  const q = Number(value);
  if (n === null) return op === "!="; // empty only matches !=
  switch (op) {
    case "=":
      return n === q;
    case "!=":
      return n !== q;
    case ">":
      return n > q;
    case ">=":
      return n >= q;
    case "<":
      return n < q;
    case "<=":
      return n <= q;
  }
  return true;
}

function matchCondition(
  cond: Condition,
  row: QueryRow,
  props: Map<string, PropertyDef>,
  properties: PropertyDef[],
  ctx: QueryContext,
): boolean {
  const p =
    cond.property === "title" ? properties.find((x) => x.type === "title") : props.get(cond.property);
  if (!p) return true; // unknown (deleted) property: ignored
  const { op, value } = cond;
  // A condition still waiting for its value is ignored (the user is typing).
  if (!NO_VALUE_OPS.has(op) && (value === null || value === undefined || value === "")) return true;

  const raw = row.props[p.id];
  switch (p.type) {
    case "title":
      return matchText(row.title ?? "", op, value);
    case "text":
    case "url":
    case "email":
    case "phone":
      return matchText(textOf(raw), op, value);
    case "number":
      return matchNumber(typeof raw === "number" ? raw : null, op, value);
    case "select":
    case "status": {
      // A dangling id (deleted option) counts as empty.
      const id = options(p).some((o) => o.id === raw) ? (raw as string) : null;
      switch (op) {
        case "is":
          return id === value;
        case "is_not":
          return id !== value;
        case "is_empty":
          return id === null;
        case "is_not_empty":
          return id !== null;
        case "in_group": {
          const groups = (p.config.groups ?? {}) as Record<string, string[]>;
          return id !== null && (groups[String(value)] ?? []).includes(id);
        }
      }
      return true;
    }
    case "multi_select":
    case "relation": {
      let ids = Array.isArray(raw) ? (raw as string[]) : [];
      if (p.type === "multi_select") ids = ids.filter((id) => options(p).some((o) => o.id === id));
      switch (op) {
        case "contains":
          return ids.includes(value as string);
        case "does_not_contain":
          return !ids.includes(value as string);
        case "is_empty":
          return ids.length === 0;
        case "is_not_empty":
          return ids.length > 0;
      }
      return true;
    }
    case "checkbox":
      if (op === "is") return (raw === true) === (value === true);
      if (op === "is_empty") return false; // a checkbox is never empty
      if (op === "is_not_empty") return true;
      return true;
    case "date": {
      const start = (raw as { start?: string } | null)?.start;
      return matchDay(start ? start.slice(0, 10) : null, op, value, ctx.today);
    }
    case "created_time":
    case "last_edited_time": {
      const utc = p.type === "created_time" ? row.created_at : row.updated_at;
      return matchDay(localDateTime(utc, ctx.timeZone).slice(0, 10) || null, op, value, ctx.today);
    }
    case "formula":
    case "rollup": {
      const v = new RowValues(properties, row, ctx).formulaValue(p);
      return matchFormulaValue(v, op, value, ctx);
    }
  }
  return true;
}

/** Formula columns filter by their result's type. */
function matchFormulaValue(v: FormulaValue, op: string, value: unknown, ctx: QueryContext): boolean {
  if (NUMBER_OPS.has(op)) return matchNumber(typeof v === "number" ? v : null, op, value);
  if (v instanceof DateValue || DATE_OPS.has(op)) {
    return matchDay(v instanceof DateValue ? v.toString().slice(0, 10) : null, op, value, ctx.today);
  }
  if (typeof v === "boolean" && op === "is" && typeof value === "boolean") return v === value;
  return matchText(formulaToText(v), op, value);
}

function matchNode(
  node: FilterNode,
  row: QueryRow,
  props: Map<string, PropertyDef>,
  properties: PropertyDef[],
  ctx: QueryContext,
): boolean {
  if ("and" in node) return node.and.every((n) => matchNode(n, row, props, properties, ctx));
  if ("or" in node) {
    if (node.or.length === 0) return true; // an empty group matches everything
    return node.or.some((n) => matchNode(n, row, props, properties, ctx));
  }
  return matchCondition(node, row, props, properties, ctx);
}

/** Does `row` pass `filter`? A null filter passes everything. */
export function matchesFilter(
  filter: FilterNode | null | undefined,
  row: QueryRow,
  properties: PropertyDef[],
  ctx: QueryContext,
): boolean {
  if (!filter) return true;
  const props = new Map(properties.map((p) => [p.id, p]));
  return matchNode(filter, row, props, properties, ctx);
}

// ---------------------------------------------------------------------------
// Sorting
// ---------------------------------------------------------------------------

/** A sort key: null = empty (always last), otherwise a number or a string. */
type SortKey = number | string | null;

function sortKey(row: QueryRow, property: string, properties: PropertyDef[], ctx: QueryContext): SortKey | undefined {
  if (property === "created_time") return row.created_at;
  if (property === "last_edited_time") return row.updated_at;
  const p = property === "title" ? properties.find((x) => x.type === "title") : properties.find((x) => x.id === property);
  if (!p) return undefined; // unknown: ignore this sort
  const raw = row.props[p.id];
  switch (p.type) {
    case "title":
      return row.title ? row.title.toLowerCase() : null;
    case "text":
    case "url":
    case "email":
    case "phone": {
      const t = textOf(raw);
      return t ? t.toLowerCase() : null;
    }
    case "number":
      return typeof raw === "number" ? raw : null;
    case "select":
    case "status": {
      const index = options(p).findIndex((o) => o.id === raw);
      return index >= 0 ? index : null;
    }
    case "date":
      return (raw as { start?: string } | null)?.start ?? null;
    case "checkbox":
      return raw === true ? 1 : 0;
    case "created_time":
      return row.created_at;
    case "last_edited_time":
      return row.updated_at;
    case "formula": {
      const v = new RowValues(properties, row, ctx).formulaValue(p);
      if (v === null || v === "") return null;
      if (typeof v === "number") return v;
      if (typeof v === "boolean") return v ? 1 : 0;
      if (v instanceof DateValue) return v.toString();
      return v.toLowerCase();
    }
    case "multi_select":
    case "relation":
    case "rollup":
      return undefined; // sorting by these is ignored
  }
  return undefined;
}

function compareKeys(a: SortKey, b: SortKey): number {
  if (typeof a === "number" && typeof b === "number") return a - b;
  return compareText(String(a), String(b));
}

/** Filter, then sort; returns the matching rows in view order. */
export function queryRows(
  rows: QueryRow[],
  properties: PropertyDef[],
  query: { filter?: FilterNode | null; sorts?: Sort[] },
  ctx: QueryContext,
): QueryRow[] {
  const kept = rows.filter((r) => matchesFilter(query.filter, r, properties, ctx));
  const sorts = (query.sorts ?? []).filter((s) => kept.length === 0 || sortKey(kept[0], s.property, properties, ctx) !== undefined);
  // Work out every key once, not once per comparison.
  const keyed = kept.map((row) => ({ row, keys: sorts.map((s) => sortKey(row, s.property, properties, ctx) ?? null) }));
  keyed.sort((x, y) => {
    for (let i = 0; i < sorts.length; i++) {
      const a = x.keys[i];
      const b = y.keys[i];
      if (a === null && b === null) continue;
      if (a === null) return 1; // empty last, whatever the direction
      if (b === null) return -1;
      const c = compareKeys(a, b);
      if (c !== 0) return sorts[i].direction === "desc" ? -c : c;
    }
    // Final tie-break, always ascending: created_at, then id.
    return compareText(x.row.created_at, y.row.created_at) || compareText(x.row.id, y.row.id);
  });
  return keyed.map((k) => k.row);
}

/** Convenience for views: ids in order. */
export function queryRowIds(
  rows: QueryRow[],
  properties: PropertyDef[],
  query: { filter?: FilterNode | null; sorts?: Sort[] },
  ctx: QueryContext,
): string[] {
  return queryRows(rows, properties, query, ctx).map((r) => r.id);
}
