// formula.json: every case, same results as the server.
import { describe, expect, it } from "vitest";
import { checkFormula, evaluateFormula } from "../src/formula";
import { loadVectors } from "./vectors";

const v = loadVectors("formula.json");

describe("formula.json", () => {
  for (const c of v.cases) {
    it(c.name, () => {
      const result = evaluateFormula(c.expression, { props: v.props, now: v.now, today: v.today });
      expect(result).toEqual(c.result);
    });
  }
});

describe("checkFormula (the formula editor's preview)", () => {
  const ctx = { props: { Effort: 3 }, today: "2026-12-11", now: "2026-12-11T09:00" };
  it("gives the value or a readable reason", () => {
    expect(checkFormula('prop("Effort") * 2', ctx)).toEqual({ value: 6, error: null });
    expect(checkFormula('prop("Due")', ctx).error).toBe('unknown property "Due"');
    expect(checkFormula("1 +", ctx).error).toMatch(/./);
    expect(checkFormula("nope(1)", ctx).error).toBe("unknown function nope");
    expect(checkFormula("1 / 0", ctx).error).toMatch(/division/);
  });
});
