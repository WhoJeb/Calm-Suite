// The "filter sentence" (Switchboard): a view's filter written as words you
// can click — `where Status is not Done and ( Project is Calm Notes or Effort ≤ 2 )`.
//
// The view config stores the filter as a tree (spec §7):
//   {"and": [ {property, op, value}, {"or": [ … ]} ]}
// This file turns that tree into a flat list of tokens to draw, and makes the
// small edits the sentence offers (change a word, add or remove a condition,
// switch and/or). All pure, so it is unit-tested; FilterSentence.svelte draws it.
//
// We keep the sentence to two levels — a top group, whose items are conditions
// or one nested group of conditions — which covers "A and (B or C)". Deeper
// trees from other devices still filter correctly (query.ts reads any depth)
// and are drawn as far as two levels.

import type { Condition, FilterNode, Property, PropertyType, SelectOption } from "./types";

export type Junction = "and" | "or";

/** The ops spec §7 allows per property type, in the order a menu lists them. */
export function opsFor(type: PropertyType | undefined): string[] {
  switch (type) {
    case "title": case "text": case "url": case "email": case "phone":
      return ["is", "is_not", "contains", "does_not_contain", "starts_with", "ends_with", "is_empty", "is_not_empty"];
    case "number": case "formula": case "rollup":
      return ["=", "!=", ">", ">=", "<", "<=", "is_empty", "is_not_empty"];
    case "select":
      return ["is", "is_not", "is_empty", "is_not_empty"];
    case "status":
      return ["is", "is_not", "in_group", "is_empty", "is_not_empty"];
    case "multi_select": case "relation":
      return ["contains", "does_not_contain", "is_empty", "is_not_empty"];
    case "date": case "created_time": case "last_edited_time":
      return ["is", "before", "after", "on_or_before", "on_or_after", "is_empty", "is_not_empty"];
    case "checkbox":
      return ["is"];
    default:
      return ["is"];
  }
}

const OP_WORDS: Record<string, string> = {
  is: "is", is_not: "is not", contains: "contains", does_not_contain: "does not contain",
  starts_with: "starts with", ends_with: "ends with", is_empty: "is empty", is_not_empty: "is not empty",
  "=": "=", "!=": "≠", ">": ">", ">=": "≥", "<": "<", "<=": "≤", in_group: "is in group",
  before: "is before", after: "is after", on_or_before: "is on or before", on_or_after: "is on or after",
};

export function opLabel(op: string): string {
  return OP_WORDS[op] ?? op;
}

/** Ops that take no value. */
export function opNeedsValue(op: string): boolean {
  return op !== "is_empty" && op !== "is_not_empty";
}

export const RELATIVE_DATES = ["today", "tomorrow", "yesterday", "this_week", "next_week", "past_7_days", "next_7_days", "this_month"];

export function options(p: Property | undefined): SelectOption[] {
  return ((p?.config?.options as SelectOption[] | undefined) ?? []);
}

/**
 * A property's config with its option list replaced by `opts`. For a Status
 * property, every option must also sit in one of the to-do / doing / done
 * groups (spec §4): that is what "is in group", the board colours and Ada's
 * `in_group` filter read. An option that isn't in any group yet (one you just
 * typed into a cell, or one a CSV import added) starts in "todo", like Notion.
 */
export function configWithOptions(p: { type: string; config: Record<string, unknown> }, opts: SelectOption[]): Record<string, unknown> {
  const config: Record<string, unknown> = { ...p.config, options: opts };
  if (p.type !== "status") return config;
  const old = (p.config.groups ?? {}) as Record<string, string[]>;
  const ids = new Set(opts.map((o) => o.id));
  const groups = {
    todo: (old.todo ?? []).filter((id) => ids.has(id)),
    doing: (old.doing ?? []).filter((id) => ids.has(id)),
    done: (old.done ?? []).filter((id) => ids.has(id)),
  };
  const grouped = new Set([...groups.todo, ...groups.doing, ...groups.done]);
  for (const o of opts) if (!grouped.has(o.id)) groups.todo.push(o.id);
  return { ...config, groups };
}

