<!--
  A database as a table (Meridian database mockup): letter-spaced column
  heads, the Name cell with a bar in the row's colour (its first coloured
  select, else the database's), statuses as filled pills, dates as words,
  group headers as an eyebrow with a count, a summary row at the foot.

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
  import { rowColour } from "$lib/look";
  import { display, groupRows, isReadOnly, setValue, summary, visibleProperties, type ViewContext } from "$lib/views";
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
        {#if p.type === "title"}<span class="lb" style:background={rowColour(row, db.properties, db.page.id)}></span>{/if}<Value {d} />
        {#if p.type === "title"}
          {#if row.ada_unreviewed}<span class="av" title="Added by Ada">a</span>{/if}
          <button class="open" title="Open as a page (⌘⏎)" onclick={(e) => { e.stopPropagation(); onopen(row); }}>Open</button>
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
            {#if p.id.startsWith("rev:")}<span class="ty">⇆</span>{/if}{p.name}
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
              <span class="eyebrow sm">{g.label}</span>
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
        <tr class="new"><td colspan={columns.length}><button class="newrow" onclick={() => onnew({})}>+ New row</button></td></tr>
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
    font-size: 14.5px;
    table-layout: auto;
  }
  /* The Name column stays put while the rest scrolls under it. */
  th.nm,
  td.nm {
    position: sticky;
    left: 0;
    z-index: 1;
    background: var(--bg);
  }
  /* (opaque, so scrolled cells don't show through the pinned column) */
  tbody tr:not(.grp):not(.sum):not(.sel):not(.new):hover td {
    background: color-mix(in srgb, var(--surface) 60%, var(--bg));
  }
  th {
    font-size: 11.5px;
    font-weight: 700;
    letter-spacing: 0.2em;
    text-transform: uppercase;
    color: var(--ink2);
    text-align: left;
    padding: 0 14px;
    height: 40px;
    border-bottom: 1px solid var(--hair);
    white-space: nowrap;
    position: relative;
  }
  th.clickable {
    cursor: pointer;
  }
  th.clickable:hover,
  th.sorted {
    color: var(--ink);
  }
  th .ty {
    margin-right: 6px;
    letter-spacing: 0;
  }
  .grip {
    position: absolute;
    right: -3px;
    top: 8px;
    bottom: 8px;
    width: 6px;
    cursor: col-resize;
    z-index: 1;
    border-radius: 3px;
  }
  .grip:hover {
    background: var(--hair);
  }
  td {
    padding: 0 14px;
    height: 46px;
    border-bottom: 1px solid var(--hair2);
    white-space: nowrap;
    max-width: 420px;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .compact td {
    height: 40px;
  }
  td.num,
  th.num {
    text-align: right;
    font-variant-numeric: tabular-nums;
  }
  td.nm {
    font-weight: 600;
  }
  .lb {
    display: inline-block;
    width: 4px;
    height: 24px;
    border-radius: 2px;
    margin-right: 14px;
    vertical-align: middle;
  }
  td.focus {
    box-shadow: inset 0 0 0 2px var(--acc);
    border-radius: 8px;
  }
  tr.grp td {
    /* visible, so the sticky group name below sticks to the table's scroll box, not this cell */
    overflow: visible;
    height: 44px;
    padding-top: 12px;
    border-bottom: 1px solid var(--hair2);
  }
  tr.grp .gk {
    position: sticky;
    left: 14px;
    display: inline-flex;
    align-items: center;
    gap: 10px;
  }
  tr.grp .eyebrow {
    color: var(--ink);
  }
  .cnt {
    font-size: 13px;
    color: var(--ink2);
    font-variant-numeric: tabular-nums;
  }
  tr.sel td {
    background: var(--seg-on);
  }
  tr.sum td {
    border-bottom: 0;
    border-top: 1px solid var(--hair);
    font-size: 13px;
    font-weight: 400;
    color: var(--ink2);
    height: 42px;
  }
  tr.new td {
    border-bottom: 0;
    height: 42px;
  }
  .newrow {
    font-size: 14px;
    color: var(--ink2);
    padding-left: 18px;
  }
  .newrow:hover {
    color: var(--accs);
  }
  .open {
    font-size: 12px;
    font-weight: 600;
    color: var(--ink2);
    border: 1px solid var(--hair);
    border-radius: 999px;
    padding: 2px 10px;
    margin-left: 10px;
    background: var(--surface);
    visibility: hidden;
    vertical-align: 1px;
  }
  .open:hover {
    color: var(--ink);
  }
  tr:hover .open,
  tr.sel .open {
    visibility: visible;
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
</style>
