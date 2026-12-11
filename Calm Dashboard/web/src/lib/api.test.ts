import { describe, expect, it } from "vitest";
import { api, ApiError, errorFrom } from "./api";
import { mockFetch } from "./fixtures/mockApi";

describe("errorFrom", () => {
  it("reads the {error: {kind, message}} shape", async () => {
    const e = await errorFrom(new Response(JSON.stringify({ error: { kind: "validation", message: "rollover_hour must be between 0 and 12" } }), { status: 422 }));
    expect(e).toBeInstanceOf(ApiError);
    expect(e.kind).toBe("validation");
    expect(e.message).toBe("rollover_hour must be between 0 and 12");
    expect(e.status).toBe(422);
  });
  it("falls back for other bodies", async () => {
    expect((await errorFrom(new Response("oops", { status: 500 }))).message).toBe("HTTP 500");
    expect((await errorFrom(new Response(JSON.stringify({ detail: [{ msg: "bad tz" }] }), { status: 422 }))).message).toBe("bad tz");
  });
});

describe("api against the fake backend", () => {
  const c = api(mockFetch);
  it("round-trips settings and surfaces the server's message", async () => {
    expect((await c.putSettings({ rollover_hour: 5 })).rollover_hour).toBe(5);
    expect((await c.getSettings()).rollover_hour).toBe(5);
    await expect(c.putSettings({ rollover_hour: 13 })).rejects.toThrow("rollover_hour must be between 0 and 12");
    await expect(c.putSettings({ tz_override: "Mars/Olympus" })).rejects.toThrow("unknown time zone");
  });
  it("adds, edits and removes commitments; lists wrapped or bare", async () => {
    const before = await c.listCommitments();
    const row = await c.createCommitment({ name: "Gym", project_id: "p-admin", period: "week", target_minutes: 180, plan_prefix: "Gym" });
    expect((await c.listCommitments()).length).toBe(before.length + 1);
    expect((await c.updateCommitment(row.id, { target_minutes: 120 })).target_minutes).toBe(120);
    await expect(c.updateCommitment(row.id, { target_minutes: 0 })).rejects.toThrow("target_minutes");
    await c.deleteCommitment(row.id);
    expect((await c.listCommitments()).length).toBe(before.length);
    expect((await c.listProjects()).map((p) => p.name)).toContain("Fjord Labs");
  });
});
