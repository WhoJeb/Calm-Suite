// positions.json: the same fractional keys as the server and the other clients.
import { describe, expect, it } from "vitest";
import { generateKeyBetween, sortByPosition } from "../src/positions";
import { loadVectors } from "./vectors";

const v = loadVectors("positions.json");

describe("positions.json between", () => {
  for (const c of v.between) {
    it(c.name, () => {
      if (c.error) expect(() => generateKeyBetween(c.a, c.b)).toThrow();
      else expect(generateKeyBetween(c.a, c.b)).toBe(c.expected);
    });
  }
});

describe("positions.json chains", () => {
  for (const c of v.chains) {
    it(c.name, () => {
      const out: string[] = [];
      let prev: string | null = null;
      for (let i = 0; i < c.expected.length; i++) {
        let key: string;
        if (c.move === "append") key = generateKeyBetween(i === 0 ? c.start_a : prev, null);
        else if (c.move === "prepend") key = generateKeyBetween(null, i === 0 ? c.start_b : prev);
        else if (c.move === "insert_after_a") key = generateKeyBetween(c.start_a, i === 0 ? c.start_b : prev);
        else key = generateKeyBetween(i === 0 ? c.start_a : prev, c.start_b);
        out.push(key);
        prev = key;
      }
      expect(out).toEqual(c.expected);
    });
  }
});

describe("positions.json sort", () => {
  for (const c of v.sort) {
    it(c.name, () => {
      expect(sortByPosition(c.items).map((x: any) => x.id)).toEqual(c.expected);
    });
  }
});
