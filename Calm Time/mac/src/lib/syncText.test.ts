import { describe, expect, it } from "vitest";
import { syncText } from "./syncText";
import type { SyncStatus } from "./types";

const base: SyncStatus = { mode: "local", last_synced_at: null, pending: 0, error: null, rejected: null, server_url: null, paired: false, device_name: null };

describe("syncText", () => {
  it("says what state sync is in", () => {
    expect(syncText(base)).toBe("Local only");
    expect(syncText({ ...base, mode: "offline", pending: 3, error: "can't reach the server" })).toBe("Offline — 3 changes waiting");
    expect(syncText({ ...base, mode: "offline", pending: 1, error: "x" })).toBe("Offline — 1 change waiting");
    expect(syncText({ ...base, mode: "synced", last_synced_at: new Date(2026, 11, 11, 10, 42).toISOString() })).toBe("Synced 10:42");
    expect(syncText({ ...base, mode: "offline" })).toBe("Not synced yet");
  });
});
