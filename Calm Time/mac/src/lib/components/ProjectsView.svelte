<!--
  Projects: the list (glyph, name, client, "31 of 40 h" with a hairline
  progress bar) and, beside it, the form for the chosen project and its tasks.
  Archived projects are listed after the active ones.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { hmm } from "$lib/format";
  import ProjectForm from "./ProjectForm.svelte";

  let selected = $state<string | "new" | null>(null);
  const current = $derived(selected && selected !== "new" ? app.project(selected) : undefined);

  function progress(tracked: number, estimateMinutes: number | null) {
    if (!estimateMinutes) return null;
    return Math.min(100, (tracked / (estimateMinutes * 60)) * 100);
  }
</script>

<div class="projects panel">
  <div class="list">
    <header>
      <h1>Projects</h1>
      <button class="action" onclick={() => (selected = "new")}>New project</button>
    </header>
    <ul>
      {#each app.projects as p (p.id)}
        {@const pct = progress(p.tracked_seconds, p.estimate_minutes)}
        <li>
          <button class="row" class:selected={selected === p.id} class:archived={!p.active} onclick={() => (selected = p.id)}>
            <span class="glyph" style:--c={p.colour} aria-hidden="true">{p.glyph}</span>
            <span class="name">
              {p.name}
              {#if p.client_id}<span class="caption">{" "}· {app.lookup.clients.get(p.client_id)?.name}</span>{/if}
              {#if !p.active}<span class="caption">{" "}· archived</span>{/if}
            </span>
            <span class="num small">
              {#if p.estimate_minutes}{Math.floor(p.tracked_seconds / 3600)} of {Math.round(p.estimate_minutes / 60)} h{:else}{hmm(p.tracked_seconds)}{/if}
            </span>
            {#if pct !== null}<span class="bar" aria-hidden="true"><span class="fill" style:width="{pct}%"></span></span>{/if}
          </button>
        </li>
      {:else}
        <li class="caption">No projects yet.</li>
      {/each}
    </ul>
  </div>

  {#if selected === "new"}
    {#key "new"}<ProjectForm project={null} onDone={(id) => (selected = id)} />{/key}
  {:else if current}
    {#key current.id}<ProjectForm project={current} onDone={(id) => (selected = id)} />{/key}
  {:else}
    <p class="caption pick">Choose a project to edit it, or make a new one.</p>
  {/if}
</div>

<style>
  .projects {
    display: flex;
    gap: var(--space-6);
    margin: var(--space-4);
    padding: var(--space-5) var(--space-6) var(--space-6);
    align-items: flex-start;
  }
  .list {
    flex: 0 1 380px;
    min-width: 260px;
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    border-bottom: var(--size-hairline) solid var(--color-ink);
    padding-bottom: var(--space-1);
  }
  h1 {
    font-size: var(--font-size-title);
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
    grid-template-columns: 1.6em 1fr auto;
    gap: var(--space-2);
    align-items: center;
    width: 100%;
    padding: 6px var(--space-1);
    text-align: left;
  }
  .archived .name {
    color: var(--color-ink-secondary);
  }
  .bar {
    grid-column: 2 / 4;
    height: 3px;
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    position: relative;
  }
  .fill {
    position: absolute;
    left: 0;
    bottom: -1px;
    height: 3px;
    background: var(--color-ink);
    border-radius: calc(var(--shape-radius) * 0.3);
  }
  .pick {
    margin-top: var(--space-6);
  }
</style>
