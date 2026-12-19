<!-- A project as its colour square + name (+ " / task"), the way it's shown in chips and lists. -->
<script lang="ts">
  import { app } from "$lib/app.svelte";

  let { projectId, taskId = null }: { projectId: string | null; taskId?: string | null } = $props();
  const project = $derived(app.project(projectId));
  const task = $derived(app.task(taskId));
</script>

{#if project}
  <span class="pn">
    <span class="sw" style:--c={app.colour(project.id)} aria-hidden="true"></span>
    <span class="name">{project.name}{#if task}<span class="muted">{" "}/ {task.name}</span>{/if}</span>
  </span>
{:else if task}
  <span class="pn"><span class="name muted">/ {task.name}</span></span>
{/if}

<style>
  .pn {
    display: inline-flex;
    align-items: center;
    gap: 7px;
    min-width: 0;
  }
  .sw {
    width: 9px;
    height: 9px;
  }
  .name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
</style>
