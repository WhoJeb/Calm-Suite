<!-- A project as glyph + name (+ " / task"), the way it's shown everywhere. -->
<script lang="ts">
  import { app } from "$lib/app.svelte";

  let { projectId, taskId = null }: { projectId: string | null; taskId?: string | null } = $props();
  const project = $derived(app.project(projectId));
  const task = $derived(app.task(taskId));
</script>

{#if project}
  <span class="pn">
    <span class="glyph" style:--c={project.colour} aria-hidden="true">{project.glyph}</span>
    <span class="name">{project.name}{#if task}<span class="secondary">{" "}/ {task.name}</span>{/if}</span>
  </span>
{:else if task}
  <span class="pn"><span class="name secondary">/ {task.name}</span></span>
{/if}

<style>
  .pn {
    display: inline-flex;
    align-items: center;
    gap: var(--space-1);
    min-width: 0;
  }
  .name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
</style>
