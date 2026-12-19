<!--
  Make or change a database property (issue #31): its name, its type (new
  properties only — changing the type of a column full of values would leave
  them meaning nothing), and the type's settings:

    number   → the format;
    formula  → the expression, with a LIVE preview on the first rows and the
               reason when it fails ("unknown property \"Due\"");
    relation → which database it points at, and the name of the computed
               reverse column on that side (spec §4 `reverse_name`);
    rollup   → which relation to read through (this database's own, or one
               pointing here), which property of the linked rows, and how to
               combine them (sum, count, earliest…), with a preview.

  Saving returns the fields of a `properties` row; DatabaseView writes them.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import { RowValues, checkFormula, formatFormulaResult, toResult, type PropertyDef } from "@calm/notes-editor";
  import { app } from "$lib/app.svelte";
  import { ROLLUP_FUNCTIONS, ROLLUP_LABELS, isReverse, linkedRows, rollupText, rollupValue, type Related } from "$lib/relations";
  import { toQueryRow, type ViewContext } from "$lib/views";
  import type { JsonObject, Page, Property, PropertyType } from "$lib/types";

  let {
    property,
    databaseId,
    properties,
    rows,
    related,
    ctx,
    onsave,
    ondelete,
    onclose,
  }: {
    /** null = a new property. */
    property: Property | null;
    databaseId: string;
    /** Every property of the database (reverse columns included). */
    properties: Property[];
    rows: Page[];
    related: Related;
    ctx: ViewContext;
    onsave: (fields: { name: string; type: PropertyType; config: JsonObject }) => void;
    ondelete?: () => void;
    onclose: () => void;
  } = $props();

  const TYPES: PropertyType[] = [
    "text", "number", "select", "multi_select", "status", "date", "checkbox", "url", "email", "phone",
    "relation", "rollup", "formula", "created_time", "last_edited_time",
  ];
  const isNew = untrack(() => !property);
  let name = $state(untrack(() => property?.name ?? ""));
  let type = $state<PropertyType>(untrack(() => property?.type ?? "text"));
  const cfg0 = untrack(() => (property?.config ?? {}) as Record<string, unknown>);
  let format = $state(String(cfg0.format ?? "plain"));
  let expression = $state(String(cfg0.expression ?? ""));
  let target = $state(String(cfg0.database_id ?? ""));
  let reverseName = $state(String(cfg0.reverse_name ?? ""));
  let relationId = $state(String(cfg0.relation_property_id ?? ""));
  let targetProp = $state(String(cfg0.target_property_id ?? "title"));
  let fn = $state(String(cfg0.function ?? "count"));
  let exprEl = $state<HTMLTextAreaElement>();

  const others = $derived(properties.filter((p) => p.id !== property?.id));
  const databases = $derived(app.sidebar.pages.filter((p) => p.is_database));

  // ---- formula preview ----
  const defs = (ps: Property[]): PropertyDef[] => ps.map((p) => ({ id: p.id, name: p.name, type: p.type, config: p.config }));
  const sample = $derived(rows.slice(0, 5));
  const formulaPreview = $derived.by(() => {
    if (type !== "formula") return [];
    const all = defs(others);
    return sample.map((r) => {
      const values = new RowValues(all, toQueryRow(r), {
        today: ctx.today,
        titleOf: ctx.titleOf,
        rollup: (_q, p) => rollupValue(r, p as Property, others, related, ctx),
      });
      const { value, error } = checkFormula(expression, { props: values.formulaProps(), today: ctx.today, now: `${ctx.today}T00:00` });
      return { row: r, text: error ? "—" : formatFormulaResult(toResult(value)), error };
    });
  });
  // One message for the whole expression: the first row's (syntax errors fail on every row).
  const formulaError = $derived(expression.trim() ? (formulaPreview.find((p) => p.error)?.error ?? null) : null);

  function insertProp(p: Property) {
    const el = exprEl;
    const snippet = `prop("${p.name}")`;
    if (!el) return void (expression += snippet);
    const [a, b] = [el.selectionStart, el.selectionEnd];
    expression = expression.slice(0, a) + snippet + expression.slice(b);
    queueMicrotask(() => {
      el.focus();
      el.selectionStart = el.selectionEnd = a + snippet.length;
    });
  }

  // ---- rollup choices ----
  const relations = $derived(others.filter((p) => p.type === "relation"));
  const rollupTargets = $derived.by(() => {
    const rel = relations.find((p) => p.id === relationId);
    if (!rel) return [] as Property[];
    const dbId = isReverse(rel) ? String(rel.config.database_id) : String(rel.config.database_id ?? "");
    return (related.dbs[dbId]?.properties ?? []).filter((p) => p.type !== "title");
  });
  const rollupConfig = $derived({ relation_property_id: relationId, target_property_id: targetProp, function: fn });
  const rollupPreview = $derived(
    type === "rollup" && relationId
      ? sample.map((r) => ({ row: r, text: rollupText(rollupValue(r, { config: rollupConfig }, others, related, ctx), fn), n: linkedRows(r, relationId, others, related).rows.length }))
      : [],
  );

  function config(): JsonObject {
    switch (type) {
      case "number":
        return { format };
      case "formula":
        return { expression };
      case "relation":
        return { database_id: target || null, reverse_name: reverseName.trim() || null };
      case "rollup":
        return rollupConfig;
      default:
        return isNew ? {} : (property?.config ?? {});
    }
  }

  const problem = $derived(
    !name.trim()
      ? "Give it a name."
      : others.some((p) => p.name.toLowerCase() === name.trim().toLowerCase())
        ? "Another property already has this name (formulas find properties by name)."
        : type === "relation" && !target
          ? "Pick the database it points at."
          : type === "rollup" && !relationId
            ? "Pick a relation to read through."
            : type === "formula" && (formulaError || !expression.trim())
              ? "Fix the formula first (the line under it says what's wrong)."
              : null,
  );

  function save() {
    if (problem) return;
    onsave({ name: name.trim(), type, config: config() });
  }
