<!--
  Entries grouped by day (newest first): an eyebrow per day with its total,
  then one row per entry (EntryRow).
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { dayHeading, hmm } from "$lib/format";
  import type { EntryView } from "$lib/types";
  import EntryRow from "./EntryRow.svelte";

  interface Props {
    entries: EntryView[];
    selectedId: string | null;
    onSelect: (e: EntryView) => void;
    onOpen: (e: EntryView) => void;
  }
  let { entries, selectedId, onSelect, onOpen }: Props = $props();

  const days = $derived.by(() => {
    const map = new Map<string, EntryView[]>();
    for (const e of entries) {
      if (!map.has(e.day)) map.set(e.day, []);
      map.get(e.day)!.push(e);
    }
    for (const list of map.values()) list.sort((a, b) => b.start_at.localeCompare(a.start_at));
    return [...map.entries()].sort((a, b) => b[0].localeCompare(a[0]));
  });
</script>

{#each days as [day, list] (day)}
  <section>
    <h3>
      <span class="eyebrow" class:peach={day === app.today}>{day === app.today ? `Today · ${dayHeading(day, app.today)}` : dayHeading(day, app.today)}</span>
      <span class="num tot">{hmm(list.reduce((s, e) => s + app.seconds(e), 0))}</span>
    </h3>
    {#each list as e (e.id)}
      <EntryRow entry={e} selected={e.id === selectedId} {onSelect} {onOpen} />
    {/each}
  </section>
{:else}
  <p class="empty muted">No entries here. Type what you're working on (⌘K) and press Enter.</p>
{/each}

<style>
  section {
    margin-top: 26px;
  }
  h3 {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    padding-bottom: 4px;
  }
  .tot {
    font-size: 15px;
    font-weight: 800;
  }
  .empty {
    margin-top: 26px;
  }
</style>
