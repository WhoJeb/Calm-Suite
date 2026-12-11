<!--
  Left sidebar: the screens, this week's total against the weekly goal, the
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
  <h1>Calm Time</h1>
  <nav>
    <ul>
      {#each views as v (v.id)}
        <li>
          <button class:current={app.view === v.id} aria-current={app.view === v.id ? "page" : undefined} onclick={() => (app.view = v.id)}>
            <span class="marker" aria-hidden="true">{app.view === v.id ? "▸" : ""}</span>{v.name}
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
    font-size: var(--font-size-section);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  nav button {
    display: flex;
    width: 100%;
    padding: 3px 0;
    text-align: left;
  }
  nav button.current {
    font-weight: var(--font-weight-bold);
  }
  .marker {
    width: 1.1em;
    flex: none;
  }
  h2 {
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
