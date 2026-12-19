import { describe, expect, it } from "vitest";
import { fixture } from "../../fixtures";
import { tokensFor } from "../types";
import { meridianDark, meridianLight } from "./tokens";
import { freshNote, laneShown, shiftPlan, swatchFor, SWATCHES, syncParts, syncTime } from "./look";
import type { Theme } from "../types";

const NOW = Date.parse("2026-12-12T02:48:00+11:00");

describe("swatchFor", () => {
  it("keeps a swatch as it is", () => {
    for (const hex of Object.values(SWATCHES)) expect(swatchFor(hex)).toBe(hex);
    expect(swatchFor("#d9607f")).toBe(SWATCHES.rose);
  });
  it("maps the Friday projects to the nearest swatch by hue", () => {
    expect(swatchFor("#5A6C9A")).toBe(SWATCHES.blue); // Fjord Labs
    expect(swatchFor("#4C8063")).toBe(SWATCHES.green); // Norwegian
    expect(swatchFor("#7C5C99")).toBe(SWATCHES.violet); // Reading
    expect(swatchFor("#B8592F")).toBe(SWATCHES.orange); // Calm Suite
  });
  it("sends greys, near-black and anything unreadable to grey", () => {
    expect(swatchFor("#6C6F72")).toBe(SWATCHES.grey);
    expect(swatchFor("#111111")).toBe(SWATCHES.grey);
    expect(swatchFor("red")).toBe(SWATCHES.grey);
    expect(swatchFor(null)).toBe(SWATCHES.grey);
  });
});

describe("syncParts", () => {
  it("Friday: synced, Notes stale in ochre", () => {
    const p = syncParts(fixture("friday")!, false);
    expect(p).toEqual({ tone: "stale", lead: "Synced 02:47", rest: [{ text: "Notes stale", tone: "stale" }] });
    expect(syncTime(fixture("friday")!, false)).toBe("02:47");
  });
  it("all live is quiet; an unavailable source is rose", () => {
    expect(syncParts(fixture("phase1")!, false)).toEqual({ tone: "live", lead: "Synced 02:47", rest: [] });
    const p = syncParts(fixture("calendar-unavailable")!, false);
    expect(p.tone).toBe("down");
    expect(p.rest.map((r) => [r.text, r.tone])).toEqual([
      ["Notes stale", "stale"],
      ["Calendar unavailable", "down"],
    ]);
  });
  it("unreachable: the whole line is rose", () => {
    const p = syncParts(fixture("friday")!, true);
    expect(p.tone).toBe("down");
    expect(p.lead).toBe("Dashboard unreachable");
    expect(syncTime(fixture("friday")!, true)).toBe("02:47");
    expect(syncParts(fixture("stale")!, false).lead).toBe("Calm-server unreachable");
  });
});

describe("freshNote", () => {
  it("says showing HH:MM when stale, nothing when live or not connected", () => {
    const s = fixture("friday")!;
    expect(freshNote(s.sources.notes, s.tz)).toEqual({ tone: "stale", text: "showing 02:31" });
    expect(freshNote(s.sources.time, s.tz)).toBeNull();
    expect(freshNote({ state: "not_connected", as_of: null, error: null }, s.tz)).toBeNull();
    expect(freshNote({ state: "unavailable", as_of: null, error: "x" }, s.tz)).toEqual({ tone: "down", text: "no data" });
  });
});

describe("shiftPlan (Friday)", () => {
  const s = fixture("friday")!;
  const p = shiftPlan(s, NOW);
  it("spans 13:30 → 06:00 with now at 02:48", () => {
    expect(p.axis.from).toBe(Date.parse("2026-12-11T13:30:00+11:00"));
    expect(p.axis.to).toBe(Date.parse("2026-12-12T06:00:00+11:00"));
    expect(p.now).toBeCloseTo(13.3 / 16.5, 5);
  });
  it("draws every entry in its swatch, the running one up to now", () => {
    expect(p.entries.map((e) => [e.title, e.colour, e.running])).toEqual([
      ["Ch. 7 — modal verbs", SWATCHES.green, false],
      ["Invoice export endpoint", SWATCHES.blue, false],
      ["Review + deploy", SWATCHES.blue, false],
      ["Tower deploy fix", SWATCHES.orange, false],
      ["Dashboard design read", SWATCHES.orange, true],
    ]);
    const run = p.entries[4];
    expect(run.to).toBeCloseTo(p.now!, 5);
    expect(run.seconds).toBe(3000);
  });
  it("names past commitment slots by what they were and coming ones by the commitment", () => {
    expect(p.events.map((e) => [e.title, e.tone])).toEqual([
      ["Norwegian lesson", "past"],
      ["Pachinko", "missed"],
      ["Call · Mikkel", "past"],
      ["Reading", "plan"],
    ]);
    expect(p.events[3].colour).toBe(SWATCHES.violet); // the Reading project's colour
  });
  it("marks the longest gap and names what overlapped it", () => {
    expect(p.gaps.map((g) => [g.seconds, g.longest, g.overlap])).toEqual([
      [2100, false, "Instagram 0:12"],
      [6300, false, "YouTube 0:24"],
      [5700, false, "Call · Mikkel 0:30"],
      [7380, true, "YouTube 0:48"],
    ]);
  });
  it("colours screen time by app", () => {
    expect(p.screen.map((b) => [b.app, b.colour])).toEqual([
      ["Instagram", SWATCHES.violet],
      ["YouTube", SWATCHES.rose],
      ["YouTube", SWATCHES.rose],
      ["Instagram", SWATCHES.violet],
    ]);
  });
  it("hides the calendar and screen lanes when they aren't connected", () => {
    expect(laneShown(s, "calendar")).toBe(true);
    expect(laneShown(s, "screen")).toBe(true);
    const p1 = fixture("phase1")!;
    expect(laneShown(p1, "calendar")).toBe(false);
    expect(laneShown(p1, "screen")).toBe(false);
  });
});

describe("tokensFor", () => {
  const theme = { id: "meridian", name: "Meridian", tokens: meridianDark, light: meridianLight } as unknown as Theme;
  it("follows the system preference for a theme with light tokens", () => {
    expect(tokensFor(theme, false)).toBe(meridianDark);
    expect(tokensFor(theme, true)).toBe(meridianLight);
    expect(tokensFor({ ...theme, light: undefined }, true)).toBe(meridianDark);
  });
});
