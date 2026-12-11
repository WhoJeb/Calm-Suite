// Unit tests. Pure modules (positions, rich text, query, formula, rows <-> doc)
// run in plain Node; tests that mount a real EditorView opt into a fake DOM
// with a `// @vitest-environment happy-dom` comment at the top of the file.
import { defineConfig } from "vitest/config";

export default defineConfig({
  define: { __WEBVIEW__: "false" },
  test: {
    include: ["test/**/*.test.ts"],
    environment: "node",
  },
});
