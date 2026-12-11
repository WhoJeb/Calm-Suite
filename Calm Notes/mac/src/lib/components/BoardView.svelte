<!--
  A database as a board: one column per option of the board property (status
  or select, or checked/unchecked), every option shown even when empty so you
  can drop into it. Drag a card to another column to change that value. Click
  a card to open the row as a page; "+" under a column adds a row with that value.
  Cards show the view's visible properties as small chips/values.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { boardProperty, chipClass, display, groupRows, setValue, type ViewContext } from "$lib/views";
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
          <span class="chip {chipClass(col.option, prop)}">{#if col.option?.glyph}<span class="gl">{col.option.glyph}</span>{/if}{col.label}</span>
          <span class="n">{col.rows.length}</span>
        </div>
        {#each col.rows as row (row.id)}
          <button
            class="card"
            draggable="true"
            ondragstart={(e) => { dragging = row; e.dataTransfer?.setData("text/plain", row.id); }}
            ondragend={() => { dragging = null; over = null; }}
            onclick={() => onopen(row)}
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
          <button class="tool add" onclick={() => onnew({ [`prop:${prop.id}`]: prop.type === "checkbox" ? col.key === "true" : col.key || null })}>+ New</button>
        {/if}
      </div>
    {/each}
  </div>
{/if}

<style>
  .board {
    display: grid;
    gap: 10px;
    overflow-x: auto;
  }
  .bcol {
    border-radius: 8px;
    padding: 4px;
    min-height: 60px;
  }
  .bcol.over {
    box-shadow: inset 0 0 0 1.5px var(--acc);
  }
  .bh {
    display: flex;
    align-items: center;
    gap: 6px;
    font: 500 11.5px/20px var(--sans);
    color: var(--ink2);
    margin-bottom: 6px;
  }
  .bh .chip {
    height: 18px;
    font-size: 11px;
  }
  .bh .n {
    font-family: var(--mono);
    color: var(--ink3);
  }
  .card {
    display: block;
    width: 100%;
    text-align: left;
    border: 1px solid var(--hair);
    border-radius: 7px;
    padding: 7px 9px;
    margin-bottom: 6px;
    background: var(--surface);
    box-shadow: 0 1px 2px rgba(0, 0, 0, 0.04);
  }
  .card:hover {
    border-color: var(--ink3);
  }
  .card .t {
    font: 500 12.5px/18px var(--sans);
  }
  .card .m {
    display: flex;
    gap: 6px;
    margin-top: 5px;
    flex-wrap: wrap;
    font: 11px var(--mono);
    color: var(--ink2);
    align-items: center;
  }
  .card .v {
    display: inline-flex;
    gap: 4px;
  }
  .av {
    font: 600 9px var(--mono);
    border: 1px solid var(--hair);
    border-radius: 3px;
    padding: 0 3px;
    color: var(--ink2);
    margin-left: 6px;
  }
  .add {
    padding: 2px 6px;
  }
  .empty {
    color: var(--ink2);
    font-size: 13px;
  }
</style>
