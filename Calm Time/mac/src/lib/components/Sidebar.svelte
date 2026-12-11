<!--
  Left sidebar: the wordmark (with a small dial mark, accent only while a
  timer runs), the screens (the current one a raised pill),  this week's total against the weekly goal, the
  projects (glyph first), and the sync status at the bottom.
  Collapsible with "\" (handled by the page).
-->
<script lang="ts">
  import { app, type View } from "$lib/app.svelte";
  import { hmm, hours } from "$lib/format";
  import { syncText } from "$lib/syncText";

  const views: { id: View; name: string; key: string }[] = [
    { id: "timer", name: "Timer", key: "" },
    { id: "reports", name: "Reports", key: "" },
    { id: "projects", name: "Projects", key: "" },
    { id: "tags", name: "Tags", key: "" },
    { id: "settings", name: "Settings", key: "" },
  ];

  const active = $derived(app.projects.filter((p) => p.active));
</script>

<aside>
  <h1><span class="mark" class:live={!!app.running} aria-hidden="true"></span>Calm Time</h1>
  <nav>
    <ul>
      {#each views as v (v.id)}
        <li>
          <button class:current={app.view === v.id} aria-current={app.view === v.id ? "page" : undefined} onclick={() => (app.view = v.id)}>
            {v.name}
          </button>
        </li>
      {/each}
    </ul>
  </nav>

  <section>
    <h2 class="label">This week</h2>
    <p class="week num">
      {hmm(app.weekTotal)}{#if app.settings}<span class="secondary">{" "}/ {hours(app.settings.weekly_goal_minutes)}</span>{/if}
    </p>
  </section>

  <section class="projects">
    <h2 class="label">Projects</h2>
    {#if active.length === 0}
      <p class="caption">No projects yet</p>
    {:else}
      <ul>
        {#each active as p (p.id)}
          <li>
            <span class="glyph" style:--c={p.colour} aria-hidden="true">{p.glyph}</span>
            <span class="name">{p.name}</span>
          </li>
        {/each}
      </ul>
    {/if}
  </section>

  <footer class="caption" title={app.sync?.error ?? ""}>
    {#if app.sync}{syncText(app.sync)}{/if}
  </footer>
</aside>

<style>
  aside {
    width: var(--size-sidebar);
    flex: none;
    background: var(--color-band);
    padding: var(--space-5) var(--space-4) var(--space-4);
    display: flex;
    flex-direction: column;
    gap: var(--space-5);
    overflow-y: auto;
  }
  h1 {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 0 var(--space-3);
    font-size: var(--font-size-date);
    font-weight: var(--font-weight-medium);
  }
  /* A tiny dial: a ring with a wedge, in accent while a timer runs. */
  .mark {
    width: 18px;
    height: 18px;
    flex: none;
    border-radius: 50%;
    border: 2px solid var(--color-ink);
    background: conic-gradient(var(--color-ink-secondary) 0 110deg, transparent 110deg);
  }
  .mark.live {
    background: conic-gradient(var(--color-accent) 0 110deg, transparent 110deg);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  nav ul {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  nav button {
    display: flex;
    width: 100%;
    padding: 7px var(--space-3);
    text-align: left;
    font-size: var(--font-size-line);
    color: var(--color-ink-secondary);
    border-radius: var(--shape-radius);
  }
  nav button:hover {
    color: var(--color-ink);
  }
  nav button.current {
    color: var(--color-ink);
    font-weight: var(--font-weight-medium);
    background: var(--color-surface);
    box-shadow: var(--shape-shadow);
  }
  section,
  footer {
    padding: 0 var(--space-3);
  }
  h2 {
    font-family: var(--font-family-body);
    font-weight: var(--font-weight-regular);
    padding-bottom: var(--space-1);
    margin-bottom: var(--space-2);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  .week {
    margin: 0;
    font-size: var(--font-size-date);
  }
  .projects li {
    display: flex;
    align-items: center;
    gap: var(--space-2);
    padding: 3px 0;
    font-size: var(--font-size-small);
  }
  .projects .name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .projects {
    flex: 1;
  }
  footer {
    border-top: var(--size-hairline) solid var(--color-hairline);
    padding-top: var(--space-2);
  }
</style>
