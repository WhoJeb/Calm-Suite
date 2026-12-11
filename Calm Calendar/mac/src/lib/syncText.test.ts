import { describe, expect, it } from "vitest";
import { ago, syncLine } from "./syncText";
import type { SyncStatus } from "./types";

const base: SyncStatus = {
  state: "idle", last_synced_at: null, pending_count: 0, message: null,
  server_url: "http://127.0.0.1:8787", device_name: "mac", device_id: "d", paired: true,
};
const now = new Date("2026-12-11T10:00:00Z");

describe("syncText", () => {
  it("says how long ago", () => {
    expect(ago("2026-12-11T09:59:30Z", now)).toBe("just now");
    expect(ago("2026-12-11T09:55:00Z", now)).toBe("5 min ago");
    expect(ago("2026-12-11T07:00:00Z", now)).toBe("3 h ago");
    expect(ago("2026-12-08T10:00:00Z", now)).toBe("3 days ago");
    expect(ago(null, now)).toBeNull();
  });

  it("describes each state", () => {
    expect(syncLine({ ...base, last_synced_at: "2026-12-11T09:58:00Z" }, now)).toBe("Synced 2 min ago");
    expect(syncLine({ ...base, pending_count: 1 }, now)).toBe("1 change waiting");
    expect(syncLine({ ...base, state: "offline", pending_count: 3 }, now)).toBe("Offline · 3 changes waiting");
    expect(syncLine({ ...base, state: "syncing" }, now)).toBe("Syncing…");
    expect(syncLine({ ...base, state: "unpaired", paired: false }, now)).toBe("Not syncing");
    expect(syncLine({ ...base, state: "error" }, now)).toBe("Sync problem");
    expect(syncLine(null, now)).toBe("");
  });
});
