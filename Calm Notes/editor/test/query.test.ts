// query.json: every case, same rows in the same order as the server.
import { describe, expect, it } from "vitest";
import { queryRowIds } from "../src/query";
import { loadVectors } from "./vectors";

const v = loadVectors("query.json");

describe("query.json", () => {
  for (const c of v.cases) {
    it(c.name, () => {
      const ids = queryRowIds(v.database.rows, v.database.properties, { filter: c.filter, sorts: c.sorts }, {
        today: v.today,
        timeZone: "UTC",
      });
      expect(ids).toEqual(c.expected);
    });
  }
});
