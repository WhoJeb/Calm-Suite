<!--
  A database as a plain list: one line per row (icon, title, then the view's
  visible properties on the right). j/k move, ⏎ opens. Good for reading lists
  and journals.
-->
<script lang="ts">
  import { display, type ViewContext } from "$lib/views";
  import type { DatabaseData, Page, ViewConfig } from "$lib/types";
  import Value from "./Value.svelte";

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
      <span class="g">{row.icon ?? "¶"}</span>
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
  {#if onnew}<button class="tool add" onclick={() => onnew({})}>+ New row</button>{/if}
</div>

<style>
  .list {
    outline: none;
  }
  .li {
    display: flex;
    align-items: center;
    gap: 10px;
    width: 100%;
    height: 34px;
    padding: 0 10px;
    border-bottom: 1px solid var(--hair2);
    text-align: left;
    font-size: 13.5px;
  }
  .li:hover {
    background: var(--hair2);
  }
  .li.sel {
    background: var(--ink);
    color: var(--surface);
  }
  .li.sel :global(.chip) {
    color: var(--surface);
    background: color-mix(in srgb, var(--surface) 14%, transparent);
  }
  .g {
    width: 14px;
    font-size: 10px;
    color: var(--ink2);
    text-align: center;
  }
  .li.sel .g {
    color: var(--surface);
  }
  .t {
    font-weight: 500;
    flex: 1;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .props {
    display: flex;
    gap: 14px;
    font: 12px var(--mono);
    color: var(--ink2);
    align-items: center;
  }
  .li.sel .props {
    color: var(--surface);
  }
  .empty {
    color: var(--ink2);
    font-size: 13px;
    padding: 10px;
  }
  .add {
    margin: 8px 10px;
  }
</style>
