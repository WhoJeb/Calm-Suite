import { describe, expect, it } from "vitest";
import { search } from "./mock";

describe("mock search_events", () => {
  it("finds by title, any case, upcoming first", () => {
    const hits = search("REVIEW", 10);
    expect(hits.map((h) => h.title)).toEqual(["Project review"]);
    expect(search("", 10)).toEqual([]);
    expect(search("e", 2)).toHaveLength(2);
  });
});
