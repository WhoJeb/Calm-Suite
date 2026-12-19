<!--
  ⌘K — drops down from the sidebar's "Search or command" box. One list:
    • pages and database rows from the offline FTS5 index as you type
      (recent pages when nothing is typed), with a snippet of the match;
    • commands (new page, new database, today's note, toggle inspector…);
    • "New from template: …" for every template.
  ↑/↓ (or ⌃N/⌃P) choose, ⏎ opens or runs, Esc closes. The footer also
  lists the keys that work in the open view (app.hints).
-->
<script lang="ts">
  import { app } from "$lib/app.svelte";
  import * as api from "$lib/api";
  import { filterCommands, moveSelection, type Command } from "$lib/palette";
  import { snippetParts } from "$lib/format";
  import { exportHtml, exportMarkdown, printPdf } from "$lib/exporter";
  import type { Page, SearchHit } from "$lib/types";

  let q = $state("");
  let hits = $state<SearchHit[]>([]);
  let recents = $state<Page[]>([]);
  let sel = $state(0);
  let input: HTMLInputElement;
  let listEl: HTMLElement;

  const parentForNew = $derived(app.pageId && !app.pageById.get(app.pageId)?.database_id && !app.pageById.get(app.pageId)?.is_database ? app.pageId : null);

  const commands = $derived<(Command & { run: () => unknown })[]>([
    { id: "new", label: "New page", key: "⌘N", group: "Commands", run: () => app.newPage(null) },
    ...(parentForNew ? [{ id: "sub", label: `New page inside “${app.title(parentForNew)}”`, group: "Commands" as const, run: () => app.newPage(parentForNew) }] : []),
    { id: "db", label: "New database", group: "Commands", keywords: "table board", run: () => app.newDatabase(null) },
    { id: "today", label: "Today's note", key: "⌘D", group: "Commands", keywords: "journal daily", run: () => app.today() },
    { id: "insp", label: app.inspector ? "Hide inspector" : "Show inspector", key: "⌘I", group: "Commands", keywords: "toggle properties", run: () => app.toggleInspector() },
    { id: "back", label: "Show backlinks", key: "⌘⇧B", group: "Commands", run: () => { app.inspector = true; app.focusSection = "backlinks"; } },
    ...(app.pageId ? [{ id: "fav", label: app.isFavourite(app.pageId) ? "Remove from favourites" : "Add to favourites", group: "Commands" as const, run: () => app.toggleFavourite(app.pageId!) }] : []),
    ...(app.pageId ? [{ id: "del", label: "Move page to Trash", group: "Commands" as const, run: () => app.deletePage(app.pageId!) }] : []),
    { id: "sync", label: "Sync now", group: "Commands", run: () => api.syncNow() },
    // Import / export (issue #33). Exports go to ~/Downloads and show in Finder.
    { id: "csv-new", label: "Import CSV as a new database…", group: "Commands", keywords: "spreadsheet excel numbers", run: () => (app.csvImportOpen = true) },
    ...(app.pageId
      ? [
          { id: "exp-md", label: "Export page as Markdown (with subpages)", group: "Commands" as const, keywords: "download save folder", run: () => exporting(exportMarkdown(app.pageId!)) },
          { id: "exp-html", label: "Export page as HTML", group: "Commands" as const, keywords: "download save web", run: () => exporting(exportHtml(app.pageId!)) },
          { id: "exp-pdf", label: "Export page as PDF…", group: "Commands" as const, keywords: "print download save", run: () => printPdf(app.pageId!).catch((e) => app.fail(e)) },
        ]
      : []),
    { id: "trash", label: "Open Trash", group: "Go to", run: () => app.go({ kind: "trash" }) },
    { id: "settings", label: "Open Settings", key: "⌘,", group: "Go to", keywords: "pair server", run: () => app.go({ kind: "settings" }) },
    ...app.sidebar.templates.map((t) => ({
      id: `tpl-${t.id}`,
      label: `New from template: ${t.title || "Untitled"}${t.template_of ? ` (${app.title(t.template_of)})` : ""}`,
      group: "Templates" as const,
      run: async () => {
        if (t.template_of) {
          const id = await api.createFromTemplate(t.id, {});
          await app.reload();
          app.open(id);
        } else {
          await app.fromTemplate(t.id, parentForNew);
        }
      },
    })),
  ]);

  async function exporting(p: Promise<string>) {
    try {
      app.toast(`Exported to ${await p}`);
    } catch (e) {
      app.fail(e);
    }
  }

  type Item = { kind: "page"; hit: SearchHit } | { kind: "cmd"; cmd: Command & { run: () => unknown } };

  const pages = $derived<SearchHit[]>(
    q.trim()
      ? hits
      : recents.map((p) => ({ page_id: p.id, title: p.title, icon: p.icon, snippet: "", database: p.database_id ? app.title(p.database_id) : null, is_database: p.is_database })),
  );
  const cmds = $derived(filterCommands(commands, q).slice(0, q.trim() ? 6 : 8) as (Command & { run: () => unknown })[]);
  const items = $derived<Item[]>([...pages.map((hit) => ({ kind: "page" as const, hit })), ...cmds.map((cmd) => ({ kind: "cmd" as const, cmd }))]);

  $effect(() => {
    api.recents(6).then((r) => (recents = r)).catch(() => {});
    input?.focus();
  });

  $effect(() => {
    const term = q;
    sel = 0;
    if (!term.trim()) return;
    let stale = false;
    api.search(term, 12).then((r) => !stale && (hits = r)).catch(() => {});
    return () => (stale = true);
  });

  $effect(() => {
    listEl?.querySelector(".on")?.scrollIntoView({ block: "nearest" });
  });

  function close() {
    app.paletteOpen = false;
  }

  async function choose(item: Item | undefined) {
    if (!item) return;
    close();
    if (item.kind === "page") app.open(item.hit.page_id);
    else await item.cmd.run();
  }

  function key(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      close();
    } else if (e.key === "ArrowDown" || e.key === "ArrowUp" || (e.ctrlKey && (e.key === "n" || e.key === "p"))) {
      e.preventDefault();
      sel = moveSelection(sel, e.key === "ArrowDown" || e.key === "n" ? 1 : -1, items.length);
    } else if (e.key === "Enter") {
      e.preventDefault();
      void choose(items[sel]);
    }
  }

  function groupLabel(i: number): string | null {
    const it = items[i];
    const prev = items[i - 1];
    const g = it.kind === "page" ? (q.trim() ? "Pages" : "Recent") : it.cmd.group;
    const pg = !prev ? null : prev.kind === "page" ? (q.trim() ? "Pages" : "Recent") : prev.cmd.group;
    return g === pg ? null : g;
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="pscrim" onclick={close}>
  <div class="pal" onclick={(e) => e.stopPropagation()}>
    <div class="inp">
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5" /><path d="M15.5 15.5 21 21" /></svg>
      <input bind:this={input} bind:value={q} onkeydown={key} placeholder="Search pages, rows and commands" spellcheck="false" />
      <kbd>esc</kbd>
    </div>
    <div class="list" bind:this={listEl}>
      {#each items as it, i (it.kind === "page" ? "p" + it.hit.page_id : "c" + it.cmd.id)}
        {@const g = groupLabel(i)}
        {#if g}<div class="gl">{g}</div>{/if}
        <button class="it" class:on={i === sel} onmouseenter={() => (sel = i)} onclick={() => choose(it)}>
          {#if it.kind === "page"}
            <span class="ico"><i style:background={app.colourOf(it.hit.page_id)}></i></span>
            <span class="tx">
              <span class="t">{it.hit.title || "Untitled"}{#if it.hit.database}<span class="in">&nbsp;· {it.hit.database}</span>{/if}</span>
              {#if it.hit.snippet}
                <span class="sn">{#each snippetParts(it.hit.snippet) as part, j (j)}{#if part.hit}<em>{part.text}</em>{:else}{part.text}{/if}{/each}</span>
              {/if}
            </span>
          {:else}
            <span class="ico">›</span>
            <span class="tx"><span class="t">{it.cmd.label}</span></span>
            {#if it.cmd.key}<span class="sc">{it.cmd.key}</span>{/if}
          {/if}
        </button>
      {:else}
        <div class="none">No pages or commands match “{q}”.</div>
      {/each}
    </div>
    <div class="foot">
      <span class="h"><kbd>↑</kbd><kbd>↓</kbd> choose</span><span class="h"><kbd>⏎</kbd> open</span>
      {#each app.hints as h (h.label)}
        <span class="h">{#each h.keys as k (k)}<kbd>{k}</kbd>{/each} {h.label}</span>
      {/each}
    </div>
  </div>
</div>

<style>
  .pscrim {
    position: fixed;
    inset: 0;
    z-index: 40;
    background: rgba(4, 9, 15, 0.25);
  }
  /* Drops down from the sidebar's search box. */
  .pal {
    position: absolute;
    left: 14px;
    top: 52px;
    width: 600px;
    max-width: calc(100vw - 28px);
    background: var(--surface);
    border: 1px solid var(--hair);
    border-radius: 14px;
    box-shadow: var(--shadow);
    display: flex;
    flex-direction: column;
    overflow: hidden;
  }
  .inp {
    display: flex;
    align-items: center;
    gap: 10px;
    border-bottom: 1px solid var(--hair);
    padding: 0 14px;
    height: 50px;
    color: var(--ink2);
  }
  .inp input {
    flex: 1;
    border: 0;
    outline: none;
    background: transparent;
    font-size: 16px;
    color: var(--ink);
    caret-color: var(--accs);
  }
  .inp input::placeholder {
    color: var(--ink2);
  }
  .list {
    max-height: min(460px, 60vh);
    overflow: auto;
    padding: 8px;
  }
  .gl {
    font-size: 11px;
    font-weight: 700;
    letter-spacing: 0.22em;
    text-transform: uppercase;
    color: var(--ink2);
    padding: 8px 10px 6px;
  }
  .it {
    display: flex;
    align-items: center;
    gap: 12px;
    width: 100%;
    min-height: 40px;
    padding: 5px 10px;
    border-radius: 10px;
    font-size: 14px;
    text-align: left;
  }
  .it.on {
    background: var(--seg-on);
  }
  .ico {
    width: 30px;
    height: 30px;
    border: 1px solid var(--hair);
    border-radius: 8px;
    display: grid;
    place-items: center;
    font-size: 14px;
    font-weight: 700;
    color: var(--ink2);
    flex: none;
  }
  .ico i {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    display: block;
  }
  .it.on .ico {
    color: var(--accs);
  }
  .tx {
    display: flex;
    flex-direction: column;
    min-width: 0;
    flex: 1;
  }
  .t {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    font-weight: 500;
  }
  .in {
    color: var(--ink2);
    font-size: 12.5px;
    font-weight: 400;
  }
  .sn {
    font-size: 12.5px;
    line-height: 18px;
    color: var(--ink2);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .sn em {
    font-style: normal;
    color: var(--accs);
    font-weight: 600;
  }
  .sc {
    margin-left: auto;
    font-size: 12px;
    color: var(--ink2);
  }
  .none {
    font-size: 14px;
    color: var(--ink2);
    padding: 12px;
  }
  .foot {
    display: flex;
    flex-wrap: wrap;
    gap: 6px 16px;
    border-top: 1px solid var(--hair);
    padding: 9px 14px;
    font-size: 12px;
    color: var(--ink2);
  }
  .h {
    display: inline-flex;
    gap: 4px;
    align-items: center;
  }
  .foot kbd {
    font-size: 10.5px;
    padding: 1px 4px;
  }
</style>
