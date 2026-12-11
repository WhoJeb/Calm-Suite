// Blocks -> a standalone HTML document (issue #33: "page → HTML and PDF").
//
// Used for "Export page as HTML" and, printed, for PDF. It lives in the editor
// package (not the Mac app) so Android can export the same way later. The
// output is plain, semantic HTML with a small embedded stylesheet in the
// Switchboard spirit (ink on paper, hairlines, mono for code and dates) that
// also prints well. Nothing here touches the DOM, so it runs anywhere.
//
// Input is the block tree from `rowsToTree` (markdown-export.ts). Lists are
// grouped into <ul>/<ol>, children of list items and toggles nest, and
// everything is escaped. Images point wherever the host says (`assetSrc`,
// e.g. a data: URL so the file stands alone); mentions and page links show
// the page's title (`titles`) and link only if the host gives an `pageHref`.

import { normaliseRichText } from "./richtext";
import type { ExportBlock } from "./markdown-export";
import type { RichText } from "./types";

export interface HtmlExportOptions {
  title: string;
  titles?: Record<string, string>;
  /** src for an image asset (sha256); null = leave the image out. */
  assetSrc?: (sha256: string) => string | null;
  /** href for a mentioned/linked page; null = plain text. */
  pageHref?: (pageId: string) => string | null;
  /** Lines under the title (e.g. a row's properties: [["Status", "Doing"]]). */
  meta?: [string, string][];
}

export function escapeHtml(s: string): string {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}

const TINTS = ["grey", "brown", "orange", "yellow", "green", "blue", "purple", "red"];

function inline(text: RichText | undefined, o: HtmlExportOptions): string {
  return normaliseRichText(text ?? [])
    .map((run) => {
      const m = run.m ?? {};
      let html: string;
      if ("mention" in run) {
        const title = escapeHtml(o.titles?.[run.mention.page_id] || "Untitled");
        const href = o.pageHref?.(run.mention.page_id);
        html = href ? `<a class="mention" href="${escapeHtml(href)}">${title}</a>` : `<span class="mention">${title}</span>`;
      } else {
        html = escapeHtml(run.t).replace(/\n/g, "<br>");
      }
      if (m.c) html = `<code>${html}</code>`;
      if (m.b) html = `<strong>${html}</strong>`;
      if (m.i) html = `<em>${html}</em>`;
      if (m.s) html = `<s>${html}</s>`;
      if (m.u) html = `<u>${html}</u>`;
      if (m.color && TINTS.includes(m.color)) html = `<span class="t-${m.color}">${html}</span>`;
      if (m.bg && TINTS.includes(m.bg)) html = `<mark class="h-${m.bg}">${html}</mark>`;
      if (m.link && /^(https?:|mailto:)/i.test(m.link)) html = `<a href="${escapeHtml(m.link)}">${html}</a>`;
      return html;
    })
    .join("");
}

function plain(text: RichText | undefined): string {
  return (text ?? []).map((r) => ("t" in r ? r.t : "")).join("");
}

const LIST = { bulleted_list_item: "ul", numbered_list_item: "ol", to_do: "ul" } as const;

function blocks(list: ExportBlock[], o: HtmlExportOptions): string {
  const out: string[] = [];
  for (let i = 0; i < list.length; i++) {
    const b = list[i];
    const tag = LIST[b.type as keyof typeof LIST];
    if (tag) {
      // A run of the same list type becomes one list.
      const items: string[] = [];
      let j = i;
      for (; j < list.length && list[j].type === b.type; j++) items.push(listItem(list[j], o));
      out.push(`<${tag}${b.type === "to_do" ? ' class="todo"' : ""}>${items.join("")}</${tag}>`);
      i = j - 1;
      continue;
    }
    out.push(block(b, o));
  }
  return out.join("\n");
}

