import { describe, expect, it } from "vitest";
import { ago, dateWithDay, dayLabel, snippetParts, syncLine, wordCount } from "./format";

describe("format", () => {
  it("labels days", () => {
    expect(dayLabel("2026-12-11")).toBe("Fri 11 Dec");
    expect(dateWithDay("2026-12-14")).toBe("2026-12-14 Mon");
  });
  it("says how long ago", () => {
    const now = new Date("2026-12-11T12:00:00Z");
    expect(ago("2026-12-11T11:59:50Z", now)).toBe("just now");
    expect(ago("2026-12-11T11:58:00Z", now)).toBe("2m ago");
    expect(ago("2026-12-11T09:00:00Z", now)).toBe("3h ago");
    expect(ago("2026-12-07T12:00:00Z", now)).toBe("4d ago");
  });
  it("counts words", () => {
    expect(wordCount("We agreed — the board  should group")).toBe(6);
  });
  it("splits search snippets", () => {
    expect(snippetParts("…prune the «roses» now…")).toEqual([{ text: "…prune the ", hit: false }, { text: "roses", hit: true }, { text: " now…", hit: false }]);
  });
  it("describes sync", () => {
    expect(syncLine({ state: "unpaired", last_synced_at: null, pending_count: 3 })).toBe("Only on this Mac · 3 waiting");
    expect(syncLine({ state: "offline", last_synced_at: null, pending_count: 0 })).toBe("Offline");
    expect(syncLine({ state: "idle", last_synced_at: null, pending_count: 0 })).toBe("Synced with Tower");
  });
});
