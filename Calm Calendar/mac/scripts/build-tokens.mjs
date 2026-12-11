// Turns the shared design tokens (design/tokens.json at the suite root) into
// CSS custom properties in src/lib/styles/tokens.css.
//
// Run with `npm run tokens`. It also runs automatically before `dev` and
// `build`, so editing tokens.json and restarting is enough.
//
// Output shape:
//   :root { --color-background: #EFE9DF; ... --font-size-body: 17px; ... }
//   @media (prefers-color-scheme: dark) { :root { --color-background: #1B1916; ... } }
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const tokensPath = resolve(here, "../../../design/tokens.json");
const outPath = resolve(here, "../src/lib/styles/tokens.css");
const tokens = JSON.parse(readFileSync(tokensPath, "utf8"));

/** Flatten {a:{b:"x"}} into [["a-b","x"]], skipping "$description" notes and arrays. */
function flatten(obj, prefix = "") {
  return Object.entries(obj).flatMap(([key, value]) => {
    if (key.startsWith("$") || Array.isArray(value)) return [];
    const name = prefix ? `${prefix}-${key}` : key;
    return typeof value === "object" ? flatten(value, name) : [[name, value]];
  });
}

const line = ([name, value]) => `  --${name}: ${value};`;
const { day, night } = tokens.color;
const rest = { ...tokens };
delete rest.color;

const css = `/* GENERATED from design/tokens.json by scripts/build-tokens.mjs. Do not edit by hand. */
:root {
${flatten(day, "color").map(line).join("\n")}
${flatten(rest).map(line).join("\n")}
  color-scheme: light dark;
}

/* Warm Night: follows the system's dark mode setting. */
@media (prefers-color-scheme: dark) {
  :root {
${flatten(night, "color").map((e) => "  " + line(e)).join("\n")}
  }
}
`;
writeFileSync(outPath, css);
console.log(`tokens.css written (${outPath})`);
