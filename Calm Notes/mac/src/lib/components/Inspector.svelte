<!--
  The right column (⌘I): the open page's
    PROPERTIES — a database row's values, editable (click a value);
                 for a plain page: where it lives, when made/edited, templates;
    BACKLINKS  — pages whose blocks mention or link to this one, with the
                 sentence around the mention (⌘⇧B jumps here);
    OUTLINE    — the headings, in document order; click to jump;
    Ada note   — "n blocks added by Ada … Review" when Ada wrote something you
                 haven't looked at; Review clears the marks.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock, dateWithDay, stamp, today } from "$lib/format";
  import { display, effectiveDb, setValue } from "$lib/views";
  import { EMPTY_RELATED, loadRelated, withSelf, type Related } from "$lib/relations";
  import { plainText, sortByPosition } from "@calm/notes-editor";
  import type { Backlink, Block, Property } from "$lib/types";
  import Value from "./Value.svelte";
  import PropEditor from "./PropEditor.svelte";

  let backlinks = $state<Backlink[]>([]);
  let editing = $state<{ prop: Property; anchor: DOMRect } | null>(null);
  let backEl = $state<HTMLElement>();

  const data = $derived(app.current);
  const page = $derived(data?.page);

  $effect(() => {
    const id = page?.id;
    void app.remoteTick;
    if (!id) return;
    untrack(() => api.backlinks(id).then((b) => (backlinks = b)).catch(() => (backlinks = [])));
  });

  // A row's relations, reverse columns and rollups read other databases (and
  // other rows of its own). Load them like a database view does; the linked
  // rows' titles are remembered so app.title() can name them.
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
  const vdb = $derived(page && data ? effectiveDb({ page, properties: data.properties, rows: [page] }, related) : null);
  const props = $derived((vdb?.properties ?? []).filter((p) => p.type !== "title"));
  const vrow = $derived(vdb?.rows[0] ?? page);

  $effect(() => {
    if (app.focusSection === "backlinks" && backEl) {
      backEl.scrollIntoView({ block: "start", behavior: "smooth" });
      app.focusSection = null;
    }
  });

  /** Blocks in reading order: siblings by position, children right after their parent. */
  function ordered(blocks: Block[]): Block[] {
    const kids = new Map<string, Block[]>();
    for (const b of blocks) {
      const k = b.parent_block_id ?? "";
      if (!kids.has(k)) kids.set(k, []);
      kids.get(k)!.push(b);
    }
    const out: Block[] = [];
    const walk = (k: string) => {
      for (const b of sortByPosition(kids.get(k) ?? [])) {
        out.push(b);
        walk(b.id);
      }
    };
    walk("");
    return out;
  }

  const outline = $derived(
    data
      ? ordered(data.blocks).filter((b) => b.type.startsWith("heading_") || b.type === "linked_view" || b.type === "toggle")
      : [],
  );
  const adaBlocks = $derived(data ? data.blocks.filter((b) => b.ada_unreviewed) : []);
  const adaWhen = $derived(adaBlocks.length ? adaBlocks.map((b) => b.updated_at).sort().at(-1) : null);

  function outlineLabel(b: Block): string {
    if (b.type === "linked_view") {
      const db = app.pageById.get(String((b.attrs as { database_id?: string }).database_id ?? ""));
      const type = ((b.attrs as { config?: { type?: string } }).config?.type ?? "table");
      return `${db?.title ?? "Database"} · ${type[0].toUpperCase()}${type.slice(1)}`;
    }
    return plainText(b.text ?? []) || "Untitled";
  }

  async function save(prop: Property, value: unknown) {
    editing = null;
    if (!data) return;
    data.page.props = { ...(data.page.props ?? {}), [prop.id]: value ?? undefined };
    await app.patch([setValue(data.page, prop, value)]);
  }

  async function review() {
    if (!data) return;
    const patches = adaBlocks.map((b) => ({ table: "blocks" as const, row_id: b.id, op: "upsert" as const, fields: { ada_unreviewed: false } }));
    if (data.page.ada_unreviewed) patches.push({ table: "pages" as never, row_id: data.page.id, op: "upsert", fields: { ada_unreviewed: false } });
    await app.patch(patches);
    // Tell the open editor, so the "a" marks go now.
    app.editor?.applyRemote(adaBlocks.map((b) => ({ ...b, ada_unreviewed: false })));
    for (const b of data.blocks) b.ada_unreviewed = false;
    data.page.ada_unreviewed = false;
    await app.reload();
  }

  async function toggleTemplate(on: boolean) {
    if (!page) return;
    await api.setTemplate(page.id, on);
    await app.reload();
    page.is_template = on;
  }
</script>

