// The page's live state: the last good snapshot, when it arrived, whether the
// latest refresh failed, and a "now" that ticks every second from the
// snapshot's generated_at (so a fake now keeps moving). Themes read `feed.now`.

import { startFeed, type Snapshot } from "./snapshot";
import { liveNow } from "./time";

class Feed {
  snapshot = $state<Snapshot | null>(null);
  receivedAt = $state(0);
  unreachable = $state(false);
  /** True once the first load has failed with nothing to show. */
  failedFirst = $state(false);
  client = $state(Date.now());

  get now(): number {
    return this.snapshot ? liveNow(this.snapshot.generated_at, this.receivedAt, this.client) : this.client;
  }

  /** Start refreshing (every 30 s) and ticking (every second). Returns a stop function. */
  start(load: () => Promise<Snapshot>, intervalMs?: number): () => void {
    const stopFeed = startFeed(
      load,
      (st) => {
        if (st.snapshot !== this.snapshot) {
          this.snapshot = st.snapshot;
          this.receivedAt = st.receivedAt;
        }
        this.unreachable = st.unreachable && !!st.snapshot;
        this.failedFirst = st.unreachable && !st.snapshot;
        this.client = Date.now();
      },
      { intervalMs },
    );
    const tick = setInterval(() => (this.client = Date.now()), 1000);
    return () => {
      stopFeed();
      clearInterval(tick);
    };
  }
}

export const feed = new Feed();
