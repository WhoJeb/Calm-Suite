import { describe, expect, it } from "vitest";
import { fileName, pageTree, rewriteLinks, uniqueNames } from "./export-paths";

describe("export paths", () => {
  it("makes safe, unique names", () => {
    expect(fileName("Plans: 2026/27")).toBe("Plans- 2026-27");
    expect(fileName("  ")).toBe("Untitled");
    expect(uniqueNames(["Notes", "notes", "Other", "Notes"])).toEqual(["Notes", "notes 2", "Other", "Notes 3"]);
  });

  it("lays out a page tree as folders, each page once", () => {
    const titles: Record<string, string> = { r: "Garden", a: "Roses", b: "Roses", c: "Pruning", d: "Garden" };
    const pl = (id: string, page_id: string, parent: string, position: string) => ({ id, page_id, parent_page_id: parent, position, deleted_at: null });
    const tree = pageTree("r", (id) => titles[id], [
      pl("1", "a", "r", "a0"), pl("2", "b", "r", "a1"), pl("3", "c", "a", "a0"),
      pl("4", "c", "b", "a0"), // also shown under b: written once
      pl("5", "r", "c", "a0"), // a cycle back to the root: ignored
    ]);
    const paths: string[] = [];
    const walk = (n: typeof tree) => (paths.push(n.path), n.children.forEach(walk));
    walk(tree);
    expect(paths).toEqual(["Garden", "Garden/Roses", "Garden/Roses/Pruning", "Garden/Roses 2"]);
  });

  it("points page and asset links at the exported files", () => {
    const sha = "a".repeat(64);
    const md = "See @[Roses](calm:page/11111111-1111-4111-8111-111111111111) and ![x](calm:asset/" + sha + ") and [Gone](calm:page/22222222-2222-4222-8222-222222222222)";
    const out = rewriteLinks(md, "Garden/Roses", new Map([["11111111-1111-4111-8111-111111111111", "Garden/Roses 2"]]), new Map([[sha, "aaaa.png"]]));
    expect(out).toBe("See @[Roses](../Garden/Roses%202.md) and ![x](../assets/aaaa.png) and [Gone](calm:page/22222222-2222-4222-8222-222222222222)");
  });
});