/** How a condition's value reads in the sentence. */
export function valueLabel(p: Property | undefined, value: unknown, titleOf?: (id: string) => string): string {
  if (value === undefined || value === null || value === "") return "…";
  if (!p) return String(value);
  if (p.type === "select" || p.type === "status" || p.type === "multi_select") {
    const opts = options(p);
    const one = (id: unknown) => {
      const o = opts.find((x) => x.id === id);
      return o ? `${o.glyph ? o.glyph + " " : ""}${o.name}` : "(deleted option)";
    };
    if (Array.isArray(value)) return value.map(one).join(", ");
    if (p.type === "status" && typeof value === "string" && ["todo", "doing", "done"].includes(value)) return value;
    return one(value);
  }
  if (p.type === "relation") return (Array.isArray(value) ? value : [value]).map((id) => titleOf?.(String(id)) ?? String(id)).join(", ");
  if (p.type === "checkbox") return value ? "checked" : "unchecked";
  if (typeof value === "object" && value && "relative" in value) return String((value as { relative: string }).relative).replaceAll("_", " ");
  return String(value);
}

export function isGroup(n: FilterNode): n is { and: FilterNode[] } | { or: FilterNode[] } {
  return "and" in n || "or" in n;
}

export function junctionOf(n: FilterNode): Junction {
  return "or" in n ? "or" : "and";
}

export function itemsOf(n: FilterNode): FilterNode[] {
  return "and" in n ? n.and : "or" in n ? n.or : [n];
}

function group(j: Junction, items: FilterNode[]): FilterNode {
  return j === "or" ? { or: items } : { and: items };
}

/** The top of a view's filter, always as a group (a lone condition is wrapped). */
export function topGroup(filter: FilterNode | null | undefined): { junction: Junction; items: FilterNode[] } {
  if (!filter) return { junction: "and", items: [] };
  if (isGroup(filter)) return { junction: junctionOf(filter), items: [...itemsOf(filter)] };
  return { junction: "and", items: [filter] };
}

/** A token of the sentence. `path` addresses the condition: [i] or [i, j] (inside a nested group). */
export type Token =
  | { kind: "word"; text: string }
  | { kind: "junction"; text: Junction; path: number[] }
  | { kind: "open"; path: number[] }
  | { kind: "close"; path: number[] }
  | { kind: "property"; text: string; path: number[] }
  | { kind: "op"; text: string; path: number[] }
  | { kind: "value"; text: string; path: number[] }
  | { kind: "remove"; path: number[] };

export function sentence(filter: FilterNode | null | undefined, props: Property[], titleOf?: (id: string) => string): Token[] {
  const top = topGroup(filter);
  const out: Token[] = [];
  if (!top.items.length) return out;
  out.push({ kind: "word", text: "where" });
  const cond = (c: Condition, path: number[]) => {
    const p = props.find((x) => x.id === c.property);
    out.push({ kind: "property", text: p?.name ?? (c.property === "title" ? "Name" : "(deleted property)"), path });
    out.push({ kind: "op", text: opLabel(c.op), path });
    if (opNeedsValue(c.op)) out.push({ kind: "value", text: valueLabel(p, c.value, titleOf), path });
    out.push({ kind: "remove", path });
  };
  top.items.forEach((item, i) => {
    if (i > 0) out.push({ kind: "junction", text: top.junction, path: [] });
    if (isGroup(item)) {
      out.push({ kind: "open", path: [i] });
      itemsOf(item).forEach((inner, j) => {
        if (j > 0) out.push({ kind: "junction", text: junctionOf(item), path: [i] });
        if (!isGroup(inner)) cond(inner as Condition, [i, j]);
        else out.push({ kind: "word", text: "(…)" });
      });
      out.push({ kind: "close", path: [i] });
    } else {
      cond(item as Condition, [i]);
    }
  });
  return out;
}

/** The condition at `path`, if there is one. */
export function conditionAt(filter: FilterNode | null | undefined, path: number[]): Condition | null {
  const top = topGroup(filter);
  let node: FilterNode | undefined = top.items[path[0]];
  if (path.length > 1 && node && isGroup(node)) node = itemsOf(node)[path[1]];
  return node && !isGroup(node) ? (node as Condition) : null;
}

function rebuild(junction: Junction, items: FilterNode[]): FilterNode {
  return group(junction, items);
}

/** Replace the condition at `path`. */
export function setCondition(filter: FilterNode | null | undefined, path: number[], c: Condition): FilterNode {
  const top = topGroup(filter);
  const items = [...top.items];
  if (path.length === 1) {
    items[path[0]] = c;
  } else {
    const g = items[path[0]];
    const inner = [...itemsOf(g)];
    inner[path[1]] = c;
    items[path[0]] = group(junctionOf(g), inner);
  }
  return rebuild(top.junction, items);
}

