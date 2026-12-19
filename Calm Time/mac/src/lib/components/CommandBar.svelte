<!--
  ⌘K: one line at the top of the window for quick entry from anywhere.
  Same grammar as the Timer field: Enter starts a timer (or saves a manual
  entry if you typed a time); Esc closes. A raised card near the top of the
  window, over a dimmed window.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import { parseLine, submitLine } from "$lib/quick";
  import { errorText } from "$lib/errorText";
  import QuickPreview from "./QuickPreview.svelte";
  import Icon from "./Icon.svelte";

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

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="scrim" onclick={onClose}></div>
<div class="dialog bar" role="dialog" aria-modal="true" aria-label="Quick entry">
  <div class="eyebrow">Start or log</div>
  <div class="box">
    <span class="go"><Icon name="play" size={20} /></span>
    <input bind:this={input} bind:value={text} type="text" placeholder="Fix bug @calm #dev $ · Standup @work 45m yesterday"
      aria-label="Quick entry" spellcheck="false" autocomplete="off" onkeydown={onKey} oninput={() => (error = "")} />
    <kbd>esc</kbd>
  </div>
  <div class="under">
    {#if error}<p class="error">{error}</p>{:else if text.trim()}<QuickPreview q={parsed} />{:else}<p class="muted small">@project /task #tag $ — or a time like 45m, 9:00-10:30, yesterday. Enter starts a timer.</p>{/if}
  </div>
</div>

<style>
  .bar {
    top: 110px;
    left: 50%;
    transform: translateX(-50%);
    width: min(640px, calc(100vw - 48px));
    padding: 18px 20px 16px;
  }
  .box {
    margin-top: 10px;
    height: 52px;
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 0 12px 0 10px;
    border-radius: 12px;
    background: var(--color-background);
    border: 1px solid var(--color-accent);
    box-shadow: var(--shape-glow);
  }
  .go {
    color: var(--color-accent);
    display: grid;
    place-items: center;
    width: 30px;
  }
  input {
    flex: 1;
    border: none !important;
    background: none !important;
    box-shadow: none !important;
    padding: 0;
    font-size: 18px;
    font-weight: 500;
  }
  .under {
    margin-top: 12px;
    min-height: 30px;
    display: flex;
    align-items: center;
  }
  .under > :global(*) {
    flex: 1;
  }
</style>
