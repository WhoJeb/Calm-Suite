import { describe, expect, it } from "vitest";
import { fixture } from "./fixtures";
import { freshness, sourceStamp, syncLine } from "./status";

describe("syncLine", () => {
  it("names the latest live fetch and the stale sources", () => {
    expect(syncLine(fixture("friday")!, false)).toBe("synced 02:47 · Notes stale");
  });
  it("says when the dashboard itself is unreachable", () => {
    expect(syncLine(fixture("friday")!, true)).toBe("dashboard unreachable · showing 02:47");
  });
  it("says calm-server is unreachable when every connected source is stale", () => {
    expect(syncLine(fixture("stale")!, false)).toBe("calm-server unreachable · showing 02:31");
  });
  it("leaves out sources that aren't connected and names unavailable ones", () => {
    expect(syncLine(fixture("phase1")!, false)).toBe("synced 02:47");
    expect(syncLine(fixture("calendar-unavailable")!, false)).toBe("synced 02:47 · Notes stale · Calendar unavailable");
  });
});

describe("freshness", () => {
  const tz = "Australia/Sydney";
  it("is quiet when live", () => {
    expect(freshness({ state: "live", as_of: "2026-12-12T02:47:00+11:00", error: null }, "time", tz)).toEqual({ tone: "live", text: "", line: "" });
  });
  it("gives the cache time when stale", () => {
    const f = freshness({ state: "stale", as_of: "2026-12-12T02:31:00+11:00", error: "couldn't reach calm-server" }, "notes", tz);
    expect(f.text).toBe("stale · 02:31");
    expect(f.line).toBe("Couldn't reach calm-server · showing 02:31");
  });
  it("collapses not-connected to one quiet line", () => {
    expect(freshness({ state: "not_connected", as_of: null, error: null }, "calendar", tz)).toMatchObject({
      tone: "off",
      line: "Calendar not connected yet",
    });
  });
  it("says there's nothing cached when unavailable", () => {
    expect(freshness({ state: "unavailable", as_of: null, error: null }, "notes", tz).line).toBe(
      "Couldn't reach Notes. Nothing cached yet.",
    );
  });
});

describe("sourceStamp", () => {
  const tz = "Australia/Sydney";
  it("stamps a live source with its fetch time and the rest with their state", () => {
    const s = fixture("friday")!;
    expect(sourceStamp(s.sources.time, "time", tz)).toEqual({ tone: "live", text: "time 02:47" });
    expect(sourceStamp(s.sources.calendar, "calendar", tz)).toEqual({ tone: "live", text: "cal 02:47" });
    expect(sourceStamp(s.sources.notes, "notes", tz)).toEqual({ tone: "stale", text: "notes stale · 02:31" });
    expect(sourceStamp({ state: "not_connected", as_of: null, error: null }, "screen", tz)).toEqual({ tone: "off", text: "screen not connected" });
    expect(sourceStamp({ state: "unavailable", as_of: null, error: "x" }, "calendar", tz)).toEqual({ tone: "unavailable", text: "cal no data" });
    expect(sourceStamp({ state: "live", as_of: null, error: null }, "time", tz).text).toBe("time live");
  });
});
