<!--
  A database row's properties as a line of pills right under its title (the
  editor's title accessory, see Editor.svelte): the status as a filled pill in
  its colour, a date as "Due Tue 22 Dec", a select with its swatch, tags joined
  with "·", other values as "Name value". Click one to change it (PropEditor);
  "+ Property" lists every property, empty ones too.

  Reads the open page from app.current, so it follows edits made anywhere.
  Relations, reverse columns and rollups read other databases: loaded like a
  database view does (relations.ts).
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { today } from "$lib/format";
  import { dateRangeWords, optionSwatch } from "$lib/look";
  import { options } from "$lib/filters";
  import { chipClass, display, effectiveDb, isReadOnly, setValue, type Display } from "$lib/views";
  import { EMPTY_RELATED, loadRelated, withSelf, type Related } from "$lib/relations";
  import type { Property } from "$lib/types";
  import PropEditor from "./PropEditor.svelte";

  const data = $derived(app.current);
  const page = $derived(data?.page);

  let related = $state<Related>(EMPTY_RELATED);
  $effect(() => {
    const dbId = page?.database_id;
    void app.remoteTick;
    if (!dbId) return void (related = EMPTY_RELATED);
    let stale = false;
    untrack(async () => {
      try {
        const db = await api.getDatabase(dbId);
        const r = withSelf(await loadRelated(db), db);
        for (const d of Object.values(r.dbs)) app.rememberTitles(d.rows);
        if (!stale) related = r;
      } catch {
        /* the row's database is gone: show stored values only */
      }
    });
    return () => (stale = true);
  });

  // The properties and the row as a view would see them: with the computed reverse columns.
  const vdb = $derived(page && data?.database ? effectiveDb({ page, properties: data.properties, rows: [page] }, related) : null);
  const props = $derived((vdb?.properties ?? []).filter((p) => p.type !== "title"));
  const vrow = $derived(vdb?.rows[0] ?? page);
  const ctx = $derived({ today: today(), titleOf: (id: string) => app.title(id), related });

  let editing = $state<{ prop: Property; anchor: DOMRect } | null>(null);
  let addMenu = $state<{ x: number; y: number } | null>(null);

  /** The words of a value that isn't a status/select/date/checkbox. */
  function valueText(d: Display): string {
    if (d.kind === "chips") return d.chips.map((c) => c.text).join(", ");
    if (d.kind === "link") return d.text;
    if (d.kind === "text") return /^\d{4}-\d{2}-\d{2}/.test(d.text) ? dateRangeWords(d.text) : d.text;
    return "";
  }

  function isEmpty(p: Property): boolean {
    if (!vrow || !vdb) return true;
    if (p.type === "created_time" || p.type === "last_edited_time") return true; // the panel says when
    if (p.type === "checkbox") return !vrow.props?.[p.id];
    const d = display(p, vrow, vdb.properties, ctx);
    return (d.kind === "text" && !d.text) || (d.kind === "chips" && !d.chips.length) || (d.kind === "link" && !d.text);
  }

  function open(e: MouseEvent, p: Property) {
    e.stopPropagation();
    addMenu = null;
    if (p.type === "checkbox") return void save(p, !page?.props?.[p.id]);
    editing = { prop: p, anchor: (e.currentTarget as HTMLElement).getBoundingClientRect() };
  }

  async function save(prop: Property, value: unknown) {
    editing = null;
    if (!data) return;
    data.page.props = { ...(data.page.props ?? {}), [prop.id]: value ?? undefined };
    await app.patch([setValue(data.page, prop, value)]);
  }
</script>

<svelte:window onclick={() => (addMenu = null)} />

{#if vdb && vrow && props.length}
  <div class="props">
    {#each props.filter((p) => !isEmpty(p)) as p (p.id)}
      {@const d = display(p, vrow, vdb.properties, ctx)}
      {@const ro = isReadOnly(p) && p.type !== "checkbox"}
      {#if p.type === "status"}
        {@const o = options(p).find((x) => x.id === vrow.props?.[p.id])}
        <button class="pill {chipClass(o, p)}" title={p.name} disabled={ro} onclick={(e) => open(e, p)}>{o?.name ?? ""}</button>
      {:else if p.type === "select"}
        {@const o = options(p).find((x) => x.id === vrow.props?.[p.id])}
        <button class="chip" title={p.name} onclick={(e) => open(e, p)}>
          <span class="sw" style:background={optionSwatch(o?.colour) ?? "var(--ink3)"}></span>{o?.name ?? ""}
        </button>
      {:else if p.type === "multi_select"}
        <button class="chip" title={p.name} onclick={(e) => open(e, p)}>{d.kind === "chips" ? d.chips.map((c) => c.text).join(" · ") : ""}</button>
      {:else if p.type === "date"}
        <button class="chip" title={p.name} onclick={(e) => open(e, p)}>
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="3.5" y="5" width="17" height="15.5" rx="2" /><path d="M8 3v4M16 3v4M3.5 9.5h17" /></svg>
          {p.name} {d.kind === "text" ? dateRangeWords(d.text) : ""}
        </button>
      {:else if p.type === "checkbox"}
        <button class="chip" onclick={(e) => open(e, p)}><span class="ck"></span>{p.name}</button>
      {:else}
        <button class="chip" class:ro title={ro ? `${p.name} is worked out` : p.name} onclick={(e) => !ro && open(e, p)}>
          <span class="k">{p.name}</span>{valueText(d)}
        </button>
      {/if}
    {/each}
    <button class="chip mute" onclick={(e) => { e.stopPropagation(); const r = (e.currentTarget as HTMLElement).getBoundingClientRect(); addMenu = addMenu ? null : { x: r.left, y: r.bottom + 6 }; }}>+ Property</button>
  </div>
{/if}

{#if addMenu && vdb}
  <!-- svelte-ignore a11y_click_events_have_key_events -->
  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <div class="menu" style:left="{addMenu.x}px" style:top="{addMenu.y}px" onclick={(e) => e.stopPropagation()}>
    <div class="ml">Properties of {data?.database?.title || "this database"}</div>
    {#each props as p (p.id)}
      <button class="mi" disabled={isReadOnly(p) && p.type !== "checkbox"} onclick={(e) => open(e, p)}>
        {p.name}<span class="sc">{isEmpty(p) ? "empty" : p.type.replaceAll("_", " ")}</span>
      </button>
    {/each}
    <hr />
    <button class="mi" onclick={() => { addMenu = null; if (data?.database) app.open(data.database.id); }}>New property… (in the database)</button>
  </div>
{/if}

{#if editing && vrow}
  <PropEditor prop={editing.prop} row={vrow} anchor={editing.anchor} onsave={(v) => save(editing!.prop, v)} onclose={() => (editing = null)} />
{/if}

<style>
  .props {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
    align-items: center;
    font-family: var(--sans);
  }
  .props .pill {
    height: 28px;
    padding: 0 11px;
    font-size: 14px;
    border-radius: 8px;
  }
  .props .chip {
    height: 32px;
    font-size: 14px;
  }
  .props .chip:disabled,
  .props .pill:disabled,
  .chip.ro {
    cursor: default;
  }
  .k {
    color: var(--ink2);
  }
  .ck {
    width: 14px;
    height: 14px;
    border-radius: 4px;
    background: var(--acc);
  }
  .mi:disabled {
    color: var(--ink3);
  }
</style>
