// Freshness words shared by every theme: the top strip's sync line and each
// panel's "stale · 02:31".

import { capitalise, clock } from "./format";
import type { Snapshot, SourceName, SourceState } from "./snapshot";

const NAMES: Record<SourceName, string> = { time: "Time", calendar: "Calendar", notes: "Notes", screen: "Screen" };

export function sourceName(s: SourceName): string {
  return NAMES[s];
}

/**
 * The top strip's line: "synced 02:47 · Notes stale", or, when the dashboard
 * itself can't be reached, "dashboard unreachable · showing 02:47".
 * "synced" is the latest successful fetch from calm-server (the newest live as_of).
 */
export function syncLine(s: Snapshot, unreachable: boolean): string {
  const live = (Object.keys(s.sources) as SourceName[]).filter((k) => s.sources[k].state === "live");
  const times = live.map((k) => s.sources[k].as_of).filter((t): t is string => !!t).map((t) => Date.parse(t));
  const staleKeys = (Object.keys(s.sources) as SourceName[]).filter((k) => s.sources[k].state === "stale");
  // Nothing live: the newest cached fetch is what the page shows.
  const fallback = staleKeys.map((k) => s.sources[k].as_of).filter((t): t is string => !!t).map((t) => Date.parse(t));
  const synced = times.length ? Math.max(...times) : fallback.length ? Math.max(...fallback) : Date.parse(s.generated_at);
  if (unreachable) return `dashboard unreachable · showing ${clock(synced, s.tz)}`;
  const connected = (Object.keys(s.sources) as SourceName[]).filter((k) => s.sources[k].state !== "not_connected");
  if (!live.length && connected.length && staleKeys.length === connected.length)
    return `calm-server unreachable · showing ${clock(synced, s.tz)}`;
  const parts = [`synced ${clock(synced, s.tz)}`];
  const stale = staleKeys.map(sourceName);
  const gone = (Object.keys(s.sources) as SourceName[]).filter((k) => s.sources[k].state === "unavailable").map(sourceName);
  if (stale.length) parts.push(`${stale.join(", ")} stale`);
  if (gone.length) parts.push(`${gone.join(", ")} unavailable`);
  return parts.join(" · ");
}

export type FreshTone = "live" | "stale" | "unavailable" | "off";

export interface Freshness {
  tone: FreshTone;
  /** Header text: "" when live, "stale · 02:31", "no data", "not connected". */
  text: string;
  /** One quiet line for a panel with nothing to show, or the stale banner's opening. */
  line: string;
}

export function freshness(src: SourceState, name: SourceName, tz: string): Freshness {
  const n = sourceName(name);
  switch (src.state) {
    case "live":
      return { tone: "live", text: "", line: "" };
    case "stale": {
      const at = src.as_of ? clock(src.as_of, tz) : "earlier";
      return { tone: "stale", text: `stale · ${at}`, line: `${capitalise(src.error ?? `couldn't reach ${n}`)} · showing ${at}` };
    }
    case "unavailable":
      return { tone: "unavailable", text: "no data", line: `${capitalise(src.error ?? `couldn't reach ${n}`)}. Nothing cached yet.` };
    default:
      return { tone: "off", text: "not connected", line: `${n} not connected yet` };
  }
}

const SHORT: Record<SourceName, string> = { time: "time", calendar: "cal", notes: "notes", screen: "screen" };

/**
 * A compact source stamp for dense panel headers and status bars:
 * "time 02:47" (live, with its fetch time), "notes stale · 02:31",
 * "cal no data", "screen not connected".
 */
export function sourceStamp(src: SourceState, name: SourceName, tz: string): { tone: FreshTone; text: string } {
  const n = SHORT[name];
  const f = freshness(src, name, tz);
  if (f.tone === "live") return { tone: "live", text: src.as_of ? `${n} ${clock(src.as_of, tz)}` : `${n} live` };
  return { tone: f.tone, text: `${n} ${f.text}` };
}
