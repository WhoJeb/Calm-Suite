<!--
  Bottom-right messages: a problem (app.error, e.g. a failed save) or a quiet
  notice (app.toast, e.g. "Exported to ~/Downloads/Tasks.csv"). Both go away
  on their own after a few seconds; click to dismiss sooner.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
</script>

{#if app.error || app.notice}
  <div class="toasts" role="status" aria-live="polite">
    {#if app.error}
      <button class="toast err" title={app.error} onclick={() => (app.error = null)}><i></i><span>{app.error}</span></button>
    {/if}
    {#if app.notice}
      <button class="toast" title={app.notice} onclick={() => (app.notice = null)}><i></i><span>{app.notice}</span></button>
    {/if}
  </div>
{/if}

<style>
  .toasts {
    position: fixed;
    right: 20px;
    bottom: 20px;
    z-index: 70;
    display: flex;
    flex-direction: column;
    gap: 8px;
    align-items: flex-end;
  }
  .toast {
    display: flex;
    align-items: center;
    gap: 10px;
    max-width: 460px;
    padding: 11px 16px;
    border-radius: 14px;
    background: var(--surface);
    border: 1px solid var(--hair);
    box-shadow: var(--shadow);
    font-size: 13.5px;
    text-align: left;
  }
  .toast span {
    overflow: hidden;
    text-overflow: ellipsis;
    display: -webkit-box;
    -webkit-line-clamp: 3;
    line-clamp: 3;
    -webkit-box-orient: vertical;
  }
  .toast i {
    width: 4px;
    align-self: stretch;
    border-radius: 2px;
    background: var(--now);
    flex: none;
  }
  .toast.err i {
    background: var(--over);
  }
</style>
