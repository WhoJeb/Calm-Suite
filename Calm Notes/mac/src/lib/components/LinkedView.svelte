<!--
  A database view inside a page (a `linked_view` block). The editor calls
  host.renderLinkedView(el, attrs, update) and we mount this component into `el`.

  `attrs` = { database_id, config } where config is a full view config plus
  `type` (table/board/list/calendar/timeline). An empty config means "the
  database's first saved view" (spec decision). The header names the database
  and view (with its colour square), reads the filter as a short sentence and
  counts the rows; "Open" goes to the database. Meridian: a rounded box with
  an eyebrow header.

  "View" opens this block's OWN settings, right here in the page: the view
  type, the filter sentence and sorts (the same clickable sentence as on the
  database, "/" to type it), and the date property for a calendar/timeline.
  Changes go into the block's attrs through `update` (a normal block edit, so
  it syncs); the database's saved views are not touched.
-->
<script module lang="ts">
  // Which linked views have their settings open. A change to the block's attrs
  // re-renders the block (the editor remounts us), so this lives outside the
  // component; keyed by database (two linked views of one database share it).
  const settingsOpen = new Set<string>();
</script>

<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { today } from "$lib/format";
  import { sentence } from "$lib/filters";
  import { dateProperty, effectiveDb, viewRows, type ViewContext } from "$lib/views";
  import { EMPTY_RELATED, loadRelated, withSelf, type Related } from "$lib/relations";
  import type { DatabaseData, JsonObject, Page, ViewConfig, ViewType } from "$lib/types";
  import TableView from "./TableView.svelte";
  import BoardView from "./BoardView.svelte";
  import ListView from "./ListView.svelte";
  import CalendarView from "./CalendarView.svelte";
  import TimelineView from "./TimelineView.svelte";
  import FilterSentence from "./FilterSentence.svelte";

  let { attrs, update }: { attrs: JsonObject; update?: (patch: JsonObject) => void } = $props();

  let db = $state<DatabaseData | null>(null);
  let related = $state<Related>(EMPTY_RELATED);
  let failed = $state(false);
  const dbId = $derived(attrs.database_id as string | undefined);
  let editing = $state(untrack(() => settingsOpen.has(String(attrs.database_id))));

  async function load() {
    if (!dbId) return;
    try {
      const fresh = await api.getDatabase(dbId);
      related = withSelf(await loadRelated(fresh), fresh);
      db = fresh;
    } catch {
      failed = true;
    }
  }

  $effect(() => {
    void dbId;
    void app.remoteTick;
    load();
  });

  const config = $derived.by<ViewConfig>(() => {
    const c = (attrs.config ?? {}) as ViewConfig;
    if (Object.keys(c).length || !db?.views.length) return c;
    const first = db.views[0];
    return { ...first.config, type: first.type };
  });
  const type = $derived(config.type ?? "table");
  const ctx = $derived<ViewContext>({ today: today(), titleOf: (id) => app.title(id), related });
  const vdb = $derived(db ? effectiveDb(db, related) : null);
  const rows = $derived(vdb ? viewRows(vdb, config, ctx) : []);
  const words = $derived(
    vdb
      ? sentence(config.filter, vdb.properties)
          .filter((t) => t.kind !== "remove")
          .map((t) => ("text" in t ? t.text : t.kind === "open" ? "(" : ")"))
          .join(" ")
      : "",
  );

  function open(row: Page) {
    app.open(row.id);
  }

  /** Save this block's own view config (filter, sorts, type…). */
  function setConfig(c: ViewConfig) {
    update?.({ config: { ...c, type: c.type ?? type } });
  }

  function setType(t: ViewType) {
    const date = db ? dateProperty(db.properties, config) : undefined;
    setConfig({ ...config, type: t, ...((t === "calendar" || t === "timeline") && date && !config.date_property ? { date_property: date.id } : {}) });
  }

  function toggleEditing() {
    editing = !editing;
    if (editing) settingsOpen.add(String(dbId));
    else settingsOpen.delete(String(dbId));
  }

  const TYPES: ViewType[] = ["table", "board", "list", "calendar", "timeline"];