/** Remove the condition at `path` (an emptied nested group goes too). */
export function removeCondition(filter: FilterNode | null | undefined, path: number[]): FilterNode {
  const top = topGroup(filter);
  let items = [...top.items];
  if (path.length === 1) {
    items.splice(path[0], 1);
  } else {
    const g = items[path[0]];
    const inner = itemsOf(g).filter((_, j) => j !== path[1]);
    if (inner.length === 0) items.splice(path[0], 1);
    else if (inner.length === 1) items[path[0]] = inner[0];
    else items[path[0]] = group(junctionOf(g), inner);
  }
  items = items.filter(Boolean);
  return rebuild(top.junction, items);
}

/** Add a condition at the top level, or inside the nested group at `groupIndex`. */
export function addCondition(filter: FilterNode | null | undefined, c: Condition, groupIndex?: number): FilterNode {
  const top = topGroup(filter);
  const items = [...top.items];
  if (groupIndex !== undefined && items[groupIndex]) {
    const g = items[groupIndex];
    items[groupIndex] = isGroup(g) ? group(junctionOf(g), [...itemsOf(g), c]) : group(top.junction === "and" ? "or" : "and", [g, c]);
  } else {
    items.push(c);
  }
  return rebuild(top.junction, items);
}

/** Flip and ↔ or for the top group (path []) or a nested group (path [i]). */
export function toggleJunction(filter: FilterNode | null | undefined, path: number[]): FilterNode {
  const top = topGroup(filter);
  if (path.length === 0) return rebuild(top.junction === "and" ? "or" : "and", top.items);
  const items = [...top.items];
  const g = items[path[0]];
  if (isGroup(g)) items[path[0]] = group(junctionOf(g) === "and" ? "or" : "and", itemsOf(g));
  return rebuild(top.junction, items);
}

/** A sensible first condition for a property (its first op, empty value). */
export function newCondition(p: Property | { id: "title"; type: "title" }): Condition {
  const op = opsFor(p.type)[0];
  return { property: p.id, op, value: p.type === "checkbox" ? true : undefined };
}

/** Count conditions (for "3 filters" labels). */
export function countConditions(filter: FilterNode | null | undefined): number {
  if (!filter) return 0;
  if (!isGroup(filter)) return 1;
  return itemsOf(filter).reduce((n, x) => n + countConditions(x), 0);
}

// ---------------------------------------------------------------------------
// "type / to edit as text" (Switchboard): the same sentence as plain text you
// can type, and the parser that reads it back.
//
//   Status is not Done and Due is before 2026-12-31 and (Project is Calm Notes or Effort ≤ 2) sort Due ↑, Effort ↓
//
// Reading rules (kept small on purpose):
//   - a leading "where" is optional; "and"/"or" join conditions, one kind per
//     level — mixing needs brackets, like "A and (B or C)";
//   - a condition is: property name, then an operator as the sentence writes it
//     ("is not", "is on or before", "≤" or "<="…), then the value;
//   - property and option names match without caring about case; the longest
//     name that fits wins ("Due date" before "Due");
//   - a value holding " and ", " or ", brackets or a comma goes in "double quotes";
//   - "sort" starts the sort list: names with ↑/↓ (or asc/desc), split by commas;
//   - relation values can't be typed (they're row ids); use the menus for those.
// ---------------------------------------------------------------------------

const TYPED_OPS: Record<string, string[]> = {
  "!=": ["≠", "!="], ">=": ["≥", ">="], "<=": ["≤", "<="], in_group: ["is in group", "in group"],
};

/** The words that can stand for `op` when typed. */
function opSpellings(op: string): string[] {
  return [...new Set([opLabel(op), ...(TYPED_OPS[op] ?? []), op.replaceAll("_", " ")])];
}

