<!--
  One entry as a row: the project's colour bar, the description (green $ when
  billable, ↕ when it overlaps another entry), "Project / Task · #tags", the
  time range, the duration in bold, and ▶ to continue it.
  Click selects, double-click (or Enter) opens the editor.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock, hmm } from "$lib/format";
  import type { EntryView } from "$lib/types";
  import Icon from "./Icon.svelte";

  interface Props {
    entry: EntryView;
    selected: boolean;
    onSelect: (e: EntryView) => void;
    onOpen: (e: EntryView) => void;
  }
  let { entry: e, selected, onSelect, onOpen }: Props = $props();

  const project = $derived(app.project(e.project_id));
  const task = $derived(app.task(e.task_id));
  const sub = $derived(
    [
      project ? (task ? `${project.name} / ${task.name}` : project.name) : task ? `/ ${task.name}` : "No project",
      e.tag_ids.map((t) => app.tag(t)).filter(Boolean).map((t) => `#${t!.name}`).join(" "),
    ]
      .filter(Boolean)
      .join(" · "),
  );
  const range = $derived(`${clock(e.start_at)}–${e.running || !e.stop_at ? "now" : clock(e.stop_at)}`);

  async function continueIt(ev: MouseEvent) {
    ev.stopPropagation();
    try {
      await api.continueEntry(e.id);
      await app.afterEntryChange();
    } catch (err) {
      app.fail("Couldn't continue the entry.", err);
    }
  }
</script>

<div class="e" class:selected class:live={e.running} data-entry={e.id}>
  <button class="main" onclick={() => onSelect(e)} ondblclick={() => onOpen(e)} aria-pressed={selected}>
    <span class="bar" style:--c={app.colour(e.project_id)}></span>
    <span class="text">
      <span class="t">
        <span class="desc">{e.description || "(no description)"}</span>
        {#if e.billable}<span class="dollar" title="Billable">$</span>{/if}
        {#if e.overlaps_with.length}<span class="overlap" title="Overlaps another entry">↕</span>{/if}
      </span>
      <span class="s">{sub}</span>
    </span>
    <span class="rng num">{range}</span>
    <span class="dur num">{hmm(app.seconds(e))}</span>
  </button>
  <button class="play" onclick={continueIt} aria-label="Continue “{e.description || 'entry'}”" title="Continue (C)"><Icon name="play" size={15} /></button>
</div>

<style>
  .e {
    display: flex;
    align-items: center;
    gap: 6px;
    border-bottom: 1px solid var(--color-grid-line);
    border-radius: 0;
  }
  .main {
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 14px;
    padding: 11px 0;
    text-align: left;
  }
  .text {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .t {
    display: flex;
    align-items: center;
    gap: 7px;
    font-size: 15px;
    font-weight: 600;
    min-width: 0;
  }
  .desc,
  .s {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .s {
    font-size: 13px;
    color: var(--color-ink-secondary);
    margin-top: 2px;
  }
  .overlap {
    color: var(--color-ink-secondary);
    font-weight: 500;
  }
  .rng {
    font-size: 13.5px;
    color: var(--color-ink-secondary);
    white-space: nowrap;
  }
  .dur {
    width: 64px;
    text-align: right;
    font-size: 15px;
    font-weight: 700;
  }
  .live .dur,
  .live .rng {
    color: var(--color-accent-strong);
  }
  .play {
    width: 32px;
    height: 32px;
    border-radius: 9px;
    display: grid;
    place-items: center;
    color: var(--color-ink-secondary);
    flex: none;
  }
  .play:hover {
    background: var(--color-segment);
    color: var(--color-ink);
  }
  .e:hover {
    background: color-mix(in srgb, var(--color-surface) 45%, transparent);
  }
  .e.selected {
    background: var(--color-surface);
    border-bottom-color: transparent;
    border-radius: 12px;
    box-shadow: 0 0 0 2px var(--color-accent) inset;
  }
  .e.selected .main {
    padding-left: 10px;
  }
</style>
