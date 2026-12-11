// Turns the shared design tokens (design/tokens.json at the suite root) into
// CSS custom properties in src/lib/styles/tokens.css, plus the list of themes
// this app offers in src/lib/styles/themes.json (for the Settings dropdown).
//
// Usage: node scripts/build-tokens.mjs <theme> [<theme> …]
// The first theme is the app's default. `npm run tokens` passes this app's
// list; it also runs automatically before `dev` and `build`.
//
// Output shape:
//   :root { --font-size-body: 17px; … }                       shared tokens
//   :root, :root[data-theme="daylight"] { --color-…; --sky-…; --shape-…; --font-family-… }
//   @media (prefers-color-scheme: dark) { …the same for each theme's night… }
//   :root[data-theme="paper"] { … }                            every other theme
// A theme's night only lists what changes; the rest carries over from its day.
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const tokensPath = resolve(here, "../../../design/tokens.json");
const outCss = resolve(here, "../src/lib/styles/tokens.css");
const outList = resolve(here, "../src/lib/styles/themes.json");
const tokens = JSON.parse(readFileSync(tokensPath, "utf8"));

const wanted = process.argv.slice(2);
if (wanted.length === 0) throw new Error("Name the themes this app offers, default first: build-tokens.mjs daylight paper");
for (const t of wanted) if (!tokens.themes[t]) throw new Error(`Unknown theme "${t}" (design/tokens.json has: ${Object.keys(tokens.themes).join(", ")})`);

/** Flatten {a:{b:"x"}} into [["a-b","x"]], skipping "$description" notes, labels and arrays. */
function flatten(obj, prefix = "") {
  return Object.entries(obj).flatMap(([key, value]) => {
    if (key.startsWith("$") || key === "label" || Array.isArray(value)) return [];
    const name = prefix ? `${prefix}-${key}` : key;
    return typeof value === "object" ? flatten(value, name) : [[name, value]];
  });
}

// Every theme's day must set the same variables (a theme that left one out
// would inherit the default theme's value), and a night may only change them.
const names = (o) => flatten(o).map(([n]) => n).sort().join(" ");
const dayNames = (id) => names({ ...tokens.themes[id].day, font: tokens.themes[id].font });
for (const id of wanted) {
  if (dayNames(id) !== dayNames(wanted[0])) throw new Error(`Theme "${id}" must set the same day tokens as "${wanted[0]}"`);
  const day = new Set(dayNames(id).split(" "));
  for (const [n] of flatten(tokens.themes[id].night)) if (!day.has(n)) throw new Error(`Theme "${id}" night sets ${n}, which its day lacks`);
}

const line = (indent) => ([name, value]) => `${indent}--${name}: ${value};`;
const shared = { ...tokens };
delete shared.themes;

function block(id, isDefault) {
  const t = tokens.themes[id];
  const sel = isDefault ? `:root,\n:root[data-theme="${id}"]` : `:root[data-theme="${id}"]`;
  const day = [...flatten(t.day), ...flatten({ font: t.font })];
  const night = flatten(t.night);
  const indented = sel.split("\n").map((s) => "  " + s).join("\n");
  return `/* ${t.label} */
${sel} {
${day.map(line("  ")).join("\n")}
}
@media (prefers-color-scheme: dark) {
${indented} {
${night.map(line("    ")).join("\n")}
  }
}
`;
}

const css = `/* GENERATED from design/tokens.json by scripts/build-tokens.mjs (themes: ${wanted.join(", ")}). Do not edit by hand. */
:root {
${flatten(shared).map(line("  ")).join("\n")}
  color-scheme: light dark;
}

${wanted.map((id, i) => block(id, i === 0)).join("\n")}`;

writeFileSync(outCss, css);
writeFileSync(outList, JSON.stringify(wanted.map((id) => ({ id, label: tokens.themes[id].label })), null, 2) + "\n");
console.log(`tokens.css and themes.json written (themes: ${wanted.join(", ")})`);
