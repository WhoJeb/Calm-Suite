<!--
  Projects: the list (colour bar, name, client, tracked against the estimate
  with a progress track) and, beside it, the form for the chosen project and
  its tasks. Archived projects are listed after the active ones.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { hmm } from "$lib/format";
  import Header from "./Header.svelte";
  import Icon from "./Icon.svelte";
  import ProjectForm from "./ProjectForm.svelte";

  let selected = $state<string | "new" | null>(null);
  const current = $derived(selected && selected !== "new" ? app.project(selected) : undefined);
  const active = $derived(app.projects.filter((p) => p.active));
  const archived = $derived(app.projects.filter((p) => !p.active));

  function progress(tracked: number, estimateMinutes: number | null) {
    if (!estimateMinutes) return null;
    return (tracked / (estimateMinutes * 60)) * 100;
  }
</script>

<Header eyebrow="{active.length} active{archived.length ? ` · ${archived.length} archived` : ''}" title="Projects">
  <div class="mid">
    <button class="btn primary" onclick={() => (selected = "new")}><Icon name="plus" size={17} stroke={2.2} />New project</button>
  </div>
</Header>

<div class="body">
  <div class="list">
    {#each [active, archived] as group, gi (gi)}
      {#if group.length}
        <div class="eyebrow sec">{gi === 0 ? "Active" : "Archived"}</div>
        {#each group as p (p.id)}
          {@const pct = progress(p.tracked_seconds, p.estimate_minutes)}
          <button class="row" class:selected={selected === p.id} class:archived={!p.active} onclick={() => (selected = p.id)}>
            <span class="bar" style:--c={app.colour(p.id)}></span>
            <span class="text">
              <span class="t"><span class="glyph" aria-hidden="true">{p.glyph}</span>{p.name}</span>
              <span class="s">
                {[p.client_id ? app.lookup.clients.get(p.client_id)?.name : null, p.fee_type === "fixed" ? "Fixed fee" : p.billable_default ? "Billable" : "Not billable"]
                  .filter(Boolean)
                  .join(" · ")}
              </span>
              {#if pct !== null}
                <span class="track"><i style:width="{Math.min(100, pct)}%" style:background={pct > 100 ? "var(--color-danger)" : app.colour(p.id)}></i></span>
              {/if}
            </span>
            <span class="v num">
              {#if p.estimate_minutes}{Math.floor(p.tracked_seconds / 3600)}<span class="muted">&nbsp;of {Math.round(p.estimate_minutes / 60)} h</span>{:else}{hmm(p.tracked_seconds)}{/if}
            </span>
          </button>
        {/each}
      {/if}
    {/each}
    {#if !app.projects.length}<p class="muted empty">No projects yet. Make one with New project.</p>{/if}
  </div>

  <div class="side">
    {#if selected === "new"}
      {#key "new"}<ProjectForm project={null} onDone={(id) => (selected = id)} />{/key}
    {:else if current}
      {#key current.id}<ProjectForm project={current} onDone={(id) => (selected = id)} />{/key}
    {:else}
      <div class="pick">
        <div class="circle"><Icon name="edit" size={26} /></div>
        <p class="b">Choose a project to edit it</p>
        <p class="muted small">or make a new one.</p>
      </div>
    {/if}
  </div>
</div>

<style>
  .mid {
    flex: 1;
    display: flex;
    justify-content: flex-end;
  }
  .body {
    flex: 1;
    min-height: 0;
    display: flex;
  }
  .list {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
    padding: 12px 28px 40px;
  }
  .sec {
    margin: 16px 0 4px;
  }
  .row {
    width: 100%;
    display: flex;
    align-items: center;
    gap: 14px;
    padding: 12px 12px 12px 0;
    border-bottom: 1px solid var(--color-grid-line);
    text-align: left;
  }
  .row:hover {
    background: color-mix(in srgb, var(--color-surface) 45%, transparent);
  }
  .row.selected {
    background: var(--color-surface);
    border-radius: 12px;
    padding-left: 10px;
    border-bottom-color: transparent;
    box-shadow: 0 0 0 2px var(--color-accent) inset;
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
    gap: 8px;
    font-size: 15px;
    font-weight: 600;
  }
  .glyph {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .s {
    font-size: 13px;
    color: var(--color-ink-secondary);
    margin-top: 2px;
  }
  .track {
    height: 6px;
    margin-top: 8px;
    max-width: 360px;
  }
  .archived .t {
    color: var(--color-ink-secondary);
  }
  .v {
    font-size: 15px;
    font-weight: 700;
    white-space: nowrap;
  }
  .v .muted {
    font-weight: 500;
  }
  .side {
    width: 440px;
    flex: none;
    border-left: 1px solid var(--color-hairline);
    overflow-y: auto;
    padding: 22px 22px 40px;
  }
  .pick {
    margin-top: 80px;
    text-align: center;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 4px;
  }
  .circle {
    width: 64px;
    height: 64px;
    border-radius: 50%;
    background: var(--color-surface);
    display: grid;
    place-items: center;
    color: var(--color-ink-secondary);
    margin-bottom: 10px;
  }
  .b {
    font-weight: 700;
    font-size: 15px;
  }
  .empty {
    margin-top: 24px;
  }
</style>
