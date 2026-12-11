<!--
  The left column: Favourites (⌘1), Pages (⌘2, the tree) and Databases (⌘3),
  then Trash. Each tree row is one PLACEMENT, so a page shown in two places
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
  <section data-section="favourites">
    <div class="lab"><span>Favourites</span><kbd>⌘1</kbd></div>
    <button class="row" onclick={() => app.today()}>
      <span class="tw"></span><span class="g">◇</span><span class="t">{todayLabel}</span>
    </button>
    {#each favourites as p (p.id)}
      <button class="row" class:sel={selected(p.id)} onclick={() => app.open(p.id)} oncontextmenu={(e) => openMenu(e, p, null)}>
        <span class="tw"></span><span class="g">{p.icon ?? (p.is_database ? "⌗" : "¶")}</span><span class="t">{p.title || "Untitled"}</span>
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
      <button
        class="row"
        class:sel={selected(row.page.id, row.path)}
        class:drop-before={dropAt?.id === row.placement.id && dropAt.where === "before"}
        class:drop-after={dropAt?.id === row.placement.id && dropAt.where === "after"}
        class:drop-inside={dropAt?.id === row.placement.id && dropAt.where === "inside"}
        style:padding-left="{8 + row.depth * 14}px"
        draggable="true"
        ondragstart={(e) => { dragging = row.placement; e.dataTransfer?.setData("text/plain", row.page.id); }}
        ondragend={() => { dragging = null; dropAt = null; }}
        ondragover={(e) => onDragOver(e, row)}
        ondragleave={() => (dropAt = null)}
        ondrop={(e) => onDrop(e, row)}
        onclick={() => app.open(row.page.id, row.path)}
        oncontextmenu={(e) => openMenu(e, row.page, row.placement)}
      >
        <!-- svelte-ignore a11y_click_events_have_key_events -->
        <!-- svelte-ignore a11y_no_static_element_interactions -->
        <span class="tw" onclick={(e) => { if (row.hasChildren) { e.stopPropagation(); app.toggleExpanded(row.placement.id); } }}>
          {row.hasChildren ? (row.expanded ? "▾" : "▸") : ""}
        </span>
        <span class="g">{row.page.icon ?? (row.page.is_database ? "⌗" : "¶")}</span>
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
        <span class="tw"></span><span class="g">{p.icon ?? "⌗"}</span><span class="t">{p.title || "Untitled"}</span>
        <span class="n">{app.sidebar.row_counts[p.id] ?? 0}</span>
      </button>
    {/each}
  </section>

  <div class="foot">
    <button class="row" class:sel={app.route.kind === "trash"} onclick={() => app.go({ kind: "trash" })}><span class="tw"></span><span class="g">⌫</span><span class="t">Trash</span></button>
    <button class="row" class:sel={app.route.kind === "settings"} onclick={() => app.go({ kind: "settings" })}><span class="tw"></span><span class="g">⚙</span><span class="t">Settings</span><span class="n">⌘,</span></button>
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
    background: var(--band);
    border-right: 1px solid var(--hair);
    padding: 14px 10px;
    overflow: auto;
    display: flex;
    flex-direction: column;
    min-height: 0;
  }
  .lab {
    padding: 0 8px;
    margin: 14px 0 4px;
  }
  section:first-child .lab {
    margin-top: 0;
  }
  .labtools {
    display: flex;
    gap: 6px;
    align-items: center;
  }
  .add {
    color: var(--ink3);
    font-size: 14px;
    line-height: 1;
    opacity: 0;
  }
  .lab:hover .add {
    opacity: 1;
  }
  .row {
    display: flex;
    align-items: center;
    gap: 7px;
    width: 100%;
    height: 26px;
    padding: 0 8px;
    border-radius: 6px;
    font-size: 13px;
    color: var(--ink);
    white-space: nowrap;
    text-align: left;
    outline: none;
    position: relative;
  }
  .row:hover {
    background: var(--hair2);
  }
  .row:focus-visible {
    box-shadow: inset 0 0 0 1.5px var(--acc);
  }
  .row .t {
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .row .g {
    width: 14px;
    text-align: center;
    font-size: 10px;
    color: var(--ink2);
    flex: none;
  }
  .row .tw {
    width: 10px;
    color: var(--ink3);
    font-size: 9px;
    flex: none;
  }
  .row .n {
    margin-left: auto;
    font: 11px var(--mono);
    color: var(--ink2);
  }
  .row .av {
    font: 600 9px var(--mono);
    border: 1px solid var(--hair);
    border-radius: 3px;
    padding: 0 3px;
    color: var(--ink2);
    margin-left: auto;
    line-height: 13px;
  }
  .row.sel {
    background: var(--ink);
    color: var(--surface);
  }
  .row.sel .g,
  .row.sel .tw,
  .row.sel .n,
  .row.sel .av {
    color: var(--surface);
    opacity: 0.75;
  }
  .drop-inside {
    box-shadow: inset 0 0 0 1.5px var(--acc);
  }
  .drop-before::before,
  .drop-after::after {
    content: "";
    position: absolute;
    left: 8px;
    right: 8px;
    height: 2px;
    background: var(--acc);
  }
  .drop-before::before {
    top: -1px;
  }
  .drop-after::after {
    bottom: -1px;
  }
  .foot {
    margin-top: auto;
    padding-top: 14px;
  }
  .foot .row {
    color: var(--ink2);
  }
</style>
