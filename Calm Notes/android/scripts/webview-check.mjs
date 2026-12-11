// Usage (needs playwright-core and its cached headless Chromium; no emulator):
//   unzip -q app/build/outputs/apk/debug/app-debug.apk "assets/editor/*" -d /tmp/apk
//   node scripts/webview-check.mjs /tmp/apk/assets/editor docs "../mac/src-tauri/icons/128x128@2x.png"
// Loads the EXACT editor assets shipped in the APK (assets/editor/*, unzipped)
// in headless Chromium at the Pixel 9a's 412x915 CSS px, with a fake CalmBridge
// that behaves like EditorHost.kt, and checks the bridge protocol both ways.
import { chromium } from "playwright-core";
import assert from "node:assert/strict";
import fs from "node:fs";
const [assetsDir, outDir, iconPng] = process.argv.slice(2);
const exe = process.env.HOME + "/Library/Caches/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-mac-arm64/chrome-headless-shell";
const browser = await chromium.launch({ executablePath: exe });
const ctx = await browser.newContext({ viewport: { width: 412, height: 915 }, deviceScaleFactor: 2.625, isMobile: true, hasTouch: true });
const SHA = "a".repeat(64);
// Serve the APK assets under the same origin the WebViewAssetLoader uses.
await ctx.route("https://appassets.androidplatform.net/**", (route) => {
  const url = new URL(route.request().url());
  if (url.pathname.startsWith("/assets/editor/")) {
    const f = assetsDir + "/" + url.pathname.slice("/assets/editor/".length);
    const type = f.endsWith(".js") ? "text/javascript" : f.endsWith(".css") ? "text/css" : "text/html";
    return route.fulfill({ status: 200, contentType: type, body: fs.readFileSync(f) });
  }
  if (url.pathname === "/notes-assets/" + SHA) return route.fulfill({ status: 200, contentType: "image/png", body: fs.readFileSync(iconPng) });
  return route.fulfill({ status: 404, body: "" });
});
// Anything else (the internet) would be a bug: nothing may load from outside.
const outside = [];
ctx.on("request", (r) => { if (!r.url().startsWith("https://appassets.androidplatform.net/") && !r.url().startsWith("data:")) outside.push(r.url()); });

const errors = [];
async function open(path) {
  const page = await ctx.newPage();
  page.on("pageerror", (e) => errors.push(e.message));
  page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
  await page.addInitScript(() => {
    window.posted = [];
    // The fake of EditorHost.kt's @JavascriptInterface: records, answers requests.
    window.CalmBridge = {
      post(json) {
        const m = JSON.parse(json);
        window.posted.push(m);
        if (m.type === "request" && m.method === "searchPages")
          setTimeout(() => window.calmEditor.receive(JSON.stringify({ type: "response", requestId: m.requestId, result: [{ id: "p2", title: "Board grouping", icon: null }] })), 10);
      },
    };
  });
  await page.goto("https://appassets.androidplatform.net/assets/editor/" + path);
  return page;
}

const P = "pg";
const b = (id, pos, type, t, attrs = {}, parent = null) => ({ id, page_id: P, parent_block_id: parent, position: pos, type, text: t, attrs, ada_unreviewed: false, conflict_of: null });
const T = (s) => [{ t: s, m: {} }];
const blocks = [
  b("b1", "a0", "paragraph", [{ t: "We agreed the board should group by ", m: {} }, { t: "status", m: { b: true } }, { t: ", not owner — the owner is always me.", m: {} }]),
  b("b2", "a1", "heading_2", T("Open questions")),
  b("b3", "a2", "to_do", T("Pick a code theme"), { checked: false }),
  b("b4", "a3", "to_do", T("Mermaid in dark mode"), { checked: true }),
  b("b5", "a4", "to_do", T("Ada's rows go to an inbox"), { checked: false }),
  b("b6", "a5", "toggle", T("Notes from Tuesday"), { open: false }),
  b("b7", "a6", "bulleted_list_item", T("Bullets can be indented from the toolbar")),
  b("b8", "a7", "bulleted_list_item", T("Second bullet")),
  b("b9", "a8", "linked_view", [], { database_id: "db1", config: {} }),
  b("b10", "a9", "image", [], { asset: SHA, caption: T("Served from the phone's asset cache"), width: null }),
];

// ---- the editor page
const page = await open("index.html");
const posted = () => page.evaluate(() => window.posted);
await page.waitForFunction(() => window.posted.some((m) => m.type === "ready"));
console.log("✓ ready posted by the APK's editor bundle");
await page.evaluate(([P, blocks]) => window.calmEditor.receive(JSON.stringify({
  type: "init", theme: "light", assetUrlTemplate: "https://appassets.androidplatform.net/notes-assets/{sha256}",
  page: { id: P, title: "Design review" }, blocks, pages: [{ id: "db1", title: "Tasks", icon: "⌗" }],
})), [P, blocks]);
await page.waitForSelector(".calm-image img");
await page.waitForFunction(() => [...document.images].every((i) => i.complete && i.naturalWidth > 0));
console.log("✓ image served through /notes-assets/{sha256}");
await page.screenshot({ path: outDir + "/webview-page-light.png" });

