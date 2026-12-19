<!--
  A day as one horizontal band: each entry a block in its project's colour
  (the running one hatched), a teal now line, hour ticks below.
  Click a block to select its entry, double-click to edit it.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { clock, hmm } from "$lib/format";
  import { ribbonBlocks, ribbonNow, ribbonTicks, ribbonWindow } from "$lib/ribbon";
  import type { EntryView } from "$lib/types";

  interface Props {
    day: string;
    entries: EntryView[];
    now: number;
    selectedId?: string | null;
    onSelect?: (e: EntryView) => void;
    onOpen?: (e: EntryView) => void;
  }
  let { day, entries, now, selectedId = null, onSelect, onOpen }: Props = $props();

  const byId = $derived(new Map(entries.map((e) => [e.id, e])));
  const win = $derived(ribbonWindow(entries, day, now));
  const blocks = $derived(ribbonBlocks(entries, day, now, win));
  const nowAt = $derived(ribbonNow(day, now, win));
  const ticks = $derived(ribbonTicks(win));
</script>

<div class="ribbon" role="img" aria-label="Tracked time on {day}">
  {#each blocks as b (b.id)}
    {@const e = byId.get(b.id)!}
    <button
      class="blk"
      class:running={b.running}
      class:selected={b.id === selectedId}
      style:left="{b.left}%"
      style:width="max(4px, calc({b.width}% - 3px))"
      style:--c={app.colour(e.project_id)}
      title="{e.description || '(no description)'} · {clock(e.start_at)}–{e.running || !e.stop_at ? 'now' : clock(e.stop_at)} · {hmm(app.seconds(e))}"
      aria-label={e.description || "entry"}
      onclick={() => onSelect?.(e)}
      ondblclick={() => onOpen?.(e)}
    ></button>
  {/each}
  {#if nowAt !== null}<span class="now" style:left="{nowAt}%"></span>{/if}
</div>
<div class="ticks num" aria-hidden="true">
  {#each ticks as t (t.label)}<span style:left="{t.at}%">{t.label}</span>{/each}
</div>

<style>
  .ribbon {
    position: relative;
    height: 54px;
    border-radius: 12px;
    background: var(--color-band);
    border: 1px solid var(--color-hairline);
    overflow: hidden;
  }
  .blk {
    position: absolute;
    top: 9px;
    bottom: 9px;
    margin-left: 1px;
    border-radius: 7px;
    background: var(--c);
  }
  .blk.running {
    background: repeating-linear-gradient(135deg, var(--c) 0 8px, color-mix(in srgb, var(--c) 80%, #000) 8px 16px);
  }
  .blk:hover {
    filter: brightness(1.08);
  }
  .blk.selected {
    box-shadow: 0 0 0 2px var(--color-background), 0 0 0 4px var(--color-accent);
  }
  .now {
    position: absolute;
    top: 0;
    bottom: 0;
    width: 2px;
    margin-left: -1px;
    background: var(--color-now);
    pointer-events: none;
  }
  .ticks {
    position: relative;
    height: 18px;
    margin: 6px 0 0;
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .ticks span {
    position: absolute;
    top: 0;
    transform: translateX(-50%);
  }
  .ticks span:first-child {
    transform: none;
  }
  .ticks span:last-child {
    transform: translateX(-100%);
  }
</style>
