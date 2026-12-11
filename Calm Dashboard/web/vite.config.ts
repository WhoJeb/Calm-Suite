import { defineConfig } from "vite";
import { sveltekit } from "@sveltejs/kit/vite";

// `npm run dev` proxies the API to a locally running dashboard backend, so the
// page is always same-origin, exactly as in production.
export default defineConfig({
  plugins: [sveltekit()],
  server: {
    host: "127.0.0.1",
    port: 5178,
    proxy: { "/api": "http://127.0.0.1:8788" },
  },
});
