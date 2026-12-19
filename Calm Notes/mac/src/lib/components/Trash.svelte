<!--
  Pages deleted in the last 30 days (newest first). Restore brings back the
  page with everything that was deleted with it (its blocks, placements and
  favourites; a database's rows, properties and views) — the same rule the
  server uses, so both agree. Rows deleted together with their database are
  not listed: they come back with it.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { stamp } from "$lib/format";
  import type { Page } from "$lib/types";

  let pages = $state<Page[]>([]);

  async function load() {
    pages = await api.trash().catch(() => []);
  }

  $effect(() => {
    void app.remoteTick;
    load();
  });

  $effect(() => {
    app.hints = [{ keys: ["click"], label: "restore" }];
  });

  function daysLeft(deleted: string): number {
    return Math.max(0, 30 - Math.floor((Date.now() - new Date(deleted).getTime()) / 86_400_000));
  }

  async function restore(p: Page) {
    await app.restore(p.id);
    await load();
    app.open(p.id);
  }
</script>

<div class="trash">
  <div class="eyebrow">Trash · {pages.length} page{pages.length === 1 ? "" : "s"}</div>
  <h1 class="title">Trash</h1>
  <p class="sub">Deleted pages stay here for 30 days, on every device.</p>
  {#each pages as p (p.id)}
    <div class="tr">
      <span class="g"><i style:background={app.colourOf(p.id)}></i></span>
      <span class="tt">
        <span class="t">{p.title || "Untitled"}</span>
        <span class="when">{#if p.database_id}{app.title(p.database_id)} · {/if}deleted {stamp(p.deleted_at!)} · {daysLeft(p.deleted_at!)} days left</span>
      </span>
      <button class="btn ghost" onclick={() => restore(p)}>Restore</button>
    </div>
  {:else}
    <p class="none">Nothing in the Trash.</p>
  {/each}
</div>

<style>
  .trash {
    max-width: 820px;
    padding: 34px 56px 60px;
  }
  .title {
    margin: 2px 0 0;
  }
  .sub {
    font-size: 14px;
    color: var(--ink2);
    margin: 10px 0 22px;
  }
  .tr {
    display: flex;
    align-items: center;
    gap: 14px;
    padding: 12px 0;
    border-bottom: 1px solid var(--hair2);
  }
  .g {
    width: 36px;
    height: 36px;
    border-radius: 10px;
    background: var(--surface);
    display: grid;
    place-items: center;
    flex: none;
  }
  .g i {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    display: block;
  }
  .tt {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  .t {
    font-size: 15px;
    font-weight: 600;
  }
  .when {
    font-size: 13px;
    color: var(--ink2);
  }
  .tr .btn {
    height: 32px;
  }
  .none {
    color: var(--ink2);
    font-size: 14px;
  }
</style>
