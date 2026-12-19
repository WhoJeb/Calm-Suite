<!--
  Import a CSV file (issue #33) into an existing database (`target`) or into a
  new one (`target` null, from ⌘K "Import CSV as a new database…").

  Pick a file (or paste the text), then check the preview: one column per
  CSV column, each with its guessed type (change it, or untick the column to
  leave it out), and the first rows as they will read after the import. For
  an existing database, columns whose name matches a property fill it.
  Nothing is written until "Import". The parsing, guessing and patch-making
  are csv.ts (unit-tested); this only shows them.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { IMPORT_TYPES, buildImport, cellValue, parseCsv, planImport, type ColumnPlan } from "$lib/csv";
  import type { DatabaseData, PropertyType } from "$lib/types";

  let {
    target = null,
    onclose,
    ondone,
  }: {
    target?: DatabaseData | null;
    onclose: () => void;
    ondone: (databaseId: string) => void;
  } = $props();

  let text = $state("");
  let fileName = $state("");
  let dbName = $state("");
  let plan = $state<ColumnPlan[]>([]);
  let busy = $state(false);
  let fileInput: HTMLInputElement;

  const table = $derived(text.trim() ? parseCsv(text) : []);
  const body = $derived(table.slice(1));

  // A fresh plan whenever the text changes (not when the person edits the plan).
  let planFor = "";
  $effect(() => {
    const key = text;
    if (key === planFor) return;
    planFor = key;
    plan = table.length ? planImport(table, target?.properties ?? []) : [];
  });

  async function pick(e: Event) {
    const f = (e.target as HTMLInputElement).files?.[0];
    if (!f) return;
    fileName = f.name;
    if (!dbName) dbName = f.name.replace(/\.(csv|tsv|txt)$/i, "");
    text = await f.text();
  }

  function setType(i: number, type: PropertyType) {
    // Exactly one title column: choosing a new one turns the old one into text.
    plan = plan.map((c, j) => (j === i ? { ...c, type, include: true } : type === "title" && c.type === "title" ? { ...c, type: "text" } : c));
  }

  /** How a cell will read after the import (the preview's second line). */
  function preview(c: ColumnPlan, raw: string): string {
    if (!c.include) return "";
    if (c.type === "title") return raw.trim() || "Untitled";
    const v = cellValue(c.type, raw, (name) => name);
    if (v === null || v === undefined) return "";
    if (Array.isArray(v)) return c.type === "text" ? raw : (v as string[]).join(" · ");
    if (typeof v === "boolean") return v ? "☑" : "☐";
    if (typeof v === "object") {
      const d = v as { start: string; end: string | null };
      return d.end ? `${d.start} → ${d.end}` : d.start;
    }
    return String(v);
  }

  const ready = $derived(body.length > 0 && plan.some((c) => c.include) && (target || dbName.trim()));

  async function run() {
    if (!ready || busy) return;
    busy = true;
    try {
      let db = target;
      if (!db) {
        const id = await api.createDatabase(null, dbName.trim());
        db = await api.getDatabase(id);
        // A new database's title column takes the CSV's header ("Plant"), not "Name".
        const titleCol = plan.find((c) => c.include && c.type === "title");
        const titleProp = db.properties.find((p) => p.type === "title");
        if (titleCol?.header.trim() && titleProp && titleProp.name !== titleCol.header.trim()) {
          await app.patch([{ table: "properties", row_id: titleProp.id, op: "upsert", fields: { name: titleCol.header.trim() } }]);
          db = await api.getDatabase(id);
        }
      }
      const result = buildImport(table, $state.snapshot(plan), db.page.id, db.properties);
      await app.patch(result.patches);
      await app.reload();
      app.toast(`Imported ${result.rows} row${result.rows === 1 ? "" : "s"}${result.newProperties ? ` and ${result.newProperties} new propert${result.newProperties === 1 ? "y" : "ies"}` : ""} into ${db.page.title || "the database"}`);
      ondone(db.page.id);
    } catch (e) {
      app.fail(e);
    } finally {
      busy = false;
    }
  }

  const SHOWN = 8;
</script>

<svelte:window onkeydown={(e) => e.key === "Escape" && onclose()} />

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="scrim" onclick={onclose}></div>
<div class="dlg" role="dialog" aria-label="Import CSV">
  <div class="hd">
    Import CSV {target ? `into ${target.page.title || "Untitled"}` : "as a new database"}
  </div>
  <div class="src">
    <button class="tool pickf" onclick={() => fileInput.click()}>⇪ Choose a .csv file…</button>
    <input bind:this={fileInput} type="file" accept=".csv,.tsv,.txt,text/csv,text/tab-separated-values" onchange={pick} hidden />
    <span class="fn">{fileName || "or paste below"}</span>
    {#if !target}
      <span class="sp"></span>
      <label for="csv-name">Name</label>
      <input id="csv-name" class="name" bind:value={dbName} placeholder="New database" />
    {/if}
  </div>
  {#if !text}
    <textarea bind:value={text} rows="5" spellcheck="false" placeholder={"Name,Status,Due\nPrune the roses,Todo,2026-12-20"}></textarea>
  {/if}

  {#if table.length}
    <div class="ml">Preview · {body.length} row{body.length === 1 ? "" : "s"} · {plan.filter((c) => c.include).length} of {plan.length} columns</div>
    <div class="pvwrap">
      <table>
        <thead>
          <tr>
            {#each plan as c, i (i)}
              <th class:off={!c.include}>
                <label class="inc"><input type="checkbox" checked={c.include} disabled={c.type === "title"} onchange={(e) => (plan[i] = { ...c, include: (e.target as HTMLInputElement).checked })} />{c.header}</label>
                {#if c.propertyId && c.type !== "title"}
                  <span class="match" title="Fills the existing property with this name">→ existing</span>
                {:else}
                  <select value={c.type} onchange={(e) => setType(i, (e.target as HTMLSelectElement).value as PropertyType)}>
                    {#each IMPORT_TYPES as t (t)}<option value={t}>{t === "title" ? "title (row name)" : t.replaceAll("_", " ")}</option>{/each}
                  </select>
                {/if}
              </th>
            {/each}
          </tr>
        </thead>
        <tbody>
          {#each body.slice(0, SHOWN) as cells, r (r)}
            <tr>
              {#each plan as c, i (i)}
                <td class:off={!c.include} class:nm={c.type === "title"} title={cells[i] ?? ""}>{preview(c, cells[i] ?? "")}</td>
              {/each}
            </tr>
          {/each}
        </tbody>
      </table>
    </div>
    {#if body.length > SHOWN}<div class="more">… and {body.length - SHOWN} more</div>{/if}
  {/if}

  <div class="ft">
    {#if text}<button class="tool" onclick={() => { text = ""; fileName = ""; }}>start over</button>{/if}
    <span class="sp"></span>
    <button class="tool" onclick={onclose}>cancel</button>
    <button class="primary" disabled={!ready || busy} onclick={run}>{busy ? "Importing…" : `Import ${body.length} row${body.length === 1 ? "" : "s"}`}</button>
  </div>
</div>

<style>
  /* checkboxes in peach, not the system blue */
  .dlg input[type="checkbox"] {
    accent-color: var(--accs);
  }
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 59;
    background: color-mix(in srgb, var(--ink) 18%, transparent);
  }
  .dlg {
    position: fixed;
    z-index: 60;
    top: 9vh;
    left: 50%;
    transform: translateX(-50%);
    width: min(860px, 90vw);
    max-height: 82vh;
    overflow-y: auto;
    background: var(--surface);
    border: 1px solid var(--hair);
    border-radius: 18px;
    box-shadow: var(--shadow);
    padding: 22px 24px 20px;
    font-size: 14px;
  }
  .hd {
    font: 800 22px/1.2 var(--sans);
    letter-spacing: -0.02em;
    margin-bottom: 18px;
  }
  .src {
    display: flex;
    align-items: center;
    gap: 12px;
  }
  .pickf {
    border: 1px solid var(--hair);
    border-radius: 10px;
    padding: 3px 10px;
    color: var(--ink);
  }
  .fn {
    font: 12px var(--mono);
    color: var(--ink2);
  }
  .sp {
    flex: 1;
  }
  label,
  .ml {
    font: 700 11px var(--sans);
    letter-spacing: 0.2em;
    text-transform: uppercase;
    color: var(--ink2);
  }
  .ml {
    margin: 14px 0 6px;
  }
  .name,
  textarea {
    border: 1px solid var(--hair);
    border-radius: 10px;
    background: var(--bg);
    font-size: 13px;
    outline: none;
  }
  .name {
    height: 28px;
    padding: 0 8px;
    width: 220px;
  }
  textarea {
    width: 100%;
    margin-top: 10px;
    padding: 8px;
    font: 12.5px/19px var(--mono);
  }
  .pvwrap {
    overflow-x: auto;
    border: 1px solid var(--hair);
    border-radius: 10px;
  }
  table {
    border-collapse: collapse;
    font-size: 12.5px;
    min-width: 100%;
  }
  th {
    text-align: left;
    padding: 6px 8px;
    border-bottom: 1px solid var(--hair);
    background: var(--bg);
    vertical-align: top;
    white-space: nowrap;
  }
  th .inc {
    display: flex;
    gap: 5px;
    align-items: center;
    font: 500 11px var(--sans);
    letter-spacing: 0.04em;
    color: var(--ink);
    margin-bottom: 4px;
  }
  th select {
    font: 11px var(--mono);
    border: 1px solid var(--hair);
    border-radius: 8px;
    background: var(--surface);
    height: 22px;
  }
  .match {
    font: 11px var(--mono);
    color: var(--ink2);
  }
  td {
    padding: 0 8px;
    height: 28px;
    border-bottom: 1px solid var(--hair2);
    white-space: nowrap;
    max-width: 220px;
    overflow: hidden;
    text-overflow: ellipsis;
    font-family: var(--mono);
    font-size: 12px;
  }
  td.nm {
    font: 500 12.5px var(--sans);
  }
  .off {
    opacity: 0.35;
  }
  .more {
    font: 11.5px var(--mono);
    color: var(--ink2);
    margin-top: 6px;
  }
  .ft {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 16px;
  }
  .primary {
    height: 36px;
    padding: 0 18px;
    border-radius: 999px;
    background: var(--acc);
    color: var(--on-acc);
    font-weight: 700;
  }
  .primary:disabled {
    opacity: 0.4;
  }
</style>
