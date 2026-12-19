<!--
  Edits one property value of one row, in a small panel under the cell (table,
  board card, inspector). The control depends on the property type (spec §4):
  text-like → a text box; number → a number box; select/status → the options
  (type to filter, or create a new option); multi-select → toggles; date →
  a date box; relation → the target database's rows. ⏎ saves, Esc cancels.
  Checkboxes don't need this: a click flips them.

  Saving calls `onsave(value)`; the caller turns it into a `prop:<id>` patch
  (views.ts setValue). New options are added to the property's config here.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { configWithOptions, options } from "$lib/filters";
  import { chipClass } from "$lib/views";
  import { newId } from "@calm/notes-editor";
  import type { Page, Property, SelectOption } from "$lib/types";

  let {
    prop,
    row,
    anchor,
    onsave,
    onclose,
  }: {
    prop: Property;
    row: Page;
    anchor: DOMRect;
    onsave: (value: unknown) => void;
    onclose: () => void;
  } = $props();

  // The panel edits a snapshot: the value as it was when the panel opened.
  const current = untrack(() => (prop.type === "title" ? row.title : row.props?.[prop.id]));
  let text = $state(untrack(() =>
    prop.type === "date"
      ? ((current as { start?: string } | null)?.start ?? "").slice(0, 10)
      : prop.type === "number"
        ? (typeof current === "number" ? String(current) : "")
        : typeof current === "string" ? current : "",
  ));
  let picked = $state<string[]>(Array.isArray(current) ? [...(current as string[])] : []);
  let q = $state("");
  let relRows = $state<Page[]>([]);
  let input = $state<HTMLInputElement>();

  const textual = untrack(() => ["title", "text", "url", "email", "phone", "number", "date"].includes(prop.type));
  const opts = $derived(options(prop).filter((o) => o.name.toLowerCase().includes(q.trim().toLowerCase())));

  $effect(() => {
    input?.focus();
    input?.select();
  });

  let relDbTitle = $state("");
  let relSel = $state(0);
  $effect(() => {
    const target = prop.config.database_id as string | undefined;
    if (prop.type === "relation" && target && !prop.config.reverse_of)
      api.getDatabase(target).then((d) => {
        relRows = d.rows;
        relDbTitle = d.page.title;
        app.rememberTitles(d.rows);
      }).catch(() => {});
  });
  // Linked rows first (in the order they were linked), then the rest by title.
  const relList = $derived.by(() => {
    const s = q.trim().toLowerCase();
    const match = relRows.filter((r) => !s || r.title.toLowerCase().includes(s));
    const linked = picked.map((id) => match.find((r) => r.id === id)).filter((r): r is Page => !!r);
    const rest = match.filter((r) => !picked.includes(r.id)).sort((a, b) => a.title.localeCompare(b.title));
    return [...linked, ...rest].slice(0, 40);
  });

  function toggleRel(id: string) {
    picked = toggle(id, picked);
    onsave(picked);
  }

  function relKey(e: KeyboardEvent) {
    e.stopPropagation();
    if (e.key === "Escape") onclose();
    else if (e.key === "ArrowDown") relSel = Math.min(relList.length - 1, relSel + 1);
    else if (e.key === "ArrowUp") relSel = Math.max(0, relSel - 1);
    else if (e.key === "Enter") {
      if (relList[relSel]) toggleRel(relList[relSel].id);
      else if (q.trim()) void newRelRow();
    } else {
      relSel = 0;
      return;
    }
    e.preventDefault();
  }

  /** Make a row in the target database and link it (the picker's "+ New row"). */
  async function newRelRow() {
    const target = prop.config.database_id as string | undefined;
    const title = q.trim();
    if (!target || !title) return;
    const id = newId();
    await app.patch([{ table: "pages", row_id: id, op: "upsert", fields: { title, database_id: target } }]);
    relRows = [...relRows, { ...row, id, title, database_id: target, props: {} }];
    app.rememberTitles([{ id, title }]);
    q = "";
    toggleRel(id);
  }

  function saveText() {
    const t = text.trim();
    if (prop.type === "number") onsave(t === "" ? null : Number(t));
    else if (prop.type === "date") onsave(t ? { start: t, end: null, tz: null } : null);
    else onsave(prop.type === "title" ? t : t || null);
  }

  function key(e: KeyboardEvent) {
    e.stopPropagation();
    if (e.key === "Escape") onclose();
    else if (e.key === "Enter") {
      e.preventDefault();
      if (textual) saveText();
      else if (prop.type === "select" || prop.type === "status") {
        if (opts[0]) onsave(opts[0].id);
        else if (q.trim()) void createOption();
      }
    }
  }

  async function createOption() {
    const name = q.trim();
    if (!name) return;
    const o: SelectOption = { id: newId(), name, colour: "grey" };
    const config = configWithOptions(prop, [...options(prop), o]); // a Status option also joins "todo"
    await app.patch([{ table: "properties", row_id: prop.id, op: "upsert", fields: { config } }]);
    prop.config = config; // our copy, until the view reloads
    if (prop.type === "multi_select") {
      picked = [...picked, o.id];
      onsave(picked);
    } else {
      onsave(o.id);
    }
  }

  function toggle(id: string, list: string[]) {
    return list.includes(id) ? list.filter((x) => x !== id) : [...list, id];
  }

  const top = $derived(Math.min(anchor.bottom + 4, window.innerHeight - 320));
  const left = $derived(Math.min(anchor.left, window.innerWidth - 300));
