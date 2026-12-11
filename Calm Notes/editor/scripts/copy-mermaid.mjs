// Copies Mermaid's own browser build next to the WebView bundle, so the
// Android app ships it as an asset and the editor loads it only when a page
// has a Mermaid block (src/mermaid.ts).
import { copyFileSync, mkdirSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";

const require = createRequire(import.meta.url);
const pkgDir = dirname(require.resolve("mermaid/package.json"));
mkdirSync("dist", { recursive: true });
copyFileSync(join(pkgDir, "dist", "mermaid.min.js"), join("dist", "editor-mermaid.js"));
console.log("copied mermaid.min.js -> dist/editor-mermaid.js");
