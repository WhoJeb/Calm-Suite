<!--
  Under a quick-entry field: what the typed line will do, as plain text.
  "■ Calm Time / Sync · #dev · $ · 45m yesterday", or why it can't.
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

<p class="preview caption">
  {#if q.problems.length}
    {q.problems.join(" ")}
  {:else}
    {#if q.project_id || q.task_id}<ProjectName projectId={q.project_id} taskId={q.task_id} />{/if}
    {#each q.tag_ids as t (t)}<span>#{app.tag(t)?.name}</span>{/each}
    {#if q.billable}<span>$ billable</span>{/if}
    {#if when}<span>· manual entry {when}</span>{/if}
    <span class="hint">{when ? "Enter saves" : "Enter starts"}</span>
  {/if}
</p>

<style>
  .preview {
    display: flex;
    gap: var(--space-3);
    align-items: center;
    min-height: 1.6em;
    margin: var(--space-1) 0 0;
  }
  .hint {
    margin-left: auto;
  }
</style>
