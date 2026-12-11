<!--
  The entries under the timer, grouped by day (newest first). Each entry is
  one ruled line:
    ↕  09:00–09:55   Standup   ▲ Work   #admin   $        0:55
  "↕" in the margin = it overlaps another entry (R7: shown, never fixed).
  Click selects (inverted), double-click or Enter opens the editor.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { dayHeading, hmm, timeRange } from "$lib/format";
  import type { EntryView } from "$lib/types";
  import ProjectName from "./ProjectName.svelte";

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
    return [...map.entries()].sort((a, b) => b[0].localeCompare(a[0]));
  });
</script>

{#each days as [day, list] (day)}
  <section>
    <h3>
      <span>{dayHeading(day, app.today)}{#if day === app.today}<span class="accent">{" "}· today</span>{/if}</span>
      <span class="num">{hmm(list.reduce((s, e) => s + app.seconds(e), 0))}</span>
    </h3>
    <ul>
      {#each list as e (e.id)}
        <li>
          <button
            class="row"
            class:selected={e.id === selectedId}
            data-entry={e.id}
            onclick={() => onSelect(e)}
            ondblclick={() => onOpen(e)}
          >
            <span class="margin" title={e.overlaps_with.length ? "Overlaps another entry" : ""}>{e.overlaps_with.length ? "↕" : ""}</span>
            <span class="time num secondary">{timeRange(e.start_at, e.stop_at)}</span>
            <span class="desc">
              {#if e.running}<span class="accent" aria-label="running">● </span>{/if}{e.description || "(no description)"}
            </span>
            <span class="project"><ProjectName projectId={e.project_id} taskId={e.task_id} /></span>
            <span class="tags secondary">{e.tag_ids.map((t) => app.tag(t)).filter(Boolean).map((t) => `#${t!.name}`).join(" ")}</span>
            <span class="bill" title={e.billable ? "Billable" : ""}>{e.billable ? "$" : ""}</span>
            <span class="dur num">{hmm(app.seconds(e))}</span>
          </button>
        </li>
      {/each}
    </ul>
  </section>
{:else}
  <p class="caption empty">No entries yet. Type what you're working on and press Enter.</p>
{/each}

<style>
  section {
    margin-top: var(--space-5);
  }
  h3 {
    display: flex;
    justify-content: space-between;
    font-size: var(--font-size-date);
    padding-bottom: var(--space-1);
    border-bottom: var(--size-hairline) solid var(--color-ink);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  li {
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  .row {
    display: grid;
    grid-template-columns: 1.2em 7.5em minmax(0, 2fr) minmax(0, 1.3fr) minmax(0, 1fr) 1em 3.5em;
    gap: var(--space-3);
    align-items: center;
    width: 100%;
    padding: 6px var(--space-1);
    text-align: left;
    font-size: var(--font-size-line);
  }
  .row > span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .margin {
    color: var(--color-ink-secondary);
    text-align: center;
  }
  .dur {
    text-align: right;
  }
  .empty {
    margin-top: var(--space-5);
  }
</style>
