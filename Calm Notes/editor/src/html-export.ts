// Blocks -> a standalone HTML document (issue #33: "page → HTML and PDF").
//
// Used for "Export page as HTML" and, printed, for PDF. It lives in the editor
// package (not the Mac app) so Android can export the same way later. The
// output is plain, semantic HTML with a small embedded stylesheet in the
// Meridian look (light: Inter, a heavy title, peach accents, rounded panels) that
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
body { margin: 0; background: #F6F3EE; color: #0B1420; font: 16px/1.65 "Inter Variable", "Inter", -apple-system, "Helvetica Neue", sans-serif; -webkit-font-smoothing: antialiased; }
main { max-width: 720px; margin: 48px auto; padding: 0 28px; }
h1 { font-size: 42px; font-weight: 900; line-height: 1.08; letter-spacing: -0.03em; margin: 0 0 10px; }
h2 { font-size: 22px; font-weight: 800; letter-spacing: -0.015em; margin: 28px 0 8px; } h3 { font-size: 18px; font-weight: 800; margin: 22px 0 4px; } h4 { font-size: 16px; font-weight: 700; margin: 18px 0 4px; }
.meta { font-size: 13px; line-height: 1.8; color: #556171; border-top: 1px solid #DCD5CA; border-bottom: 1px solid #DCD5CA; padding: 10px 0; margin: 14px 0 26px; }
.meta b { font-size: 11px; font-weight: 700; letter-spacing: 0.2em; text-transform: uppercase; color: #556171; display: inline-block; min-width: 130px; }
p { margin: 0 0 12px; } ul, ol { margin: 0 0 12px; padding-left: 24px; } ul.todo { list-style: none; padding-left: 4px; }
li.done { color: #556171; text-decoration: line-through; } .box { color: #B4532F; }
blockquote { margin: 0 0 12px; padding-left: 14px; border-left: 3px solid #8A93A0; color: #556171; }
aside.callout { display: flex; gap: 10px; background: #FFFFFF; border-left: 4px solid #FFB99F; border-radius: 14px; padding: 12px 16px; margin: 0 0 12px; }
pre.code { font: 13px/1.55 ui-monospace, "SF Mono", Menlo, monospace; background: #F1ECE4; border: 1px solid #DCD5CA; border-radius: 14px; padding: 12px 14px; white-space: pre-wrap; margin: 0 0 12px; }
code { font: 14px ui-monospace, "SF Mono", Menlo, monospace; } p code, li code { background: #F1ECE4; border: 1px solid #DCD5CA; border-radius: 6px; padding: 0 4px; }
hr { border: 0; border-top: 1px solid #DCD5CA; margin: 20px 0; }
a { color: #B4532F; text-decoration-color: rgba(180,83,47,.45); text-underline-offset: 3px; }
.mention { font-weight: 600; text-decoration: none; } figure { margin: 0 0 12px; } img { max-width: 100%; border-radius: 12px; } figcaption, .missing, .file { color: #556171; font-size: 13px; }
details { margin: 0 0 12px; } summary { cursor: default; }
.t-grey{color:#66707d}.t-brown{color:#9a5b2e}.t-orange{color:#b4532f}.t-yellow{color:#8f5f12}.t-green{color:#1f7a5b}.t-blue{color:#2f6fb5}.t-purple{color:#8f4fb0}.t-red{color:#b8324f}
mark{color:inherit;border-radius:3px;padding:0 2px}.h-grey{background:rgba(124,133,145,.16)}.h-brown{background:rgba(199,116,67,.18)}.h-orange{background:rgba(255,185,159,.45)}.h-yellow{background:rgba(232,178,64,.32)}.h-green{background:rgba(39,145,109,.16)}.h-blue{background:rgba(61,139,216,.16)}.h-purple{background:rgba(179,106,214,.16)}.h-red{background:rgba(217,96,127,.16)}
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
