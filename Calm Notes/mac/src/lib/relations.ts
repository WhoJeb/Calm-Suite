// Relations, their computed reverse columns, and rollups (spec §4, issue #31).
//
// A relation is stored on ONE side only: a Tasks row's "Project" value is a
// list of Projects row ids, and nothing is written on the Projects rows. The
// other side — "which tasks point at this project?" — is computed when it is
// shown. That keeps sync simple (one field, one owner, no two rows to keep in
// step) at the cost of a little work here.
//
// A rollup reads THROUGH a relation: "sum of Effort over this project's
// tasks". Its config names the relation property and the target property
// (spec §4). We accept either a relation of this database or one that points
// at it from elsewhere (its reverse side) — that's how a Projects database
// sums its tasks without storing anything (spec decision, Phase 3).
//
// Everything here is pure (unit-tested in relations.test.ts); `loadRelated`
// at the bottom is the one function that fetches.

import { DateValue, RowValues, formatFormulaResult, formulaToText, toResult, type FormulaValue, type PropertyDef } from "@calm/notes-editor";
import * as api from "./api";
import type { DatabaseData, IncomingRelation, Page, Property } from "./types";

/** What a database view needs to know about OTHER databases. */
export interface Related {
  /** Relation properties elsewhere that point at this database, with their rows. */
  incoming: IncomingRelation[];
  /** Other databases by id: our relations' targets and the incoming relations' sources. */
  dbs: Record<string, Pick<DatabaseData, "page" | "properties" | "rows">>;
}

export const EMPTY_RELATED: Related = { incoming: [], dbs: {} };

/** The id a reverse column gets: "rev:" + the relation property's id. */
export const REVERSE_PREFIX = "rev:";

export function isReverse(p: Pick<Property, "id">): boolean {
  return p.id.startsWith(REVERSE_PREFIX);
}

/**
 * The computed reverse columns of a database: one per relation pointing at it.
 * They are ordinary-looking (read-only) relation properties, so tables, cards
 * and filters show them like any other; their name is the relation's
 * `reverse_name`, or "<Source database> (<relation name>)" when it has none.
 */
export function reverseProperties(incoming: IncomingRelation[], databaseId: string): Property[] {
  return incoming.map((x) => {
      const reverseName = (x.property.config as { reverse_name?: string | null }).reverse_name;
      return {
        ...x.property,
        id: REVERSE_PREFIX + x.property.id,
        database_id: databaseId,
        name: reverseName?.trim() || `${x.database.title || "Untitled"} (${x.property.name})`,
        type: "relation",
        config: { database_id: x.database.id, reverse_of: x.property.id },
        position: "~" + x.property.position, // after every real property ("~" sorts after base-62 digits)
      } satisfies Property;
    });
}

/** The ids a reverse column holds for `row`: rows of the source database whose relation lists it. */
export function reverseIds(row: Pick<Page, "id">, reverseOf: string, incoming: IncomingRelation[]): string[] {
  const rel = incoming.find((x) => x.property.id === reverseOf);
  if (!rel) return [];
  return rel.rows.filter((r) => {
    const v = r.props?.[reverseOf];
    return Array.isArray(v) && v.includes(row.id);
  }).map((r) => r.id);
}

/** Rows plus their reverse-column values, so the query engine can filter on them like stored values. */
export function withReverseValues(rows: Page[], incoming: IncomingRelation[]): Page[] {
  if (!incoming.length) return rows;
  return rows.map((r) => {
    const extra: Record<string, unknown> = {};
    for (const x of incoming) extra[REVERSE_PREFIX + x.property.id] = reverseIds(r, x.property.id, incoming);
    return { ...r, props: { ...(r.props ?? {}), ...extra } };
  });
}

function defs(props: Pick<Property, "id" | "name" | "type" | "config">[]): PropertyDef[] {
  return props.map((p) => ({ id: p.id, name: p.name, type: p.type, config: p.config }));
}

/**
 * The rows a relation (own, or incoming = its reverse side) links `row` to,
 * and the database they live in.
 */
export function linkedRows(row: Page, relationId: string, ownProps: Property[], related: Related): { rows: Page[]; db: Related["dbs"][string] | null } {
  const own = ownProps.find((p) => p.id === relationId && p.type === "relation" && !isReverse(p));
  if (own) {
    const db = related.dbs[String(own.config.database_id ?? "")] ?? null;
    const ids = Array.isArray(row.props?.[own.id]) ? (row.props![own.id] as string[]) : [];
    const rows = ids.map((id) => db?.rows.find((r) => r.id === id)).filter((r): r is Page => !!r);
    return { rows, db };
  }
  const reverseOf = relationId.startsWith(REVERSE_PREFIX) ? relationId.slice(REVERSE_PREFIX.length) : relationId;
  const inc = related.incoming.find((x) => x.property.id === reverseOf);
  if (!inc) return { rows: [], db: null };
  const db = related.dbs[inc.database.id] ?? { page: inc.database, properties: [], rows: inc.rows };
  return { rows: inc.rows.filter((r) => Array.isArray(r.props?.[reverseOf]) && (r.props![reverseOf] as string[]).includes(row.id)), db };
}

