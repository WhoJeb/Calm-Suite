<!--
  A modal frame: dims the window, centres (or places) a card, closes on Esc or
  a click outside, and puts focus in the card. Esc is caught first (capture),
  so the page's own Esc handling doesn't also run.
-->
<script lang="ts">
  import { onMount, tick, type Snippet } from "svelte";

  interface Props {
    label: string;
    width?: number;
    /** Dim the window behind (default true). */
    scrim?: boolean;
    /** Fixed position instead of centred, e.g. { top: 120, left: 216 }. */
    at?: { top: number; left: number } | null;
    onClose: () => void;
    children: Snippet;
  }
  let { label, width = 440, scrim = true, at = null, onClose, children }: Props = $props();

  let card: HTMLDivElement | undefined = $state();

  onMount(() => {
    const before = document.activeElement as HTMLElement | null;
    tick().then(() => {
      const first = card?.querySelector<HTMLElement>("[data-autofocus], input:not([type=hidden]), select, textarea, button");
      (first ?? card)?.focus();
    });
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        onClose();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => {
      window.removeEventListener("keydown", onKey, true);
      before?.focus?.({ preventScroll: true });
    };
  });
</script>

{#if scrim}
  <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
  <div class="scrim" onclick={onClose}></div>
{/if}
<div
  class="dialog"
  class:centred={!at}
  role="dialog"
  aria-modal="true"
  aria-label={label}
  tabindex="-1"
  bind:this={card}
  style:width="{width}px"
  style:top={at ? `${at.top}px` : undefined}
  style:left={at ? `${at.left}px` : undefined}
>
  {@render children()}
</div>

<style>
  .dialog {
    max-height: calc(100vh - 80px);
    overflow-y: auto;
    outline: none;
  }
  .centred {
    top: 50%;
    left: 50%;
    transform: translate(-50%, -50%);
  }
</style>
