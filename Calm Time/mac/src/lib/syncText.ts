// The one-line sync status: "Synced 10:42", "Offline — 3 changes waiting",
// "Local only". Pure, tested in syncText.test.ts.

import { clock } from "./format";
import type { SyncStatus } from "./types";

const changes = (n: number) => `${n} change${n === 1 ? "" : "s"} waiting`;

export function syncText(s: SyncStatus): string {
  switch (s.mode) {
    case "local":
      return "Local only";
    case "syncing":
      return "Syncing…";
    case "synced":
      return s.last_synced_at ? `Synced ${clock(s.last_synced_at)}` : "Synced";
    case "offline":
      if (!s.last_synced_at && !s.error) return s.pending ? `Not synced yet — ${changes(s.pending)}` : "Not synced yet";
      return s.pending ? `Offline — ${changes(s.pending)}` : "Offline";
  }
}
