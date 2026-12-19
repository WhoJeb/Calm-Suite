<!--
  The page's right-hand panel (⌘I; Meridian page mockup):
    ON THIS PAGE — the headings (and toggles, linked views) in document order,
                   on a rail; the one you're reading is marked in peach; click
                   to jump;
    LINKED FROM  — pages whose blocks mention or link to this one, each with a
                   bar in its colour and the sentence around the mention
                   (⌘⇧B jumps here);
    then when the page was made and edited, its words, where it came from;
    the Ada note ("n blocks added by Ada … Review") when Ada wrote something
    you haven't looked at; and the page's own settings: icon, cover, template.
  A database row's property values are under its title (PropChips.svelte).
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock, isoDate, stamp } from "$lib/format";
  import { shortDate } from "$lib/look";
  import { plainText, sortByPosition } from "@calm/notes-editor";
  import type { Backlink, Block } from "$lib/types";

  let {
    words,
    icons,
    onicon,
    oncover,
  }: {
    words: number;
    icons: string[];
    onicon: (icon: string | null) => void;
    oncover: () => void;
  } = $props();

  let backlinks = $state<Backlink[]>([]);
  let backEl = $state<HTMLElement>();
  let iconMenu = $state(false);

  const data = $derived(app.current);
  const page = $derived(data?.page);

  $effect(() => {
    const id = page?.id;
    void app.remoteTick;
    if (!id) return;
    untrack(() => api.backlinks(id).then((b) => (backlinks = b)).catch(() => (backlinks = [])));
  });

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

  // The heading you're reading: the last one whose top has scrolled past the
  // top quarter of the page column.
  let active = $state<string | null>(null);
  $effect(() => {
    const ids = outline.map((b) => b.id);
    const scroller = document.querySelector<HTMLElement>(".pv-doc");
    if (!scroller) return;
    const update = () => {
      const limit = scroller.getBoundingClientRect().top + scroller.clientHeight * 0.25;
      let cur: string | null = null;
      for (const id of ids) {
        const el = scroller.querySelector(`[data-id="${CSS.escape(id)}"]`);
        if (el && el.getBoundingClientRect().top <= limit) cur = id;
      }
      active = cur ?? ids[0] ?? null;
    };
    update();
    scroller.addEventListener("scroll", update, { passive: true });
    return () => scroller.removeEventListener("scroll", update);
  });

  function outlineLabel(b: Block): string {
    if (b.type === "linked_view") {
      const db = app.pageById.get(String((b.attrs as { database_id?: string }).database_id ?? ""));
      const type = ((b.attrs as { config?: { type?: string } }).config?.type ?? "table");
      return `${db?.title ?? "Database"} · ${type[0].toUpperCase()}${type.slice(1)}`;
    }
    return plainText(b.text ?? []) || "Untitled";
  }

  function subtitle(b: Backlink): string {
    if (b.snippet) return `“…${b.snippet.slice(0, 80)}${b.snippet.length > 80 ? "…" : ""}”`;
    const p = app.pageById.get(b.page_id);
    return p?.database_id ? app.title(p.database_id) : "";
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

<svelte:window onclick={() => (iconMenu = false)} />

<aside class="panel">
  {#if !data || !page}
    <p class="none">Open a page to see its outline and links.</p>
  {:else}
    <div class="lab"><span>On this page</span><kbd>⌘I</kbd></div>
    <div class="ol">
      {#each outline as b (b.id)}
        <button
          class:on={active === b.id}
          class:sub={b.type === "heading_2" || b.type === "toggle" || b.type === "linked_view"}
          class:sub2={b.type === "heading_3"}
          onclick={() => app.editor?.focusBlock(b.id)}
        >{outlineLabel(b)}</button>
      {:else}
        <p class="none">Headings show up here.</p>
      {/each}
    </div>

    <div class="hair"></div>
    <div class="lab" bind:this={backEl}><span>Linked from{backlinks.length ? ` · ${backlinks.length}` : ""}</span><kbd>⌘⇧B</kbd></div>
    {#each backlinks as b (b.block_id)}
      <button class="bl" onclick={() => app.open(b.page_id)}>
        <span class="bar" style:background={app.colourOf(b.page_id)}></span>
        <span class="bt">
          <span class="t">{b.title || "Untitled"}</span>
          {#if subtitle(b)}<span class="s">{subtitle(b)}</span>{/if}
        </span>
      </button>
    {:else}
      <p class="none">No page links here yet.</p>
    {/each}

    <div class="hair"></div>
    <div class="meta">
      <div>Edited {stamp(page.updated_at)}</div>
      <div>Created {shortDate(isoDate(new Date(page.created_at)))}</div>
      <div>{words.toLocaleString("en-AU")} word{words === 1 ? "" : "s"}{page.source !== "mac" ? ` · from ${page.source}` : ""}</div>
      {#if page.journal_date}<div>Journal · {shortDate(page.journal_date)}</div>{/if}
    </div>

    {#if adaBlocks.length || page.ada_unreviewed}
      <div class="prov">
        <b>a</b>
        <span>{adaBlocks.length || 1} block{adaBlocks.length === 1 ? "" : "s"} added by Ada{#if adaWhen}{" "}at {clock(adaWhen)}{/if} via API. Edit it and the mark goes away.</span>
        <button class="btn ghost" onclick={review}>Review</button>
      </div>
    {/if}

    <div class="hair"></div>
    <div class="lab"><span>Page</span></div>
    <div class="tools">
      <div class="iconpick">
        <button class="chip" title="Change icon" onclick={(e) => { e.stopPropagation(); iconMenu = !iconMenu; }}>
          <span class="pi">{page.icon ?? "¶"}</span>Icon
        </button>
        {#if iconMenu}
          <!-- svelte-ignore a11y_click_events_have_key_events -->
          <!-- svelte-ignore a11y_no_static_element_interactions -->
          <div class="icons" onclick={(e) => e.stopPropagation()}>
            {#each icons as ic (ic)}<button class:on={page.icon === ic} onclick={() => { iconMenu = false; onicon(ic); }}>{ic}</button>{/each}
            <button class="none-ic" onclick={() => { iconMenu = false; onicon(null); }}>No icon</button>
          </div>
        {/if}
      </div>
      {#if !page.is_database}
        <button class="chip" onclick={oncover}>{page.cover ? "Remove cover" : "Add cover"}</button>
      {/if}
      {#if page.is_template}
        <button class="chip" onclick={() => toggleTemplate(false)}>Template · stop</button>
      {:else if !page.is_database}
        <button class="chip mute" onclick={() => toggleTemplate(true)}>Make template</button>
      {/if}
    </div>
  {/if}
</aside>

<style>
  .panel {
    width: 300px;
    flex: none;
    border-left: 1px solid var(--hair);
    padding: 18px 22px 30px;
    overflow: auto;
    min-height: 0;
  }
  .lab {
    margin-bottom: 10px;
  }
  .lab kbd {
    opacity: 0;
  }
  .panel:hover .lab kbd {
    opacity: 1;
  }
  .hair {
    height: 1px;
    background: var(--hair);
    margin: 20px 0 16px;
  }
  .ol {
    display: flex;
    flex-direction: column;
  }
  .ol button {
    font-size: 14px;
    padding: 6px 0 6px 12px;
    border-left: 2px solid var(--hair);
    color: var(--ink2);
    text-align: left;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .ol button:hover {
    color: var(--ink);
  }
  .ol button.on {
    border-color: var(--acc);
    color: var(--ink);
    font-weight: 600;
  }
  .ol button.sub {
    padding-left: 26px;
  }
  .ol button.sub2 {
    padding-left: 40px;
  }
  .bl {
    display: flex;
    gap: 12px;
    width: 100%;
    padding: 9px 0;
    text-align: left;
  }
  .bar {
    width: 4px;
    border-radius: 2px;
    flex: none;
    align-self: stretch;
  }
  .bt {
    display: flex;
    flex-direction: column;
    gap: 1px;
    min-width: 0;
  }
  .bl .t {
    font-size: 15px;
    font-weight: 600;
  }
  .bl:hover .t {
    color: var(--accs);
  }
  .bl .s {
    font-size: 13px;
    color: var(--ink2);
    line-height: 1.4;
  }
  .meta {
    font-size: 13px;
    line-height: 1.6;
    color: var(--ink2);
  }
  .prov {
    margin-top: 16px;
    display: flex;
    flex-wrap: wrap;
    gap: 8px 10px;
    align-items: center;
    background: var(--surface);
    border-radius: 14px;
    padding: 12px 14px;
    font-size: 13px;
    color: var(--ink2);
    line-height: 1.45;
  }
  .prov b {
    font-size: 10px;
    font-weight: 700;
    border: 1px solid var(--hair);
    border-radius: 4px;
    padding: 0 4px;
    color: var(--ink);
  }
  .prov span {
    flex: 1 1 180px;
  }
  .prov .btn {
    height: 30px;
  }
  .tools {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
  }
  .iconpick {
    position: relative;
  }
  .pi {
    font-size: 14px;
    color: var(--ink2);
  }
  .icons {
    position: absolute;
    top: 38px;
    left: 0;
    z-index: 20;
    display: grid;
    grid-template-columns: repeat(7, 32px);
    gap: 2px;
    padding: 8px;
    background: var(--surface);
    border: 1px solid var(--hair);
    border-radius: 14px;
    box-shadow: var(--shadow);
  }
  .icons button {
    height: 32px;
    border-radius: 8px;
    font-size: 15px;
  }
  .icons button:hover,
  .icons button.on {
    background: var(--seg-on);
  }
  .icons .none-ic {
    grid-column: span 7;
    font-size: 13px;
    color: var(--ink2);
  }
  .none {
    font-size: 13px;
    color: var(--ink3);
    margin: 0;
  }
</style>
