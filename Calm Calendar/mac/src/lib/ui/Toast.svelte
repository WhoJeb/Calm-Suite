<!-- The toast at the bottom: what just happened, and Undo. -->
<script lang="ts">
  import Icon from "./Icon.svelte";
  import { hideToast, toast } from "./toasts.svelte";

  let { onUndo }: { onUndo: () => void } = $props();
</script>

{#if toast.current}
  {#key toast.current.id}
    <div class="toast" role="status">
      <span class="text">{toast.current.text}</span>
      {#if toast.current.undo}
        <button class="undo" onclick={() => { hideToast(); onUndo(); }}><Icon name="undo" size={16} />Undo</button>
      {/if}
      <button class="x" onclick={hideToast} aria-label="Dismiss"><Icon name="close" size={14} /></button>
    </div>
  {/key}
{/if}

<style>
  .toast {
    position: fixed;
    left: 50%;
    bottom: 24px;
    transform: translateX(-50%);
    z-index: 60;
    display: flex;
    align-items: center;
    gap: 14px;
    max-width: min(560px, 90vw);
    padding: 10px 10px 10px 18px;
    border-radius: 14px;
    background: var(--color-ink);
    color: var(--color-background);
    box-shadow: 0 14px 40px rgba(0, 0, 0, 0.35);
    animation: up 160ms ease-out;
  }
  @keyframes up {
    from {
      transform: translate(-50%, 12px);
      opacity: 0;
    }
  }
  .text {
    font-size: 14px;
    font-weight: 500;
    min-width: 0;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .undo {
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 6px 12px;
    border-radius: 999px;
    background: var(--color-accent);
    color: var(--ink-on-accent);
    font-weight: 700;
    font-size: 13px;
    flex: none;
  }
  .x {
    width: 26px;
    height: 26px;
    display: grid;
    place-items: center;
    border-radius: 50%;
    opacity: 0.7;
    flex: none;
  }
  .x:hover {
    opacity: 1;
  }
</style>
