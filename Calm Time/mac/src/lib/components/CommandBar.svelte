<!--
  ⌘K: one line at the top of the window for quick entry from anywhere.
  Same grammar as the Timer field: Enter starts a timer (or saves a manual
  entry if you typed a time); Esc closes. A band with a hairline, not a
  floating card.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import { parseLine, submitLine } from "$lib/quick";
  import { errorText } from "$lib/errorText";
  import QuickPreview from "./QuickPreview.svelte";

  let { onClose, onToast }: { onClose: () => void; onToast: (t: string) => void } = $props();
  let text = $state("");
  let error = $state("");
  let input: HTMLInputElement | undefined = $state();
  const parsed = $derived(parseLine(text));

  onMount(() => input?.focus());

  async function onKey(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      onClose();
    } else if (e.key === "Enter" && text.trim()) {
      e.preventDefault();
      try {
        onToast(await submitLine(text));
        onClose();
      } catch (err) {
        error = errorText(err);
      }
    }
  }
</script>

<div class="bar">
  <input bind:this={input} bind:value={text} type="text" placeholder="Start or log: Fix bug @calm #dev $ · Standup @work 45m yesterday"
    aria-label="Quick entry" onkeydown={onKey} oninput={() => (error = "")} />
  {#if error}<p class="caption">{error}</p>{:else if text.trim()}<QuickPreview q={parsed} />{/if}
</div>

<style>
  .bar {
    position: fixed;
    top: 0;
    left: 0;
    right: 0;
    z-index: 20;
    padding: var(--space-4) var(--space-6) var(--space-3);
    background: var(--color-surface);
    border-bottom: var(--size-hairline) solid var(--color-ink);
    border-radius: 0 0 var(--shape-radius-large) var(--shape-radius-large);
    box-shadow: var(--shape-shadow);
  }
  input {
    font-family: var(--font-family-display);
    font-size: var(--font-size-section);
  }
</style>
