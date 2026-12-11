// The current sync status, shared by the sidebar line and the settings panel.
// Starts listening to the `sync-status` event on first use.

import * as api from "./api";
import type { SyncStatus } from "./types";

export const sync = $state<{ status: SyncStatus | null }>({ status: null });

let started = false;

/** Load the status once and keep it current. Safe to call many times. */
export function watchSyncStatus(): void {
  if (started || typeof window === "undefined") return;
  started = true;
  api.onSyncStatus((s) => {
    sync.status = s;
  });
  api.getSyncStatus().then(
    (s) => {
      sync.status = s;
    },
    () => {},
  );
}
