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
    app.stripMode = "trash";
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
  <h1>Trash</h1>
  <p class="sub">Deleted pages stay here for 30 days, on every device.</p>
  {#each pages as p (p.id)}
    <div class="tr">
      <span class="g">{p.icon ?? (p.is_database ? "⌗" : "¶")}</span>
      <span class="t">{p.title || "Untitled"}{#if p.database_id}<span class="in"> · {app.title(p.database_id)}</span>{/if}</span>
      <span class="when">deleted {stamp(p.deleted_at!)} · {daysLeft(p.deleted_at!)}d left</span>
      <button class="restore" onclick={() => restore(p)}>Restore</button>
    </div>
  {:else}
    <p class="none">Nothing in the Trash.</p>
  {/each}
</div>

<style>
  .trash {
    max-width: 760px;
    margin: 0 auto;
    padding: 30px 24px;
  }
  h1 {
    font: 600 26px/32px var(--sans);
    letter-spacing: -0.02em;
    margin: 0;
  }
  .sub {
    font: 11.5px var(--mono);
    color: var(--ink2);
    margin: 6px 0 18px;
  }
  .tr {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 36px;
    border-bottom: 1px solid var(--hair2);
    font-size: 13.5px;
  }
  .g {
    width: 14px;
    font-size: 10px;
    color: var(--ink2);
    text-align: center;
  }
  .t {
    flex: 1;
    font-weight: 500;
  }
  .in {
    color: var(--ink2);
    font-weight: 400;
  }
  .when {
    font: 11.5px var(--mono);
    color: var(--ink2);
  }
  .restore {
    font: 11px var(--mono);
    border: 1px solid var(--hair);
    border-radius: 4px;
    padding: 1px 7px;
    background: var(--surface);
  }
  .restore:hover {
    border-color: var(--ink);
  }
  .none {
    color: var(--ink2);
    font-size: 13px;
  }
</style>
