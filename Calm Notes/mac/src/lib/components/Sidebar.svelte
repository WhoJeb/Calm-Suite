<!--
  The left column: the "Search or command" box (⌘K), then Favourites (⌘1),
  Pages (⌘2, the tree) and Databases (⌘3), then Trash and Settings. Rows carry
  a small coloured square (a page's swatch); a page with subpages shows its
  disclosure triangle instead. Each tree row is one PLACEMENT, so a page shown in two places
  ("Also show in…") appears twice and each copy expands on its own.

  Drag a row onto another: the top quarter drops before it, the bottom quarter
  after it, the middle inside it (as its last child). tree.ts works out the new
  parent and position and refuses moves that would put a page inside itself.

  Right-click a row for its menu: new subpage, favourite, also show in…, remove
  from here, delete.
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import { visibleRows, dropPlacement, type DropWhere, type TreeRow } from "$lib/tree";
  import { sortByPosition } from "@calm/notes-editor";
  import type { Page, Placement } from "$lib/types";
  import PagePicker from "./PagePicker.svelte";

  let { focusSection = $bindable(null) }: { focusSection?: string | null } = $props();

  // Database rows show in the tree only if they were also placed there (multi-homing);
  // top-level databases show under "Databases" instead of Pages.
  const treeRows = $derived(
    visibleRows(app.sidebar.pages, app.sidebar.placements, app.expanded, (p) => !(p.is_database && isTopLevel(p.id))),
  );
  const databases = $derived(
    sortByPosition(app.sidebar.placements.filter((pl) => !pl.parent_page_id))
      .map((pl) => app.pageById.get(pl.page_id))
      .filter((p): p is Page => !!p && p.is_database),
  );
  const favourites = $derived(
    sortByPosition(app.sidebar.favourites)
      .map((f) => app.pageById.get(f.page_id))
      .filter((p): p is Page => !!p),
  );
  const todayLabel = $derived.by(() => {
    const d = new Date();
    return `Today · ${["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][d.getDay()]} ${d.getDate()} ${["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][d.getMonth()]}`;
  });

  function isTopLevel(id: string) {
    return app.sidebar.placements.some((pl) => pl.page_id === id && !pl.parent_page_id);
  }

  function childCount(id: string) {
    return app.sidebar.placements.filter((p) => p.parent_page_id === id).length;
  }

  function selected(id: string, path?: string[]) {
    const route = app.route;
    if (route.kind !== "page" || route.id !== id) return false;
    // With multi-homing, highlight the copy you came through (or every copy
    // when you came from elsewhere, e.g. search).
    const via = route.via.join("/");
    return !path || via === path.join("/") || !treeRows.some((r) => r.page.id === id && r.path.join("/") === via);
  }

  // ---- drag and drop ----
  let dragging = $state<Placement | null>(null);
  let dropAt = $state<{ id: string; where: DropWhere } | null>(null);

  function whereIn(e: DragEvent): DropWhere {
    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
    const y = (e.clientY - r.top) / r.height;
    return y < 0.25 ? "before" : y > 0.75 ? "after" : "inside";
  }

  function onDragOver(e: DragEvent, row: TreeRow) {
    if (!dragging || dragging.id === row.placement.id) return;
    e.preventDefault();
    dropAt = { id: row.placement.id, where: whereIn(e) };
  }

  async function onDrop(e: DragEvent, row: TreeRow) {
    e.preventDefault();
    const moving = dragging;
    const where = dropAt?.where ?? "inside";
    dragging = null;
    dropAt = null;
    if (!moving) return;
    const to = dropPlacement(moving, row.placement, where, app.sidebar.placements);
    if (to) await app.movePlacement(moving, to);
  }

  // ---- context menu ----
  let menu = $state<{ x: number; y: number; page: Page; placement: Placement | null } | null>(null);
  let picker = $state<{ page: Page } | null>(null);

  function openMenu(e: MouseEvent, page: Page, placement: Placement | null) {
    e.preventDefault();
    menu = { x: e.clientX, y: e.clientY, page, placement };
  }

  async function run(fn: () => unknown) {
    menu = null;
    await fn();
  }

  let sideEl: HTMLElement;
  $effect(() => {
    if (!focusSection) return;
    const el = sideEl.querySelector<HTMLElement>(`[data-section="${focusSection}"] .row`);
    el?.focus();
    focusSection = null;
  });

  function keyNav(e: KeyboardEvent) {
    if (!["ArrowDown", "ArrowUp", "j", "k"].includes(e.key)) return;
    const rows = [...sideEl.querySelectorAll<HTMLElement>(".row")];
    const i = rows.indexOf(document.activeElement as HTMLElement);
    const next = rows[i + (e.key === "ArrowDown" || e.key === "j" ? 1 : -1)];
    if (next) {
      e.preventDefault();
      next.focus();
    }
  }
</script>

<svelte:window onclick={() => (menu = null)} />

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<nav class="side" bind:this={sideEl} onkeydown={keyNav}>
  <button class="qa" onclick={() => (app.paletteOpen = true)}>
    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5" /><path d="M15.5 15.5 21 21" /></svg>
    <span>Search or command</span><kbd>⌘K</kbd>
  </button>

  <section data-section="favourites">
    <div class="lab"><span>Favourites</span><kbd>⌘1</kbd></div>
    <button class="row" onclick={() => app.today()}>
      <span class="g" style:background="var(--acc)"></span><span class="t">{todayLabel}</span>
    </button>
    {#each favourites as p (p.id)}
      <button class="row" class:sel={selected(p.id)} onclick={() => app.open(p.id)} oncontextmenu={(e) => openMenu(e, p, null)}>
        <span class="g" style:background={app.colourOf(p.id)}></span><span class="t">{p.title || "Untitled"}</span>
        {#if p.is_database}<span class="n">{app.sidebar.row_counts[p.id] ?? 0}</span>{/if}
      </button>
    {/each}
  </section>

  <section data-section="pages">
    <div class="lab">
      <span>Pages</span>
      <span class="labtools"><button class="add" title="New page (⌘N)" onclick={() => app.newPage(null)}>+</button><kbd>⌘2</kbd></span>
    </div>
    {#each treeRows as row (row.placement.id + row.path.join("/"))}
      {@const sel = selected(row.page.id, row.path)}
      <button
        class="row"
        class:sel
        class:drop-before={dropAt?.id === row.placement.id && dropAt.where === "before"}
        class:drop-after={dropAt?.id === row.placement.id && dropAt.where === "after"}
        class:drop-inside={dropAt?.id === row.placement.id && dropAt.where === "inside"}
        style:padding-left="{10 + row.depth * 18}px"
        draggable="true"
        ondragstart={(e) => { dragging = row.placement; e.dataTransfer?.setData("text/plain", row.page.id); }}
        ondragend={() => { dragging = null; dropAt = null; }}
        ondragover={(e) => onDragOver(e, row)}
        ondragleave={() => (dropAt = null)}
        ondrop={(e) => onDrop(e, row)}
        onclick={() => app.open(row.page.id, row.path)}
        oncontextmenu={(e) => openMenu(e, row.page, row.placement)}
      >
        {#if row.hasChildren}
          <!-- svelte-ignore a11y_click_events_have_key_events -->
          <!-- svelte-ignore a11y_no_static_element_interactions -->
          <span class="tw" onclick={(e) => { e.stopPropagation(); app.toggleExpanded(row.placement.id); }}>{row.expanded ? "▾" : "▸"}</span>
        {:else}
          <span class="g" style:background={sel || row.page.is_database ? app.colourOf(row.page.id) : "var(--hair)"}></span>
        {/if}
        <span class="t">{row.page.title || "Untitled"}</span>
        {#if row.page.ada_unreviewed}<span class="av" title="Added by Ada, not reviewed yet">a</span>{/if}
        {#if !row.expanded && childCount(row.page.id) > 12}<span class="n">{childCount(row.page.id)}</span>{/if}
        {#if !row.placement.is_home}<span class="n" title="Also shown here">↗</span>{/if}
      </button>
    {/each}
  </section>

  <section data-section="databases">
    <div class="lab">
      <span>Databases</span>
      <span class="labtools"><button class="add" title="New database" onclick={() => app.newDatabase(null)}>+</button><kbd>⌘3</kbd></span>
    </div>
    {#each databases as p (p.id)}
      <button class="row" class:sel={selected(p.id)} onclick={() => app.open(p.id, [p.id])} oncontextmenu={(e) => openMenu(e, p, app.sidebar.placements.find((pl) => pl.page_id === p.id && !pl.parent_page_id) ?? null)}>
        <span class="g" style:background={app.colourOf(p.id)}></span><span class="t">{p.title || "Untitled"}</span>
        <span class="n">{app.sidebar.row_counts[p.id] ?? 0}</span>
      </button>
    {/each}
  </section>

  <div class="foot">
    <button class="row" class:sel={app.route.kind === "trash"} onclick={() => app.go({ kind: "trash" })}>
      <svg class="ic" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3" /></svg>
      <span class="t">Trash</span>
    </button>
    <button class="row" class:sel={app.route.kind === "settings"} onclick={() => app.go({ kind: "settings" })}>
      <svg class="ic" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4" /></svg>
      <span class="t">Settings</span><span class="n">⌘,</span>
    </button>
  </div>
</nav>

{#if menu}
  {@const m = menu}
  <div class="menu" style:left="{m.x}px" style:top="{m.y}px" role="menu">
    {#if !m.page.database_id}
      <button class="mi" onclick={() => run(() => app.newPage(m.page.id))}>New subpage</button>
    {/if}
    <button class="mi" onclick={() => run(() => app.toggleFavourite(m.page.id))}>{app.isFavourite(m.page.id) ? "Remove from favourites" : "Add to favourites"}</button>
    <button class="mi" onclick={(e) => { e.stopPropagation(); menu = null; picker = { page: m.page }; }}>Also show in…</button>
    {#if m.placement && app.sidebar.placements.filter((p) => p.page_id === m.page.id).length > 1}
      <button class="mi" onclick={() => run(() => app.removePlacement(m.placement!))}>Remove from here</button>
    {/if}
    {#if m.page.is_database}
      <button class="mi" onclick={() => run(() => app.today())}>Today's note<span class="sc">⌘D</span></button>
    {/if}
    <hr />
    <button class="mi" onclick={() => run(() => app.deletePage(m.page.id))}>Move to Trash</button>
  </div>
{/if}

{#if picker}
  <PagePicker
    title={`Also show “${picker.page.title || "Untitled"}” in…`}
    allowTop
    exclude={picker.page.id}
    onpick={async (id) => { const p = picker!.page; picker = null; await app.alsoShowIn(p.id, id); }}
    onclose={() => (picker = null)}
  />
{/if}

<style>
  .side {
    background: var(--bg);
    border-right: 1px solid var(--hair);
    padding: 16px 14px 12px;
    overflow: auto;
    display: flex;
    flex-direction: column;
    min-height: 0;
  }
  .qa {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 40px;
    flex: none;
    padding: 0 8px 0 12px;
    border-radius: 12px;
    background: var(--surface);
    border: 1px solid var(--hair);
    font-size: 14px;
    color: var(--ink2);
    text-align: left;
  }
  .qa span {
    flex: 1;
  }
  .qa:hover {
    border-color: var(--ink3);
  }
  .qa kbd {
    font-size: 12px;
  }
  .lab {
    padding: 0 8px;
    margin: 22px 0 6px;
    height: 20px;
  }
  .lab kbd,
  .add {
    opacity: 0;
  }
  .side:hover .lab kbd,
  .lab:hover .add {
    opacity: 1;
  }
  .labtools {
    display: flex;
    gap: 6px;
    align-items: center;
  }
  .add {
    color: var(--ink2);
    font-size: 16px;
    font-weight: 600;
    line-height: 1;
    letter-spacing: 0;
    width: 20px;
    height: 20px;
    border-radius: 6px;
  }
  .add:hover {
    color: var(--ink);
    background: var(--surface);
  }
  .row {
    display: flex;
    align-items: center;
    gap: 10px;
    width: 100%;
    height: 34px;
    flex: none;
    padding: 0 10px;
    border-radius: 10px;
    font-size: 14.5px;
    font-weight: 500;
    color: var(--ink);
    white-space: nowrap;
    text-align: left;
    outline: none;
    position: relative;
  }
  .row:hover {
    background: color-mix(in srgb, var(--surface) 55%, transparent);
  }
  .row:focus-visible {
    box-shadow: inset 0 0 0 2px var(--acc);
  }
  .row.sel {
    background: var(--surface);
  }
  .row .t {
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
  }
  .row .g {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    flex: none;
  }
  .row .tw {
    width: 10px;
    color: var(--ink2);
    font-size: 11px;
    flex: none;
    text-align: center;
  }
  .row .ic {
    flex: none;
    color: var(--ink2);
    margin-left: -2px;
  }
  .row .n {
    margin-left: auto;
    padding-left: 8px;
    font-size: 12.5px;
    font-weight: 400;
    color: var(--ink2);
    font-variant-numeric: tabular-nums;
  }
  .row .av {
    font-size: 9.5px;
    font-weight: 700;
    border: 1px solid var(--hair);
    border-radius: 4px;
    padding: 0 4px;
    color: var(--ink2);
    margin-left: auto;
    line-height: 14px;
  }
  .drop-inside {
    box-shadow: inset 0 0 0 2px var(--acc);
  }
  .drop-before::before,
  .drop-after::after {
    content: "";
    position: absolute;
    left: 10px;
    right: 10px;
    height: 3px;
    border-radius: 2px;
    background: var(--acc);
  }
  .drop-before::before {
    top: -2px;
  }
  .drop-after::after {
    bottom: -2px;
  }
  .foot {
    margin-top: auto;
    padding-top: 18px;
  }
  .foot .row {
    color: var(--ink2);
    height: 32px;
    font-size: 13.5px;
  }
  .foot .row.sel {
    color: var(--ink);
  }
</style>