function listItem(b: ExportBlock, o: HtmlExportOptions): string {
  const kids = b.children?.length ? blocks(b.children, o) : "";
  if (b.type === "to_do") {
    const checked = !!(b.attrs as { checked?: boolean } | undefined)?.checked;
    return `<li class="${checked ? "done" : ""}"><span class="box">${checked ? "☑" : "☐"}</span> ${inline(b.text, o)}${kids}</li>`;
  }
  return `<li>${inline(b.text, o)}${kids}</li>`;
}

function block(b: ExportBlock, o: HtmlExportOptions): string {
  const a = (b.attrs ?? {}) as Record<string, unknown>;
  const kids = b.children?.length ? blocks(b.children, o) : "";
  switch (b.type) {
    case "paragraph":
      return `<p>${inline(b.text, o)}</p>${kids}`;
    case "heading_1":
    case "heading_2":
    case "heading_3":
      // The page title is the document's <h1>, so block headings start one level down.
      return `<h${Number(b.type.slice(-1)) + 1}>${inline(b.text, o)}</h${Number(b.type.slice(-1)) + 1}>${kids}`;
    case "toggle":
      return `<details open><summary>${inline(b.text, o)}</summary>${kids}</details>`;
    case "quote":
      return `<blockquote>${inline(b.text, o)}</blockquote>${kids}`;
    case "callout":
      return `<aside class="callout"><span class="icon">${escapeHtml(String(a.icon ?? "💡"))}</span><div>${inline(b.text, o)}</div></aside>${kids}`;
    case "divider":
      return "<hr>";
    case "code":
    case "mermaid": {
      const lang = b.type === "mermaid" ? "mermaid" : String(a.language ?? "");
      return `<pre class="code"${lang ? ` data-language="${escapeHtml(lang)}"` : ""}><code>${escapeHtml(plain(b.text))}</code></pre>`;
    }
    case "image": {
      const src = a.asset ? o.assetSrc?.(String(a.asset)) : null;
      const caption = plain(normaliseRichText((a.caption as RichText) ?? []));
      if (!src) return caption ? `<p class="missing">[image: ${escapeHtml(caption)}]</p>` : "";
      const width = typeof a.width === "number" ? ` style="width:${a.width}%"` : "";
      return `<figure><img src="${escapeHtml(src)}" alt="${escapeHtml(caption)}"${width}>${caption ? `<figcaption>${escapeHtml(caption)}</figcaption>` : ""}</figure>`;
    }
    case "file":
      return `<p class="file">▤ file ${escapeHtml(String(a.asset ?? "").slice(0, 8))}</p>`;
    case "bookmark": {
      const url = String(a.url ?? "");
      const safe = /^https?:/i.test(url) ? url : "";
      return `<p class="bookmark">↗ ${safe ? `<a href="${escapeHtml(safe)}">${escapeHtml(String(a.title ?? url))}</a>` : escapeHtml(url)}${a.description ? `<br><span>${escapeHtml(String(a.description))}</span>` : ""}</p>`;
    }
    case "page_link": {
      const id = String(a.page_id ?? "");
      const title = escapeHtml(o.titles?.[id] || "Untitled");
      const href = o.pageHref?.(id);
      return `<p class="pagelink">→ ${href ? `<a href="${escapeHtml(href)}">${title}</a>` : title}</p>`;
    }
    case "linked_view":
      return `<p class="missing">⌗ linked view of ${escapeHtml(o.titles?.[String(a.database_id ?? "")] || "a database")}</p>`;
    case "table_of_contents":
      return "";
    default:
      return `<p>${inline(b.text, o)}</p>${kids}`;
  }
}

