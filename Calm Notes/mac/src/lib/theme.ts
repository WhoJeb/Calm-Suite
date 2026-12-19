// The look is Meridian, the suite's only theme (tokens.css, generated from
// design/tokens.json by `npm run tokens`). Light and dark follow macOS; the
// editor package needs to be told which, so this answers that.

/** Is macOS in dark mode right now? (The editor needs "light" | "dark".) */
export function systemDark(): boolean {
  return typeof matchMedia !== "undefined" && matchMedia("(prefers-color-scheme: dark)").matches;
}
