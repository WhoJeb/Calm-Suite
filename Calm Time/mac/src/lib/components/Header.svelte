<!--
  Top of the window: a thin title band (the window is dragged by it; the Mac's
  traffic lights sit on its left) with the sync state on the right, then the
  main row: eyebrow + big title, whatever the screen puts in the middle (the
  quick-entry box, ‹ › …), the screen switch (Timer / Week / Reports /
  Projects), Search, and the sliders menu (Tags, Settings).
-->
<script lang="ts">
  import type { Snippet } from "svelte";
  import { app, type View } from "$lib/app.svelte";
  import { syncText } from "$lib/syncText";
  import Icon from "./Icon.svelte";

  interface Props {
    eyebrow: string;
    title: string;
    children?: Snippet;
  }
  let { eyebrow, title, children }: Props = $props();

  const VIEWS: [View, string][] = [
    ["timer", "Timer"],
    ["week", "Week"],
    ["reports", "Reports"],
    ["projects", "Projects"],
  ];

  let menuOpen = $state(false);
  const tone = $derived(
    !app.sync || app.sync.mode === "local" ? "off" : app.sync.mode === "synced" ? "ok" : app.sync.mode === "syncing" ? "busy" : "warn",
  );

  function go(v: View) {
    app.view = v;
    menuOpen = false;
  }
</script>

<svelte:window onclick={() => (menuOpen = false)} />

<header>
  <div class="band" data-tauri-drag-region>
    <span class="app-name" data-tauri-drag-region>Calm Time</span>
    {#if app.sync}
      <button class="sync {tone}" onclick={() => go("settings")} title={app.sync.error ?? "Sync settings"}>
        <span class="led"></span>{syncText(app.sync)}
      </button>
    {/if}
  </div>

  <div class="row" data-tauri-drag-region>
    <div class="title" data-tauri-drag-region>
      <div class="eyebrow" data-tauri-drag-region>{eyebrow}</div>
      <h1 data-tauri-drag-region>{title}</h1>
    </div>

    {#if children}{@render children()}{/if}

    <nav class="seg" aria-label="Screens">
      {#each VIEWS as [id, label] (id)}
        <button class:on={app.view === id} aria-current={app.view === id ? "page" : undefined} onclick={() => go(id)}>{label}</button>
      {/each}
    </nav>

    <div class="tools">
      <button class="icon-btn big" onclick={() => app.search()} aria-label="Search entries" title="Search entries (/)"><Icon name="search" size={22} stroke={2} /></button>
      <div class="menu">
        <button
          class="icon-btn big"
          class:active={menuOpen || app.view === "tags" || app.view === "settings"}
          aria-label="Tags and settings"
          aria-expanded={menuOpen}
          title="Tags and settings"
          onclick={(e) => { e.stopPropagation(); menuOpen = !menuOpen; }}
        ><Icon name="sliders" size={22} stroke={2} /></button>
        {#if menuOpen}
          <div class="pop" role="menu">
            <button class="item" class:on={app.view === "tags"} role="menuitem" onclick={() => go("tags")}><Icon name="tag" size={17} />Tags</button>
            <button class="item" class:on={app.view === "settings"} role="menuitem" onclick={() => go("settings")}><Icon name="gear" size={17} />Settings</button>
          </div>
        {/if}
      </div>
    </div>
  </div>
</header>

<style>
  header {
    flex: none;
    background: var(--color-background);
    border-bottom: 1px solid var(--color-hairline);
  }
  .band {
    height: 38px;
    display: flex;
    align-items: center;
    justify-content: center;
    position: relative;
    background: var(--color-band);
    border-bottom: 1px solid var(--color-hairline);
    padding: 0 14px 0 84px;
  }
  .app-name {
    font-size: 13px;
    font-weight: 600;
    color: var(--color-ink-secondary);
  }
  .sync {
    position: absolute;
    right: 14px;
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 12px;
    color: var(--color-ink-secondary);
    padding: 3px 8px;
    border-radius: 6px;
  }
  .sync:hover {
    background: var(--color-segment);
  }
  .led {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--color-ink-secondary);
  }
  .sync.ok .led {
    background: var(--color-now);
  }
  .sync.busy .led {
    background: var(--color-accent);
  }
  .sync.warn .led {
    background: #e5a04a;
  }
  .row {
    height: 86px;
    display: flex;
    align-items: center;
    gap: 18px;
    padding: 0 22px 0 24px;
  }
  .title {
    flex: none;
    min-width: 200px;
  }
  .title .eyebrow {
    font-size: 13px;
    letter-spacing: 0.26em;
    white-space: nowrap;
  }
  h1 {
    font-size: 42px;
    font-weight: 900;
    letter-spacing: -0.03em;
    line-height: 1.05;
    white-space: nowrap;
  }
  nav {
    margin-left: auto;
  }
  .tools {
    flex: none;
    display: flex;
    gap: 2px;
  }
  .icon-btn.big {
    width: 44px;
    height: 44px;
  }
  .menu {
    position: relative;
  }
  .pop {
    right: 0;
    top: 50px;
    min-width: 170px;
  }
  @media (max-width: 1240px) {
    .seg button {
      padding: 0 10px;
    }
    h1 {
      font-size: 36px;
    }
    .row {
      gap: 12px;
    }
  }
</style>
