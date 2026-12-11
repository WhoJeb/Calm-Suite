// markdown.json, export direction: blocks -> Markdown, byte for byte (the same
// cases the server's Python exporter runs; see src/markdown-export.ts).
import { describe, expect, it } from "vitest";
import { blocksToMarkdown, rowsToTree } from "../src/markdown-export";
import { pageToHtml } from "../src/html-export";
import { loadVectors } from "./vectors";

const v = loadVectors("markdown.json");
const titles: Record<string, string> = Object.fromEntries(v.pages.map((p: any) => [p.id, p.title]));
const files: Record<string, string> = Object.fromEntries((v.assets ?? []).map((a: any) => [a.sha256, a.filename]));

describe("markdown.json export", () => {
  for (const c of v.cases) {
    if (c.direction === "import") continue;
    it(c.name, () => {
      expect(blocksToMarkdown(c.blocks, titles, files)).toBe(c.markdown);
    });
  }
});

describe("rowsToTree", () => {
  it("nests children under their parent in position order and skips tombstones", () => {
    const row = (id: string, parent: string | null, position: string, deleted = false) => ({
      id, parent_block_id: parent, position, type: "bulleted_list_item" as const, text: [{ t: id }], attrs: {}, deleted_at: deleted ? "x" : null,
    });
    const tree = rowsToTree([row("b", null, "a1"), row("a", null, "a0"), row("a2", "a", "a1"), row("a1", "a", "a0"), row("gone", null, "a2", true)]);
    expect(tree.map((b) => b.text![0])).toEqual([{ t: "a" }, { t: "b" }]);
    expect(tree[0].children!.map((b) => b.text![0])).toEqual([{ t: "a1" }, { t: "a2" }]);
    expect(blocksToMarkdown(tree)).toBe("- a\n  - a1\n  - a2\n- b\n");
  });
});

describe("pageToHtml", () => {
  it("writes a standalone, escaped document with grouped lists", () => {
    const html = pageToHtml([
      { type: "heading_1", text: [{ t: "Plan <b>" }] },
      { type: "paragraph", text: [{ t: "See " }, { mention: { page_id: "p1" } }, { t: " now", m: { b: true } }] },
      { type: "to_do", text: [{ t: "One" }], attrs: { checked: true } },
      { type: "to_do", text: [{ t: "Two" }], attrs: { checked: false }, children: [{ type: "bulleted_list_item", text: [{ t: "sub" }] }] },
      { type: "code", text: [{ t: "a < b" }], attrs: { language: "ts" } },
      { type: "image", attrs: { asset: "abc", caption: [{ t: "Roses" }] } },
      { type: "paragraph", text: [{ t: "bad", m: { link: "javascript:alert(1)" } }] },
    ], { title: "Garden & co", titles: { p1: "Roses" }, assetSrc: (s) => `assets/${s}.png` });
    expect(html).toContain("<title>Garden &amp; co</title>");
    expect(html).toContain("<h2>Plan &lt;b&gt;</h2>");
    expect(html).toContain('<span class="mention">Roses</span><strong> now</strong>');
    expect(html.match(/<ul class="todo">/g)).toHaveLength(1);
    expect(html).toContain('<li class="done"><span class="box">☑</span> One</li>');
    expect(html).toContain("<ul><li>sub</li></ul>");
    expect(html).toContain('<pre class="code" data-language="ts"><code>a &lt; b</code></pre>');
    expect(html).toContain('<img src="assets/abc.png" alt="Roses">');
    expect(html).not.toContain("javascript:");
  });
});
