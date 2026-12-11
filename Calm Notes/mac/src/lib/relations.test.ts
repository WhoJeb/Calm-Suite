import { describe, expect, it } from "vitest";
import { aggregate, linkedRows, reverseIds, reverseProperties, rollupText, rollupValue, withReverseValues, type Related } from "./relations";
import { display, effectiveDb, viewRows } from "./views";
import type { IncomingRelation, Page, Property } from "./types";

const meta = { version: 1, created_at: "2026-12-01T10:00:00Z", updated_at: "2026-12-11T10:00:00Z", deleted_at: null };
const prop = (id: string, db: string, name: string, type: Property["type"], config = {}): Property => ({ ...meta, id, name, type, config, database_id: db, position: "a1" });
const page = (id: string, db: string, title: string, props: Record<string, unknown> = {}): Page => ({ ...meta, id, title, icon: null, cover: null, cover_position: 50, database_id: db, is_database: false, is_template: false, template_of: null, journal_date: null, full_width: false, source: "mac", ada_unreviewed: false, props });

// Tasks (rel → Projects, effort, done, due); Projects (rollups over the reverse side).
const rel = prop("rel", "tasks", "Project", "relation", { database_id: "projects", reverse_name: "Tasks" });
const effort = prop("ef", "tasks", "Effort", "number");
const done = prop("dn", "tasks", "Done", "checkbox");
const due = prop("du", "tasks", "Due", "date");
const tasks = [
  page("t1", "tasks", "Ship", { rel: ["p1"], ef: 3, dn: true, du: { start: "2026-12-20" } }),
  page("t2", "tasks", "Test", { rel: ["p1", "p2"], ef: 2, dn: false, du: { start: "2026-12-14" } }),
  page("t3", "tasks", "Rest", { rel: [], ef: 5 }),
];
const projects = [page("p1", "projects", "Calm"), page("p2", "projects", "Garden"), page("p3", "projects", "Empty")];
const projectProps = [prop("pt", "projects", "Name", "title")];
const incoming: IncomingRelation[] = [{ property: rel, database: { ...page("tasks", "", "Tasks"), database_id: null, is_database: true }, rows: tasks }];
const related: Related = {
  incoming,
  dbs: {
    tasks: { page: incoming[0].database, properties: [prop("tt", "tasks", "Name", "title"), rel, effort, done, due], rows: tasks },
    projects: { page: page("projects", "", "Projects"), properties: projectProps, rows: projects },
  },
};
const ctx = { today: "2026-12-11" };

describe("reverse columns", () => {
  it("are computed from the other side's relation", () => {
    const [rev] = reverseProperties(incoming, "projects");
    expect(rev).toMatchObject({ id: "rev:rel", name: "Tasks", type: "relation", config: { database_id: "tasks", reverse_of: "rel" } });
    expect(reverseIds(projects[0], "rel", incoming)).toEqual(["t1", "t2"]);
    expect(withReverseValues(projects, incoming)[1].props).toEqual({ "rev:rel": ["t2"] });
  });
  it("filter and display like a stored relation", () => {
    const db = effectiveDb({ page: page("projects", "", "Projects"), properties: projectProps, rows: projects }, related);
    const titleOf = (id: string) => tasks.find((t) => t.id === id)?.title ?? "?";
    const shown = viewRows(db, { filter: { property: "rev:rel", op: "is_not_empty" } }, { ...ctx, titleOf, related });
    expect(shown.map((r) => r.id)).toEqual(["p1", "p2"]);
    const rev = db.properties.find((p) => p.id === "rev:rel")!;
    expect(display(rev, shown[0], db.properties, { ...ctx, titleOf })).toEqual({ kind: "text", text: "Ship, Test" });
  });
});

describe("rollups", () => {
  const roll = (fn: string, target = "ef", via = "rev:rel") => rollupValue(projects[0], { config: { relation_property_id: via, target_property_id: target, function: fn } }, [...projectProps, ...reverseProperties(incoming, "projects")], related, ctx);
  it("read through the reverse side of a relation", () => {
    expect(roll("count")).toBe(2);
    expect(roll("sum")).toBe(5);
    expect(roll("average")).toBe(2.5);
    expect(roll("max")).toBe(3);
    expect(rollupText(roll("percent_checked", "dn"), "percent_checked")).toBe("50%");
    expect(rollupText(roll("earliest", "du"), "earliest")).toBe("2026-12-14");
    expect(roll("show_original", "title")).toBe("Ship, Test");
  });
  it("read through this database's own relation", () => {
    const v = rollupValue(tasks[1], { config: { relation_property_id: "rel", target_property_id: "title", function: "show_original" } }, related.dbs.tasks.properties as Property[], related, ctx);
    expect(v).toBe("Calm, Garden");
    expect(linkedRows(tasks[2], "rel", related.dbs.tasks.properties as Property[], related).rows).toEqual([]);
  });
  it("aggregate handles empties", () => {
    expect(aggregate("sum", [], 0)).toBe(0);
    expect(aggregate("average", [null], 1)).toBeNull();
    expect(aggregate("count_values", [1, null, "", "x"], 4)).toBe(2);
  });
  it("show in cells and sort/filter like numbers", () => {
    const pr = [...projectProps, prop("eff", "projects", "Effort", "rollup", { relation_property_id: "rev:rel", target_property_id: "ef", function: "sum" })];
    const db = effectiveDb({ page: page("projects", "", "Projects"), properties: pr, rows: projects }, related);
    const c = { ...ctx, related };
    expect(display(pr[1], projects[0], db.properties, c)).toEqual({ kind: "text", text: "5", mono: true, right: true });
    expect(viewRows(db, { filter: { property: "eff", op: ">", value: 2 }, sorts: [] }, c).map((r) => r.id)).toEqual(["p1"]);
  });
});
