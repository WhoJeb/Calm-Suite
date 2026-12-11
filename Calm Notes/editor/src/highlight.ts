// Syntax highlighting for code blocks.
//
// highlight.js turns source into HTML like `<span class="hljs-keyword">const</span>`.
// We don't want its HTML in the document (the code block's content must stay
// plain text), so we read that HTML back into (from, to, class) ranges and
// draw them as inline decorations over the text. Colours come from CSS
// variables in editor.css, so the same classes work in day and night themes.
//
// We import highlight.js "core" plus a hand-picked set of languages instead
// of the full build: the full build is ~1 MB, this is a small fraction.

import hljs from "highlight.js/lib/core";
import bash from "highlight.js/lib/languages/bash";
import css from "highlight.js/lib/languages/css";
import go from "highlight.js/lib/languages/go";
import javascript from "highlight.js/lib/languages/javascript";
import json from "highlight.js/lib/languages/json";
import kotlin from "highlight.js/lib/languages/kotlin";
import markdown from "highlight.js/lib/languages/markdown";
import python from "highlight.js/lib/languages/python";
import rust from "highlight.js/lib/languages/rust";
import sql from "highlight.js/lib/languages/sql";
import swift from "highlight.js/lib/languages/swift";
import typescript from "highlight.js/lib/languages/typescript";
import xml from "highlight.js/lib/languages/xml";
import yaml from "highlight.js/lib/languages/yaml";
import type { Node as PMNode } from "prosemirror-model";
import { Plugin, PluginKey } from "prosemirror-state";
import { Decoration, DecorationSet } from "prosemirror-view";

const REGISTERED: Record<string, Parameters<typeof hljs.registerLanguage>[1]> = {
  bash,
  css,
  go,
  javascript,
  json,
  kotlin,
  markdown,
  python,
  rust,
  sql,
  swift,
  typescript,
  xml,
  yaml,
};
for (const [name, lang] of Object.entries(REGISTERED)) hljs.registerLanguage(name, lang);

/** Languages offered by the picker: [stored value, label]. "" = plain text. */
export const LANGUAGES: [string, string][] = [
  ["", "Plain text"],
  ["typescript", "TypeScript"],
  ["javascript", "JavaScript"],
  ["python", "Python"],
  ["rust", "Rust"],
  ["kotlin", "Kotlin"],
  ["swift", "Swift"],
  ["go", "Go"],
  ["json", "JSON"],
  ["yaml", "YAML"],
  ["bash", "Shell"],
  ["sql", "SQL"],
  ["css", "CSS"],
  ["html", "HTML"],
  ["markdown", "Markdown"],
  ["table", "Table"],
];

const ALIASES: Record<string, string> = { ts: "typescript", js: "javascript", py: "python", sh: "bash", shell: "bash", html: "xml", md: "markdown", yml: "yaml", kt: "kotlin", rs: "rust" };

export function languageLabel(lang: string): string {
  return LANGUAGES.find(([v]) => v === lang)?.[1] ?? (lang || "Plain text");
}

export interface TokenRange {
  from: number;
  to: number;
  className: string;
}

const ENTITIES: Record<string, string> = { "&amp;": "&", "&lt;": "<", "&gt;": ">", "&quot;": '"', "&#x27;": "'", "&#39;": "'" };

/**
 * Highlight `code` and return class ranges (offsets into `code`). Works
 * without a DOM: we scan highlight.js's HTML with a tiny tag/entity reader.
 */
export function highlightRanges(code: string, language: string): TokenRange[] {
  const lang = ALIASES[language] ?? language;
  if (!lang || !hljs.getLanguage(lang)) return [];
  let html: string;
  try {
    html = hljs.highlight(code, { language: lang, ignoreIllegals: true }).value;
  } catch {
    return [];
  }
  const ranges: TokenRange[] = [];
  const stack: { className: string; from: number }[] = [];
  let offset = 0;
  let i = 0;
  while (i < html.length) {
    if (html.startsWith("<span", i)) {
      const end = html.indexOf(">", i);
      const cls = /class="([^"]*)"/.exec(html.slice(i, end))?.[1] ?? "";
      stack.push({ className: cls, from: offset });
      i = end + 1;
    } else if (html.startsWith("</span>", i)) {
      const open = stack.pop();
      if (open && open.className && offset > open.from) ranges.push({ from: open.from, to: offset, className: open.className });
      i += 7;
    } else if (html[i] === "&") {
      const semi = html.indexOf(";", i);
      const entity = html.slice(i, semi + 1);
      offset += (ENTITIES[entity] ?? entity).length;
      i = semi + 1;
    } else {
      offset++;
      i++;
    }
  }
  return ranges;
}

const cache = new Map<string, TokenRange[]>();

function rangesFor(node: PMNode): TokenRange[] {
  const lang = String(node.attrs.data?.language ?? "");
  const key = `${lang}\u0000${node.textContent}`;
  let r = cache.get(key);
  if (!r) {
    r = highlightRanges(node.textContent, lang);
    if (cache.size > 200) cache.clear(); // a small, simple cache
    cache.set(key, r);
  }
  return r;
}

function build(doc: PMNode): DecorationSet {
  const decos: Decoration[] = [];
  doc.forEach((node, pos) => {
    if (node.type.name !== "code") return;
    for (const r of rangesFor(node)) {
      decos.push(Decoration.inline(pos + 1 + r.from, pos + 1 + r.to, { class: r.className }));
    }
  });
  return DecorationSet.create(doc, decos);
}

export const highlightKey = new PluginKey("calm-highlight");

export function highlightPlugin(): Plugin {
  return new Plugin({
    key: highlightKey,
    state: {
      init: (_c, state) => build(state.doc),
      apply: (tr, old) => (tr.docChanged ? build(tr.doc) : old),
    },
    props: { decorations: (state) => highlightKey.getState(state) },
  });
}
