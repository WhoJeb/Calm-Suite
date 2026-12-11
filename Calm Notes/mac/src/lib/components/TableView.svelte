<!--
  A database as a table (Switchboard database mockup).

  Keys (when the table has focus): j/k or ↓/↑ move the row, h/l or ←/→ move
  the cell, ⏎ edits the cell (space flips a checkbox), ⌘⏎ opens the row as a
  page, n adds a row. Double-click a cell to edit it; drag a column's right
  edge to resize it (widths are saved in the view, so they sync).

  With `group_by` set, rows come in groups (one header row per option, with a
  count). The last row sums each column (views.ts `summary`).

  Wide tables scroll sideways inside their own box (not the window), with the
  Name column pinned on the left so you always know which row you're in.
  Clicking a column header opens that property's settings (`onheader`).
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { chipClass, display, groupRows, isReadOnly, setValue, summary, visibleProperties, type ViewContext } from "$lib/views";
  import type { DatabaseData, Page, Property, ViewConfig } from "$lib/types";
  import Value from "./Value.svelte";
  import PropEditor from "./PropEditor.svelte";

  let {
    db,
    config,
    rows,
    ctx,
    compact = false,
    onopen,
    onnew,
    onconfig,
    onchanged,
    onheader,
  }: {
    db: DatabaseData;
    config: ViewConfig;
    rows: Page[];
    ctx: ViewContext;
    compact?: boolean;
    onopen: (row: Page) => void;
    onnew?: (values: Record<string, unknown>) => void;
    onconfig?: (config: ViewConfig) => void;
    onchanged: () => void;
    onheader?: (prop: Property) => void;
  } = $props();

  const columns = $derived(visibleProperties(db.properties, config));
  const groupProp = $derived(config.group_by ? db.properties.find((p) => p.id === config.group_by) : undefined);
  const groups = $derived(groupProp ? groupRows(rows, groupProp, false) : null);
  /** Rows in on-screen order (groups flattened), for j/k. */
  const ordered = $derived(groups ? groups.flatMap((g) => g.rows) : rows);
  const sortedBy = $derived(new Set((config.sorts ?? []).map((s) => s.property)));

  let selRow = $state(0);
  let selCol = $state(0);
  let editing = $state<{ prop: Property; row: Page; anchor: DOMRect } | null>(null);
  let tableEl: HTMLElement;

  const GLYPH: Record<string, string> = {
    title: "Aa", text: "≡", number: "#", select: "◉", multi_select: "☰", status: "◐", date: "◷", checkbox: "☑",
    url: "↗", email: "@", phone: "☏", relation: "⇄", rollup: "Σ", formula: "ƒ", created_time: "◷", last_edited_time: "◷",
  };

  function width(p: Property): number | undefined {
    return config.widths?.[p.id] ?? (p.type === "title" ? 300 : undefined);
  }

  function cellEl(r: number, c: number): HTMLElement | null {
    return tableEl?.querySelector(`[data-cell="${r}:${c}"]`) ?? null;
  }

  async function save(row: Page, prop: Property, value: unknown) {
    editing = null;
    // Show it now; the reload confirms it.
    if (prop.type === "title") row.title = String(value ?? "");
    else row.props = { ...(row.props ?? {}), [prop.id]: value ?? undefined };
    await app.patch([setValue(row, prop, value)]);
    onchanged();
    tableEl?.focus();
  }

  function edit(r: number, c: number) {
    const row = ordered[r];
    const prop = columns[c];
    if (!row || !prop) return;
    if (prop.type === "checkbox") return void save(row, prop, !row.props?.[prop.id]);
    if (isReadOnly(prop)) return;
    const el = cellEl(r, c);
    if (el) editing = { prop, row, anchor: el.getBoundingClientRect() };
  }

  function key(e: KeyboardEvent) {
    if (editing) return;
    const n = ordered.length;
    const k = e.key;
    if (k === "j" || k === "ArrowDown") selRow = Math.min(n - 1, selRow + 1);
    else if (k === "k" || k === "ArrowUp") selRow = Math.max(0, selRow - 1);
    else if (k === "l" || k === "ArrowRight") selCol = Math.min(columns.length - 1, selCol + 1);
    else if (k === "h" || k === "ArrowLeft") selCol = Math.max(0, selCol - 1);
    else if (k === "Enter" && (e.metaKey || e.ctrlKey)) ordered[selRow] && onopen(ordered[selRow]);
    else if (k === "Enter") edit(selRow, selCol);
    else if (k === " " && columns[selCol]?.type === "checkbox") edit(selRow, selCol);
    else if (k === "n" && onnew) onnew({});
    else return;
    e.preventDefault();
    e.stopPropagation();
    cellEl(selRow, selCol)?.scrollIntoView({ block: "nearest" });
  }

  // ---- column resize ----
  function startResize(e: PointerEvent, p: Property) {
    e.preventDefault();
    e.stopPropagation();
    const th = (e.currentTarget as HTMLElement).parentElement!;
    const start = e.clientX;
    const w0 = th.getBoundingClientRect().width;
    let w = w0;
    const move = (ev: PointerEvent) => {
      w = Math.max(60, Math.round(w0 + ev.clientX - start));
      th.style.width = `${w}px`;
    };
    const up = () => {
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", up);
      if (w !== w0 && onconfig) onconfig({ ...config, widths: { ...(config.widths ?? {}), [p.id]: w } });
    };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
  }

  function rowIndex(row: Page) {
    return ordered.indexOf(row);
  }
