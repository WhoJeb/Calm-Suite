// `npm run dev`: the demo page (demo/index.html) with a mock host.
import { defineConfig } from "vite";

export default defineConfig({
  root: "demo",
  define: { __WEBVIEW__: "false" },
  server: { port: 5199, strictPort: true, fs: { allow: [".."] } },
});