</script>

<div class="lv" contenteditable="false">
  {#if !dbId}
    <div class="lvh"><span class="q">Pick a database for this view (type / and choose “Linked view of database”).</span></div>
  {:else if failed}
    <div class="lvh"><span class="q">This database is in the Trash or not here yet.</span></div>
  {:else if db && vdb}
    <div class="lvh">
      <span class="sq" style:background={app.colourOf(db.page.id)}></span>
      <b>{db.page.title || "Untitled"}</b>
      <span class="eyebrow sm">{type}</span>
      {#if words && !editing}<span class="q sentence">{words}</span>{/if}
      <span class="q n">{rows.length} row{rows.length === 1 ? "" : "s"}</span>
      {#if update}<button class="chip mute sm" class:on={editing} title="This view's own filter, sort and type" onclick={toggleEditing}>View</button>{/if}
      <button class="chip mute sm" onclick={() => app.open(db!.page.id)}>Open</button>
    </div>
    {#if editing && update}
      <div class="lve">
        <div class="tyrow">
        <div class="seg">
          {#each TYPES as t (t)}<button class:on={t === type} onclick={() => setType(t)}>{t[0].toUpperCase() + t.slice(1)}</button>{/each}
          {#if type === "calendar" || type === "timeline"}
            <span class="q dl">Dates</span>
            <select value={dateProperty(db.properties, config)?.id ?? ""} onchange={(e) => setConfig({ ...config, date_property: (e.target as HTMLSelectElement).value })}>
              {#each db.properties.filter((p) => p.type === "date") as p (p.id)}<option value={p.id}>{p.name}</option>{/each}
            </select>
          {/if}
        </div>
        </div>
        <FilterSentence {config} properties={vdb.properties} onconfig={setConfig} titleOf={ctx.titleOf} />
      </div>
    {/if}
    <div class="lvb">
      {#if type === "board"}
        <BoardView db={vdb} {config} {rows} {ctx} compact onopen={open} onchanged={load} />
      {:else if type === "list"}
        <ListView db={vdb} {config} {rows} {ctx} onopen={open} />
      {:else if type === "calendar"}
        <CalendarView db={vdb} {config} {rows} {ctx} compact onopen={open} onchanged={load} />
      {:else if type === "timeline"}
        <TimelineView db={vdb} {config} {rows} {ctx} compact onopen={open} onconfig={setConfig} onchanged={load} />
      {:else}
        <TableView db={vdb} {config} rows={rows.slice(0, 50)} {ctx} compact onopen={open} onchanged={load} />
      {/if}
    </div>
  {/if}
</div>

<style>
  .lv {
    border: 1px solid var(--hair);
    border-radius: 18px;
    margin: 8px 0 4px;
    overflow: hidden;
    background: var(--bg);
    font: 400 14px/20px var(--sans);
    color: var(--ink);
    user-select: none;
  }
  .lvh {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 50px;
    padding: 0 12px 0 16px;
    border-bottom: 1px solid var(--hair2);
    font-size: 15px;
    white-space: nowrap;
  }
  .sq {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    flex: none;
  }
  .lvh b {
    font-weight: 700;
  }
  .q {
    font-size: 13px;
    color: var(--ink2);
  }
  .sentence {
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
  }
  .n {
    margin-left: auto;
  }
  .chip.sm {
    height: 28px;
    font-size: 13px;
    padding: 0 12px;
  }
  .chip.on {
    background: var(--seg-on);
    border-color: transparent;
    color: var(--accs);
  }
  .lve {
    padding: 12px 16px;
    border-bottom: 1px solid var(--hair2);
    user-select: text;
  }
  .tyrow {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 10px;
  }
  .dl {
    margin-left: 10px;
  }
  .tyrow select {
    font: 500 13px var(--sans);
    border: 1px solid var(--hair);
    border-radius: 999px;
    background: var(--bg);
    height: 30px;
    padding: 0 10px;
    color: var(--ink);
  }
  .lvb {
    padding: 4px 6px 10px;
    overflow-x: auto;
  }
</style>
