<!--
  An open page: cover, icon and the meta line ("in ■ Calm Notes · ⌗ Tasks ·
  created … · 612 words"), then the editor (whose first line is the title).
  Database rows open here too — their properties are in the inspector.

  Keeps `app.current` (the page's rows) up to date as you type, so the
  inspector's outline and Ada note follow the editor without asking Rust.
  When a sync pulls changes to this page, the fresh rows (tombstones too) go
  to the editor's applyRemote; it leaves the block under your caret alone.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { ago, wordCount } from "$lib/format";
  import { plainText, type PageRow } from "@calm/notes-editor";
  import type { Block, PageData, RowPatch } from "$lib/types";
  import Editor from "./Editor.svelte";

  let { id }: { id: string } = $props();

  let data = $state<PageData | null>(null);
  let missing = $state(false);
  let handle = $state<import("@calm/notes-editor").EditorHandle | null>(null);
  let iconMenu = $state(false);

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
  const adaCount = $derived(data ? data.blocks.filter((b) => b.ada_unreviewed).length : 0);
  const homeParent = $derived(app.route.kind === "page" && app.route.via.length > 1 ? app.route.via[app.route.via.length - 2] : null);

  // The strip: what keys do in a page, and how the page stands.
  $effect(() => {
    app.stripMode = "";
    app.hints = [
      { keys: ["/"], label: "blocks" },
      { keys: ["@"], label: "mention" },
      { keys: ["⌘⇧↑↓"], label: "move block" },
      { keys: ["esc"], label: "select block" },
      { keys: ["⌘I"], label: "inspector" },
    ];
  });
  $effect(() => {
    if (!data) return;
    app.status = [`edited ${ago(data.page.updated_at)}`, adaCount ? `a ${adaCount}` : "", `${words.toLocaleString("en-AU").replace(/,/g, " ")} w`].filter(Boolean).join("  ");
    return () => (app.status = "");
  });

  async function setIcon(icon: string | null) {
    iconMenu = false;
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

<svelte:window onclick={() => (iconMenu = false)} />

{#if missing}
  <div class="gone">
    <p>This page is in the Trash or no longer exists.</p>
    <button class="tool" onclick={() => app.go({ kind: "trash" })}>Open Trash</button>
  </div>
{:else if data}
  <div class="page" class:wide={data.page.full_width}>
    {#if data.page.cover}
      <div class="cover" style:background-image="url('{api.assetUrl(data.page.cover)}')" style:background-position="center {data.page.cover_position}%">
        <button class="tool covertool" onclick={removeCover}>remove cover</button>
      </div>
    {/if}
    <div class="head">
      <div class="iconrow">
        <button class="icon" title="Change icon" onclick={(e) => { e.stopPropagation(); iconMenu = !iconMenu; }}>{data.page.icon ?? "¶"}</button>
        {#if !data.page.cover}<button class="tool addcover" onclick={pickCover}>add cover</button>{/if}
        {#if iconMenu}
          <!-- svelte-ignore a11y_click_events_have_key_events -->
          <!-- svelte-ignore a11y_no_static_element_interactions -->
          <div class="icons" onclick={(e) => e.stopPropagation()}>
            {#each ICONS as ic (ic)}<button onclick={() => setIcon(ic)}>{ic}</button>{/each}
            <button class="none" onclick={() => setIcon(null)}>none</button>
          </div>
        {/if}
      <div class="meta">
        {#if homeParent || data.database}
          <span>in
            {#if homeParent && homeParent !== data.database?.id}<button onclick={() => app.open(homeParent, app.route.kind === "page" ? app.route.via.slice(0, -1) : undefined)}><b>{app.pageById.get(homeParent)?.icon ?? "■"} {app.title(homeParent)}</b></button>{/if}
            {#if homeParent && data.database && homeParent !== data.database.id}<span class="dot">·</span>{/if}
            {#if data.database}<button onclick={() => app.open(data!.database!.id)}><b>{data.database.icon ?? "⌗"} {data.database.title}</b></button>{/if}
          </span>
        {/if}
        {#if data.page.journal_date}<span>journal · {data.page.journal_date}</span>{/if}
        <span>created {data.page.created_at.slice(0, 10)}</span>
        <span>{words} words</span>
        {#if data.page.source === "ada"}<span class="ada">a · written by Ada</span>{/if}
      </div>
      </div>
    </div>
    {#key id}
      <Editor page={data.page} blocks={data.blocks} {onchange} bind:handle />
    {/key}
  </div>
{/if}

<style>
  .page {
    min-height: 100%;
    background: var(--surface);
  }
  .cover {
    height: 180px;
    background-size: cover;
    position: relative;
  }
  .covertool {
    position: absolute;
    right: 16px;
    bottom: 10px;
    background: var(--surface);
    border: 1px solid var(--hair);
    border-radius: 5px;
    padding: 1px 7px;
    opacity: 0;
  }
  .cover:hover .covertool {
    opacity: 1;
  }
  /* Lines up with the editor's column: 720px of text plus the 34px gutter. */
  .head {
    max-width: calc(720px + 34px + 48px);
    margin: 0 auto;
    padding: 26px 24px 0 calc(24px + 34px);
    position: relative;
  }
  .iconrow {
    display: flex;
    align-items: center;
    gap: 14px;
    position: relative;
  }
  .icon {
    font-size: 16px;
    color: var(--ink2);
    min-width: 20px;
    height: 24px;
    border-radius: 5px;
  }
  .icon:hover {
    background: var(--hair2);
  }
  .addcover {
    order: 2;
    margin-left: auto;
    opacity: 0;
    font: 11px var(--mono);
  }
  .head:hover .addcover {
    opacity: 1;
  }
  .icons {
    position: absolute;
    top: 28px;
    left: 0;
    z-index: 20;
    display: grid;
    grid-template-columns: repeat(7, 30px);
    gap: 2px;
    padding: 6px;
    background: var(--surface);
    border: 1px solid var(--hair);
    border-radius: 10px;
    box-shadow: var(--shadow);
  }
  .icons button {
    height: 30px;
    border-radius: 6px;
    font-size: 15px;
  }
  .icons button:hover {
    background: var(--hair2);
  }
  .icons .none {
    grid-column: span 7;
    font: 11px var(--mono);
    color: var(--ink2);
  }
  .dot {
    margin: 0 4px;
  }
  .meta {
    margin: 0;
    font: 11.5px var(--mono);
    color: var(--ink2);
    display: flex;
    gap: 14px;
    flex-wrap: wrap;
  }
  .meta b {
    font-weight: 500;
    color: var(--ink);
  }
  .meta button {
    font: inherit;
  }
  .ada {
    color: var(--ink2);
  }
  /* The editor's own top padding is generous; the head already spaced us. */
  .page :global(.calm-doc) {
    padding-top: 6px;
  }
  .wide :global(.calm-doc),
  .wide .head {
    max-width: none;
  }
  .gone {
    padding: 60px;
    color: var(--ink2);
    font-size: 14px;
  }
</style>
