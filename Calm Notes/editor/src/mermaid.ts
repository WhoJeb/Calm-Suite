// Mermaid previews, loaded only when a page actually has a Mermaid block.
//
// Mermaid is big (megabytes); most pages never use it. So it is NOT part of
// the main bundle:
//   - ES module build (Mac): `import("mermaid")` is a dynamic import, which
//     the Mac app's bundler turns into a separate chunk fetched on first use.
//   - WebView build (Android): an IIFE bundle can't split itself, so the
//     build copies Mermaid's own browser file next to it as
//     `dist/editor-mermaid.js`, and we add a <script> tag for it on first use.
//     (Recorded in spec.md "Decisions made while building".)
//
// Mermaid's render() isn't safe to run twice at once, so renders are queued.

import type { Theme } from "./types";

// Replaced at build time by Vite's `define` (true only in the WebView bundle).
declare const __WEBVIEW__: boolean;

interface MermaidApi {
  initialize(config: Record<string, unknown>): void;
  render(id: string, source: string): Promise<{ svg: string }>;
}

// Remember where the WebView bundle was loaded from while the script runs
// (document.currentScript is only set during that first synchronous run).
const scriptSrc: string | null =
  typeof document !== "undefined" && document.currentScript instanceof HTMLScriptElement ? document.currentScript.src : null;

let loading: Promise<MermaidApi> | null = null;

function loadScript(): Promise<MermaidApi> {
  return new Promise((resolve, reject) => {
    const existing = (window as unknown as { mermaid?: MermaidApi }).mermaid;
    if (existing) return resolve(existing);
    const s = document.createElement("script");
    s.src = scriptSrc ? new URL("editor-mermaid.js", scriptSrc).href : "editor-mermaid.js";
    s.onload = () => {
      const api = (window as unknown as { mermaid?: MermaidApi }).mermaid;
      if (api) resolve(api);
      else reject(new Error("mermaid did not load"));
    };
    s.onerror = () => reject(new Error("mermaid script failed to load"));
    document.head.appendChild(s);
  });
}

export function loadMermaid(): Promise<MermaidApi> {
  if (!loading) {
    loading = (__WEBVIEW__ ? loadScript() : import("mermaid").then((m) => m.default as unknown as MermaidApi)).catch((e) => {
      loading = null; // allow a retry later
      throw e;
    });
  }
  return loading;
}

let queue: Promise<unknown> = Promise.resolve();
let counter = 0;

/** Render `source` to an SVG string themed for `theme`. Rejects on a syntax error. */
export function renderMermaid(source: string, theme: Theme): Promise<string> {
  const job = queue.then(async () => {
    const mermaid = await loadMermaid();
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: "strict", // no click handlers or raw HTML from the diagram text
      theme: theme === "dark" ? "dark" : "neutral",
      fontFamily: "'Inter Variable', 'Inter', system-ui, sans-serif",
    });
    const { svg } = await mermaid.render(`calm-mermaid-${++counter}`, source);
    return svg;
  });
  queue = job.catch(() => undefined);
  return job;
}
