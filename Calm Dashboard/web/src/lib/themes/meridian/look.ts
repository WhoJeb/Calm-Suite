// What Meridian draws, worked out as plain data so it can be unit-tested: the
// nearest suite swatch for a project or calendar colour, the top strip's sync
// line split into its tones, and the shift laid out on the horizontal lanes
// (desktop) and the vertical day view (phone). The layouts only place these.

import { clock, eventShortTitle, hm } from "../../format";
import { gapOverlap } from "../../facts";
import { isHeldOut } from "../../shift";
import type { Snapshot, SourceName, SourceState } from "../../snapshot";
import { syncLine } from "../../status";
import { ms, shiftAxis, type Axis } from "../../time";

// ---- swatches -------------------------------------------------------------------

/** The twelve Meridian swatches (design/tokens.json → themes.meridian.day.palette). */
export const SWATCHES = {
  rose: "#D9607F",
  blue: "#3D8BD8",
  green: "#27916D",
  violet: "#B36AD6",
  terracotta: "#CF6A50",
  ochre: "#B87A22",
  teal: "#2A9199",
  periwinkle: "#7B7FE0",
  olive: "#7E8A2E",
  orange: "#C77443",
  leaf: "#5E9E48",
  grey: "#7C8591",
} as const;

const GREY = SWATCHES.grey;

function hsv(hex: string): { h: number; s: number; v: number } | null {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex.trim());
  if (!m) return null;
  const n = parseInt(m[1], 16);
  const r = ((n >> 16) & 255) / 255;
  const g = ((n >> 8) & 255) / 255;
  const b = (n & 255) / 255;
  const max = Math.max(r, g, b);
  const d = max - Math.min(r, g, b);
  let h = 0;
  if (d > 0) {
    if (max === r) h = ((g - b) / d) % 6;
    else if (max === g) h = (b - r) / d + 2;
    else h = (r - g) / d + 4;
    h = (h * 60 + 360) % 360;
  }
  return { h, s: max === 0 ? 0 : d / max, v: max };
}

const CHROMATIC = Object.values(SWATCHES)
  .filter((x) => x !== GREY)
  .map((hex) => ({ hex, h: hsv(hex)!.h }));

/**
 * The Meridian swatch nearest a colour by hue: a swatch maps to itself, greys
 * (and anything that isn't a 6-digit hex) map to grey. Every swatch takes dark ink.
 */
export function swatchFor(colour: string | null | undefined): string {
  const c = colour ? hsv(colour) : null;
  if (!c || c.s < 0.18 || c.v < 0.12) return GREY;
  let best = CHROMATIC[0];
  let bestD = Infinity;
  for (const sw of CHROMATIC) {
    const d = Math.min(Math.abs(c.h - sw.h), 360 - Math.abs(c.h - sw.h));
    if (d < bestD) {
      bestD = d;
      best = sw;
    }
  }
  return best.hex;
}

/** Screen-time apps take these in the order the snapshot lists them. */
const SCREEN_COLOURS = [SWATCHES.rose, SWATCHES.violet, SWATCHES.periwinkle, SWATCHES.teal];

export function screenColour(s: Snapshot, app: string): string {
  const i = s.screen?.apps.findIndex((a) => a.name === app) ?? -1;
  return i >= 0 && i < SCREEN_COLOURS.length ? SCREEN_COLOURS[i] : GREY;
}

// ---- the sync line ------------------------------------------------------------------

export type SyncTone = "live" | "stale" | "down";

/**
 * The top strip's freshness: "Synced 02:47" in the quiet ink, then the sources
 * that aren't live ("Notes stale" in ochre, "Calendar unavailable" in rose).
 * The dot takes the worst tone.
 */
export function syncParts(s: Snapshot, unreachable: boolean): { tone: SyncTone; lead: string; rest: { text: string; tone: SyncTone }[] } {
  const [first, ...more] = syncLine(s, unreachable).split(" · ");
  const lead = first[0].toUpperCase() + first.slice(1);
  if (/unreachable/.test(first)) {
    return { tone: "down", lead, rest: more.map((text) => ({ text, tone: "down" as const })) };
  }
  const rest = more.map((text) => ({ text, tone: (/unavailable/.test(text) ? "down" : "stale") as SyncTone }));
  const tone: SyncTone = rest.some((r) => r.tone === "down") ? "down" : rest.length ? "stale" : "live";
  return { tone, lead, rest };
}

/** "02:47" for the phone header: the sync (or "showing") time alone. */
export function syncTime(s: Snapshot, unreachable: boolean): string {
  return /\d\d:\d\d/.exec(syncLine(s, unreachable))?.[0] ?? "";
}

export function laneShown(s: Snapshot, src: Extract<SourceName, "calendar" | "screen">): boolean {
  if (src === "screen") return !!s.screen && s.sources.screen.state !== "not_connected";
  return s.sources.calendar.state !== "not_connected";
}

