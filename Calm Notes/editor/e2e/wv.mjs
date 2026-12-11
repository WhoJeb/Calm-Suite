import { chromium } from "playwright-core";
import assert from "node:assert/strict";
const exe = process.env.HOME + "/Library/Caches/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-mac-arm64/chrome-headless-shell";
const browser = await chromium.launch({ executablePath: exe, args: ["--allow-file-access-from-files"] });
const page = await browser.newPage({ viewport: { width: 412, height: 915 }, deviceScaleFactor: 2 });
const errors = [];
page.on("pageerror", (e) => errors.push(e.message));
page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
await page.goto("file://" + process.cwd() + "/wv.html");
const posted = () => page.evaluate(() => window.posted);
assert.equal((await posted())[0].type, "ready");
const PAGE = "pg";
await page.evaluate((PAGE) => window.calmEditor.receive(JSON.stringify({ type: "init", theme: "dark", assetUrlTemplate: "https://appassets.androidplatform.net/assets/{sha256}",
  page: { id: PAGE, title: "Phone page" },
  blocks: [
    { id: "b1", page_id: PAGE, parent_block_id: null, position: "a0", type: "paragraph", text: [{ t: "Hello from Kotlin", m: {} }], attrs: {}, ada_unreviewed: false, conflict_of: null },
    { id: "b2", page_id: PAGE, parent_block_id: null, position: "a1", type: "mermaid", text: [{ t: "flowchart TD\n A-->B", m: {} }], attrs: {}, ada_unreviewed: false, conflict_of: null },
  ] })), PAGE);
await page.click(".calm-paragraph .calm-text");
await page.keyboard.press("End");
await page.keyboard.type(" and JS");
await page.waitForTimeout(600);
const muts = (await posted()).filter((m) => m.type === "mutations");
assert.equal(muts.length, 1);
assert.deepEqual(muts[0].mutations, [{ table: "blocks", row_id: "b1", op: "upsert", fields: { text: [{ t: "Hello from Kotlin and JS", m: {} }] } }]);
console.log("✓ mutations message over the bridge");
await page.keyboard.type(" @syn");
await page.waitForSelector(".calm-mention-menu .calm-menu-item");
const req = (await posted()).find((m) => m.type === "request");
assert.equal(req.method, "searchPages");
await page.keyboard.press("Enter");
console.log("✓ searchPages request/response round trip");
await page.waitForSelector(".calm-mermaid-preview svg", { timeout: 15000 });
console.log("✓ mermaid lazy-loaded from editor-mermaid.js");
const scripts = await page.evaluate(() => [...document.scripts].map((s) => s.src.split("/").pop()));
console.log("scripts:", scripts.join(", "));
await page.evaluate(() => window.calmEditor.receive(JSON.stringify({ type: "applyRemote", rows: [{ id: "b3", page_id: "pg", parent_block_id: null, position: "a2", type: "to_do", text: [{ t: "From the server", m: {} }], attrs: { checked: true }, ada_unreviewed: true, conflict_of: null }] })));
assert.ok(await page.$(".calm-to_do.is-checked"));
console.log("✓ applyRemote over the bridge");
await page.screenshot({ path: process.argv[2] });
console.log(errors.length ? "ERRORS " + errors.join("\n") : "no page errors");
await browser.close();