</script>

{#snippet rowLine(row: Page)}
  {@const r = rowIndex(row)}
  <tr class:sel={r === selRow && !compact} onclick={() => (selRow = r)} ondblclick={() => onopen(row)}>
    {#each columns as p, c (p.id)}
      {@const d = display(p, row, db.properties, ctx)}
      <td
        data-cell="{r}:{c}"
        class:nm={p.type === "title"}
        class:num={d.kind === "text" && d.right}
        class:focus={r === selRow && c === selCol && !compact}
        onclick={() => { selRow = r; selCol = c; if (p.type === "checkbox") edit(r, c); }}
        ondblclick={(e) => { if (p.type !== "title") { e.stopPropagation(); edit(r, c); } }}
      >
        <Value {d} />
        {#if p.type === "title"}
          {#if row.ada_unreviewed}<span class="av" title="Added by Ada">a</span>{/if}
          <button class="open" onclick={(e) => { e.stopPropagation(); onopen(row); }}>open ⌘⏎</button>
        {/if}
      </td>
    {/each}
  </tr>
{/snippet}

<!-- svelte-ignore a11y_no_noninteractive_tabindex -->
<div class="wrap" class:compact bind:this={tableEl} tabindex="0" onkeydown={key} role="grid">
  <table>
    <thead>
      <tr>
        {#each columns as p (p.id)}
          <th
            class:sorted={sortedBy.has(p.id)}
            class:num={p.type === "number"}
            class:nm={p.type === "title"}
            class:clickable={!!onheader && p.type !== "title"}
            style:width={width(p) ? `${width(p)}px` : undefined}
            style:min-width={width(p) ? `${width(p)}px` : undefined}
            title={onheader && p.type !== "title" ? `${p.name} · ${p.type.replaceAll("_", " ")} — click for settings` : undefined}
            onclick={() => onheader && p.type !== "title" && onheader(p)}
          >
            <span class="ty">{p.id.startsWith("rev:") ? "⇆" : (GLYPH[p.type] ?? "·")}</span>{p.name}
            {#if sortedBy.has(p.id)}{(config.sorts ?? []).find((s) => s.property === p.id)?.direction === "desc" ? " ↓" : " ↑"}{/if}
            {#if onconfig}<span class="grip" onpointerdown={(e) => startResize(e, p)} role="separator"></span>{/if}
          </th>
        {/each}
      </tr>
    </thead>
    <tbody>
      {#if groups && groupProp}
        {#each groups as g (g.key)}
          <tr class="grp">
            <td colspan={columns.length}>
              <!-- sticky, so the group's name stays in view when the table scrolls sideways -->
              <span class="gk">
              <span class="chip {chipClass(g.option, groupProp)}">{#if g.option?.glyph}<span class="gl">{g.option.glyph}</span>{/if}{g.label}</span>
              <span class="cnt">{g.rows.length}</span>
              </span>
            </td>
          </tr>
          {#each g.rows as row (row.id)}
            {@render rowLine(row)}
          {/each}
        {/each}
      {:else}
        {#each rows as row (row.id)}
          {@render rowLine(row)}
        {/each}
      {/if}
      {#if onnew}
        <tr class="new"><td colspan={columns.length}><button class="tool" onclick={() => onnew({})}>+ New row</button></td></tr>
      {/if}
      {#if !compact}
        <tr class="sum">
          {#each columns as p (p.id)}
            <td class:num={p.type === "number"}>{summary(p, rows)}</td>
          {/each}
        </tr>
      {/if}
    </tbody>
  </table>
</div>

{#if editing}
  <PropEditor prop={editing.prop} row={editing.row} anchor={editing.anchor} onsave={(v) => save(editing!.row, editing!.prop, v)} onclose={() => { editing = null; tableEl?.focus(); }} />
{/if}

<style>
  /* The table scrolls sideways inside this box; `max-width: 100%` + `min-width: 0`
     stop a wide table from pushing the whole page (and its last columns) off-screen. */
  .wrap {
    outline: none;
    overflow-x: auto;
    max-width: 100%;
    min-width: 0;
  }
  table {
    border-collapse: separate;
    border-spacing: 0;
    min-width: 100%;
    font-size: 13px;
    table-layout: auto;
  }
  /* The Name column stays put while the rest scrolls under it. */
  th.nm,
  td.nm {
    position: sticky;
    left: 0;
    z-index: 1;
    background: var(--surface);
    box-shadow: inset -1px 0 0 var(--hair2);
  }
  tr.sel td.nm {
    background: var(--ink);
  }
  /* (opaque, so scrolled cells don't show through the pinned column) */
  tbody tr:not(.grp):not(.sum):not(.sel):hover td.nm {
    background: color-mix(in srgb, var(--ink) 7%, var(--surface));
  }
  th.clickable:hover {
    color: var(--ink);
    background: var(--hair2);
  }
  th {
    font: 500 11px/16px var(--sans);
    text-transform: uppercase;
    letter-spacing: 0.06em;
    color: var(--ink2);
    text-align: left;
    padding: 8px 10px;
    border-bottom: 1px solid var(--hair);
    white-space: nowrap;
    position: relative;
  }
  th .ty {
    font-family: var(--mono);
    color: var(--ink3);
    margin-right: 5px;
    letter-spacing: 0;
    text-transform: none;
  }
  th.sorted {
    color: var(--ink);
  }
  .grip {
    position: absolute;
    right: -3px;
    top: 6px;
    bottom: 6px;
    width: 6px;
    cursor: col-resize;
    z-index: 1;
  }
  .grip:hover {
    background: var(--hair);
  }
  td {
    padding: 0 10px;
    height: 33px;
    border-bottom: 1px solid var(--hair2);
    white-space: nowrap;
    max-width: 420px;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .compact td {
    height: 30px;
  }
  td.num,
  th.num {
    text-align: right;
    font-family: var(--mono);
    font-size: 12px;
  }
  td.nm {
    font-weight: 500;
  }
  td.focus {
    box-shadow: inset 0 0 0 1.5px var(--acc);
    border-radius: 3px;
  }
  tr.grp td {
    /* visible, so the sticky group name below sticks to the table's scroll box, not this cell */
    overflow: visible;
    height: 36px;
    border-bottom: 1px solid var(--hair);
    font: 500 12px var(--sans);
    color: var(--ink2);
    padding-top: 8px;
  }
  tr.grp .gk {
    position: sticky;
    left: 16px;
    display: inline-flex;
    align-items: center;
  }
  tr.grp .chip {
    margin-right: 8px;
  }
  .cnt {
    font-family: var(--mono);
    color: var(--ink3);
  }
  tbody tr:not(.grp):not(.sum):not(.sel):hover td {
    background: var(--hair2);
  }
  tr.sel td {
    background: var(--ink);
    color: var(--surface);
  }
  tr.sel td :global(.chip) {
    color: var(--surface);
    background: color-mix(in srgb, var(--surface) 14%, transparent);
  }
  tr.sel td :global(.over) {
    color: var(--surface);
  }
  tr.sel td.focus {
    box-shadow: inset 0 0 0 1.5px var(--acc);
  }
  tr.sum td {
    border-bottom: 0;
    border-top: 1px solid var(--hair);
    font: 11.5px var(--mono);
    color: var(--ink2);
    height: 32px;
  }
  tr.new td {
    border-bottom: 0;
  }
  .open {
    font: 11px var(--mono);
    color: var(--ink2);
    border: 1px solid var(--hair);
    border-radius: 4px;
    padding: 1px 5px;
    margin-left: 8px;
    background: var(--surface);
    visibility: hidden;
  }
  tr:hover .open,
  tr.sel .open {
    visibility: visible;
  }
  .av {
    font: 600 9px var(--mono);
    border: 1px solid var(--hair);
    border-radius: 3px;
    padding: 0 3px;
    color: var(--ink2);
    margin-left: 6px;
  }
  tr.sel .av {
    color: var(--surface);
  }
</style>
