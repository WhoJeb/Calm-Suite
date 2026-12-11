<!--
  The Trash, as a calm overlay (opened from the sidebar): events deleted in
  the last 30 days, newest first, each with Restore. Restoring brings the
  event back as a NEW event (the server treats deletions as final), with the
  occurrences that were changed when it was deleted. "Empty Trash" removes
  them for good on this Mac (asks first). Esc or "Close" dismisses it.
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import * as api from "$lib/api";
  import { errorText } from "$lib/errorText";
  import { ago } from "$lib/syncText";
  import type { TrashItem } from "$lib/types";

  interface Props {
    onClose: () => void;
  }
  let { onClose }: Props = $props();

  let items = $state<TrashItem[] | null>(null);
  let busy = $state(false);
  let error = $state<string | null>(null);
  let note = $state<string | null>(null);
  let confirmEmpty = $state(false);
  let panel: HTMLElement | undefined = $state();
  const now = new Date();

  async function load() {
    try {
      items = await api.listTrash();
    } catch (e) {
      error = errorText(e);
    }
  }

  onMount(() => {
    load();
    tick().then(() => panel?.focus());
    return api.onDataChanged(load);
  });

  async function act(f: () => Promise<void>) {
    busy = true;
    error = null;
    note = null;
    try {
      await f();
      await load();
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  const restore = (t: TrashItem) =>
    act(async () => {
      const e = await api.restoreFromTrash(t.id);
      note = `“${e.title}” is back${t.calendar_deleted ? " (in another calendar, as its own was deleted)" : ""}.`;
      api.notifyDataChanged();
    });

  function empty() {
    if (!confirmEmpty) {
      confirmEmpty = true;
      return;
    }
    confirmEmpty = false;
    act(async () => {
      const r = await api.emptyTrash(true);
      note = r.kept_pending
        ? `${r.kept_pending} not yet sent to your server; they leave the Trash after the next sync.`
        : "The Trash is empty.";
    });
  }

  function when(t: TrashItem): string {
    const d = t.start.slice(0, 10);
    const date = new Date(`${d}T00:00:00`).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" });
    return t.all_day ? date : `${date}, ${t.start.slice(11, 16)}`;
  }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      e.stopPropagation();
      if (confirmEmpty) confirmEmpty = false;
      else onClose();
    }
  }
</script>

<svelte:window onkeydowncapture={onKeydown} />

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="scrim" onclick={(e) => e.target === e.currentTarget && onClose()}>
  <div class="panel" role="dialog" aria-modal="true" aria-labelledby="trash-title" tabindex="-1" bind:this={panel}>
    <header>
      <h2 id="trash-title">Trash</h2>
      <button class="link" onclick={onClose}>Close</button>
    </header>
    <p class="hint">Deleted events stay here for 30 days. A restored event comes back as a new event.</p>

    {#if items === null}
      <p class="hint">Loading…</p>
    {:else if items.length === 0}
      <p class="hint">Nothing here.</p>
    {:else}
      <ul>
        {#each items as t (t.id)}
          <li>
            <span class="glyph" style:--c={t.calendar_colour || "currentColor"} aria-hidden="true">{t.calendar_glyph}</span>
            <span class="what">
              <span class="title">{t.title}{t.is_recurring ? " ↻" : ""}</span>
              <span class="meta">{when(t)} · {t.calendar_name}{t.calendar_deleted ? " (deleted)" : ""} · deleted {ago(t.deleted_at, now)}</span>
            </span>
            <button class="link" onclick={() => restore(t)} disabled={busy}>Restore</button>
          </li>
        {/each}
      </ul>
      <div class="actions">
        <button class="link danger" onclick={empty} disabled={busy}>{confirmEmpty ? "Really empty the Trash?" : "Empty Trash"}</button>
      </div>
      {#if confirmEmpty}<p class="hint">These events can't be restored afterwards.</p>{/if}
    {/if}
    {#if note}<p class="message" role="status">{note}</p>{/if}
    {#if error}<p class="message" role="alert">{error}</p>{/if}
  </div>
</div>

<style>
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 50;
    background: color-mix(in srgb, var(--color-background) 70%, transparent);
    display: grid;
    place-items: center;
  }
  .panel {
    width: min(480px, calc(100vw - 2 * var(--space-5)));
    max-height: calc(100vh - 2 * var(--space-5));
    overflow-y: auto;
    background: var(--color-surface);
    border: var(--size-hairline) solid var(--color-hairline);
    border-radius: var(--shape-radius-large);
    box-shadow: var(--shape-shadow);
    padding: var(--space-5);
    outline: none;
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin-bottom: var(--space-3);
  }
  h2 {
    font-size: var(--font-size-section);
  }
  .hint,
  .message {
    font-size: var(--font-size-small);
    color: var(--color-ink-secondary);
    margin: 0 0 var(--space-3);
  }
  .message {
    color: var(--color-ink);
    margin-top: var(--space-3);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  li {
    display: flex;
    gap: var(--space-2);
    align-items: baseline;
    padding: var(--space-2) 0;
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    font-size: var(--font-size-small);
  }
  .glyph {
    color: var(--c);
  }
  .what {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .title {
    overflow-wrap: anywhere;
  }
  .meta {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
  }
  .actions {
    margin-top: var(--space-4);
  }
  .link {
    font-size: var(--font-size-small);
    color: var(--color-ink-secondary);
    text-decoration: underline;
    text-underline-offset: 3px;
  }
  .link:hover:not(:disabled) {
    color: var(--color-ink);
  }
</style>
