// ES module build for the Mac app (SvelteKit + Vite): dist/notes-editor.js,
// dist/query.js and dist/notes-editor.css. Dependencies stay external — the
// app's own bundler includes them once and code-splits Mermaid on its own.
import { defineConfig } from "vite";
import pkg from "./package.json" with { type: "json" };

const deps = Object.keys(pkg.dependencies ?? {});

export default defineConfig({
  define: { __WEBVIEW__: "false" },
  build: {
    outDir: "dist",
    emptyOutDir: false,
    sourcemap: true,
    lib: {
      entry: { "notes-editor": "src/index.ts", query: "src/query-entry.ts" },
      formats: ["es"],
      cssFileName: "notes-editor",
    },
    rollupOptions: {
      // "prosemirror-view" and also "highlight.js/lib/core" etc.
      external: (id) => deps.some((d) => id === d || id.startsWith(`${d}/`)),
    },
  },
});
