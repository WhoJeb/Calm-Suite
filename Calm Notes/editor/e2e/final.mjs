import { chromium } from "playwright-core";
const exe = process.env.HOME + "/Library/Caches/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-mac-arm64/chrome-headless-shell";
const DOCS = process.argv[2];
const browser = await chromium.launch({ executablePath: exe });
const page = await browser.newPage({ viewport: { width: 1440, height: 900 }, deviceScaleFactor: 2 });
for (const theme of ["light", "dark"]) {
  await page.goto(`http://localhost:5199/?theme=${theme}`);
  await page.waitForTimeout(2500);
  // caret in the to-do so the live block's orange tick shows
  await page.click(".calm-to_do .calm-text");
  await page.screenshot({ path: `${DOCS}/editor-demo-${theme}.png` });
  await page.evaluate(() => (document.querySelector(".main").scrollTop = 99999));
  await page.waitForTimeout(400);
  await page.screenshot({ path: `${DOCS}/editor-demo-${theme}-lower.png` });
}
// inline toolbar on a selection + a selected block
await page.goto(`http://localhost:5199/?theme=light`);
await page.waitForTimeout(1500);
await page.dblclick(".calm-paragraph .calm-text strong");
await page.waitForTimeout(200);
await page.screenshot({ path: `${DOCS}/editor-toolbar-light.png`, clip: { x: 150, y: 60, width: 900, height: 300 } });
await page.click(".calm-heading_2 .calm-text");
await page.keyboard.press("Escape");
await page.waitForTimeout(200);
await page.screenshot({ path: `${DOCS}/editor-selected-block-light.png`, clip: { x: 150, y: 150, width: 900, height: 250 } });
await browser.close();
