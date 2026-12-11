// A static single-page build. The FastAPI backend serves web/build at "/" and
// falls back to index.html for any path that isn't /api/* or a file.
import adapter from "@sveltejs/adapter-static";
import { vitePreprocess } from "@sveltejs/vite-plugin-svelte";

/** @type {import('@sveltejs/kit').Config} */
const config = {
  preprocess: vitePreprocess(),
  kit: {
    adapter: adapter({ pages: "build", assets: "build", fallback: "index.html" }),
  },
};

export default config;
