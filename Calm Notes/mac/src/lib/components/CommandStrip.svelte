<!--
  The bottom band. Left: "›" and the keys that work right now (the open view
  sets them in app.hints). Right: what the page says about itself (edited when,
  words) and how many changes are waiting to sync. Clicking the "›" opens ⌘K
  (which opens upward from here).
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
</script>

<footer class="strip">
  <button class="cmd" onclick={() => (app.paletteOpen = true)}><b>›</b> {app.stripMode}</button>
  {#each app.hints as h (h.label)}
    <span class="h">{#each h.keys as k (k)}<kbd>{k}</kbd>{/each} {h.label}</span>
  {/each}
  <span class="sp"></span>
  {#if app.error}
    <span class="err" title={app.error}>{app.error}</span>
  {/if}
  {#if app.notice}
    <span class="note" title={app.notice}>{app.notice}</span>
  {/if}
  {#if app.status}<span>{app.status}</span>{/if}
  {#if app.sync && app.sync.pending_count > 0}
    <span title="Changes waiting to sync">↑ {app.sync.pending_count}</span>
  {/if}
</footer>

<style>
  .note {
    color: var(--ink);
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .strip {
    grid-column: 1 / -1;
    background: var(--band);
    border-top: 1px solid var(--hair);
    display: flex;
    align-items: center;
    gap: 18px;
    padding: 0 14px;
    font: 11.5px var(--mono);
    color: var(--ink2);
    white-space: nowrap;
    overflow: hidden;
    position: relative;
    z-index: 2;
  }
  .cmd {
    color: var(--ink);
    font: inherit;
  }
  .cmd b {
    color: var(--acc);
    font-weight: 600;
  }
  .h {
    display: flex;
    gap: 6px;
    align-items: center;
  }
  .sp {
    flex: 1;
  }
  kbd {
    font-size: 10px;
    padding: 1px 4px;
  }
  .err {
    color: var(--accs);
    overflow: hidden;
    text-overflow: ellipsis;
    max-width: 40%;
  }
</style>
