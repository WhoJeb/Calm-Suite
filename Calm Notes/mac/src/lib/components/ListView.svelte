<!--
  A database as a plain list: one line per row (its colour square or chosen
  icon, title, then the view's
  visible properties on the right). j/k move, ⏎ opens. Good for reading lists
  and journals.
-->
<script lang="ts">
  import { display, type ViewContext } from "$lib/views";
  import type { DatabaseData, Page, ViewConfig } from "$lib/types";
  import Value from "./Value.svelte";
  import { customIcon, rowColour } from "$lib/look";

  let {
    db,
    config,
    rows,
    ctx,
    onopen,
    onnew,
  }: {
    db: DatabaseData;
    config: ViewConfig;
    rows: Page[];
    ctx: ViewContext;
    onopen: (row: Page) => void;
    onnew?: (values: Record<string, unknown>) => void;
  } = $props();

  const shown = $derived((config.visible ?? []).map((id) => db.properties.find((p) => p.id === id)).filter((p) => p && p.type !== "title"));
  let sel = $state(0);

  function key(e: KeyboardEvent) {
    if (e.key === "j" || e.key === "ArrowDown") sel = Math.min(rows.length - 1, sel + 1);
    else if (e.key === "k" || e.key === "ArrowUp") sel = Math.max(0, sel - 1);
    else if (e.key === "Enter" && rows[sel]) onopen(rows[sel]);
    else return;
    e.preventDefault();
  }
</script>

<!-- svelte-ignore a11y_no_noninteractive_tabindex -->
<div class="list" tabindex="0" onkeydown={key} role="listbox">
  {#each rows as row, i (row.id)}
    <button class="li" class:sel={i === sel} onclick={() => { sel = i; onopen(row); }}>
      <span class="g">{#if customIcon(row.icon)}{row.icon}{:else}<i style:background={rowColour(row, db.properties, db.page.id)}></i>{/if}</span>
      <span class="t">{row.title || "Untitled"}</span>
      <span class="props">
        {#each shown as p (p!.id)}
          <span class="v"><Value d={display(p!, row, db.properties, ctx)} small /></span>
        {/each}
      </span>
    </button>
  {:else}
    <p class="empty">No rows match this view.</p>
  {/each}
  {#if onnew}<button class="add" onclick={() => onnew({})}>+ New row</button>{/if}
</div>

<style>
  .list {
    outline: none;
  }
  .li {
    display: flex;
    align-items: center;
    gap: 14px;
    width: 100%;
    height: 46px;
    padding: 0 14px;
    border-bottom: 1px solid var(--hair2);
    text-align: left;
    font-size: 14.5px;
  }
  .li:hover {
    background: color-mix(in srgb, var(--surface) 60%, var(--bg));
  }
  .li.sel {
    background: var(--seg-on);
  }
  .g {
    width: 16px;
    display: grid;
    place-items: center;
    font-size: 14px;
    flex: none;
  }
  .g i {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    display: block;
  }
  .t {
    font-weight: 600;
    flex: 1;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .props {
    display: flex;
    gap: 18px;
    font-size: 13.5px;
    color: var(--ink2);
    align-items: center;
  }
  .empty {
    color: var(--ink2);
    font-size: 14px;
    padding: 12px 14px;
  }
  .add {
    margin: 10px 14px;
    font-size: 14px;
    color: var(--ink2);
  }
  .add:hover {
    color: var(--accs);
  }
</style>
