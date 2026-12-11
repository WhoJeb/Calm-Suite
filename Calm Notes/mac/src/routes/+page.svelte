<!--
  The window (Switchboard layout):

    ┌ title band: ◂▸ breadcrumb · ⌘K pill · sync ┐
    │ tree │ page or database     │ inspector │
    └ command strip: › hints · status          ┘

  This file wires the app-wide keys (keys.ts) and picks what the middle shows.
  Leaving the window (blur) asks for a sync, so changes go up promptly when you
  switch away (spec §9: push triggers).
-->
<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { actionFor } from "$lib/keys";
  import TitleBar from "$lib/components/TitleBar.svelte";
  import Sidebar from "$lib/components/Sidebar.svelte";
  import PageView from "$lib/components/PageView.svelte";
  import DatabaseView from "$lib/components/DatabaseView.svelte";
  import Inspector from "$lib/components/Inspector.svelte";
  import CommandStrip from "$lib/components/CommandStrip.svelte";
  import Palette from "$lib/components/Palette.svelte";
  import Trash from "$lib/components/Trash.svelte";
  import Settings from "$lib/components/Settings.svelte";
  import CsvImport from "$lib/components/CsvImport.svelte";

  let sidebarOpen = $state(true);
  let focusSection = $state<string | null>(null);

  onMount(() => {
    void app.start();
  });

  const isDatabase = $derived(app.route.kind === "page" && !!app.pageById.get(app.route.id)?.is_database);
  const showInspector = $derived(app.inspector && app.route.kind === "page" && !isDatabase);

  function onkey(e: KeyboardEvent) {
    const action = actionFor(e);
    if (!action) return;
    e.preventDefault();
    e.stopPropagation();
    switch (action) {
      case "palette": app.paletteOpen = !app.paletteOpen; break;
      case "inspector": app.toggleInspector(); break;
      case "today": void app.today(); break;
      case "newPage": void app.newPage(null); break;
      case "backlinks": app.inspector = true; app.focusSection = "backlinks"; break;
      case "sidebar": sidebarOpen = !sidebarOpen; break;
      case "settings": app.go({ kind: "settings" }); break;
      case "back": app.goBack(); break;
      case "forward": app.goForward(); break;
      case "focusFavourites": sidebarOpen = true; focusSection = "favourites"; break;
      case "focusPages": sidebarOpen = true; focusSection = "pages"; break;
      case "focusDatabases": sidebarOpen = true; focusSection = "databases"; break;
    }
  }
</script>

<!-- Capture phase: the app's keys win over the editor's (it leaves ⌘I/⌘K/⌘D to us anyway). -->
<svelte:window onkeydowncapture={onkey} onblur={() => api.syncNow().catch(() => {})} />

<div class="app win" class:noinsp={!showInspector} class:noside={!sidebarOpen}>
  <TitleBar />
  {#if sidebarOpen}<Sidebar bind:focusSection />{/if}
  <main class="main">
    {#if app.route.kind === "page"}
      {#key app.route.id}
        {#if isDatabase}
          <DatabaseView id={app.route.id} />
        {:else}
          <PageView id={app.route.id} />
        {/if}
      {/key}
    {:else if app.route.kind === "trash"}
      <Trash />
    {:else if app.route.kind === "settings"}
      <Settings />
    {:else}
      <div class="empty">
        <p>No page open.</p>
        <p class="mono"><kbd>⌘N</kbd> new page · <kbd>⌘D</kbd> today · <kbd>⌘K</kbd> search</p>
      </div>
    {/if}
  </main>
  {#if showInspector}<Inspector />{/if}
  <CommandStrip />
</div>

{#if app.paletteOpen}<Palette />{/if}
{#if app.csvImportOpen}
  <CsvImport onclose={() => (app.csvImportOpen = false)} ondone={(id) => { app.csvImportOpen = false; app.open(id); }} />
{/if}

<style>
  .win {
    position: absolute;
    inset: 0;
    display: grid;
    grid-template-rows: 38px minmax(0, 1fr) 30px;
    grid-template-columns: 248px minmax(0, 1fr) 288px;
  }
  .win.noinsp {
    grid-template-columns: 248px minmax(0, 1fr);
  }
  .win.noside {
    grid-template-columns: minmax(0, 1fr) 288px;
  }
  .win.noside.noinsp {
    grid-template-columns: minmax(0, 1fr);
  }
  .main {
    background: var(--surface);
    overflow: auto;
    position: relative;
    min-height: 0;
    /* A grid column's default minimum is its content's width, so a wide table
       made the whole column (and the window) wider than the screen. 0 lets it
       shrink; the table then scrolls inside its own box. */
    min-width: 0;
  }
  .empty {
    padding: 80px;
    text-align: center;
    color: var(--ink2);
    font-size: 14px;
  }
</style>
