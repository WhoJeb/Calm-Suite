<!-- A panel's freshness: a small dot, plus "stale · 02:31" / "no data" when it
     isn't live. Colours come from the current theme's tokens. -->
<script lang="ts">
  import type { SourceName, SourceState } from "../snapshot";
  import { freshness } from "../status";

  let { source, name, tz, label = false }: { source: SourceState; name: SourceName; tz: string; label?: boolean } =
    $props();
  const f = $derived(freshness(source, name, tz));
</script>

<span class="fresh {f.tone}" title={f.tone === "live" ? `${name} · live` : `${name} · ${f.text}`}>
  <i aria-hidden="true"></i>{#if label || f.tone !== "live"}<span class="t">{f.tone === "live" ? "live" : f.text}</span>{/if}
</span>

<style>
  .fresh {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font: 400 12px var(--font-body);
    letter-spacing: 0;
    text-transform: none;
    color: var(--ink2);
    white-space: nowrap;
  }
  i {
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: var(--ink3);
    display: block;
  }
  .stale {
    color: var(--accent);
  }
  .stale i {
    background: var(--accent);
  }
  .unavailable {
    color: var(--red);
  }
  .unavailable i {
    background: var(--red);
  }
  .off i {
    background: transparent;
    box-shadow: inset 0 0 0 1px var(--ink3);
  }
  .t {
    font-variant-numeric: tabular-nums;
  }
</style>
