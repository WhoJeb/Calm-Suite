// How things look: the Meridian swatches projects and tags are drawn in.
// Pure functions, unit-tested in look.test.ts.
//
// Stored colours are never rewritten. A colour picked before Meridian (any
// hex) is DRAWN as the nearest swatch, so old projects fit the palette; the
// picker only offers the swatches.

/** The twelve Meridian swatches (design/tokens.json → meridian.palette). */
export const SWATCHES: readonly { name: string; hex: string }[] = [
  { name: "Rose", hex: "#D9607F" },
  { name: "Blue", hex: "#3D8BD8" },
  { name: "Green", hex: "#27916D" },
  { name: "Violet", hex: "#B36AD6" },
  { name: "Terracotta", hex: "#CF6A50" },
  { name: "Ochre", hex: "#B87A22" },
  { name: "Teal", hex: "#2A9199" },
  { name: "Periwinkle", hex: "#7B7FE0" },
  { name: "Olive", hex: "#7E8A2E" },
  { name: "Orange", hex: "#C77443" },
  { name: "Leaf", hex: "#5E9E48" },
  { name: "Grey", hex: "#7C8591" },
];

/** For entries without a project. */
export const NO_PROJECT = "#7C8591";

function rgb(hex: string): [number, number, number] | null {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex.trim());
  if (!m) return null;
  const n = parseInt(m[1], 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

/**
 * The swatch a stored colour is drawn in: itself if it is a swatch, else the
 * nearest swatch by hue (greyish colours go to Grey). Nonsense → Grey.
 */
export function swatchFor(hex: string | null | undefined): string {
  const c = hex ? rgb(hex) : null;
  if (!c) return NO_PROJECT;
  const exact = SWATCHES.find((s) => s.hex.toLowerCase() === `#${hex!.trim().replace(/^#/, "").toLowerCase()}`);
  if (exact) return exact.hex;
  const [h, s] = hsl(c);
  if (s < 0.18) return NO_PROJECT;
  let best = SWATCHES[0].hex;
  let bestD = Infinity;
  for (const sw of SWATCHES) {
    if (sw.name === "Grey") continue;
    const [sh] = hsl(rgb(sw.hex)!);
    const d = Math.min(Math.abs(sh - h), 360 - Math.abs(sh - h));
    if (d < bestD) [best, bestD] = [sw.hex, d];
  }
  return best;
}

/** Hue (0–360) and saturation (0–1). */
function hsl([r, g, b]: [number, number, number]): [number, number] {
  const [R, G, B] = [r / 255, g / 255, b / 255];
  const max = Math.max(R, G, B);
  const min = Math.min(R, G, B);
  const l = (max + min) / 2;
  const d = max - min;
  if (d === 0) return [0, 0];
  const s = d / (1 - Math.abs(2 * l - 1));
  let h = max === R ? ((G - B) / d) % 6 : max === G ? (B - R) / d + 2 : (R - G) / d + 4;
  h *= 60;
  return [h < 0 ? h + 360 : h, s];
}
