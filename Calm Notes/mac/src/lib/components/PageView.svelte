<!--
  An open page (Meridian page mockup): a header row with the eyebrow (where
  the page lives: "WORK · CALM NOTES", clickable) and the star / export /
  panel buttons, then the editor (its first line is the big title; a database
  row's properties show as pills right under it, PropChips.svelte) and, on the
  right, the page's panel (Inspector.svelte, ⌘I): on this page, linked from,
  when it was made, its icon and cover.

  Keeps `app.current` (the page's rows) up to date as you type, so the
  panel's outline and Ada note follow the editor without asking Rust.
  When a sync pulls changes to this page, the fresh rows (tombstones too) go
  to the editor's applyRemote; it leaves the block under your caret alone.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { wordCount } from "$lib/format";
  import { customIcon } from "$lib/look";
  import { homePath } from "$lib/tree";
  import { exportHtml, exportMarkdown, printPdf } from "$lib/exporter";
  import { plainText, type PageRow } from "@calm/notes-editor";
  import type { Block, PageData, RowPatch } from "$lib/types";
  import Editor from "./Editor.svelte";
  import Inspector from "./Inspector.svelte";

  let { id }: { id: string } = $props();

  let data = $state<PageData | null>(null);
  let missing = $state(false);
  let handle = $state<import("@calm/notes-editor").EditorHandle | null>(null);
  let shareMenu = $state<{ x: number; y: number } | null>(null);

  const ICONS = ["¶", "■", "○", "▲", "◆", "◇", "●", "□", "⌗", "★", "☐", "✎", "📄", "📌", "📚", "🌱", "🏠", "💡", "🗓️", "✅", "🔧", "🎨", "🧪", "🍳", "✈️", "🎵", "❤️", "⚡"];

  async function load(pageId: string) {
    try {
      data = await api.getPage(pageId);
      app.rememberTitles([data.page]);
      missing = false;
      app.current = data;
    } catch {
      data = null;
      missing = true;
      app.current = null;
    }
  }

  $effect(() => {
    const pageId = id;
    untrack(() => load(pageId));
    return () => {
      app.current = null;
    };
  });

  // A sync changed this page: hand the fresh rows to the editor.
  $effect(() => {
    void app.remoteTick;
    untrack(async () => {
      if (!data || !app.changedPages.includes(id) || !handle) return;
      const [rows, fresh] = await Promise.all([api.pageBlocksAll(id), api.getPage(id).catch(() => null)]);
      if (fresh) {
        handle.applyRemote([fresh.page as unknown as PageRow, ...rows]);
        data = { ...fresh };
        app.current = data;
      }
    });
  });

  $effect(() => {
    app.editor = handle;
  });

  /** Keep our copy of the rows in step with what the editor saves. */
  function onchange(patches: RowPatch[]) {
    if (!data) return;
    const blocks = new Map(data.blocks.map((b) => [b.id, b]));
    let page = data.page;
    for (const p of patches) {
      if (p.table === "pages") {
        page = { ...page, ...(p.fields as object) };
        app.rememberTitles([page]);
      } else if (p.op === "delete") {
        blocks.delete(p.row_id);
      } else {
        const cur = blocks.get(p.row_id);
        blocks.set(p.row_id, { ...(cur ?? ({ id: p.row_id, attrs: {}, text: [], ada_unreviewed: false } as unknown as Block)), ...(p.fields as object) } as Block);
      }
    }
    data = { ...data, page: { ...page, updated_at: new Date().toISOString() }, blocks: [...blocks.values()] };
    app.current = data;
    if (patches.some((p) => p.table === "pages" && "title" in p.fields)) void app.reload();
  }

  const words = $derived(data ? data.blocks.reduce((n, b) => n + (b.type === "code" ? 0 : wordCount(plainText(b.text ?? []))), 0) : 0);
  /** Where the page lives, for the eyebrow: the path you came through, else its home in the tree, else its database. */
  const crumbs = $derived.by(() => {
    if (!data) return [] as string[];
    const via = app.route.kind === "page" ? app.route.via.slice(0, -1) : [];
    if (via.length) return via;
    const home = homePath(id, app.sidebar.placements).slice(0, -1);
    if (home.length) return home;
    return data.database ? [data.database.id] : [];
  });
  const eyebrow = $derived(
    crumbs.length ? null : data?.page.is_template ? "Template" : data?.page.journal_date ? "Journal" : "Pages",
  );

  async function exporting(job: Promise<string>) {
    shareMenu = null;
    try {
      app.toast(`Exported to ${await job}`);
    } catch (e) {
      app.fail(e);
    }
  }

  // The keys that work in a page (listed in the ⌘K footer).
  $effect(() => {
    app.hints = [
      { keys: ["/"], label: "blocks" },
      { keys: ["@"], label: "mention" },
      { keys: ["⌘⇧↑↓"], label: "move block" },
      { keys: ["esc"], label: "select block" },
      { keys: ["⌘I"], label: "inspector" },
    ];
  });


  async function setIcon(icon: string | null) {
    if (!data) return;
    data = { ...data, page: { ...data.page, icon } };
    await app.setPageFields(id, { icon });
  }

  async function pickCover() {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = "image/*";
    input.onchange = async () => {
      const f = input.files?.[0];
      if (!f || !data) return;
      const stored = await api.storeAsset(f);
      data = { ...data, page: { ...data.page, cover: stored.sha256, cover_position: 50 } };
      await app.setPageFields(id, { cover: stored.sha256, cover_position: 50 });
    };
    input.click();
  }

  async function removeCover() {
    if (!data) return;
    data = { ...data, page: { ...data.page, cover: null } };
    await app.setPageFields(id, { cover: null });
  }
</script>

<svelte:window onclick={() => (shareMenu = null)} />

{#if missing}
  <div class="gone">
    <div class="eyebrow">Not here</div>
    <div class="title">This page is in the Trash</div>
    <p>…or it no longer exists.</p>
    <button class="btn ghost" onclick={() => app.go({ kind: "trash" })}>Open Trash</button>
  </div>
{:else if data}
  <div class="pv" class:wide={data.page.full_width}>
    <header class="hdr">
      <div class="eyebrow crumbs">
        {#if customIcon(data.page.icon)}<span class="pic">{data.page.icon}</span>{/if}
        {#if eyebrow}{eyebrow}{/if}
        {#each crumbs as c, i (c + i)}
          {#if i > 0}<span class="sep">·</span>{/if}
          <button onclick={() => app.open(c, crumbs.slice(0, i + 1))}>{app.title(c)}</button>
        {/each}
      </div>
      <div class="icons">
        <button class="ib" class:fav={app.isFavourite(id)} title={app.isFavourite(id) ? "Remove from favourites" : "Add to favourites"} onclick={() => app.toggleFavourite(id)}>
          <svg viewBox="0 0 24 24" fill={app.isFavourite(id) ? "var(--acc)" : "none"} stroke={app.isFavourite(id) ? "var(--acc)" : "currentColor"} stroke-width="1.8" stroke-linejoin="round"><path d="m12 3.5 2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.8l-5.2 2.8 1-5.8L3.5 9.7l5.9-.9z" /></svg>
        </button>
        <button class="ib" title="Export" onclick={(e) => { e.stopPropagation(); const r = (e.currentTarget as HTMLElement).getBoundingClientRect(); shareMenu = shareMenu ? null : { x: r.right - 240, y: r.bottom + 6 }; }}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 3v12M7 8l5-5 5 5M5 14v5a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-5" /></svg>
        </button>
        <button class="ib" class:on={app.inspector} title="Page panel (⌘I)" onclick={() => app.toggleInspector()}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4" /></svg>
        </button>
      </div>
    </header>
    <div class="split">
      <div class="doc pv-doc">
        {#if data.page.cover}
          <div class="cover" style:background-image="url('{api.assetUrl(data.page.cover)}')" style:background-position="center {data.page.cover_position}%">
            <button class="btn ghost covertool" onclick={removeCover}>Remove cover</button>
          </div>
        {/if}
        {#key id}
          <Editor page={data.page} blocks={data.blocks} {onchange} bind:handle />
        {/key}
      </div>
      {#if app.inspector}
        <Inspector {words} icons={ICONS} onicon={setIcon} oncover={data.page.cover ? removeCover : pickCover} />
      {/if}
    </div>
  </div>
{/if}

{#if shareMenu}
  <!-- svelte-ignore a11y_click_events_have_key_events -->
  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <div class="menu" style:left="{shareMenu.x}px" style:top="{shareMenu.y}px" onclick={(e) => e.stopPropagation()}>
    <div class="ml">Export</div>
    <button class="mi" onclick={() => exporting(exportMarkdown(id))}>Markdown, with subpages</button>
    <button class="mi" onclick={() => exporting(exportHtml(id))}>HTML page</button>
    <button class="mi" onclick={() => { shareMenu = null; printPdf(id).catch((e) => app.fail(e)); }}>PDF…</button>
  </div>
{/if}

<style>
  .pv {
    height: 100%;
    display: flex;
    flex-direction: column;
    min-height: 0;
  }
  .hdr {
    flex: none;
    display: flex;
    align-items: center;
    gap: 20px;
    height: 40px;
    margin-top: 14px;
    padding: 0 22px 0 56px;
  }
  .crumbs {
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 10px;
    white-space: nowrap;
    overflow: hidden;
  }
  .crumbs button {
    letter-spacing: inherit;
    text-transform: inherit;
    font-weight: inherit;
    color: inherit;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .crumbs button:hover {
    color: var(--ink);
  }
  .sep {
    color: var(--ink3);
  }
  .pic {
    font-size: 16px;
    letter-spacing: 0;
  }
  .icons {
    display: flex;
    gap: 2px;
    margin-left: auto;
    transform: translateY(14px);
  }
  .split {
    flex: 1;
    min-height: 0;
    display: flex;
  }
  .doc {
    flex: 1;
    min-width: 0;
    overflow: auto;
    position: relative;
  }
  .cover {
    height: 180px;
    margin: 14px 22px 8px 56px;
    border-radius: 18px;
    background-size: cover;
    position: relative;
  }
  .covertool {
    position: absolute;
    right: 12px;
    bottom: 12px;
    background: var(--surface);
    opacity: 0;
  }
  .cover:hover .covertool {
    opacity: 1;
  }
  /* The editor's text starts where the eyebrow does: 56px = 22px + the gutter (Ada marks live there). */
  .doc :global(.calm-doc) {
    max-width: calc(760px + var(--calm-gutter) + 62px);
    margin: 0;
    padding: 0 40px 120px calc(56px - var(--calm-gutter));
  }
  .wide .doc :global(.calm-doc) {
    max-width: none;
  }
  .gone {
    padding: 64px 56px;
    color: var(--ink2);
  }
  .gone .title {
    color: var(--ink);
    margin: 4px 0 8px;
  }
  .gone p {
    margin: 0 0 18px;
  }
</style>