// Caret into the 2nd bullet: the editor reports a "selection" for the toolbar.
await page.click("text=Second bullet");
await page.waitForTimeout(100);
let sel = (await posted()).filter((m) => m.type === "selection").at(-1);
assert.equal(sel.blockId, "b8"); assert.equal(sel.blockType, "bulleted_list_item"); assert.equal(sel.canIndent, true); assert.equal(sel.canOutdent, false);
console.log("✓ selection message follows the caret:", JSON.stringify(sel));

// The native toolbar's ⇥ (indent) and ☐ (turn into to-do).
const cmd = (c) => page.evaluate((c) => window.calmEditor.receive(JSON.stringify({ type: "command", ...c })), c);
await cmd({ name: "indent" });
await page.waitForTimeout(500);
let muts = (await posted()).filter((m) => m.type === "mutations").flatMap((m) => m.mutations);
assert.ok(muts.some((m) => m.row_id === "b8" && m.fields.parent_block_id === "b7"), "indent → parent_block_id patch");
sel = (await posted()).filter((m) => m.type === "selection").at(-1);
assert.equal(sel.canOutdent, true);
console.log("✓ toolbar indent → mutation {parent_block_id: b7}; outdent now enabled");
await cmd({ name: "turnInto", blockType: "to_do" });
await page.waitForTimeout(500);
muts = (await posted()).filter((m) => m.type === "mutations").flatMap((m) => m.mutations);
assert.ok(muts.some((m) => m.row_id === "b8" && m.fields.type === "to_do"));
console.log("✓ toolbar ☐ → mutation {type: to_do} on the same row");
await cmd({ name: "moveUp" });
await page.waitForTimeout(500);
await cmd({ name: "undo" });
await page.waitForTimeout(500);
console.log("✓ move up and undo commands accepted");

// Typing saves after the pause (one patch with the final text).
await page.keyboard.press("End");
await page.keyboard.type(" — typed");
await page.waitForTimeout(600);
muts = (await posted()).filter((m) => m.type === "mutations").flatMap((m) => m.mutations);
assert.ok(muts.some((m) => m.row_id === "b8" && JSON.stringify(m.fields.text ?? "").includes("typed")));
console.log("✓ typing → one text patch after the pause");

// Linked view placeholder opens the database natively.
await page.click(".calm-linked-view");
assert.ok((await posted()).some((m) => m.type === "openPage" && m.id === "db1"));
console.log("✓ linked view placeholder → openPage(db1)");

// Remote rows arrive; dark theme.
await page.evaluate(() => window.calmEditor.receive(JSON.stringify({ type: "applyRemote", rows: [{ id: "b11", page_id: "pg", parent_block_id: null, position: "b0", type: "callout", text: [{ t: "Added on the Mac", m: {} }], attrs: { icon: "▣" }, ada_unreviewed: false, conflict_of: null }] })));
assert.ok(await page.$("text=Added on the Mac"));
console.log("✓ applyRemote adds the Mac's block");
await page.evaluate(() => window.calmEditor.receive(JSON.stringify({ type: "setTheme", theme: "dark" })));
await page.evaluate(() => window.scrollTo(0, 0));
await page.click("text=Pick a code theme");
await page.waitForTimeout(200);
await page.screenshot({ path: outDir + "/webview-page-dark.png" });

// ---- calendar and timeline (views.html)
const items = [
  { id: "r1", title: "Quiet sync indicator", start: "2026-12-12", end: null, time: null, glyph: "◆", ada: false },
  { id: "r2", title: "Board grouping", start: "2026-12-13", end: "2026-12-15", time: "09:30", glyph: "◆", ada: false },
  { id: "r3", title: "Icon set for page types", start: "2026-12-14", end: null, time: null, glyph: "○", ada: true },
];
for (const [kind, theme] of [["calendar", "light"], ["timeline", "light"], ["calendar", "dark"]]) {
  const v = await open("views.html");
  await v.waitForFunction(() => window.posted.some((m) => m.type === "viewsReady"));
  await v.evaluate(([kind, theme, items]) => window.calmViewHost.receive(JSON.stringify({ type: "show", kind, theme, today: "2026-12-12", items, scale: "week" })), [kind, theme, items]);
  await v.waitForTimeout(300);
  await v.screenshot({ path: `${outDir}/webview-${kind}-${theme}.png` });
  if (kind === "calendar" && theme === "light") {
    await v.click(".calm-cal-chip[data-id=r2] >> nth=0");
    await v.waitForTimeout(100);
    const vp = await v.evaluate(() => window.posted);
    assert.ok(vp.some((m) => m.type === "open" && m.id === "r2"), "tap a chip → open");
    console.log("✓ calendar chip tap → open(r2)");
  }
  await v.close();
}
console.log("✓ calendar/timeline drawn by window.calmViews from views.html");
assert.deepEqual(outside, [], "requests outside the app origin: " + outside.join(", "));
console.log("✓ no request left https://appassets.androidplatform.net");
console.log(errors.length ? "PAGE ERRORS:\n" + errors.join("\n") : "no page errors");
await browser.close();
