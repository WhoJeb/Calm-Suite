// CSV in and out of databases (issue #33). Pure functions, unit-tested in
// csv.test.ts; CsvImport.svelte draws the preview and DatabaseView exports.
//
// Import, in three steps the person can watch in the preview:
//   1. parseCsv    — text → rows of cells (RFC 4180: quotes, "" inside quotes,
//                    line breaks inside quotes; comma, semicolon or tab, guessed
//                    from the first line; a UTF-8 byte-order mark is dropped);
//   2. guessType   — each column's values → the property type that fits them
//                    all (number, checkbox, date, url, email, select,
//                    multi-select), else text. Only a guess: the preview lets
//                    the person change it;
//   3. buildImport — the plan → row patches (the same patches the UI makes when
//                    you type), plus new properties and new select options.
//                    Rows are written with `source: "import"` (spec §2).
//
// Export: `databaseCsv` writes the rows a view shows, in its order, with its
// columns, as people read them (option names, "Yes"/"No", dates as days).

import { generateKeyBetween, newId, localDateTime } from "@calm/notes-editor";
import type { DatabaseData, JsonObject, Page, Property, PropertyType, SelectOption, ViewConfig } from "./types";
import { configWithOptions, options } from "./filters";
import { display, visibleProperties, type ViewContext } from "./views";

// ---------------------------------------------------------------------------
// Parsing and writing CSV text
// ---------------------------------------------------------------------------

/** The separator a file uses: whichever of , ; tab appears most in its first line (outside quotes). */
export function detectDelimiter(text: string): string {
  const counts: Record<string, number> = { ",": 0, ";": 0, "\t": 0 };
  let quoted = false;
  for (const ch of text) {
    if (ch === '"') quoted = !quoted;
    else if (!quoted && (ch === "\n" || ch === "\r")) break;
    else if (!quoted && ch in counts) counts[ch]++;
  }
  const [best, n] = Object.entries(counts).sort((a, b) => b[1] - a[1])[0];
  return n > 0 ? best : ",";
}

export function parseCsv(input: string, delimiter = detectDelimiter(input)): string[][] {
  const text = input.replace(/^﻿/, "");
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = "";
  let quoted = false;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (quoted) {
      if (ch === '"' && text[i + 1] === '"') {
        cell += '"';
        i++;
      } else if (ch === '"') quoted = false;
      else cell += ch;
    } else if (ch === '"' && cell === "") quoted = true;
    else if (ch === delimiter) {
      row.push(cell);
      cell = "";
    } else if (ch === "\n" || ch === "\r") {
      if (ch === "\r" && text[i + 1] === "\n") i++;
      row.push(cell);
      rows.push(row);
      row = [];
      cell = "";
    } else cell += ch;
  }
  if (cell !== "" || row.length) {
    row.push(cell);
    rows.push(row);
  }
  // Blank lines carry nothing.
  return rows.filter((r) => r.some((c) => c.trim() !== ""));
}

