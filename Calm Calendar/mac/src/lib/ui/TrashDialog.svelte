<!--
  Trash: events deleted in the last 30 days, newest first, each with Restore
  (it comes back as a new event, as the server treats deletions as final).
  Empty Trash removes them for good on this Mac, after asking.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { errorText } from "$lib/errorText";
  import { ago } from "$lib/syncText";
  import type { TrashItem } from "$lib/types";
  import Dialog from "./Dialog.svelte";
  import Icon from "./Icon.svelte";
  import { shortDate } from "./look";

  let { onClose }: { onClose: () => void } = $props();

  let items = $state<TrashItem[] | null>(null);
  let busy = $state(false);
  let error = $state<string | null>(null);
  let note = $state<string | null>(null);
  let confirmEmpty = $state(false);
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
      note = r.kept_pending ? `${r.kept_pending} not yet sent to your server; they leave after the next sync.` : "The Trash is empty.";
    });
  }

  const when = (t: TrashItem) => (t.all_day ? shortDate(t.start.slice(0, 10), true) : `${shortDate(t.start.slice(0, 10), true)}, ${t.start.slice(11, 16)}`);
</script>

<Dialog label="Trash" width={560} onClose={onClose}>
  <div class="wrap">
    <header>
      <div>
        <h2>Trash</h2>
        <p class="muted">Deleted events stay here for 30 days.</p>
      </div>
      <button class="icon-btn" onclick={onClose} aria-label="Close"><Icon name="close" /></button>
    </header>

    {#if items === null}
      <p class="muted">Loading…</p>
    {:else if items.length === 0}
      <p class="muted empty">Nothing here.</p>
    {:else}
      <ul>
        {#each items as t (t.id)}
          <li>
            <span class="bar" style:background={t.calendar_colour || "#7C8591"}></span>
            <span class="what">
              <span class="t">{t.title}{t.is_recurring ? " · repeats" : ""}</span>
              <span class="m">{when(t)} · {t.calendar_name}{t.calendar_deleted ? " (deleted)" : ""} · deleted {ago(t.deleted_at, now)}</span>
            </span>
            <button class="btn outline" onclick={() => restore(t)} disabled={busy}>Restore</button>
          </li>
        {/each}
      </ul>
      <div class="foot">
        {#if confirmEmpty}<span class="muted">They can't be restored afterwards.</span>{/if}
        <button class="btn danger" onclick={empty} disabled={busy}>{confirmEmpty ? "Empty for good" : "Empty Trash"}</button>
      </div>
    {/if}
    {#if note}<p class="note" role="status">{note}</p>{/if}
    {#if error}<p class="error" role="alert">{error}</p>{/if}
  </div>
</Dialog>

<style>
  .wrap {
    padding: 20px 22px;
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    margin-bottom: 8px;
  }
  h2 {
    font-size: 22px;
    font-weight: 900;
  }
  header p {
    margin: 2px 0 0;
    font-size: 13px;
  }
  .empty {
    padding: 20px 0;
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
    max-height: 50vh;
    overflow-y: auto;
  }
  li {
    display: flex;
    gap: 12px;
    align-items: center;
    padding: 10px 0;
    border-bottom: 1px solid var(--color-hairline);
  }
  .bar {
    width: 4px;
    align-self: stretch;
    border-radius: 2px;
    flex: none;
  }
  .what {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .t {
    font-weight: 600;
  }
  .m {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .foot {
    display: flex;
    justify-content: flex-end;
    align-items: center;
    gap: 12px;
    margin-top: 12px;
    font-size: 13px;
  }
  .note,
  .error {
    font-size: 13px;
    margin: 10px 0 0;
  }
  .error {
    color: #e5747a;
  }
</style>
