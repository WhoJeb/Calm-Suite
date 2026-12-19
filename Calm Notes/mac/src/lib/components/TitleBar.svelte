<!--
  The title band: macOS draws the traffic lights over its left end; then
  back/forward, the app's name in the middle and the sync state on the right
  ("Synced with Tower", a teal dot; peach while syncing). The window has no
  separate title bar, so the band is the window's drag handle:
  `data-tauri-drag-region` lets you move the window by it.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import * as api from "$lib/api";
  import { syncLine } from "$lib/format";

  const tone = $derived(
    !app.sync || app.sync.state === "unpaired" ? "off" : app.sync.state === "syncing" ? "busy" : app.sync.state === "idle" ? "ok" : "warn",
  );
</script>

<header class="band" data-tauri-drag-region>
  <div class="lights" data-tauri-drag-region></div>
  <span class="nav">
    <button title="Back (⌘[)" aria-label="Back" onclick={() => app.goBack()}>
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 5l-7 7 7 7" /></svg>
    </button>
    <button title="Forward (⌘])" aria-label="Forward" onclick={() => app.goForward()}>
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 5l7 7-7 7" /></svg>
    </button>
  </span>
  <span class="name" data-tauri-drag-region>Calm Notes</span>
  <button class="sync {tone}" title={app.sync?.message ?? "Sync now"} onclick={() => api.syncNow().catch(() => {})}>
    <i></i>{syncLine(app.sync)}
  </button>
</header>

<style>
  .band {
    grid-column: 1 / -1;
    position: relative;
    display: flex;
    align-items: center;
    justify-content: center;
    background: var(--band);
    border-bottom: 1px solid var(--hair);
    padding: 0 14px;
    user-select: none;
    -webkit-user-select: none;
  }
  /* Room for macOS's traffic lights, drawn over this band. */
  .lights {
    position: absolute;
    left: 0;
    top: 0;
    width: 80px;
    height: 100%;
  }
  .nav {
    position: absolute;
    left: 84px;
    display: flex;
    gap: 2px;
  }
  .nav button {
    width: 26px;
    height: 24px;
    border-radius: 6px;
    display: grid;
    place-items: center;
    color: var(--ink2);
  }
  .nav button:hover {
    color: var(--ink);
    background: var(--hair2);
  }
  .name {
    font-size: 13px;
    font-weight: 600;
    color: var(--ink2);
  }
  .sync {
    position: absolute;
    right: 14px;
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 12px;
    color: var(--ink2);
    padding: 3px 8px;
    border-radius: 6px;
    white-space: nowrap;
  }
  .sync:hover {
    background: var(--hair2);
    color: var(--ink);
  }
  .sync i {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--ink3);
    display: block;
  }
  .sync.ok i {
    background: var(--now);
  }
  .sync.busy i {
    background: var(--acc);
    animation: pulse 1s ease-in-out infinite alternate;
  }
  .sync.warn i {
    background: #e5a04a;
  }
  @keyframes pulse {
    to {
      opacity: 0.35;
    }
  }
</style>