function needsQuotes(v: string): boolean {
  return /\s(and|or|sort)\s|[(),"]|^\s|\s$/i.test(v);
}

/** A condition's value as typed text (option names without glyphs, relative dates in words). */
function valueText(p: Property | undefined, value: unknown, titleOf?: (id: string) => string): string {
  if (p && (p.type === "select" || p.type === "status" || p.type === "multi_select")) {
    const o = options(p).find((x) => x.id === value);
    const s = o ? o.name : typeof value === "string" ? value : "";
    return needsQuotes(s) ? `"${s}"` : s;
  }
  if (typeof value === "object" && value && "relative" in value) return String((value as { relative: string }).relative).replaceAll("_", " ");
  const s = valueLabel(p, value, titleOf);
  return needsQuotes(s) ? `"${s.replace(/"/g, "'")}"` : s;
}

function nodeText(n: FilterNode, props: Property[], titleOf: ((id: string) => string) | undefined, nested: boolean): string {
  if (isGroup(n)) {
    const inner = itemsOf(n).map((x) => nodeText(x, props, titleOf, true)).join(` ${junctionOf(n)} `);
    return nested && itemsOf(n).length > 1 ? `(${inner})` : inner;
  }
  const c = n as Condition;
  const p = props.find((x) => x.id === c.property);
  const name = p?.name ?? (c.property === "title" ? "Name" : "(deleted property)");
  return [name, opLabel(c.op), ...(opNeedsValue(c.op) ? [valueText(p, c.value, titleOf)] : [])].join(" ");
}

/** A view's filter and sorts as one line of text. */
export function sentenceText(config: { filter?: FilterNode | null; sorts?: { property: string; direction: "asc" | "desc" }[] }, props: Property[], titleOf?: (id: string) => string): string {
  const top = topGroup(config.filter);
  const where = top.items.length ? `where ${top.items.map((x) => nodeText(x, props, titleOf, true)).join(` ${top.junction} `)}` : "";
  const sorts = (config.sorts ?? []).map((s) => `${props.find((p) => p.id === s.property)?.name ?? s.property} ${s.direction === "asc" ? "↑" : "↓"}`);
  return [where, sorts.length ? `sort ${sorts.join(", ")}` : ""].filter(Boolean).join(" ");
}

export type ParsedSentence =
  | { ok: true; filter: FilterNode; sorts: { property: string; direction: "asc" | "desc" }[] }
  | { ok: false; error: string };

class SentenceError extends Error {}

/** Split at top level (outside brackets and quotes) on a regex that matches a separator. */
function splitTop(s: string, sep: RegExp): { parts: string[]; seps: string[] } {
  const parts: string[] = [];
  const seps: string[] = [];
  let depth = 0;
  let quoted = false;
  let start = 0;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (ch === '"') quoted = !quoted;
    if (quoted) continue;
    if (ch === "(") depth++;
    else if (ch === ")") depth--;
    if (depth < 0) throw new SentenceError("a “)” without its “(”");
    if (depth === 0) {
      const m = sep.exec(s.slice(i));
      if (m && m.index === 0) {
        parts.push(s.slice(start, i));
        seps.push(m[1] ?? m[0]);
        i += m[0].length - 1;
        start = i + 1;
      }
    }
  }
  if (quoted) throw new SentenceError("a quote “\"” is not closed");
  if (depth !== 0) throw new SentenceError("a “(” is not closed");
  parts.push(s.slice(start));
  return { parts, seps };
}

const unquote = (s: string) => (/^".*"$/.test(s) ? s.slice(1, -1) : s);

function propertyAt(text: string, props: Property[]): { prop: Property | { id: "title"; name: string; type: "title" }; rest: string } {
  const candidates: (Property | { id: "title"; name: string; type: "title"; config?: undefined })[] = [...props];
  if (!props.some((p) => p.type === "title")) candidates.push({ id: "title", name: "Name", type: "title" });
  const lower = text.toLowerCase();
  const hit = candidates
    .filter((p) => lower.startsWith(p.name.toLowerCase()) && (text.length === p.name.length || /\s/.test(text[p.name.length])))
    .sort((a, b) => b.name.length - a.name.length)[0];
  if (!hit) throw new SentenceError(`“${text.length > 30 ? text.slice(0, 30) + "…" : text}” doesn't start with a property's name`);
  return { prop: hit as Property, rest: text.slice(hit.name.length).trim() };
}