</script>

<svelte:window onkeydown={(e) => e.key === "Escape" && onclose()} />

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="scrim" onclick={onclose}></div>
<div class="dlg" role="dialog" aria-label={isNew ? "New property" : `Edit ${property?.name}`}>
  <div class="hd">{isNew ? "New property" : "Property"}</div>
  <div class="grid">
    <label for="pd-name">Name</label>
    <input id="pd-name" bind:value={name} placeholder="Name" onkeydown={(e) => e.key === "Enter" && type !== "formula" && save()} />
    <label for="pd-type">Type</label>
    {#if isNew}
      <select id="pd-type" bind:value={type}>
        {#each TYPES as t (t)}<option value={t}>{t.replaceAll("_", " ")}</option>{/each}
      </select>
    {:else}
      <span class="ro" id="pd-type">{type.replaceAll("_", " ")}</span>
    {/if}

    {#if type === "number"}
      <label for="pd-format">Format</label>
      <select id="pd-format" bind:value={format}>
        {#each ["plain", "integer", "percent", "aud", "usd"] as f (f)}<option value={f}>{f}</option>{/each}
      </select>
    {:else if type === "relation"}
      <label for="pd-target">Points at</label>
      <select id="pd-target" bind:value={target}>
        <option value="">Choose a database…</option>
        {#each databases as d (d.id)}<option value={d.id}>{d.title || "Untitled"}{d.id === databaseId ? " (this one)" : ""}</option>{/each}
      </select>
      <label for="pd-rev">Shown there as</label>
      <input id="pd-rev" bind:value={reverseName} placeholder={databases.find((d) => d.id === databaseId)?.title ?? "Rows"} />
    {:else if type === "rollup"}
      <label for="pd-rel">Through</label>
      <select id="pd-rel" bind:value={relationId}>
        <option value="">Choose a relation…</option>
        {#each relations as r (r.id)}<option value={r.id}>{r.name}{isReverse(r) ? " (points here)" : ""}</option>{/each}
      </select>
      <label for="pd-tp">Property</label>
      <select id="pd-tp" bind:value={targetProp} disabled={fn === "count"}>
        <option value="title">Name</option>
        {#each rollupTargets as p (p.id)}<option value={p.id}>{p.name}</option>{/each}
      </select>
      <label for="pd-fn">Combine</label>
      <select id="pd-fn" bind:value={fn}>
        {#each ROLLUP_FUNCTIONS as f (f)}<option value={f}>{ROLLUP_LABELS[f]}</option>{/each}
      </select>
    {/if}
  </div>

  {#if type === "formula"}
    <div class="fx">
      <textarea bind:this={exprEl} bind:value={expression} rows="3" spellcheck="false" placeholder={'if(prop("Effort") > 3, "big", "small")'}></textarea>
      <div class="chips">
        {#each others as p (p.id)}<button class="pchip" onclick={() => insertProp(p)}>{p.name}</button>{/each}
      </div>
      <div class="err" class:ok={!formulaError}>{formulaError ? `✕ ${formulaError}` : expression.trim() ? "✓ reads fine" : "numbers, \"text\", prop(\"Name\"), + − × ÷, if(), concat(), round(), dateBetween(), formatDate(), today() …"}</div>
    </div>
  {/if}

  {#if (type === "formula" && expression.trim()) || rollupPreview.length}
    <div class="ml">Preview</div>
    <div class="pv">
      {#each type === "formula" ? formulaPreview : rollupPreview as p (p.row.id)}
        <div class="pr"><span class="pt">{p.row.title || "Untitled"}</span><span class="pval">{p.text || "—"}</span></div>
      {:else}
        <div class="pr"><span class="pt">No rows yet</span></div>
      {/each}
    </div>
  {/if}

  <div class="ft">
    {#if problem && name.trim()}<span class="warn">{problem}</span>{/if}
    {#if ondelete && !isNew}<button class="tool del" onclick={ondelete}>Delete property</button>{/if}
    <span class="sp"></span>
    <button class="tool" onclick={onclose}>cancel</button>
    <button class="primary" disabled={!!problem} onclick={save}>{isNew ? "Add" : "Save"}</button>
  </div>
</div>

<style>
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 59;
    background: color-mix(in srgb, var(--ink) 18%, transparent);
  }
  .dlg {
    position: fixed;
    z-index: 60;
    top: 12vh;
    left: 50%;
    transform: translateX(-50%);
    width: 520px;
    max-height: 76vh;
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
  .grid {
    display: grid;
    grid-template-columns: 110px 1fr;
    gap: 8px 12px;
    align-items: center;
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
  input,
  select,
  textarea {
    height: 34px;
    border: 1px solid var(--hair);
    border-radius: 10px;
    background: var(--bg);
    padding: 0 8px;
    font-size: 13px;
    outline: none;
    width: 100%;
  }
  input:focus,
  select:focus,
  textarea:focus {
    border-color: var(--acc);
  }
  .ro {
    font: 12px var(--mono);
    color: var(--ink2);
  }
  .fx {
    margin-top: 12px;
  }
  textarea {
    height: auto;
    padding: 8px;
    font: 13px/20px var(--mono);
    resize: vertical;
  }
  .chips {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    margin: 6px 0;
  }
  .pchip {
    font: 11px/20px var(--mono);
    padding: 0 6px;
    border: 1px solid var(--hair);
    border-radius: 8px;
    color: var(--ink2);
  }
  .pchip:hover {
    color: var(--ink);
    border-color: var(--ink3);
  }
  .err {
    font: 11.5px/18px var(--mono);
    color: var(--over);
  }
  .err.ok {
    color: var(--ink2);
  }
  .pv {
    border: 1px solid var(--hair);
    border-radius: 10px;
  }
  .pr {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    padding: 0 10px;
    height: 28px;
    align-items: center;
    border-bottom: 1px solid var(--hair2);
  }
  .pr:last-child {
    border-bottom: 0;
  }
  .pt {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .pval {
    font: 12px var(--mono);
    white-space: nowrap;
  }
  .ft {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 16px;
  }
  .sp {
    flex: 1;
  }
  .warn {
    font: 11.5px var(--mono);
    color: var(--ink2);
  }
  .del:hover {
    color: var(--accs);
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