const STYLE = `
:root { color-scheme: light; }
body { margin: 0; background: #F7F3EB; color: #1A1A1A; font: 15px/1.6 "Geist Sans", -apple-system, "Helvetica Neue", sans-serif; }
main { max-width: 720px; margin: 48px auto; padding: 0 28px; }
h1 { font-size: 30px; line-height: 1.2; letter-spacing: -0.02em; margin: 0 0 8px; }
h2 { font-size: 21px; margin: 28px 0 6px; } h3 { font-size: 17px; margin: 22px 0 4px; } h4 { font-size: 15px; margin: 18px 0 4px; }
.meta { font: 12px/1.7 "Geist Mono", ui-monospace, Menlo, monospace; color: #5E584D; border-top: 1px solid #D3C9B6; border-bottom: 1px solid #D3C9B6; padding: 8px 0; margin: 12px 0 24px; }
.meta b { font-weight: 500; color: #1A1A1A; display: inline-block; min-width: 120px; }
p { margin: 0 0 10px; } ul, ol { margin: 0 0 10px; padding-left: 24px; } ul.todo { list-style: none; padding-left: 4px; }
li.done { color: #5E584D; text-decoration: line-through; } .box { font-family: "Geist Mono", ui-monospace, monospace; }
blockquote { margin: 0 0 10px; padding-left: 14px; border-left: 2px solid #1A1A1A; }
aside.callout { display: flex; gap: 10px; border: 1px solid #D3C9B6; border-radius: 8px; padding: 10px 12px; margin: 0 0 10px; }
pre.code { font: 13px/1.55 "Geist Mono", ui-monospace, Menlo, monospace; background: #EFE9DF; border: 1px solid #D3C9B6; border-radius: 8px; padding: 12px 14px; white-space: pre-wrap; margin: 0 0 12px; }
code { font: 13.5px "Geist Mono", ui-monospace, Menlo, monospace; } p code, li code { background: rgba(60,45,20,.07); border-radius: 4px; padding: 0 4px; }
hr { border: 0; border-top: 1px solid #D3C9B6; margin: 18px 0; }
a { color: inherit; text-decoration-color: rgba(26,22,16,.4); text-underline-offset: 3px; }
.mention { font-weight: 500; } figure { margin: 0 0 12px; } img { max-width: 100%; border-radius: 6px; } figcaption, .missing, .file { color: #5E584D; font-size: 13px; }
details { margin: 0 0 10px; } summary { cursor: default; }
.t-grey{color:#6f6a60}.t-brown{color:#8a5a3c}.t-orange{color:#b5531c}.t-yellow{color:#8a6d0b}.t-green{color:#2f7a55}.t-blue{color:#3d5a99}.t-purple{color:#7a4fa3}.t-red{color:#b23a3a}
mark{color:inherit;border-radius:2px;padding:0 2px}.h-grey{background:rgba(60,45,20,.09)}.h-brown{background:rgba(138,90,60,.16)}.h-orange{background:rgba(255,120,40,.2)}.h-yellow{background:rgba(255,200,60,.38)}.h-green{background:rgba(47,122,85,.16)}.h-blue{background:rgba(61,90,153,.14)}.h-purple{background:rgba(122,79,163,.15)}.h-red{background:rgba(178,58,58,.14)}
@media print { body { background: #fff; } main { margin: 0 auto; } pre.code, aside.callout, figure, li { break-inside: avoid; } h2, h3 { break-after: avoid; } }
`;

/** The page's body HTML (no <html> wrapper): title, meta lines, blocks. */
export function pageBodyHtml(tree: ExportBlock[], o: HtmlExportOptions): string {
  const meta = o.meta?.length ? `<div class="meta">${o.meta.map(([k, v]) => `<div><b>${escapeHtml(k)}</b> ${escapeHtml(v)}</div>`).join("")}</div>` : "";
  return `<main><h1>${escapeHtml(o.title || "Untitled")}</h1>${meta}\n${blocks(tree, o)}\n</main>`;
}

/** A complete, standalone HTML document for a page. */
export function pageToHtml(tree: ExportBlock[], o: HtmlExportOptions): string {
  return `<!DOCTYPE html>\n<html lang="en">\n<head>\n<meta charset="utf-8">\n<meta name="viewport" content="width=device-width, initial-scale=1">\n<title>${escapeHtml(o.title || "Untitled")}</title>\n<style>${STYLE}</style>\n</head>\n<body>\n${pageBodyHtml(tree, o)}\n</body>\n</html>\n`;
}

/** The stylesheet on its own (the Mac's print-to-PDF puts the body into its own window). */
export const PAGE_HTML_STYLE = STYLE;
