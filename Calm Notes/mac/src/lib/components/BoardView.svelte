<!--
  A database as a board: one column per option of the board property (status
  or select, or checked/unchecked), every option shown even when empty so you
  can drop into it. Drag a card to another column to change that value. Click
  a card to open the row as a page; "+" under a column adds a row with that value.
  Cards (Meridian) sit on the raised surface with a bar in the row's colour,
  the title in 600 and the view's visible properties underneath.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { boardProperty, chipClass, display, groupRows, setValue, type ViewContext } from "$lib/views";
  import { rowColour } from "$lib/look";
  import type { DatabaseData, Page, ViewConfig } from "$lib/types";
  import Value from "./Value.svelte";

  let {
    db,
    config,
    rows,
    ctx,
    compact = false,
    onopen,
    onnew,
    onchanged,
  }: {
    db: DatabaseData;
    config: ViewConfig;
    rows: Page[];
    ctx: ViewContext;
    compact?: boolean;
    onopen: (row: Page) => void;
    onnew?: (values: Record<string, unknown>) => void;
    onchanged: () => void;
  } = $props();

  const prop = $derived(boardProperty(db.properties, config));
  // Every option gets a column, empty ones too (so you can drop into them);
  // inside a page (a compact linked view) empty columns are left out to stay small.
  const columns = $derived(prop ? groupRows(rows, prop, true).filter((g) => !compact || g.rows.length > 0) : []);
  const shown = $derived(
    (config.visible ?? []).map((id) => db.properties.find((p) => p.id === id)).filter((p) => p && p.id !== prop?.id && p.type !== "title"),
  );

  let dragging = $state<Page | null>(null);
  let over = $state<string | null>(null);

  async function drop(key: string) {
    const row = dragging;
    dragging = null;
    over = null;
    if (!row || !prop) return;
    const value = prop.type === "checkbox" ? key === "true" : key === "" ? null : key;
    if ((row.props?.[prop.id] ?? null) === value) return;
    row.props = { ...(row.props ?? {}), [prop.id]: value ?? undefined };
    await app.patch([setValue(row, prop, value)]);
    onchanged();
  }
</script>

{#if !prop}
  <p class="empty">A board needs a status, select or checkbox property to make its columns.</p>
{:else}
  <div class="board" class:compact style:grid-template-columns="repeat({Math.max(columns.length, 1)}, minmax(180px, 1fr))">
    {#each columns as col (col.key)}
      <!-- svelte-ignore a11y_no_static_element_interactions -->
      <div
        class="bcol"
        class:over={over === col.key}
        ondragover={(e) => { if (dragging) { e.preventDefault(); over = col.key; } }}
        ondragleave={() => (over = null)}
        ondrop={(e) => { e.preventDefault(); void drop(col.key); }}
      >
        <div class="bh">
          <span class="dot pill {chipClass(col.option, prop)}"></span>
          <span class="eyebrow sm">{col.label}</span>
          <span class="n">{col.rows.length}</span>
        </div>
        {#each col.rows as row (row.id)}
          <button
            class="card"
            draggable="true"
            ondragstart={(e) => { dragging = row; e.dataTransfer?.setData("text/plain", row.id); }}
            ondragend={() => { dragging = null; over = null; }}
            onclick={() => onopen(row)}
            style:--bar={rowColour(row, db.properties, db.page.id)}
          >
            <div class="t">{row.title || "Untitled"}{#if row.ada_unreviewed}<span class="av">a</span>{/if}</div>
            {#if shown.length}
              <div class="m">
                {#each shown as p (p!.id)}
                  {@const d = display(p!, row, db.properties, ctx)}
                  {#if !(d.kind === "text" && !d.text) && !(d.kind === "chips" && !d.chips.length)}
                    <span class="v"><Value {d} small /></span>
                  {/if}
                {/each}
              </div>
            {/if}
          </button>
        {/each}
        {#if onnew}
          <button class="add" onclick={() => onnew({ [`prop:${prop.id}`]: prop.type === "checkbox" ? col.key === "true" : col.key || null })}>+ New</button>
        {/if}
      </div>
    {/each}
  </div>
{/if}

<style>
  .board {
    display: grid;
    gap: 16px;
    overflow-x: auto;
    padding-bottom: 8px;
  }
  .bcol {
    border-radius: 18px;
    padding: 6px;
    min-height: 80px;
  }
  .bcol.over {
    background: var(--seg-on);
  }
  .bh {
    display: flex;
    align-items: center;
    gap: 9px;
    height: 32px;
    padding: 0 6px;
    margin-bottom: 6px;
  }
  .bh .eyebrow {
    color: var(--ink);
  }
  .dot {
    width: 10px;
    height: 10px;
    min-width: 0;
    padding: 0;
    border-radius: 3px;
  }
  .bh .n {
    font-size: 13px;
    color: var(--ink2);
    font-variant-numeric: tabular-nums;
  }
  .card {
    display: block;
    position: relative;
    width: 100%;
    text-align: left;
    border-radius: 14px;
    padding: 12px 14px 12px 22px;
    margin-bottom: 10px;
    background: var(--surface);
    overflow: hidden;
  }
  .card::before {
    content: "";
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    width: 4px;
    background: var(--bar);
  }
  .card:hover {
    box-shadow: 0 0 0 1px var(--hair);
  }
  .card .t {
    font-size: 15px;
    font-weight: 600;
    line-height: 1.35;
  }
  .card .m {
    display: flex;
    gap: 6px 12px;
    margin-top: 8px;
    flex-wrap: wrap;
    font-size: 13px;
    color: var(--ink2);
    align-items: center;
  }
  .card .v {
    display: inline-flex;
    gap: 6px;
  }
  .av {
    font-size: 9.5px;
    font-weight: 700;
    border: 1px solid var(--hair);
    border-radius: 4px;
    padding: 0 4px;
    color: var(--ink2);
    margin-left: 8px;
  }
  .add {
    font-size: 14px;
    color: var(--ink2);
    padding: 6px 8px;
  }
  .add:hover {
    color: var(--accs);
  }
  .empty {
    color: var(--ink2);
    font-size: 14px;
  }
</style>