// ---- the shift, placed ----------------------------------------------------------------

/** A span on the axis as fractions (0–1) of its length. */
export interface Span {
  key: string;
  from: number;
  to: number;
}

export interface EntrySpan extends Span {
  title: string;
  /** Live for the running entry. */
  seconds: number;
  project: string | null;
  colour: string;
  running: boolean;
  /** Held out of totals (a stopped long timer): drawn outlined in ochre. */
  held: boolean;
}

export interface EventSpan extends Span {
  title: string;
  colour: string;
  /** past = outlined in the hairline; plan = a coming slot, dashed in its colour; missed = a past commitment slot with nothing tracked. */
  tone: "past" | "now" | "plan" | "missed";
}

export interface GapSpan extends Span {
  seconds: number;
  longest: boolean;
  /** "YouTube 0:48": the one overlap worth naming. */
  overlap: string | null;
}

export interface ScreenSpan extends Span {
  app: string;
  seconds: number;
  colour: string;
}

export interface ShiftPlan {
  axis: Axis;
  entries: EntrySpan[];
  events: EventSpan[];
  gaps: GapSpan[];
  screen: ScreenSpan[];
  /** Where now falls, or null outside the axis. */
  now: number | null;
}

/** Everything on the shift timeline, as fractions of the axis (active start → shift end). */
export function shiftPlan(s: Snapshot, now: number): ShiftPlan {
  const axis = shiftAxis(s);
  const len = axis.to - axis.from;
  const f = (t: number) => Math.min(1, Math.max(0, (t - axis.from) / len));
  const inAxis = (a: number, b: number) => b > axis.from && a < axis.to;
  const commitments = new Map(s.commitments.map((c) => [c.id, c]));

  const entries: EntrySpan[] = s.entries
    .map((e) => {
      const a = ms(e.start);
      const b = e.running || !e.end ? now : ms(e.end);
      return {
        key: e.id,
        from: f(a),
        to: f(b),
        a,
        b,
        title: e.description || e.project?.name || "No description",
        seconds: e.running ? Math.max(0, Math.floor((now - a) / 1000)) : e.seconds,
        project: e.project?.name ?? null,
        colour: swatchFor(e.project?.colour),
        running: e.running,
        held: isHeldOut(s, e),
      };
    })
    .filter((e) => inAxis(e.a, e.b))
    .map(({ a: _a, b: _b, ...e }) => e);

  const events: EventSpan[] = s.calendar.today
    .filter((e) => !e.all_day && inAxis(ms(e.start), ms(e.end)))
    .map((e) => {
      const c = e.commitment_id ? commitments.get(e.commitment_id) : undefined;
      const colour = swatchFor(c?.project?.colour ?? e.calendar.colour);
      const tone: EventSpan["tone"] = e.missed ? "missed" : e.status === "now" ? "now" : e.status === "past" ? "past" : "plan";
      // A past commitment slot reads as what it was ("Pachinko"); a coming one as the commitment ("Reading").
      const title = c && tone !== "past" && tone !== "missed" ? c.name : eventShortTitle(e.title, c?.name);
      return { key: e.id, from: f(ms(e.start)), to: f(ms(e.end)), title, colour, tone };
    });

  const gaps: GapSpan[] = s.gaps
    .filter((g) => inAxis(ms(g.start), ms(g.end)))
    .map((g) => {
      const o = gapOverlap(g);
      return {
        key: g.start,
        from: f(ms(g.start)),
        to: f(ms(g.end)),
        seconds: g.seconds,
        longest: g.longest,
        overlap: o ? `${o.label} ${hm(o.seconds)}` : null,
      };
    });

  const screen: ScreenSpan[] = (s.screen?.buckets ?? [])
    .filter((b) => inAxis(ms(b.start), ms(b.start) + b.seconds * 1000))
    .map((b) => ({
      key: `${b.start}:${b.app}`,
      from: f(ms(b.start)),
      to: f(ms(b.start) + b.seconds * 1000),
      app: b.app,
      seconds: b.seconds,
      colour: screenColour(s, b.app),
    }));

  return { axis, entries, events, gaps, screen, now: now >= axis.from && now <= axis.to ? f(now) : null };
}

// ---- panel freshness ---------------------------------------------------------------------

/** A card header's freshness note: "showing 02:31" (stale), "no data"; null when live or not connected (that card says so in one quiet line). */
export function freshNote(src: SourceState, tz: string): { tone: SyncTone; text: string } | null {
  switch (src.state) {
    case "live":
      return null;
    case "stale":
      return { tone: "stale", text: `showing ${src.as_of ? clock(src.as_of, tz) : "earlier"}` };
    case "unavailable":
      return { tone: "down", text: "no data" };
    default:
      return null;
  }
}
