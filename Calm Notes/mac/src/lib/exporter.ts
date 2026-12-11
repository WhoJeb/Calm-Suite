// Page exports (issue #33): a page with its subpages as a folder of Markdown
// files, a page as one HTML file, a page as a PDF (printed from the web view).
//
// Everything is built here on the Mac from the local copy — no server. The
// editor package writes the text (blocksToMarkdown, the same canonical form the
// server gives Ada; pageToHtml), Rust writes the files to ~/Downloads
// (api.exportFiles) and the macOS print panel makes the PDF (api.printPage).
//
// The pure parts (file names, link rewriting, the folder layout) are in
// export-paths.ts (unit-tested); this file fetches pages and assets.

import { blocksToMarkdown, pageBodyHtml, pageToHtml, rowsToTree, sortByPosition, PAGE_HTML_STYLE } from "@calm/notes-editor";
import * as api from "./api";
import { app } from "./app.svelte";
import { cellText, databaseCsv } from "./csv";
import { effectiveDb, viewRows } from "./views";
import { loadRelated, withSelf } from "./relations";
import { today } from "./format";
import { fileName, pageTree, rewriteLinks, type TreeNode } from "./export-paths";
import type { ExportFile, Page, PageData } from "./types";

const EXT: Record<string, string> = {
  "image/png": "png", "image/jpeg": "jpg", "image/gif": "gif", "image/webp": "webp", "image/svg+xml": "svg",
  "image/heic": "heic", "application/pdf": "pdf", "text/plain": "txt",
};

/** An asset's bytes from the local cache, or null when it isn't on this Mac. */
async function assetBlob(sha: string): Promise<Blob | null> {
  try {
    const r = await fetch(api.assetUrl(sha));
    return r.ok ? await r.blob() : null;
  } catch {
    return null;
  }
}

function blobToDataUrl(b: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(b);
  });
}

function assetsOf(blocks: PageData["blocks"]): string[] {
  return blocks.filter((b) => !b.deleted_at && (b.type === "image" || b.type === "file") && typeof b.attrs.asset === "string").map((b) => String(b.attrs.asset));
}

/**
 * A database row's property values as "Name: value" lines (the export's
 * header). Relations, reverse columns and rollups read other databases, so
 * those are loaded first (and their rows' titles remembered for app.title).
 */
async function metaOf(data: PageData): Promise<[string, string][]> {
  if (!data.page.database_id) return [];
  const db = await api.getDatabase(data.page.database_id);
  const related = withSelf(await loadRelated(db), db);
  for (const d of Object.values(related.dbs)) app.rememberTitles(d.rows);
  const view = effectiveDb({ page: db.page, properties: data.properties, rows: [data.page] }, related);
  const ctx = { today: today(), titleOf: (id: string) => app.title(id), related };
  return view.properties
    .filter((p) => p.type !== "title")
    .map((p) => [p.name, cellText(p, view.rows[0], view.properties, ctx)] as [string, string])
    .filter(([, v]) => v !== "");
}

function titlesFor(data: PageData[]): Record<string, string> {
  const out: Record<string, string> = {};
  for (const d of data) {
    out[d.page.id] = d.page.title;
    for (const b of d.blocks) {
      const ids = [...JSON.stringify(b.text).matchAll(/"page_id":"([^"]+)"/g), ...JSON.stringify(b.attrs).matchAll(/"(?:page_id|database_id)":"([^"]+)"/g)].map((m) => m[1]);
      for (const id of ids) out[id] ??= app.title(id);
    }
  }
  return out;
}

/** Export a page and every page under it as a folder of Markdown files (databases also as CSV). */
export async function exportMarkdown(rootId: string): Promise<string> {
  const tree = pageTree(rootId, (id) => app.title(id), app.sidebar.placements);
  const nodes: TreeNode[] = [];
  const walk = (n: TreeNode) => (nodes.push(n), n.children.forEach(walk));
  walk(tree);
  const data = await Promise.all(nodes.map((n) => api.getPage(n.id)));
  const pagePaths = new Map(nodes.map((n) => [n.id, n.path]));
  const titles = titlesFor(data);

  // Assets: copied once into assets/, named <sha prefix>.<ext> so other apps open them.
  const assetNames = new Map<string, string>();
  const files: ExportFile[] = [];
  for (const sha of new Set(data.flatMap((d) => assetsOf(d.blocks)))) {
    const blob = await assetBlob(sha);
    const name = `${sha.slice(0, 12)}.${EXT[blob?.type ?? ""] ?? "bin"}`;
    assetNames.set(sha, name);
    files.push({ path: `assets/${name}`, asset: sha });
  }

  for (const [i, n] of nodes.entries()) {
    const d = data[i];
    const meta = (await metaOf(d)).map(([k, v]) => `${k}: ${v}`).join("  \n");
    const body = blocksToMarkdown(rowsToTree(d.blocks), titles);
    const md = `# ${d.page.title || "Untitled"}\n\n${meta ? meta + "\n\n" : ""}${body}`;
    files.push({ path: `${n.path}.md`, text: rewriteLinks(md, n.path, pagePaths, assetNames) });
    if (d.page.is_database) {
      // The database's first view, as CSV, with its computed columns filled in.
      const raw = await api.getDatabase(d.page.id);
      const related = withSelf(await loadRelated(raw), raw);
      const db = effectiveDb(raw, related);
      const view = sortByPosition(db.views)[0];
      const ctx = { today: today(), titleOf: (id: string) => app.title(id), related };
      files.push({ path: `${n.path}.csv`, text: databaseCsv(db, view?.config ?? {}, viewRows(db, view?.config ?? {}, ctx), ctx) });
    }
  }
  return api.exportFiles(tree.path, true, files);
}

/** One page as a standalone HTML body + options (images inlined as data: URLs). */
async function htmlParts(pageId: string) {
  const d = await api.getPage(pageId);
  const srcs = new Map<string, string>();
  for (const sha of new Set(assetsOf(d.blocks))) {
    const blob = await assetBlob(sha);
    if (blob) srcs.set(sha, await blobToDataUrl(blob));
  }
  return {
    page: d.page as Page,
    tree: rowsToTree(d.blocks),
    opts: { title: d.page.title, titles: titlesFor([d]), meta: await metaOf(d), assetSrc: (sha: string) => srcs.get(sha) ?? null },
  };
}

export async function exportHtml(pageId: string): Promise<string> {
  const { page, tree, opts } = await htmlParts(pageId);
  return api.exportFiles(`${fileName(page.title)}.html`, false, [{ path: "page.html", text: pageToHtml(tree, opts) }]);
}

/**
 * PDF: put the page's printable HTML into the window, hide everything else
 * for print (global.css `html.calm-printing`), and open the macOS print panel,
 * whose "PDF ▾ → Save as PDF" writes the file. The print copy is removed when
 * printing ends.
 */
export async function printPdf(pageId: string): Promise<void> {
  const { tree, opts } = await htmlParts(pageId);
  document.getElementById("calm-print-root")?.remove();
  const root = document.createElement("div");
  root.id = "calm-print-root";
  // The export stylesheet styles body/h1/… — only while printing, never the app.
  root.innerHTML = `<style>@media print { ${PAGE_HTML_STYLE} }</style>${pageBodyHtml(tree, opts)}`;
  document.body.append(root);
  document.documentElement.classList.add("calm-printing");
  const done = () => {
    document.documentElement.classList.remove("calm-printing");
    root.remove();
    window.removeEventListener("afterprint", done);
  };
  window.addEventListener("afterprint", done);
  try {
    await api.printPage();
  } catch (e) {
    done();
    throw e;
  }
}
