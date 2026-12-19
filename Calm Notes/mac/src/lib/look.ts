// Small helpers for how things look in the Meridian design: which swatch a
// page, a database or a row gets, and the short date words ("Sat 12 Dec").
// Pure; unit-tested in look.test.ts.

import { options } from "./filters";
import type { Page, Property, SelectOption } from "./types";

/** The twelve Meridian swatches (design/tokens.json → meridian.palette), as CSS variables of global.css. */
export const SWATCHES = [
  "var(--rose)", "var(--blue)", "var(--green)", "var(--violet)", "var(--terra)", "var(--ochre)",
  "var(--teal)", "var(--peri)", "var(--olive)", "var(--orange)", "var(--leaf)", "var(--grey)",
] as const;

/** A select option's colour name (Notion-style: grey, red, …) → a Meridian swatch; null when it has none. */
export function optionSwatch(colour: string | null | undefined): string | null {
  switch (colour) {
    case "red": case "pink": return "var(--rose)";
    case "orange": return "var(--terra)";
    case "yellow": return "var(--ochre)";
    case "green": return "var(--green)";
    case "blue": return "var(--blue)";
    case "purple": return "var(--violet)";
    case "brown": return "var(--orange)";
    case "teal": return "var(--teal)";
    case "grey": case "gray": return "var(--grey)";
    default: return null;
  }
}

/** A stable swatch for an id (pages and databases have no colour of their own). */
export function idSwatch(id: string): string {
  let h = 0;
  for (let i = 0; i < id.length; i++) h = (h * 31 + id.charCodeAt(i)) >>> 0;
  return SWATCHES[h % SWATCHES.length];
}

/**
 * The colour of a database row (the left bar in tables, boards, calendars):
 * its first coloured select value (a project, say) that isn't grey; else
 * its database's swatch.
 */
export function rowColour(row: Page, properties: Property[], databaseId?: string | null): string {
  for (const p of properties) {
    if (p.type !== "select") continue;
    const v = row.props?.[p.id];
    const o = options(p).find((x: SelectOption) => x.id === v);
    const sw = optionSwatch(o?.colour);
    if (sw && sw !== "var(--grey)") return sw;
  }
  return idSwatch(databaseId ?? row.database_id ?? row.id);
}

const DAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/** "2026-12-12" → "Sat 12 Dec" (with the year when it isn't `thisYear`). Anything else comes back as it was. */
export function shortDate(iso: string, thisYear = new Date().getFullYear()): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso);
  if (!m) return iso;
  const d = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 12);
  if (Number.isNaN(d.getTime())) return iso;
  const base = `${DAYS[d.getDay()]} ${d.getDate()} ${MONTHS[d.getMonth()]}`;
  return d.getFullYear() === thisYear ? base : `${base} ${d.getFullYear()}`;
}

/** A date value's words: "Sat 12 Dec", "Sat 12 Dec → Wed 16 Dec". */
export function dateRangeWords(text: string, thisYear?: number): string {
  return text
    .split(" → ")
    .map((part) => shortDate(part, thisYear))
    .join(" → ");
}

/** The plain glyphs new pages get by default ("¶", "■", "⌗" …): lists show a swatch square instead. */
const DEFAULT_GLYPHS = new Set(["¶", "■", "○", "▲", "◆", "◇", "●", "□", "⌗"]);

/** A page's own icon when someone chose one (an emoji, ★ …); null for the default glyphs. */
export function customIcon(icon: string | null | undefined): string | null {
  return icon && !DEFAULT_GLYPHS.has(icon) ? icon : null;
}
