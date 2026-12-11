import { chromium } from "playwright-core";
import assert from "node:assert/strict";
const exe = process.env.HOME + "/Library/Caches/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-mac-arm64/chrome-headless-shell";
const DOCS = process.argv[2];
const browser = await chromium.launch({ executablePath: exe });
const page = await browser.newPage({ viewport: { width: 1440, height: 900 }, deviceScaleFactor: 2 });
const errors = [];
page.on("pageerror", (e) => errors.push("PAGEERROR " + e.message));
page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
await page.goto("http://localhost:5199/?theme=light");
await page.waitForTimeout(1500);
const MOD = "Meta";
const patches = () => page.evaluate(() => JSON.parse(JSON.stringify(window.__calm.patches)));
const clear = () => page.evaluate(() => (window.__calm.patches.length = 0));
const settle = () => page.waitForTimeout(500);
const step = (s) => console.log("✓", s);

// 1. Type a paragraph at the end of the page.
await page.click(".calm-quote .calm-text");
await page.keyboard.press("End");
await page.keyboard.press("Enter");
await page.keyboard.type("Hello world");
await settle();
let p = await patches();
assert.equal(p.length, 1, JSON.stringify(p));
assert.equal(p[0].op, "upsert");
assert.equal(p[0].fields.type, "paragraph");
assert.deepEqual(p[0].fields.text, [{ t: "Hello world", m: {} }]);
const helloId = p[0].row_id;
step("typing → one coalesced patch for the new block");

// 2. Slash menu → to-do.
await clear();
await page.keyboard.press("Enter");
await page.keyboard.type("/to");
await page.waitForSelector(".calm-slash .calm-menu-item.is-active");
const active = await page.textContent(".calm-slash .calm-menu-item.is-active .calm-menu-label");
assert.equal(active, "To-do list");
await page.screenshot({ path: `${DOCS}/editor-slash-menu-light.png` });
await page.keyboard.press("Enter");
await page.keyboard.type("Ship it");
await settle();
p = await patches();
assert.equal(p.length, 1, JSON.stringify(p));
assert.equal(p[0].fields.type, "to_do");
assert.deepEqual(p[0].fields.attrs, { checked: false });
assert.deepEqual(p[0].fields.text, [{ t: "Ship it", m: {} }]);
const shipId = p[0].row_id;
step("slash menu inserts a to-do");

// 3. Enter continues the to-do; Tab nests it under "Ship it".
await clear();
await page.keyboard.press("Enter");
await page.keyboard.type("sub task");
await page.keyboard.press("Tab");
await settle();
p = await patches();
assert.equal(p.length, 1, JSON.stringify(p));
assert.equal(p[0].fields.type, "to_do");
assert.equal(p[0].fields.parent_block_id, shipId);
assert.equal(p[0].fields.position, "a0");
step("Tab nests: parent_block_id = the to-do above");

// 4. Shift-Tab out, then slash → code block.
await clear();
await page.keyboard.press("Enter");
await page.keyboard.press("Shift+Tab");
await page.keyboard.type("/code");
await page.waitForSelector(".calm-slash .calm-menu-item.is-active");
assert.equal(await page.textContent(".calm-slash .calm-menu-item.is-active .calm-menu-label"), "Code block");
await page.keyboard.press("Enter");
await page.keyboard.type("const answer = 42;");
await settle();
p = await patches();
const code = p.find((x) => x.fields.type === "code");
assert.ok(code, JSON.stringify(p));
assert.equal(code.fields.parent_block_id, null);
assert.deepEqual(code.fields.attrs, { language: "typescript" });
assert.deepEqual(code.fields.text, [{ t: "const answer = 42;", m: {} }]);
assert.ok(await page.$(".calm-code .hljs-keyword"), "code is highlighted");
step("slash menu inserts a highlighted code block");

// 5. Drag "Hello world" above "Open questions".
await clear();
const hello = page.locator(`.calm-block[data-id="${helloId}"]`);
await hello.scrollIntoViewIfNeeded();
const hbox = await hello.locator(".calm-gutter").boundingBox();
await page.mouse.move(hbox.x + 8, hbox.y + 10);
await page.mouse.down();
await page.mouse.move(hbox.x + 8, hbox.y - 40, { steps: 4 });
const target = page.locator(".calm-heading_2").first();
await target.scrollIntoViewIfNeeded().catch(() => {});
// re-read after possible scroll
const tbox = await target.boundingBox();
await page.mouse.move(tbox.x + 60, tbox.y + 8, { steps: 8 });
assert.equal(await page.isVisible(".calm-drop-line"), true, "drop line shows while dragging");
await page.mouse.up();
await settle();
p = await patches();
assert.equal(p.length, 1, JSON.stringify(p));
assert.equal(p[0].row_id, helloId);
assert.deepEqual(Object.keys(p[0].fields), ["position"]);
assert.ok(p[0].fields.position > "a0" && p[0].fields.position < "a1", p[0].fields.position);
const order = await page.$$eval(".calm-block", (els) => els.slice(0, 3).map((e) => e.textContent));
assert.ok(order[1].includes("Hello world"), order.join(" | "));
step("drag moves the block: one patch, only position, between a0 and a1");

