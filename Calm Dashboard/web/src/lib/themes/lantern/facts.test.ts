import { describe, expect, it } from "vitest";
import { fixture } from "../../fixtures";
import { live, ms } from "../../time";
import { gapFacts, goalSegments, nightRows, streakRows, tonightRows, type Part } from "./facts";

const NOW = ms("2026-12-12T02:48:00+11:00");
const text = (parts: Part[]) => parts.map((p) => (typeof p === "string" ? p : p.b)).join("");

describe("gapFacts (Friday)", () => {
  const facts = gapFacts(fixture("friday")!);
  it("says what the mockup says", () => {
    expect(facts.map((f) => f.key)).toEqual(["2:03", "0:00", "9:12", "1:12", "+32%"]);
    expect(facts.map((f) => f.red)).toEqual([true, false, true, false, false]);
    expect(text(facts[0].parts)).toBe("Untracked, 23:55–01:58. Longest tonight. YouTube ran 48m inside it.");
    expect(text(facts[1].parts)).toBe("Reading tracked at the 19:00 Pachinko slot. This week planned 3:30, tracked 0:45.");
    expect(text(facts[2].parts)).toBe("Thu Fjord Labs · deploy timer, overnight to 07:40 Fri. Flagged, held out of totals.");
    expect(text(facts[3].parts)).toBe("YouTube today, 0:48 after midnight. Instagram 0:24.");
    expect(text(facts[4].parts)).toBe("YouTube week 6:50 vs 5:10. After midnight this week: 9:20 work.");
  });
  it("fills with the other gaps when there's no screen or calendar", () => {
    const f = gapFacts(fixture("phase1")!);
    expect(f.map((x) => x.key)).toEqual(["2:03", "9:12", "0:50", "1:45", "1:35"]);
    expect(text(f[0].parts)).toBe("Untracked, 23:55–01:58. Longest tonight.");
    expect(text(f[4].parts)).toBe("Untracked, 20:35–22:10.");
  });
  it("mentions a long calendar overlap when there's no screen time", () => {
    const s = fixture("no-screen")!;
    const f = gapFacts({ ...s, flags: [], commitments: [] });
    expect(f.map((x) => text(x.parts))).toContain("Untracked, 20:35–22:10. Call · Mikkel was on the calendar.");
  });
  it("is empty with nothing to say", () => {
    const s = fixture("phase1")!;
    expect(gapFacts({ ...s, gaps: [], flags: [], totals: { ...s.totals, week: { ...s.totals.week, after_midnight: 0 } } })).toEqual([]);
  });
});

describe("streakRows", () => {
  it("lists running streaks, the daily goal, then lapsed commitments", () => {
    expect(streakRows(fixture("friday")!)).toEqual([
      { label: "Norwegian", value: "23 days", tone: "plain", sub: null },
      { label: "Daily goal", value: "1 · best 9", tone: "plain", sub: null },
      { label: "Reading", value: "3 days off", tone: "red", sub: "last tracked Tue 8 Dec" },
    ]);
  });
});

describe("tonight and nights", () => {
  const s = fixture("friday")!;
  it("lists projects with time tonight plus zero-time commitment projects", () => {
    const rows = tonightRows(s, live(s, NOW));
    expect(rows.map((r) => [r.project.name, r.seconds, r.dim])).toEqual([
      ["Fjord Labs", 13800, false],
      ["Calm Suite", 9300, false],
      ["Norwegian", 2700, false],
      ["Reading", 0, true],
    ]);
    const seg = goalSegments(rows, 28800);
    expect(seg.map((x) => +(x.fraction * 100).toFixed(1))).toEqual([47.9, 32.3, 9.4]);
  });
  it("draws weekday bars with the goal tick at 80%", () => {
    const n = nightRows(s, live(s, NOW));
    expect(n.tick).toBeCloseTo(0.8);
    expect(n.rows.map((r) => r.label)).toEqual(["Mon", "Tue", "Wed", "Thu", "Fri"]);
    expect(n.rows.map((r) => +(r.fraction * 100).toFixed(1))).toEqual([76.7, 82.5, 60.8, 85, 71.7]);
    expect(n.rows.at(-1)!.today).toBe(true);
  });
  it("grows today's bar while the timer runs", () => {
    const n = nightRows(s, live(s, NOW + 600_000));
    expect(n.rows.at(-1)!.seconds).toBe(26400);
  });
});

describe("gapFacts without the gaps (Logbook lists them in its ledger)", () => {
  it("keeps the other facts", () => {
    const f = gapFacts(fixture("friday")!, { gaps: false, max: 4 });
    expect(f.map((x) => x.key)).toEqual(["0:00", "9:12", "1:12", "+32%"]);
    const p = gapFacts(fixture("phase1")!, { gaps: false });
    expect(p.map((x) => x.key)).toEqual(["9:12", "0:50"]);
  });
});