function parseValue(p: Property, op: string, raw: string): unknown {
  const v = unquote(raw.trim());
  if (!opNeedsValue(op)) {
    if (v) throw new SentenceError(`“${opLabel(op)}” takes no value`);
    return undefined;
  }
  if (!v) throw new SentenceError(`${p.name} ${opLabel(op)} … what?`);
  switch (p.type) {
    case "select": case "status": case "multi_select": {
      if (p.type === "status" && op === "in_group") {
        if (!["todo", "doing", "done"].includes(v.toLowerCase())) throw new SentenceError("a status group is todo, doing or done");
        return v.toLowerCase();
      }
      const name = v.replace(/^[●■▲◆○□]\s*/, "").toLowerCase();
      const o = options(p).find((x) => x.name.toLowerCase() === name);
      if (!o) throw new SentenceError(`${p.name} has no option “${v}”`);
      return o.id;
    }
    case "checkbox": {
      const s = v.toLowerCase();
      if (["checked", "true", "yes", "ticked"].includes(s)) return true;
      if (["unchecked", "false", "no", "unticked"].includes(s)) return false;
      throw new SentenceError("a checkbox is checked or unchecked");
    }
    case "number": case "formula": case "rollup": {
      if (["=", "!=", ">", ">=", "<", "<="].includes(op)) {
        const n = Number(v);
        if (!Number.isFinite(n)) throw new SentenceError(`“${v}” is not a number`);
        return n;
      }
      return v;
    }
    case "date": case "created_time": case "last_edited_time": {
      const rel = v.toLowerCase().replace(/\s+/g, "_");
      if (RELATIVE_DATES.includes(rel)) return { relative: rel };
      if (/^\d{4}-\d{2}-\d{2}$/.test(v)) return v;
      throw new SentenceError(`a date is YYYY-MM-DD or one of: ${RELATIVE_DATES.map((r) => r.replaceAll("_", " ")).join(", ")}`);
    }
    case "relation":
      throw new SentenceError("relation values can't be typed — pick them from the menu");
    default:
      return v;
  }
}

function parseCondition(text: string, props: Property[]): Condition {
  const { prop, rest } = propertyAt(text.trim().replaceAll(GLUE, " "), props);
  const ops = opsFor(prop.type as PropertyType);
  const spelled = ops.flatMap((op) => opSpellings(op).map((w) => ({ op, w })));
  const lower = rest.toLowerCase();
  const hit = spelled
    .filter(({ w }) => lower.startsWith(w.toLowerCase()) && (rest.length === w.length || /\s/.test(rest[w.length]) || !/\w/.test(w)))
    .sort((a, b) => b.w.length - a.w.length)[0];
  if (!hit) throw new SentenceError(`after ${prop.name}: ${ops.map(opLabel).join(" / ")}`);
  const value = parseValue(prop as Property, hit.op, rest.slice(hit.w.length));
  return value === undefined ? { property: prop.id, op: hit.op } : { property: prop.id, op: hit.op, value };
}

// "is on or before" holds the word "or": glue it together so it isn't read as a junction.
const GLUE = "\u0001";

function parseGroup(text: string, props: Property[]): FilterNode {
  const t = text.trim().replace(/\bon or (before|after)\b/gi, `on${GLUE}or${GLUE}$1`);
  if (!t) throw new SentenceError("an empty condition");
  const { parts, seps } = splitTop(t, /^\s+(and|or)\s+/i);
  if (parts.length === 1) {
    if (t.startsWith("(") && t.endsWith(")")) return parseGroup(t.slice(1, -1), props);
    return parseCondition(t, props);
  }
  const junctions = new Set(seps.map((s) => s.toLowerCase()));
  if (junctions.size > 1) throw new SentenceError("mixing “and” and “or” needs brackets, like A and (B or C)");
  const items = parts.map((p) => parseGroup(p, props));
  return junctions.has("or") ? { or: items } : { and: items };
}

/** Read a typed sentence back into a filter and sorts (or say what's wrong). */
export function parseSentence(text: string, props: Property[]): ParsedSentence {
  try {
    // A leading space lets "sort …" with no filter split like "… sort …".
    const { parts } = splitTop(" " + text.trim(), /^\s+sort(\s+|$)/i);
    if (parts.length > 2) throw new SentenceError("“sort” appears twice");
    let where = parts[0].trim().replace(/^where\b\s*/i, "");
    if (/^(all rows)?$/i.test(where)) where = "";
    let filter: FilterNode = { and: [] };
    if (where) {
      const g = parseGroup(where, props);
      filter = isGroup(g) ? g : { and: [g] };
    }
    const sorts = (parts[1] ?? "")
      .split(",")
      .map((s) => s.trim())
      .filter((s) => s && !/^by creation$/i.test(s))
      .map((s) => {
        const m = /^(.*?)\s*(↑|↓|asc|desc|ascending|descending)?$/i.exec(s)!;
        const p = props.find((x) => x.name.toLowerCase() === m[1].trim().toLowerCase());
        if (!p) throw new SentenceError(`can't sort by “${m[1].trim()}”: no such property`);
        const dir = (m[2] ?? "↑").toLowerCase();
        return { property: p.id, direction: (dir === "↓" || dir.startsWith("desc") ? "desc" : "asc") as "asc" | "desc" };
      });
    return { ok: true, filter, sorts };
  } catch (e) {
    if (e instanceof SentenceError) return { ok: false, error: e.message };
    throw e;
  }
}
