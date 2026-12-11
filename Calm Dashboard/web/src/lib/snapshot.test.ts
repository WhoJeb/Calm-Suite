import { describe, expect, it, vi } from "vitest";
import { fixture } from "./fixtures";
import { fetchSnapshot, snapshotUrl, startFeed, type FeedState, type Snapshot } from "./snapshot";

describe("snapshotUrl", () => {
  it("passes tz and now", () => {
    expect(snapshotUrl()).toBe("/api/snapshot");
    expect(snapshotUrl({ tz: "Australia/Sydney", now: "2026-12-12T02:48:00+11:00" })).toBe(
      "/api/snapshot?tz=Australia%2FSydney&now=2026-12-12T02%3A48%3A00%2B11%3A00",
    );
  });
});

describe("fetchSnapshot", () => {
  it("returns the body on 200 and throws otherwise", async () => {
    const s = fixture("friday")!;
    const ok = vi.fn(async () => new Response(JSON.stringify(s), { status: 200 }));
    await expect(fetchSnapshot({ fetch: ok as unknown as typeof fetch })).resolves.toMatchObject({ version: 1 });
    const bad = vi.fn(async () => new Response("nope", { status: 502 }));
    await expect(fetchSnapshot({ fetch: bad as unknown as typeof fetch })).rejects.toThrow("502");
    const junk = vi.fn(async () => new Response("{}", { status: 200 }));
    await expect(fetchSnapshot({ fetch: junk as unknown as typeof fetch })).rejects.toThrow("bad shape");
  });
});

describe("startFeed", () => {
  it("refreshes on the interval and keeps the last good snapshot when a refresh fails", async () => {
    let tick: () => void = () => {};
    const states: FeedState[] = [];
    const a = fixture("friday")!;
    const b = { ...a, generated_at: "2026-12-12T02:48:30+11:00" } as Snapshot;
    const results: (Snapshot | Error)[] = [a, new Error("down"), b];
    let clock = 1000;
    const stop = startFeed(
      async () => {
        const r = results.shift()!;
        if (r instanceof Error) throw r;
        return r;
      },
      (s) => states.push(s),
      {
        intervalMs: 30_000,
        now: () => clock,
        setInterval: ((fn: () => void) => ((tick = fn), 1)) as unknown as typeof setInterval,
        clearInterval: (() => {}) as typeof clearInterval,
      },
    );
    await vi.waitFor(() => expect(states).toHaveLength(1));
    expect(states[0]).toEqual({ snapshot: a, receivedAt: 1000, unreachable: false });

    clock = 31_000;
    tick();
    await vi.waitFor(() => expect(states).toHaveLength(2));
    expect(states[1]).toEqual({ snapshot: a, receivedAt: 1000, unreachable: true });

    clock = 61_000;
    tick();
    await vi.waitFor(() => expect(states).toHaveLength(3));
    expect(states[2]).toEqual({ snapshot: b, receivedAt: 61_000, unreachable: false });
    stop();
  });
});