export const ROLLUP_FUNCTIONS = [
  "count", "count_values", "sum", "average", "min", "max", "earliest", "latest", "percent_checked", "show_original",
] as const;
export type RollupFunction = (typeof ROLLUP_FUNCTIONS)[number];

export const ROLLUP_LABELS: Record<RollupFunction, string> = {
  count: "count rows", count_values: "count values", sum: "sum", average: "average", min: "min", max: "max",
  earliest: "earliest date", latest: "latest date", percent_checked: "% checked", show_original: "show values",
};

function empty(v: FormulaValue): boolean {
  return v === null || v === "" || (typeof v === "number" && Number.isNaN(v));
}

/** Aggregate the target values of the linked rows (spec §4 rollup functions). */
export function aggregate(fn: string, values: FormulaValue[], rowCount: number): FormulaValue {
  const nums = values.filter((v): v is number => typeof v === "number");
  const dates = values.filter((v): v is DateValue => v instanceof DateValue);
  switch (fn) {
    case "count":
      return rowCount;
    case "count_values":
      return values.filter((v) => !empty(v) && v !== false).length;
    case "sum":
      return nums.reduce((a, b) => a + b, 0);
    case "average":
      return nums.length ? nums.reduce((a, b) => a + b, 0) / nums.length : null;
    case "min":
      return nums.length ? Math.min(...nums) : null;
    case "max":
      return nums.length ? Math.max(...nums) : null;
    case "earliest":
    case "latest": {
      if (!dates.length) return null;
      const sorted = [...dates].sort((a, b) => a.toMinutes() - b.toMinutes());
      return fn === "earliest" ? sorted[0] : sorted[sorted.length - 1];
    }
    case "percent_checked":
      return rowCount ? values.filter((v) => v === true).length / rowCount : null;
    case "show_original":
      return values.filter((v) => !empty(v)).map((v) => formulaToText(v)).join(", ") || null;
  }
  return null;
}

export interface RollupContext {
  today: string;
  titleOf?: (id: string) => string;
}

/** A rollup's value for one row (what formulas and filters see). */
export function rollupValue(row: Page, rollup: Pick<Property, "config">, ownProps: Property[], related: Related, ctx: RollupContext): FormulaValue {
  const cfg = rollup.config as { relation_property_id?: string; target_property_id?: string; function?: string };
  if (!cfg.relation_property_id) return null;
  const { rows, db } = linkedRows(row, cfg.relation_property_id, ownProps, related);
  const fn = cfg.function ?? "count";
  if (fn === "count") return rows.length;
  const target = cfg.target_property_id === "title"
    ? { id: "title", name: "Name", type: "title" as const, config: {} }
    : db?.properties.find((p) => p.id === cfg.target_property_id);
  if (!target || !db) return null;
  const all = defs(db.properties);
  const values = rows.map((r) => {
    if (target.type === "title") return r.title || null;
    // A rollup of a rollup would need yet another database: not followed (shown as empty).
    return new RowValues(all, { id: r.id, title: r.title, created_at: r.created_at, updated_at: r.updated_at, props: r.props ?? {} }, { today: ctx.today, titleOf: ctx.titleOf })
      .formulaValue(all.find((p) => p.id === target.id)!);
  });
  return aggregate(fn, values, rows.length);
}

/** A rollup value as cell text ("50%" for % checked, "—" for an error/empty). */
export function rollupText(value: FormulaValue, fn: string | undefined): string {
  if (fn === "percent_checked" && typeof value === "number") return `${Math.round(value * 100)}%`;
  if (typeof value === "number" && !Number.isInteger(value)) return String(Math.round(value * 100) / 100);
  return value === null ? "" : formatFormulaResult(toResult(value));
}

/**
 * Fetch what a database's relations and rollups need: who points at it, and
 * the other databases involved (each once).
 */
export async function loadRelated(db: Pick<DatabaseData, "page" | "properties">): Promise<Related> {
  const incoming = await api.relationsTo(db.page.id).catch(() => [] as IncomingRelation[]);
  const ids = new Set<string>();
  for (const p of db.properties) if (p.type === "relation" && p.config.database_id) ids.add(String(p.config.database_id));
  for (const x of incoming) ids.add(x.database.id);
  ids.delete(db.page.id); // ourselves: the caller adds its own copy (`withSelf`)
  const dbs: Related["dbs"] = {};
  await Promise.all([...ids].map(async (id) => {
    try {
      dbs[id] = await api.getDatabase(id);
    } catch {
      /* a database in the Trash: its relations show as empty */
    }
  }));
  return { incoming, dbs };
}

/** Add the database itself to `related` (a relation may point at its own database). */
export function withSelf(related: Related, db: Pick<DatabaseData, "page" | "properties" | "rows">): Related {
  return { ...related, dbs: { ...related.dbs, [db.page.id]: db } };
}
