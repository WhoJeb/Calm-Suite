<!--
  Under a quick-entry field: what the typed line will do, as chips.
  "■ Calm Time / Sync  #dev  $  45m yesterday       Enter starts", or why it can't.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { isManual, type QuickEntry } from "$lib/quickEntry";
  import ProjectName from "./ProjectName.svelte";

  let { q }: { q: QuickEntry } = $props();
  const when = $derived.by(() => {
    if (!isManual(q)) return "";
    const day = q.day_offset === -1 ? " yesterday" : q.day_offset === 0 ? " today" : "";
    if (q.start) return `${q.start}–${q.end}${day}`;
    const m = q.duration_minutes ?? 0;
    return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}${day}`;
  });
</script>

<div class="preview">
  {#if q.problems.length}
    <span class="error">{q.problems.join(" ")}</span>
  {:else}
    <span class="what">{q.description || "(no description)"}</span>
    {#if q.project_id || q.task_id}<span class="chip"><ProjectName projectId={q.project_id} taskId={q.task_id} /></span>{/if}
    {#each q.tag_ids as t (t)}<span class="chip muted">#{app.tag(t)?.name}</span>{/each}
    {#if q.billable}<span class="chip"><span class="dollar">$</span>Billable</span>{/if}
    {#if when}<span class="chip num">Manual · {when}</span>{/if}
    <span class="hint">{when ? "Enter saves" : "Enter starts"}</span>
  {/if}
</div>

<style>
  .preview {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    min-height: 30px;
  }
  .what {
    font-weight: 600;
    font-size: 14px;
    margin-right: 4px;
    max-width: 16em;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .chip {
    height: 26px;
    font-size: 12.5px;
    padding: 0 10px;
  }
  .dollar {
    width: 16px;
    height: 16px;
    font-size: 10px;
  }
  .hint {
    margin-left: auto;
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
</style>