function quote(cell: string): string {
  return /[",\n\r]/.test(cell) || /^\s|\s$/.test(cell) ? `"${cell.replace(/"/g, '""')}"` : cell;
}

/**
 * Rows of cells → CSV text. Lines end in CRLF (RFC 4180) and the text starts
 * with a byte-order mark, because without one Excel on the Mac reads UTF-8 as
 * an old Mac encoding and "café" turns into "cafÃ©".
 */
export function toCsv(rows: string[][]): string {
  return "﻿" + rows.map((r) => r.map(quote).join(",")).join("\r\n") + "\r\n";
}

// ---------------------------------------------------------------------------
// Guessing column types
// ---------------------------------------------------------------------------

const NUMBER_RE = /^-?[$€£]?\s?(\d{1,3}(,\d{3})+|\d+)(\.\d+)?\s?%?$/;
const CHECK_TRUE = ["true", "yes", "y", "x", "✓", "✔", "checked", "done"];
const CHECK_FALSE = ["false", "no", "n", "", "unchecked"];
const URL_RE = /^https?:\/\/\S+$/i;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const MONTHS = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"];

/**
 * A date written the ways exports write them, as "YYYY-MM-DD" (or with
 * "THH:MM"). Slashed dates are read day-first (14/12/2026), as in Australia;
 * a first number over 12 can only be a day anyway. Null if it isn't a date.
 */
export function parseDate(raw: string): string | null {
  const s = raw.trim();
  let m = /^(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T](\d{1,2}):(\d{2}))?/.exec(s);
  const pad = (n: string | number) => String(n).padStart(2, "0");
  const ok = (y: number, mo: number, d: number) => mo >= 1 && mo <= 12 && d >= 1 && d <= new Date(Date.UTC(y, mo, 0)).getUTCDate();
  const out = (y: number, mo: number, d: number, h?: string, mi?: string) =>
    ok(y, mo, d) ? `${y}-${pad(mo)}-${pad(d)}${h !== undefined && mi !== undefined ? `T${pad(h)}:${mi}` : ""}` : null;
  if (m) return out(+m[1], +m[2], +m[3], m[4], m[5]);
  m = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(s);
  if (m) return out(+m[3], +m[2], +m[1]);
  // "14 Dec 2026", "December 14, 2026" (Notion's export), "Dec 14 2026"
  m = /^(\d{1,2})\s+([A-Za-z]{3,})\.?,?\s+(\d{4})$/.exec(s);
  if (m && MONTHS.includes(m[2].slice(0, 3).toLowerCase())) return out(+m[3], MONTHS.indexOf(m[2].slice(0, 3).toLowerCase()) + 1, +m[1]);
  m = /^([A-Za-z]{3,})\.?\s+(\d{1,2}),?\s+(\d{4})(?:\s+(\d{1,2}):(\d{2})\s*([AaPp][Mm])?)?$/.exec(s);
  if (m && MONTHS.includes(m[1].slice(0, 3).toLowerCase())) {
    let hour = m[4];
    if (hour !== undefined && m[6]) hour = String((+hour % 12) + (m[6].toLowerCase() === "pm" ? 12 : 0));
    return out(+m[3], MONTHS.indexOf(m[1].slice(0, 3).toLowerCase()) + 1, +m[2], hour, m[5]);
  }
  return null;
}

/** "a → b" (Notion) or "a - b" date ranges as [start, end]. */
function parseDateRange(raw: string): [string, string | null] | null {
  const parts = raw.split(/\s+(?:→|->|–|to)\s+/);
  const start = parseDate(parts[0]);
  if (!start) return null;
  const end = parts[1] ? parseDate(parts[1]) : null;
  return [start, end];
}

function splitList(raw: string): string[] {
  return raw.split(/\s*[,;]\s*/).map((s) => s.trim()).filter(Boolean);
}

/** The property type whose values all of `values` can be. */
export function guessType(values: string[]): PropertyType {
  const vals = values.map((v) => v.trim()).filter((v) => v !== "");
  if (!vals.length) return "text";
  const lower = vals.map((v) => v.toLowerCase());
  if (vals.every((v) => NUMBER_RE.test(v))) return "number";
  if (lower.every((v) => CHECK_TRUE.includes(v) || CHECK_FALSE.includes(v)) && lower.some((v) => CHECK_TRUE.includes(v))) return "checkbox";
  if (vals.every((v) => parseDateRange(v))) return "date";
  if (vals.every((v) => URL_RE.test(v))) return "url";
  if (vals.every((v) => EMAIL_RE.test(v))) return "email";
  // Lists of a few distinct short parts → a multi-select (checked first: "a, b"
  // cells would otherwise look like a handful of distinct select values).
  if (vals.some((v) => /[,;]/.test(v))) {
    const parts = vals.flatMap(splitList);
    const partsDistinct = new Set(parts.map((p) => p.toLowerCase())).size;
    if (parts.every((p) => p.length <= 30) && partsDistinct <= Math.max(3, Math.min(20, parts.length / 2))) return "multi_select";
  }
  // Few distinct short values → a select.
  const short = vals.every((v) => v.length <= 40);
  const distinct = new Set(lower).size;
  if (short && vals.length >= 2 && distinct <= Math.max(2, Math.min(12, Math.floor(vals.length / 2)))) return "select";
  return "text";
}

// ---------------------------------------------------------------------------
// The plan and the patches
// ---------------------------------------------------------------------------

export const IMPORT_TYPES: PropertyType[] = ["title", "text", "number", "select", "multi_select", "date", "checkbox", "url", "email", "phone"];

export interface ColumnPlan {
  header: string;
  /** "title" for the row title; else the property type to read the cells as. */
  type: PropertyType;
  /** false = leave this column out. */
  include: boolean;
  /** An existing property to fill (matched by name), or null to make a new one. */
  propertyId: string | null;
}

/**
 * A first plan for a table: the title is the column called Name/Title (else
 * the first), columns whose name matches an existing property fill it (read
 * as its type), the rest become new properties of the guessed type.
 */
export function planImport(table: string[][], existing: Property[] = []): ColumnPlan[] {
  const [header = [], ...body] = table;
  const titleIdx = Math.max(0, header.findIndex((h) => /^(name|title)$/i.test(h.trim())));
  return header.map((h, i) => {
    const name = h.trim() || `Column ${i + 1}`;
    if (i === titleIdx) return { header: name, type: "title", include: true, propertyId: existing.find((p) => p.type === "title")?.id ?? null };
    const match = existing.find((p) => p.type !== "title" && p.name.toLowerCase() === name.toLowerCase());
    if (match) return { header: name, type: IMPORT_TYPES.includes(match.type) || match.type === "status" ? match.type : "text", include: IMPORT_TYPES.includes(match.type) || match.type === "status", propertyId: match.id };
    return { header: name, type: guessType(body.map((r) => r[i] ?? "")), include: true, propertyId: null };
  });
}

/** One cell as the value a property of `type` stores (spec §4); `opt(name)` gives an option id. */
export function cellValue(type: PropertyType, raw: string, opt: (name: string) => string): unknown {
  const s = raw.trim();
  if (s === "") return type === "checkbox" ? false : type === "multi_select" ? [] : null;
  switch (type) {
    case "number": {
      const n = Number(s.replace(/[$€£,\s%]/g, ""));
      if (!Number.isFinite(n)) return null;
      return s.endsWith("%") ? n / 100 : n;
    }
    case "checkbox":
      return CHECK_TRUE.includes(s.toLowerCase());
    case "date": {
      const r = parseDateRange(s);
      return r ? { start: r[0], end: r[1], tz: null } : null;
    }
    case "select":
    case "status":
      return opt(s);
    case "multi_select":
      return splitList(s).map(opt);
    case "text":
      return [{ t: raw, m: {} }]; // rich text (spec §6)
    default:
      return s; // url, email, phone: plain strings
  }
}

const COLOURS = ["grey", "brown", "orange", "yellow", "green", "blue", "purple", "red"];

/** A row patch for any table (the editor's RowPatch only names pages and blocks). */
export interface TablePatch {
  table: "pages" | "properties";
  row_id: string;
  op: "upsert";
  fields: JsonObject;
}

export interface ImportResult {
  patches: TablePatch[];
  rows: number;
  newProperties: number;
}

/**
 * The patches that import `table` (header row first) into a database with
 * `properties`. New properties are added after the last one; new select
 * options are added to their property's config.
 */
export function buildImport(table: string[][], plan: ColumnPlan[], databaseId: string, properties: Property[], makeId: () => string = newId): ImportResult {
  const patches: TablePatch[] = [];
  let last = [...properties].sort((a, b) => (a.position < b.position ? -1 : 1)).at(-1)?.position ?? null;
  // Per column: the property it fills and its option list (which may grow).
  const cols = plan.map((c) => {
    if (!c.include || c.type === "title") return null;
    const existing = c.propertyId ? properties.find((p) => p.id === c.propertyId) : undefined;
    const prop: { id: string; type: PropertyType; config: JsonObject; isNew: boolean; name: string } = existing
      ? { id: existing.id, type: existing.type, config: { ...existing.config }, isNew: false, name: existing.name }
      : { id: makeId(), type: c.type, config: c.type === "number" ? { format: "plain" } : ["select", "multi_select"].includes(c.type) ? { options: [] } : {}, isNew: true, name: c.header };
    return { prop, options: [...options(prop as unknown as Property)], changed: false };
  });
  const titleCol = plan.findIndex((c) => c.include && c.type === "title");

  const [, ...body] = table;
  for (const cells of body) {
    const fields: JsonObject = { title: titleCol >= 0 ? (cells[titleCol] ?? "").trim() : "", database_id: databaseId, source: "import" };
    plan.forEach((c, i) => {
      const col = cols[i];
      if (!col) return;
      const opt = (name: string) => {
        let o = col.options.find((x) => x.name.toLowerCase() === name.toLowerCase());
        if (!o) {
          o = { id: makeId(), name, colour: COLOURS[col.options.length % COLOURS.length], glyph: "○" } satisfies SelectOption;
          col.options.push(o);
          col.changed = true;
        }
        return o.id;
      };
      fields[`prop:${col.prop.id}`] = cellValue(col.prop.type, cells[i] ?? "", opt);
    });
    patches.push({ table: "pages", row_id: makeId(), op: "upsert", fields });
  }

  // Properties first (so a device that receives the rows already knows the columns).
  const propPatches: TablePatch[] = [];
  let newProperties = 0;
  for (const col of cols) {
    if (!col) continue;
    const config = col.changed || col.prop.isNew
      ? (["select", "multi_select", "status"].includes(col.prop.type) ? configWithOptions(col.prop, col.options) : { ...col.prop.config })
      : null;
    if (col.prop.isNew) {
      last = generateKeyBetween(last, null);
      propPatches.push({ table: "properties", row_id: col.prop.id, op: "upsert", fields: { database_id: databaseId, name: col.prop.name, type: col.prop.type, config, position: last } });
      newProperties++;
    } else if (config) {
      propPatches.push({ table: "properties", row_id: col.prop.id, op: "upsert", fields: { config } });
    }
  }
  return { patches: [...propPatches, ...patches], rows: patches.length, newProperties };
}

// ---------------------------------------------------------------------------
// Export
// ---------------------------------------------------------------------------

/** One value as CSV text: how people read it, not internal ids. */
export function cellText(prop: Property, row: Page, all: Property[], ctx: ViewContext): string {
  if (prop.type === "created_time" || prop.type === "last_edited_time") {
    return localDateTime(prop.type === "created_time" ? row.created_at : row.updated_at).replace("T", " ");
  }
  if (prop.type === "date") {
    const d = row.props?.[prop.id] as { start?: string; end?: string | null } | null;
    return d?.start ? (d.end ? `${d.start} → ${d.end}` : d.start).replaceAll("T", " ") : "";
  }
  if (prop.type === "number") {
    const v = row.props?.[prop.id];
    return typeof v === "number" ? String(v) : "";
  }
  const d = display(prop, row, all, ctx);
  switch (d.kind) {
    case "chips":
      return d.chips.map((c) => c.text).join(", ");
    case "check":
      return d.checked ? "Yes" : "No";
    case "link":
      return d.href;
    default:
      return d.text === "—" && prop.type === "formula" ? "" : d.text;
  }
}

/** The rows of a view as CSV: its visible columns (title first), in its order. */
export function databaseCsv(db: Pick<DatabaseData, "properties">, config: ViewConfig, rows: Page[], ctx: ViewContext): string {
  const cols = visibleProperties(db.properties, config);
  return toCsv([cols.map((p) => p.name), ...rows.map((r) => cols.map((p) => cellText(p, r, db.properties, ctx)))]);
}
