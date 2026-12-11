// Words for the sync status (pure, so it can be tested).

import type { SyncStatus } from "./types";

/** "just now", "5 min ago", "2 h ago", "3 days ago". */
export function ago(iso: string | null, now: Date = new Date()): string | null {
  if (!iso) return null;
  const t = Date.parse(iso);
  if (Number.isNaN(t)) return null;
  const s = Math.max(0, Math.round((now.getTime() - t) / 1000));
  if (s < 60) return "just now";
  const m = Math.round(s / 60);
  if (m < 60) return `${m} min ago`;
  const h = Math.round(m / 60);
  if (h < 48) return `${h} h ago`;
  return `${Math.round(h / 24)} days ago`;
}

function waiting(n: number): string {
  return n === 1 ? "1 change waiting" : `${n} changes waiting`;
}

/** One short line for the bottom of the sidebar. */
export function syncLine(s: SyncStatus | null, now: Date = new Date()): string {
  if (!s) return "";
  switch (s.state) {
    case "unpaired":
      return "Not syncing";
    case "syncing":
      return "Syncing…";
    case "offline":
      return s.pending_count > 0 ? `Offline · ${waiting(s.pending_count)}` : "Offline";
    case "error":
      return "Sync problem";
    case "idle": {
      if (s.pending_count > 0) return waiting(s.pending_count);
      const when = ago(s.last_synced_at, now);
      return when ? `Synced ${when}` : "Synced";
    }
  }
}
