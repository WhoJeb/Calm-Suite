<!--
  The top band: back/forward, the breadcrumb of the path you came through,
  the ⌘K pill and the sync state. The window has no separate title bar (macOS
  draws the traffic lights over this band), so the band is the window's drag
  handle: `data-tauri-drag-region` lets you move the window by it.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import * as api from "$lib/api";
  import { syncLabel } from "$lib/format";

  const crumbs = $derived(app.route.kind === "page" ? app.route.via : []);
  const syncing = $derived(app.sync?.state === "syncing");
  const problem = $derived(app.sync?.state === "error" || app.sync?.state === "offline");
</script>

<header class="title" data-tauri-drag-region>
  <div class="lights" data-tauri-drag-region></div>
  <span class="nav">
    <button title="Back (⌘[)" onclick={() => app.goBack()}>◂</button>
    <button title="Forward (⌘])" onclick={() => app.goForward()}>▸</button>
  </span>
  <div class="crumb" data-tauri-drag-region>
    {#if app.route.kind === "trash"}
      <b>Trash</b>
    {:else if app.route.kind === "settings"}
      <b>Settings</b>
    {:else}
      {#each crumbs as id, i (id + i)}
        {#if i > 0}<s>/</s>{/if}
        {#if i === crumbs.length - 1}
          <b>{app.title(id)}</b>
        {:else}
          <button onclick={() => app.open(id, crumbs.slice(0, i + 1))}>{app.title(id)}</button>
        {/if}
      {/each}
    {/if}
  </div>
  <button class="kpill" onclick={() => (app.paletteOpen = true)}>
    <span>⌕&nbsp; Search or run a command</span><kbd>⌘K</kbd>
  </button>
  <button class="sync" class:busy={syncing} class:problem title={app.sync?.message ?? "Sync now"} onclick={() => api.syncNow().catch(() => {})}>
    <i></i>{syncLabel(app.sync)}
  </button>
</header>

<style>
  .title {
    grid-column: 1 / -1;
    display: flex;
    align-items: center;
    background: var(--band);
    border-bottom: 1px solid var(--hair);
    padding: 0 14px;
    gap: 14px;
    user-select: none;
    -webkit-user-select: none;
  }
  /* Room for macOS's traffic lights, drawn over this band. */
  .lights {
    width: 220px;
    height: 100%;
    flex: none;
  }
  .nav {
    display: flex;
    gap: 6px;
  }
  .nav button {
    color: var(--ink3);
    font-size: 13px;
    width: 14px;
  }
  .nav button:hover {
    color: var(--ink);
  }
  .crumb {
    font-size: 12.5px;
    color: var(--ink2);
    flex: 1;
    min-width: 0;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .crumb b {
    color: var(--ink);
    font-weight: 500;
  }
  .crumb button:hover {
    color: var(--ink);
  }
  .crumb s {
    text-decoration: none;
    color: var(--ink3);
    margin: 0 7px;
  }
  .kpill {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 24px;
    padding: 0 6px 0 10px;
    border: 1px solid var(--hair);
    background: var(--surface);
    border-radius: 7px;
    font-size: 12px;
    color: var(--ink2);
    width: 250px;
    flex: none;
  }
  .kpill span {
    flex: 1;
    text-align: left;
  }
  .sync {
    font: 11px var(--mono);
    color: var(--ink2);
    display: flex;
    align-items: center;
    gap: 6px;
    white-space: nowrap;
    flex: none;
  }
  .sync i {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--ink2);
    display: block;
  }
  .sync.busy i {
    background: var(--acc);
    animation: pulse 1s ease-in-out infinite alternate;
  }
  .sync.problem i {
    background: transparent;
    border: 1px solid var(--accs);
  }
  @keyframes pulse {
    to {
      opacity: 0.3;
    }
  }
</style>