</script>

<svelte:window onkeydown={(e) => e.key === "Escape" && onclose()} />

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="scrim" onclick={onclose}></div>
<div class="menu pe" style:top="{top}px" style:left="{left}px" style:min-width="{Math.max(anchor.width, 240)}px">
  {#if textual}
    <input
      bind:this={input}
      bind:value={text}
      type={prop.type === "date" ? "date" : prop.type === "number" ? "number" : prop.type === "email" ? "email" : prop.type === "url" ? "url" : "text"}
      onkeydown={key}
      placeholder={prop.name}
    />
    <div class="row">
      <button class="btn" onclick={saveText}>Save ⏎</button>
      {#if prop.type !== "title"}<button class="btn ghost" onclick={() => onsave(null)}>Clear</button>{/if}
    </div>
  {:else if prop.type === "select" || prop.type === "status" || prop.type === "multi_select"}
    <input bind:this={input} bind:value={q} onkeydown={key} placeholder="Find or create an option" />
    {#each opts as o (o.id)}
      {#if prop.type === "multi_select"}
        <button class="mi" onclick={() => { picked = toggle(o.id, picked); onsave(picked); }}>
          <span class="ck" class:on={picked.includes(o.id)}></span><span class="pill small {chipClass(o, prop)}">{o.name}</span>
        </button>
      {:else}
        <button class="mi" class:on={current === o.id} onclick={() => onsave(o.id)}><span class="pill small {chipClass(o, prop)}">{o.name}</span></button>
      {/if}
    {/each}
    {#if q.trim() && !options(prop).some((o) => o.name.toLowerCase() === q.trim().toLowerCase())}
      <button class="mi" onclick={createOption}>+ Create “{q.trim()}”</button>
    {/if}
    <hr />
    <button class="mi" onclick={() => onsave(null)}>Clear</button>
  {:else if prop.type === "relation" && prop.config.reverse_of}
    <div class="ro">This column is worked out: it lists the rows of the other database whose relation points here. Change it from there.</div>
  {:else if prop.type === "relation"}
    <!-- The relation picker: rows of the target database, linked ones first; ↑↓ move, ⏎ links/unlinks. -->
    <div class="ml">{relDbTitle ? `Rows of ${relDbTitle}` : "Rows"} · {picked.length} linked</div>
    <input bind:this={input} bind:value={q} onkeydown={relKey} placeholder="Find a row, or type a new one" />
    <div class="rl">
      {#each relList as r, i (r.id)}
        <button class="mi" class:sel={i === relSel} onclick={() => toggleRel(r.id)}>
          <span class="ck" class:on={picked.includes(r.id)}></span>{r.title || "Untitled"}
        </button>
      {:else}
        {#if !q.trim()}<div class="ro">No rows{prop.config.database_id ? "" : " (this relation has no target database)"}</div>{/if}
      {/each}
    </div>
    {#if q.trim() && prop.config.database_id && !relRows.some((r) => r.title.toLowerCase() === q.trim().toLowerCase())}
      <button class="mi" onclick={newRelRow}>+ New row “{q.trim()}” in {relDbTitle || "the database"}</button>
    {/if}
  {:else}
    <div class="ro">{prop.type.replaceAll("_", " ")} is worked out, not typed.</div>
  {/if}
</div>

<style>
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 49;
    background: transparent;
  }
  .pe input {
    margin-bottom: 6px;
  }
  .row {
    display: flex;
    gap: 8px;
    padding: 4px 2px 2px;
  }
  .row .btn {
    height: 30px;
    font-size: 13px;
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
  .rl {
    max-height: 260px;
    overflow-y: auto;
  }
  .mi.sel {
    background: var(--seg-on);
  }
  .ro {
    font-size: 13px;
    color: var(--ink2);
    padding: 8px;
    max-width: 300px;
    line-height: 1.45;
  }
</style>
