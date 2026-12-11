<!-- A Telemetry panel header: the panel's name on the left, every source it
     draws from on the right with its freshness ("time 02:47", "notes stale · 02:31"). -->
<script lang="ts">
  import type { SourceName, SourceState } from "../../snapshot";
  import { sourceStamp } from "../../status";

  let { title, sources, tz }: { title: string; sources: [SourceName, SourceState][]; tz: string } = $props();
  const stamps = $derived(sources.map(([name, src]) => ({ name, ...sourceStamp(src, name, tz) })));
  const worst = $derived(
    stamps.some((s) => s.tone === "unavailable") ? "unavailable" : stamps.some((s) => s.tone === "stale") ? "stale" : "live",
  );
</script>

<div class="ph {worst}">
  <span class="tt">{title}</span>
  <span class="src">
    {#each stamps as s, i (s.name)}{#if i}<span class="sep">·</span>{/if}<span class="st {s.tone}"><i></i>{s.text}</span>{/each}
  </span>
</div>

<style>
  .ph {
    height: 24px;
    flex: none;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 0 10px;
    border-bottom: 1px solid var(--hair2);
    font: 500 10px var(--font-mono);
    letter-spacing: 0.08em;
    color: var(--ink2);
    text-transform: uppercase;
    white-space: nowrap;
  }
  .tt {
    flex: none;
  }
  .src {
    letter-spacing: 0.02em;
    text-transform: none;
    color: var(--ink3);
    display: flex;
    align-items: center;
    gap: 5px;
    font-weight: 400;
    min-width: 0;
    overflow: hidden;
  }
  .st {
    display: inline-flex;
    align-items: center;
    gap: 5px;
  }
  .st i {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: #2f7a55;
    display: block;
  }
  .st.stale {
    color: #8a5a10;
  }
  .st.stale i {
    background: #d08a1e;
  }
  .st.unavailable {
    color: var(--red);
  }
  .st.unavailable i {
    background: var(--red);
  }
  .st.off i {
    background: transparent;
    box-shadow: inset 0 0 0 1px var(--ink3);
  }
  .ph.stale {
    background: repeating-linear-gradient(135deg, #f3eee4 0 5px, #ece5d8 5px 6px);
    color: #7a5a20;
  }
  .ph.unavailable {
    color: var(--red);
  }
</style>
