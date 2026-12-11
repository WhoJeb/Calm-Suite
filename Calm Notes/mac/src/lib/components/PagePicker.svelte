<!--
  A small search-and-pick dialog for choosing a page: where to "Also show in…",
  which database a linked view shows, which page a relation points at.
  Typing searches the local FTS5 index; ↑/↓ choose, ⏎ picks, Esc closes.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { moveSelection } from "$lib/palette";
  import type { SearchHit } from "$lib/types";
  import { app } from "$lib/app.svelte";

  let {
    title,
    onpick,
    onclose,
    allowTop = false,
    databasesOnly = false,
    exclude = null,
  }: {
    title: string;
    onpick: (id: string | null) => void;
    onclose: () => void;
    allowTop?: boolean;
    databasesOnly?: boolean;
    exclude?: string | null;
  } = $props();

  let q = $state("");
  let hits = $state<SearchHit[]>([]);
  let sel = $state(0);
  let input: HTMLInputElement;

  // With nothing typed, offer the pages of the tree (or every database).
  const initial = $derived(
    app.sidebar.pages
      .filter((p) => (databasesOnly ? p.is_database : !p.database_id) && p.id !== exclude)
      .slice(0, 30)
      .map((p) => ({ page_id: p.id, title: p.title, icon: p.icon, snippet: "", database: null, is_database: p.is_database })),
  );
  const list = $derived((q.trim() ? hits : initial).filter((h) => h.page_id !== exclude && (!databasesOnly || h.is_database)));
  const options = $derived<{ id: string | null; label: string; icon: string }[]>([
    ...(allowTop ? [{ id: null, label: "Top level (Pages)", icon: "↥" }] : []),
    ...list.map((h) => ({ id: h.page_id, label: h.title || "Untitled", icon: h.icon ?? (h.is_database ? "⌗" : "¶") })),
  ]);

  $effect(() => {
    const term = q;
    if (!term.trim()) return;
    let stale = false;
    api.search(term, 30).then((r) => {
      if (!stale) {
        hits = r;
        sel = 0;
      }
    });
    return () => (stale = true);
  });

  $effect(() => input?.focus());

  function key(e: KeyboardEvent) {
    if (e.key === "Escape") onclose();
    else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      sel = moveSelection(sel, e.key === "ArrowDown" ? 1 : -1, options.length);
    } else if (e.key === "Enter" && options[sel]) {
      e.preventDefault();
      onpick(options[sel].id);
    }
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="scrim" onclick={onclose}>
  <div class="picker" onclick={(e) => e.stopPropagation()}>
    <div class="pt">{title}</div>
    <input bind:this={input} bind:value={q} onkeydown={key} placeholder={databasesOnly ? "Find a database…" : "Find a page…"} />
    <div class="list">
      {#each options as o, i (o.id ?? "top")}
        <button class="mi" class:on={i === sel} onmouseenter={() => (sel = i)} onclick={() => onpick(o.id)}>
          <span class="g">{o.icon}</span>{o.label}
        </button>
      {:else}
        <div class="none">Nothing found</div>
      {/each}
    </div>
  </div>
</div>

<style>
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 60;
    display: flex;
    justify-content: center;
    align-items: flex-start;
    padding-top: 14vh;
  }
  .picker {
    width: 440px;
    background: var(--surface);
    border: 1px solid var(--hair);
    border-radius: 10px;
    box-shadow: var(--shadow);
    padding: 10px;
  }
  .pt {
    font: 500 10.5px/16px var(--sans);
    letter-spacing: 0.07em;
    text-transform: uppercase;
    color: var(--ink2);
    margin: 0 2px 8px;
  }
  input {
    width: 100%;
    height: 32px;
    border: 1px solid var(--hair);
    border-radius: 7px;
    background: var(--bg);
    padding: 0 10px;
    outline: none;
    font-size: 13px;
  }
  .list {
    margin-top: 6px;
    max-height: 320px;
    overflow: auto;
  }
  .mi {
    display: flex;
    gap: 10px;
    align-items: center;
    width: 100%;
    height: 28px;
    padding: 0 8px;
    border-radius: 6px;
    font-size: 13px;
    text-align: left;
  }
  .mi.on {
    background: var(--ink);
    color: var(--surface);
  }
  .g {
    width: 14px;
    text-align: center;
    font-size: 10px;
    opacity: 0.7;
  }
  .none {
    font-size: 12px;
    color: var(--ink2);
    padding: 8px;
  }
</style>
