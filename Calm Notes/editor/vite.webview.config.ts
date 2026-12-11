// Android WebView build: ONE classic script, dist/editor-webview.js (IIFE,
// everything bundled except Mermaid), plus dist/editor-webview.css and the
// Geist font files. Mermaid is copied next to it by scripts/copy-mermaid.mjs
// and loaded on first use (see src/mermaid.ts).
import { defineConfig } from "vite";

export default defineConfig({
  define: { __WEBVIEW__: "true" },
  build: {
    outDir: "dist",
    emptyOutDir: false,
    sourcemap: false,
    assetsInlineLimit: 0,
    lib: {
      entry: "src/webview.ts",
      formats: ["iife"],
      name: "CalmNotesEditor",
      fileName: () => "editor-webview.js",
      cssFileName: "editor-webview",
    },
    rollupOptions: {
      // The dynamic import("mermaid") is dead code here (__WEBVIEW__ is true);
      // keep it external so it can never be inlined by accident.
      external: ["mermaid"],
      output: { globals: { mermaid: "mermaid" } },
    },
  },
});