// 6. ⌘⇧↓ moves it back down past the heading.
await clear();
await page.click(`.calm-block[data-id="${helloId}"] .calm-text`);
await page.keyboard.press(`${MOD}+Shift+ArrowDown`);
await settle();
p = await patches();
assert.equal(p.length, 1, JSON.stringify(p));
assert.deepEqual(Object.keys(p[0].fields), ["position"]);
step("⌘⇧↓ moves a block with one position patch");

// 7. Paste Markdown into a new empty block at the end.
await clear();
await page.click(".calm-code .calm-codetext");
await page.keyboard.press(`${MOD}+Enter`); // leave the code block: new paragraph below
await page.evaluate(() => {
  const md = "## Pasted heading\n\n- one\n- two\n  - nested\n\n- [x] done thing\n\n```python\nprint('hi')\n```\n";
  const dt = new DataTransfer();
  dt.setData("text/plain", md);
  document.querySelector(".calm-doc").dispatchEvent(new ClipboardEvent("paste", { clipboardData: dt, bubbles: true, cancelable: true }));
});
await settle();
p = await patches();
const types = p.filter((x) => x.op === "upsert" && x.fields.type).map((x) => x.fields.type);
assert.deepEqual(types, ["heading_2", "bulleted_list_item", "bulleted_list_item", "bulleted_list_item", "to_do", "code"], JSON.stringify(p));
const two = p.find((x) => x.fields.text?.[0]?.t === "two");
const nested = p.find((x) => x.fields.text?.[0]?.t === "nested");
assert.equal(nested.fields.parent_block_id, two.row_id);
assert.deepEqual(p.find((x) => x.fields.type === "to_do").fields.attrs, { checked: true });
assert.deepEqual(p.find((x) => x.fields.type === "code").fields.attrs, { language: "python" });
step("pasted Markdown becomes blocks with nesting, to-do state and code language");

// 8. Paste a bare URL on an empty line → bookmark, filled in by host.fetchBookmark.
await clear();
// the caret ended at the end of the pasted code block; ⌘⏎ leaves it
await page.keyboard.press(`${MOD}+Enter`);
await page.evaluate(() => {
  const dt = new DataTransfer();
  dt.setData("text/plain", "https://example.com/calm");
  document.querySelector(".calm-doc").dispatchEvent(new ClipboardEvent("paste", { clipboardData: dt, bubbles: true, cancelable: true }));
});
await page.waitForTimeout(900);
p = await patches();
const bm = p.filter((x) => x.fields.type === "bookmark" || x.fields.attrs?.url);
assert.ok(bm.length >= 1, JSON.stringify(p));
const finalAttrs = p.filter((x) => x.row_id === bm[0].row_id).reduce((a, x) => ({ ...a, ...(x.fields.attrs ?? {}) }), {});
assert.equal(finalAttrs.url, "https://example.com/calm");
assert.equal(finalAttrs.site, "example.com");
step("bare URL → bookmark card, metadata from host.fetchBookmark");

// 9. @ mention.
await clear();
await page.keyboard.type("See @sync");
await page.waitForSelector(".calm-mention-menu .calm-menu-item.is-active");
await page.keyboard.press("Enter");
await settle();
p = await patches();
const withMention = p.find((x) => (x.fields.text ?? []).some((r) => r.mention));
assert.ok(withMention, JSON.stringify(p));
step("@ mention inserts a mention run");

// 10. Undo restores (⌘Z) and emits patches.
await clear();
await page.keyboard.press(`${MOD}+z`);
await settle();
assert.ok((await patches()).length >= 1);
step("undo emits patches");

// Screenshots of the edited page in both themes.
await page.evaluate(() => (document.querySelector(".main").scrollTop = 0));
await page.mouse.click(1300, 860);
await page.screenshot({ path: `${DOCS}/editor-demo-after-edits-light.png` });
await page.evaluate(() => window.__calm.setTheme("dark"));
await page.waitForTimeout(1500);
await page.evaluate(() => (document.querySelector(".main").scrollTop = 99999));
await page.waitForTimeout(600);
await page.screenshot({ path: `${DOCS}/editor-demo-after-edits-dark.png` });

console.log(errors.length ? "ERRORS:\n" + errors.join("\n") : "no page errors");
await browser.close();
