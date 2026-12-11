// markdown.json, import direction: Markdown -> blocks (used when pasting Markdown).
// The vectors say the editor "may" run them; we run every case that checks import.
import { describe, expect, it } from "vitest";
import { markdownToBlocks, type ImportBlock } from "../src/markdown";
import { normaliseRichText } from "../src/richtext";
import { loadVectors } from "./vectors";

const v = loadVectors("markdown.json");

/** Fill the vector's defaults (missing text = [], attrs = {}, children = []) and normalise text. */
function canonical(blocks: any[]): any[] {
  return blocks.map((b) => ({
    type: b.type,
    text: normaliseRichText(b.text ?? []),
    attrs: normaliseAttrs(b.attrs ?? {}),
    children: canonical(b.children ?? []),
  }));
}
function normaliseAttrs(a: any): any {
  if (Array.isArray(a.caption)) return { ...a, caption: normaliseRichText(a.caption) };
  return a;
}

describe("markdown.json import", () => {
  for (const c of v.cases) {
    if (c.direction === "export") continue;
    it(c.name, () => {
      const got: ImportBlock[] = markdownToBlocks(c.markdown, { pages: v.pages });
      expect(canonical(got)).toEqual(canonical(c.blocks));
    });
  }
});
