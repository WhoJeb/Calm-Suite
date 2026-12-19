<!--
  A database page (Meridian database mockup): the eyebrow ("DATABASE · 148
  ROWS") over the big title (editable), the saved views as a pill segmented
  control (+ to add; right-click or double-click a view for its menu), search
  and the view's settings (⋯ properties, import/export); then the filters as
  chips with sort, group and the peach "+ New"; then the rows as a table,
  board, list, calendar or timeline. Rows open as pages (⌘⏎ in the table, a click on a card or list line).

  Saved views are `views` rows (spec §2/§7), so a change to a filter, sort,
  grouping, visible columns or a column width is saved and syncs. Which view is
  open is remembered per Mac only (localStorage), as spec §2 says.

  Calendar and timeline views are the editor package's (shared with Android),
  wrapped by CalendarView/TimelineView. Properties are made and changed in
  PropertyDialog (formulas with a live preview, relations, rollups); relations
  pointing here from other databases show as computed reverse columns
  (relations.ts). "⋯" holds CSV import and export (issue #33).
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { today } from "$lib/format";
  import { generateKeyBetween, newId, sortByPosition } from "@calm/notes-editor";
  import { dateProperty, effectiveDb, groupable, newRowValues, pickView, quickFilter, viewRows, type ViewContext } from "$lib/views";
  import { EMPTY_RELATED, loadRelated, withSelf, type Related } from "$lib/relations";
  import { databaseCsv } from "$lib/csv";
  import type { DatabaseData, JsonObject, Page, Property, PropertyType, View, ViewConfig, ViewType } from "$lib/types";
  import FilterSentence from "./FilterSentence.svelte";
  import TableView from "./TableView.svelte";
  import BoardView from "./BoardView.svelte";
  import ListView from "./ListView.svelte";
  import CalendarView from "./CalendarView.svelte";
  import TimelineView from "./TimelineView.svelte";
  import PropertyDialog from "./PropertyDialog.svelte";
  import CsvImport from "./CsvImport.svelte";

  let { id }: { id: string } = $props();

  let db = $state<DatabaseData | null>(null);
  let viewId = $state<string | null>(null);
  let q = $state("");
  let searching = $state(false);
  let searchEl = $state<HTMLInputElement>();
  let menu = $state<{ kind: "addview" | "view" | "group" | "props" | "new" | "date" | "end" | "more"; x: number; y: number; view?: View } | null>(null);
  const VIEW_ICON: Record<string, string> = { table: "▦", board: "▥", list: "≡", calendar: "▣", timeline: "▬" };
  let rename = $state("");
  /** The property dialog: `property` null = a new one. */
  let propDialog = $state<{ property: Property | null } | null>(null);
  let csvOpen = $state(false);
  let related = $state<Related>(EMPTY_RELATED);

  const VIEW_KEY = (dbId: string) => `calm.notes.view.${dbId}`;

  async function load() {
    try {
      const fresh = await api.getDatabase(id);
      // Other databases this one's relations and rollups read (relations.ts).
      related = withSelf(await loadRelated(fresh), fresh);
      for (const other of Object.values(related.dbs)) app.rememberTitles(other.rows);
      db = fresh;
      app.rememberTitles(db.rows);
      if (!viewId || !db.views.some((v) => v.id === viewId)) {
        let remembered: string | null = null;
        try {
          remembered = localStorage.getItem(VIEW_KEY(id));
        } catch {
          /* ignore */
        }
        viewId = pickView(db.views, remembered)?.id ?? null;
      }
    } catch (e) {
      app.fail(e);
    }
  }

  $effect(() => {
    void id;
    viewId = null;
    untrack(load);
  });
  // A sync touched this database's rows, views or properties: reload.
  $effect(() => {
    void app.remoteTick;
    untrack(() => db && load());
  });

  const view = $derived(db?.views.find((v) => v.id === viewId) ?? db?.views[0]);
  const config = $derived<ViewConfig>(view?.config ?? {});
  const ctx = $derived<ViewContext>({ today: today(), titleOf: (rid) => db?.rows.find((r) => r.id === rid)?.title ?? app.title(rid), related });
  /** The database as views see it: plus computed reverse columns (relations pointing here). */
  const vdb = $derived(db ? effectiveDb(db, related) : null);
  const rows = $derived(vdb ? quickFilter(viewRows(vdb, config, ctx), q) : []);
  const userProps = $derived(vdb ? vdb.properties.filter((p) => p.type !== "title") : []);

  function choose(v: View) {
    viewId = v.id;
    try {
      localStorage.setItem(VIEW_KEY(id), v.id);
    } catch {
      /* ignore */
    }
  }

  // The keys that work in this view (listed in the ⌘K footer).
  $effect(() => {
    app.hints =
      view?.type === "board"
        ? [{ keys: ["drag"], label: "move card" }, { keys: ["click"], label: "open as page" }]
        : view?.type === "calendar"
          ? [{ keys: ["drag"], label: "move to a day" }, { keys: ["click"], label: "open" }, { keys: ["double-click"], label: "new row on a day" }]
          : view?.type === "timeline"
            ? [{ keys: ["drag"], label: "move" }, { keys: ["drag edge"], label: "change start / end" }, { keys: ["click"], label: "open" }]
            : [
            { keys: ["j", "k"], label: "row" },
            { keys: ["⏎"], label: "edit cell" },
            { keys: ["⌘⏎"], label: "open as page" },
            { keys: ["n"], label: "new row" },
          ];
  });

  // ---- saving view changes ----
  async function saveConfig(c: ViewConfig) {
    if (!view || !db) return;
    view.config = c; // show it now
    await app.patch([{ table: "views", row_id: view.id, op: "upsert", fields: { config: c } }]);
  }

  async function addView(type: ViewType) {
    menu = null;
    if (!db) return;
    const last = sortByPosition(db.views).at(-1)?.position ?? null;
    const vid = newId();
    const status = db.properties.find((p) => p.type === "status" || p.type === "select");
    const date = dateProperty(db.properties, {});
    const cfg: ViewConfig = {
      filter: { and: [] },
      sorts: [],
      ...(type === "board" && status ? { board_property: status.id } : {}),
      ...((type === "calendar" || type === "timeline") && date ? { date_property: date.id } : {}),
      ...(type === "timeline" ? { timeline_scale: "week" as const } : {}),
    };
    const name = type[0].toUpperCase() + type.slice(1);
    await app.patch([{ table: "views", row_id: vid, op: "upsert", fields: { database_id: id, name, type, config: cfg, position: generateKeyBetween(last, null) } }]);
    viewId = vid;
    await load();
  }

  async function viewAction(v: View, action: "rename" | "delete" | "duplicate" | ViewType) {
    menu = null;
    if (!db) return;
    if (action === "rename") {
      if (rename.trim()) await app.patch([{ table: "views", row_id: v.id, op: "upsert", fields: { name: rename.trim() } }]);
    } else if (action === "delete") {
      if (db.views.length <= 1) return app.fail("A database keeps at least one view.");
      await app.patch([{ table: "views", row_id: v.id, op: "delete", fields: {} }]);
      viewId = null;
    } else if (action === "duplicate") {
      const i = sortByPosition(db.views).findIndex((x) => x.id === v.id);
      const next = sortByPosition(db.views)[i + 1]?.position ?? null;
      await app.patch([{ table: "views", row_id: newId(), op: "upsert", fields: { database_id: id, name: `${v.name} copy`, type: v.type, config: v.config, position: generateKeyBetween(v.position, next) } }]);
    } else {
      // Switching to a calendar/timeline: make sure it knows which date to use.
      const date = dateProperty(db.properties, v.config);
      const c = (action === "calendar" || action === "timeline") && date && !v.config.date_property ? { config: { ...v.config, date_property: date.id } } : {};
      await app.patch([{ table: "views", row_id: v.id, op: "upsert", fields: { type: action, ...c } }]);
    }
    await load();
  }

  // ---- rows ----
  async function newRow(values: Record<string, unknown> = {}) {
    menu = null;
    if (!db) return;
    const rid = newId();
    await app.patch([{ table: "pages", row_id: rid, op: "upsert", fields: { title: "", database_id: id, ...newRowValues(db.properties, config), ...values } }]);
    await load();
    app.open(rid, [...(app.route.kind === "page" ? app.route.via : [id]), rid]);
  }

  async function fromTemplate(t: Page) {
    menu = null;
    const rid = await api.createFromTemplate(t.id, {});
    app.open(rid);
  }

  async function newTemplate() {
    menu = null;
    const rid = newId();
    await app.patch([{ table: "pages", row_id: rid, op: "upsert", fields: { title: "New template", database_id: id } }]);
    await api.setTemplate(rid, true);
    await app.reload();
    app.open(rid);
  }

  function openRow(row: Page) {
    const via = app.route.kind === "page" ? app.route.via : [id];
    app.open(row.id, [...via, row.id]);
  }

  // ---- properties ----
  function defaultConfig(type: PropertyType): Record<string, unknown> {
    if (type === "status") {
      const [a, b, c] = [newId(), newId(), newId()];
      return {
        options: [{ id: a, name: "Todo", glyph: "○", colour: "grey" }, { id: b, name: "Doing", glyph: "◆", colour: "orange" }, { id: c, name: "Done", glyph: "■", colour: "green" }],
        groups: { todo: [a], doing: [b], done: [c] },
      };
    }
    if (type === "select" || type === "multi_select") return { options: [] };
    if (type === "number") return { format: "plain" };
    return {};
  }

  /** Save the property dialog: a new property (added to this view's columns) or a change. */
  async function saveProperty(fields: { name: string; type: PropertyType; config: JsonObject }) {
    if (!db || !propDialog) return;
    const existing = propDialog.property;
    propDialog = null;
    if (existing) {
      await app.patch([{ table: "properties", row_id: existing.id, op: "upsert", fields: { name: fields.name, config: fields.config } }]);
    } else {
      const last = sortByPosition(db.properties).at(-1)?.position ?? null;
      const pid = newId();
      const config = ["select", "multi_select", "status"].includes(fields.type) ? defaultConfig(fields.type) : fields.config;
      await app.patch([{ table: "properties", row_id: pid, op: "upsert", fields: { database_id: id, name: fields.name, type: fields.type, config, position: generateKeyBetween(last, null) } }]);
      if (view?.config.visible) await saveConfig({ ...view.config, visible: [...view.config.visible, pid] });
    }
    await load();
  }

  function editProperty(p: Property) {
    menu = null;
    // Reverse columns belong to the other database's relation: edit that one there.
    if (p.id.startsWith("rev:")) return app.fail(`“${p.name}” is worked out from a relation in another database; change it there.`);
    if (p.type === "title") return;
    propDialog = { property: p };
  }

  async function toggleVisible(p: Property) {
    const all = userProps.map((x) => x.id);
    const cur = config.visible ?? all;
    const next = cur.includes(p.id) ? cur.filter((x) => x !== p.id) : [...cur, p.id];
    await saveConfig({ ...config, visible: all.filter((x) => next.includes(x)) });
  }

  async function deleteProperty(p: Property) {
    propDialog = null;
    await app.patch([{ table: "properties", row_id: p.id, op: "delete", fields: {} }]);
    await load();
  }

  /** "⋯ → Export as CSV": the rows of this view, in its order, with its columns. */
  async function exportCsv() {
    menu = null;
    if (!db || !vdb) return;
    const csv = databaseCsv(vdb, config, rows, ctx);
    try {
      const path = await api.exportFiles(`${db.page.title || "Untitled"}.csv`, false, [{ path: "export.csv", text: csv }]);
      app.toast(`Exported to ${path}`);
    } catch (e) {
      app.fail(e);
    }
  }

  async function renameDb(e: Event) {
    const t = (e.target as HTMLInputElement).value.trim();
    if (db && t !== db.page.title) {
      db.page.title = t;
      await app.setPageFields(id, { title: t });
    }
  }

  function openMenu(e: MouseEvent, kind: NonNullable<typeof menu>["kind"], v?: View) {
    e.preventDefault();
    e.stopPropagation();
    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
    menu = { kind, x: Math.max(8, Math.min(r.left, window.innerWidth - 300)), y: r.bottom + 6, view: v };
    rename = v?.name ?? "";
  }

  const dateProps = $derived(db ? db.properties.filter((p) => p.type === "date") : []);
  const visibleCount = $derived((config.visible ?? userProps.map((p) => p.id)).filter((x) => userProps.some((p) => p.id === x)).length);
</script>

<svelte:window onclick={() => (menu = null)} />

{#if db}
  <div class="dbh">
    <div class="head">
      <div class="eyebrow">Database · {db.rows.length.toLocaleString("en-AU")} row{db.rows.length === 1 ? "" : "s"}{#if rows.length !== db.rows.length}<span class="shown">&nbsp;·&nbsp;{rows.length} shown</span>{/if}</div>
      <input class="title h1" value={db.page.title} placeholder="Untitled database" onchange={renameDb} onkeydown={(e) => e.key === "Enter" && (e.target as HTMLInputElement).blur()} />
    </div>
    <!-- the saved views; they scroll sideways in a narrow window -->
    <div class="seg views" role="tablist">
      {#each sortByPosition(db.views) as v (v.id)}
        <button role="tab" aria-selected={v.id === view?.id} class:on={v.id === view?.id} title="{v.name} · {v.type} (right-click for options)" onclick={() => choose(v)} oncontextmenu={(e) => openMenu(e, "view", v)} ondblclick={(e) => openMenu(e, "view", v)}>
          {v.name}
        </button>
      {/each}
      <button class="add" title="Add a view" onclick={(e) => openMenu(e, "addview")}>+</button>
    </div>
    <div class="icons">
      {#if searching || q}
        <input class="field quick" bind:this={searchEl} placeholder="Filter titles" bind:value={q} onkeydown={(e) => { if (e.key === "Escape") { q = ""; searching = false; } }} onblur={() => { if (!q) searching = false; }} />
      {/if}
      <button class="ib" class:on={searching || !!q} title="Filter titles" onclick={() => { searching = !searching; if (searching) queueMicrotask(() => searchEl?.focus()); else q = ""; }}>
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="10.5" cy="10.5" r="6.5" /><path d="M15.5 15.5 21 21" /></svg>
      </button>
      <button class="ib" title="Properties, import and export" onclick={(e) => openMenu(e, "more")}>
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4" /></svg>
      </button>
    </div>
  </div>

  <div class="filters">
    <FilterSentence {config} properties={vdb!.properties} onconfig={saveConfig} titleOf={ctx.titleOf} />
    <span class="tools">
      {#if view?.type === "calendar" || view?.type === "timeline"}
        <button class="chip mute" onclick={(e) => openMenu(e, "date")}>Dates: {dateProperty(db.properties, config)?.name ?? "—"}</button>
        {#if view.type === "timeline"}
          <button class="chip mute" onclick={(e) => openMenu(e, "end")}>Ends: {db.properties.find((p) => p.id === config.end_property)?.name ?? "same date"}</button>
        {/if}
      {/if}
      <button class="chip mute" onclick={(e) => openMenu(e, "group")}>Group: {config.group_by ? (db.properties.find((p) => p.id === config.group_by)?.name ?? "—") : "none"}</button>
      <button class="chip mute" onclick={(e) => openMenu(e, "props")}>{visibleCount} of {userProps.length} properties</button>
      <button class="btn" onclick={(e) => openMenu(e, "new")}>+ New</button>
    </span>
  </div>

  <div class="body">
    {#if view?.type === "board"}
      <BoardView db={vdb!} {config} {rows} {ctx} onopen={openRow} onnew={newRow} onchanged={load} />
    {:else if view?.type === "list"}
      <ListView db={vdb!} {config} {rows} {ctx} onopen={openRow} onnew={newRow} />
    {:else if view?.type === "calendar"}
      {#key view.id}
        <CalendarView db={vdb!} {config} {rows} {ctx} onopen={openRow} onnew={newRow} onchanged={load} />
      {/key}
    {:else if view?.type === "timeline"}
      {#key view.id}
        <TimelineView db={vdb!} {config} {rows} {ctx} onopen={openRow} onconfig={saveConfig} onchanged={load} />
      {/key}
    {:else}
      <TableView db={vdb!} {config} {rows} {ctx} onopen={openRow} onnew={newRow} onconfig={saveConfig} onchanged={load} onheader={editProperty} />
    {/if}
  </div>
{/if}

{#if menu && db}
  {@const m = menu}
  <!-- svelte-ignore a11y_click_events_have_key_events -->
  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <div class="menu" style:left="{m.x}px" style:top="{m.y}px" onclick={(e) => e.stopPropagation()}>
    {#if m.kind === "addview"}
      <div class="ml">New view</div>
      {#each ["table", "board", "list", "calendar", "timeline"] as t (t)}
        <button class="mi" onclick={() => addView(t as ViewType)}><span class="vi">{VIEW_ICON[t]}</span>{t[0].toUpperCase() + t.slice(1)}</button>
      {/each}
    {:else if m.kind === "view" && m.view}
      <input bind:value={rename} onkeydown={(e) => e.key === "Enter" && viewAction(m.view!, "rename")} />
      <div class="ml">Show as</div>
      {#each ["table", "board", "list", "calendar", "timeline"] as t (t)}
        <button class="mi" class:on={m.view.type === t} onclick={() => viewAction(m.view!, t as ViewType)}><span class="vi">{VIEW_ICON[t]}</span>{t[0].toUpperCase() + t.slice(1)}</button>
      {/each}
      <hr />
      <button class="mi" onclick={() => viewAction(m.view!, "duplicate")}>Duplicate view</button>
      <button class="mi" onclick={() => viewAction(m.view!, "delete")}>Delete view</button>
    {:else if m.kind === "group"}
      <button class="mi" class:on={!config.group_by} onclick={() => { menu = null; saveConfig({ ...config, group_by: null }); }}>No grouping</button>
      {#each groupable(db.properties) as p (p.id)}
        <button class="mi" class:on={config.group_by === p.id} onclick={() => { menu = null; saveConfig({ ...config, group_by: p.id, ...(view?.type === "board" ? { board_property: p.id } : {}) }); }}>{p.name}</button>
      {/each}
    {:else if m.kind === "props"}
      <div class="ml">Shown in this view</div>
      {#each userProps as p (p.id)}
        <div class="prow">
          <button class="mi" onclick={() => toggleVisible(p)}>
            <span class="ck" class:on={(config.visible ?? userProps.map((x) => x.id)).includes(p.id)}></span>{p.name}<span class="sc">{p.type.replaceAll("_", " ")}</span>
          </button>
          <button class="del" title="Edit property" onclick={() => editProperty(p)}>✎</button>
        </div>
      {/each}
      <hr />
      <button class="mi" onclick={() => { menu = null; propDialog = { property: null }; }}>+ New property…</button>
    {:else if m.kind === "date" || m.kind === "end"}
      <div class="ml">{m.kind === "date" ? "Dates come from" : "The end comes from"}</div>
      {#if m.kind === "end"}
        <button class="mi" class:on={!config.end_property} onclick={() => { menu = null; saveConfig({ ...config, end_property: null }); }}>the date's own end</button>
      {/if}
      {#each dateProps as p (p.id)}
        <button class="mi" class:on={(m.kind === "date" ? dateProperty(db.properties, config)?.id : config.end_property) === p.id}
          onclick={() => { menu = null; saveConfig({ ...config, [m.kind === "date" ? "date_property" : "end_property"]: p.id }); }}>{p.name}</button>
      {:else}
        <div class="ml">No date properties yet.</div>
      {/each}
    {:else if m.kind === "more"}
      <button class="mi" onclick={(e) => openMenu(e, "props")}>Properties shown in this view…</button>
      <button class="mi" onclick={() => { menu = null; propDialog = { property: null }; }}>New property…</button>
      <hr />
      <button class="mi" onclick={() => { menu = null; csvOpen = true; }}>Import CSV into this database…</button>
      <button class="mi" onclick={exportCsv}>Export this view as CSV</button>
    {:else if m.kind === "new"}
      <button class="mi" onclick={() => newRow()}>Blank row</button>
      {#each db.templates as t (t.id)}
        <button class="mi" onclick={() => fromTemplate(t)}>From template: {t.title || "Untitled"}</button>
      {/each}
      <hr />
      <button class="mi" onclick={newTemplate}>New template…</button>
      {#each db.templates as t (t.id)}
        <button class="mi" onclick={() => { menu = null; app.open(t.id); }}>Edit template: {t.title || "Untitled"}</button>
      {/each}
    {/if}
  </div>
{/if}

{#if propDialog && db && vdb}
  <PropertyDialog
    property={propDialog.property}
    databaseId={id}
    properties={vdb.properties}
    rows={rows}
    {related}
    {ctx}
    onsave={saveProperty}
    ondelete={propDialog.property ? () => deleteProperty(propDialog!.property!) : undefined}
    onclose={() => (propDialog = null)}
  />
{/if}

{#if csvOpen && db}
  <CsvImport target={db} onclose={() => (csvOpen = false)} ondone={() => { csvOpen = false; void load(); }} />
{/if}

<style>
  .dbh {
    display: flex;
    align-items: center;
    gap: 20px;
    min-height: 86px;
    padding: 12px 28px 0;
  }
  .head {
    flex: 1 0 180px;
    min-width: 180px;
    display: flex;
    flex-direction: column;
  }
  .shown {
    color: var(--ink3);
  }
  .h1 {
    border: 0;
    background: transparent;
    outline: none;
    padding: 0;
    width: 100%;
    min-width: 0;
    color: var(--ink);
  }
  .h1::placeholder {
    color: var(--ink3);
  }
  .views {
    flex: 0 1 auto;
    min-width: 0;
    overflow-x: auto;
    scrollbar-width: none;
  }
  .views::-webkit-scrollbar {
    display: none;
  }
  .views .add {
    padding: 0 12px;
    font-size: 18px;
    font-weight: 500;
  }
  .icons {
    display: flex;
    gap: 2px;
    align-items: center;
    flex: none;
  }
  .quick {
    width: 180px;
    margin-right: 6px;
  }
  .filters {
    display: flex;
    gap: 8px;
    align-items: flex-start;
    padding: 10px 28px 18px;
  }
  .filters > :global(.qs) {
    flex: 1;
    min-width: 0;
  }
  .tools {
    display: flex;
    gap: 8px;
    align-items: center;
    flex: none;
    white-space: nowrap;
  }
  .tools .btn {
    height: 34px;
  }
  .body {
    padding: 0 28px 40px;
  }
  .prow {
    display: flex;
    align-items: center;
  }
  .prow .mi {
    flex: 1;
  }
  .del {
    color: var(--ink2);
    width: 30px;
    height: 30px;
    border-radius: 8px;
  }
  .del:hover {
    color: var(--ink);
    background: var(--seg-on);
  }
  .ck {
    width: 18px;
    height: 18px;
    border-radius: 5px;
    border: 2px solid var(--ink3);
    flex: none;
  }
  .ck.on {
    background: var(--acc);
    border-color: var(--acc);
    box-shadow: inset 0 0 0 3px var(--surface);
  }
  .vi {
    width: 18px;
    color: var(--ink2);
    text-align: center;
  }
  @media (max-width: 1180px) {
    .dbh {
      flex-wrap: wrap;
    }
    .filters {
      flex-wrap: wrap;
    }
  }
</style>