<aside class="insp">
  {#if !data || !page}
    <div class="lab"><span>Properties</span><kbd>⌘I</kbd></div>
    <p class="none">Open a page to see its properties, backlinks and outline.</p>
  {:else}
    <div class="lab"><span>Properties</span><kbd>⌘I</kbd></div>
    {#if props.length}
      {#each props as p (p.id)}
        {@const d = display(p, vrow!, vdb!.properties, { today: today(), titleOf: (id) => app.title(id), related })}
        <div class="prop">
          <span class="pk">{p.name}</span>
          <button
            class="pv"
            class:mv={d.kind === "text" && d.mono}
            onclick={(e) => {
              if (p.type === "checkbox") return void save(p, !page.props?.[p.id]);
              editing = { prop: p, anchor: (e.currentTarget as HTMLElement).getBoundingClientRect() };
            }}
          >
            {#if p.type === "date" && d.kind === "text" && d.text}
              <span class="mono">{dateWithDay(d.text)}</span>
            {:else if p.type === "last_edited_time"}
              <span class="mono">{stamp(page.updated_at)}</span>
            {:else if p.type === "created_time"}
              <span class="mono">{stamp(page.created_at)}</span>
            {:else if (d.kind === "text" && !d.text) || (d.kind === "chips" && !d.chips.length)}
              <span class="empty">empty</span>
            {:else}
              <Value {d} />
            {/if}
          </button>
        </div>
      {/each}
    {:else}
      <div class="prop"><span class="pk">Created</span><span class="pv mono">{stamp(page.created_at)}</span></div>
      <div class="prop"><span class="pk">Edited</span><span class="pv mono">{stamp(page.updated_at)}</span></div>
      {#if page.source !== "mac"}<div class="prop"><span class="pk">Source</span><span class="pv mono">{page.source}</span></div>{/if}
    {/if}
    {#if page.is_template}
      <div class="prop"><span class="pk">Template</span><button class="pv tool" onclick={() => toggleTemplate(false)}>yes · stop being a template</button></div>
    {:else if !page.is_database}
      <div class="prop"><span class="pk"></span><button class="pv tool" onclick={() => toggleTemplate(true)}>make this a template</button></div>
    {/if}

    <div class="lab" bind:this={backEl}><span>Backlinks · {backlinks.length}</span><kbd>⌘⇧B</kbd></div>
    {#each backlinks as b (b.block_id)}
      <button class="bl" onclick={() => app.open(b.page_id)}><span class="ar">←</span>{b.title || "Untitled"}</button>
      {#if b.snippet}<div class="ctx">…{b.snippet.slice(0, 90)}{b.snippet.length > 90 ? "…" : ""}</div>{/if}
    {:else}
      <p class="none">No page links here yet.</p>
    {/each}

    <div class="lab"><span>Outline</span></div>
    {#each outline as b (b.id)}
      <button class="ol" class:h3={b.type === "heading_3"} class:sub={b.type === "toggle" || b.type === "linked_view"} onclick={() => app.editor?.focusBlock(b.id)}>{outlineLabel(b)}</button>
    {:else}
      <p class="none">Headings show up here.</p>
    {/each}

    {#if adaBlocks.length || page.ada_unreviewed}
      <div class="prov">
        <b>a</b> · {adaBlocks.length || 1} block{adaBlocks.length === 1 ? "" : "s"} added by Ada{#if adaWhen}{" "}at {clock(adaWhen)}{/if} via API. Edit it and the mark goes away.
        <button class="rev" onclick={review}>Review ›</button>
      </div>
    {/if}
  {/if}
</aside>

{#if editing && page}
  <PropEditor prop={editing.prop} row={vrow!} anchor={editing.anchor} onsave={(v) => save(editing!.prop, v)} onclose={() => (editing = null)} />
{/if}

<style>
  .insp {
    background: var(--band);
    border-left: 1px solid var(--hair);
    padding: 14px 16px;
    overflow: auto;
    min-height: 0;
  }
  .lab {
    margin: 20px 0 8px;
  }
  .lab:first-child {
    margin-top: 0;
  }
  .prop {
    display: grid;
    grid-template-columns: 78px 1fr;
    align-items: center;
    min-height: 28px;
    font-size: 13px;
  }
  .pk {
    color: var(--ink2);
    font-size: 12px;
  }
  .pv {
    display: flex;
    gap: 5px;
    flex-wrap: wrap;
    align-items: center;
    text-align: left;
    min-height: 24px;
    border-radius: 5px;
    padding: 0 4px;
    margin-left: -4px;
  }
  button.pv:hover {
    background: var(--hair2);
  }
  .mv,
  .mono {
    font: 12px var(--mono);
  }
  .empty {
    color: var(--ink3);
    font-size: 12px;
  }
  .bl {
    display: flex;
    gap: 8px;
    font-size: 13px;
    height: 26px;
    align-items: center;
    text-align: left;
    width: 100%;
  }
  .bl:hover {
    text-decoration: underline;
    text-decoration-color: var(--ink3);
    text-underline-offset: 3px;
  }
  .ar {
    color: var(--ink3);
    font-family: var(--mono);
    font-size: 11px;
  }
  .ctx {
    font-size: 11.5px;
    color: var(--ink2);
    margin: -4px 0 6px 19px;
    line-height: 16px;
  }
  .ol {
    font-size: 12.5px;
    color: var(--ink2);
    min-height: 24px;
    display: flex;
    align-items: center;
    text-align: left;
    width: 100%;
  }
  .ol:hover {
    color: var(--ink);
  }
  .ol.h3,
  .ol.sub {
    padding-left: 12px;
  }
  .prov {
    margin-top: 20px;
    border: 1px dashed var(--hair);
    border-radius: 8px;
    padding: 9px 11px;
    font-size: 12px;
    color: var(--ink2);
    line-height: 18px;
  }
  .prov b {
    font: 600 11px var(--mono);
    color: var(--ink);
  }
  .rev {
    color: var(--ink);
    font-weight: 500;
    margin-left: 4px;
  }
  .none {
    font-size: 12px;
    color: var(--ink3);
    margin: 0;
  }
</style>
