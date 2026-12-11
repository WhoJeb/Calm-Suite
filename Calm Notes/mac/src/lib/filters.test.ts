import { describe, expect, it } from "vitest";
import { addCondition, conditionAt, configWithOptions, countConditions, newCondition, opsFor, parseSentence, removeCondition, sentence, sentenceText, setCondition, toggleJunction, topGroup } from "./filters";
import type { FilterNode, Property } from "./types";

const meta = { version: 1, created_at: "", updated_at: "", deleted_at: null, database_id: "db", position: "a0" };
const status: Property = { ...meta, id: "st", name: "Status", type: "status", config: { options: [{ id: "o-done", name: "Done" }, { id: "o-todo", name: "Todo" }] } };
const due: Property = { ...meta, id: "due", name: "Due", type: "date", config: {} };
const effort: Property = { ...meta, id: "ef", name: "Effort", type: "number", config: {} };
const project: Property = { ...meta, id: "pr", name: "Project", type: "select", config: { options: [{ id: "o-cn", name: "Calm Notes" }] } };
const props = [status, due, effort, project];

const filter: FilterNode = { and: [
  { property: "st", op: "is_not", value: "o-done" },
  { property: "due", op: "before", value: { relative: "next_week" } },
  { or: [{ property: "pr", op: "is", value: "o-cn" }, { property: "ef", op: "<=", value: 2 }] },
] };

const text = (f: FilterNode | null) => sentence(f, props).filter((t) => t.kind !== "remove").map((t) => ("text" in t ? t.text : t.kind === "open" ? "(" : ")")).join(" ");

describe("sentence", () => {
  it("reads like the mockup", () => {
    expect(text(filter)).toBe("where Status is not Done and Due is before next week and ( Project is Calm Notes or Effort ≤ 2 )");
  });
  it("is empty for no filter", () => {
    expect(sentence(null, props)).toEqual([]);
    expect(sentence({ and: [] }, props)).toEqual([]);
  });
  it("names deleted options and properties honestly", () => {
    expect(text({ property: "st", op: "is", value: "gone" })).toBe("where Status is (deleted option)");
    expect(text({ property: "zz", op: "is_empty" })).toBe("where (deleted property) is empty");
  });
});

describe("editing", () => {
  it("sets, finds and removes conditions at paths", () => {
    const f = setCondition(filter, [2, 1], { property: "ef", op: ">", value: 3 });
    expect(conditionAt(f, [2, 1])).toEqual({ property: "ef", op: ">", value: 3 });
    const g = removeCondition(f, [2, 0]);
    expect(conditionAt(g, [2])).toEqual({ property: "ef", op: ">", value: 3 }); // a one-item group collapses
    expect(countConditions(removeCondition(g, [0]))).toBe(2);
  });
  it("adds at the top or into a group", () => {
    expect(countConditions(addCondition(null, newCondition(status)))).toBe(1);
    const f = addCondition(filter, newCondition(effort), 2);
    expect(topGroup(f).items[2]).toMatchObject({ or: [{}, {}, { property: "ef", op: "=" }] });
  });
  it("flips and/or", () => {
    expect(toggleJunction(filter, [])).toHaveProperty("or");
    expect(topGroup(toggleJunction(filter, [2])).items[2]).toHaveProperty("and");
  });
  it("lists ops per type", () => {
    expect(opsFor("status")).toContain("in_group");
    expect(opsFor("checkbox")).toEqual(["is"]);
    expect(newCondition({ id: "title", type: "title" })).toEqual({ property: "title", op: "is", value: undefined });
  });
});

describe("edit as text", () => {
  const sorts = [{ property: "due", direction: "asc" as const }, { property: "ef", direction: "desc" as const }];
  it("writes the sentence as text and reads it back unchanged", () => {
    const line = sentenceText({ filter, sorts }, props);
    expect(line).toBe("where Status is not Done and Due is before next week and (Project is Calm Notes or Effort ≤ 2) sort Due ↑, Effort ↓");
    const back = parseSentence(line, props);
    expect(back).toEqual({ ok: true, filter, sorts });
  });
  it("reads typed variations", () => {
    const r = parseSentence("status is todo AND effort >= 3 and due is on or before 2026-12-31 sort effort desc", props);
    expect(r).toEqual({ ok: true, filter: { and: [
      { property: "st", op: "is", value: "o-todo" },
      { property: "ef", op: ">=", value: 3 },
      { property: "due", op: "on_or_before", value: "2026-12-31" },
    ] }, sorts: [{ property: "ef", direction: "desc" }] });
    expect(parseSentence("", props)).toEqual({ ok: true, filter: { and: [] }, sorts: [] });
    expect(parseSentence("sort Due", props)).toEqual({ ok: true, filter: { and: [] }, sorts: [{ property: "due", direction: "asc" }] });
    expect(parseSentence("Due is empty or Effort = 1", props)).toEqual({ ok: true, filter: { or: [{ property: "due", op: "is_empty" }, { property: "ef", op: "=", value: 1 }] }, sorts: [] });
  });
  it("says what's wrong", () => {
    const err = (t: string) => { const r = parseSentence(t, props); return r.ok ? null : r.error; };
    expect(err("Colour is red")).toMatch(/doesn't start with a property/);
    expect(err("Status is Blocked")).toMatch(/no option/);
    expect(err("Status is Done and Effort = 1 or Due is empty")).toMatch(/brackets/);
    expect(err("(Status is Done")).toMatch(/not closed/);
    expect(err("Effort > lots")).toMatch(/not a number/);
    expect(err("Due is soon")).toMatch(/YYYY-MM-DD/);
    expect(err("Effort is huge")).toMatch(/after Effort/);
  });
});

describe("configWithOptions (Status groups)", () => {
  it("puts a new Status option into the to-do group and keeps existing groups", () => {
    const prop = { type: "status", config: { options: [{ id: "a", name: "Todo" }, { id: "b", name: "Done" }], groups: { todo: ["a"], doing: [], done: ["b"] } } };
    const config = configWithOptions(prop, [...(prop.config.options as never[]), { id: "c", name: "Blocked" }]);
    expect(config.groups).toEqual({ todo: ["a", "c"], doing: [], done: ["b"] });
  });
  it("drops removed options from groups and fills missing groups", () => {
    const config = configWithOptions({ type: "status", config: { groups: { done: ["gone"] } } }, [{ id: "x", name: "New" }]);
    expect(config.groups).toEqual({ todo: ["x"], doing: [], done: [] });
  });
  it("leaves select properties without groups", () => {
    expect(configWithOptions({ type: "select", config: {} }, [{ id: "x", name: "A" }])).toEqual({ options: [{ id: "x", name: "A" }] });
  });
});
