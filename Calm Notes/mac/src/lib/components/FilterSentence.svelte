<!--
  The view's filter and sorts written as a sentence you click (Switchboard):

    where Status is not Done and Due is before 2026-12-31 and ( Project is Calm Notes or Effort ≤ 2 )
    sort Due ↑, Effort ↓

  Every underlined word opens a small menu: the property, the operator, the
  value. "and"/"or" flip when clicked. "+" adds a condition (or one inside a
  bracket); × removes one. Sorts: click to flip ↑/↓, × to remove, "+ sort" to add.
  The tree logic lives in filters.ts (unit-tested); this only draws and asks.

  "/" (with the sentence focused, or a click on "type / to edit as text") turns
  it into one line of text to type; ⏎ reads it back (filters.ts parseSentence)
  and says what's wrong if it can't, Esc leaves it as it was.

  Wrapping: a condition is kept on one line with the "and"/"or" and bracket
  before it and the "+ )" after it, so a long sentence never breaks between
  "(" and its first word, or leaves a lone ")" at the start of a line.
-->
<script lang="ts">
  import {
    addCondition, conditionAt, newCondition, opLabel, opNeedsValue, opsFor, options, parseSentence, removeCondition, RELATIVE_DATES,
    sentence, sentenceText, setCondition, toggleJunction, topGroup, type Token,
  } from "$lib/filters";
  import type { Condition, Property, ViewConfig } from "$lib/types";

  let {
    config,
    properties,
    onconfig,
    titleOf,
  }: {
    config: ViewConfig;
    properties: Property[];
    onconfig: (c: ViewConfig) => void;
    titleOf?: (id: string) => string;
  } = $props();

  const tokens = $derived(sentence(config.filter, properties, titleOf));
  /** Tokens in unbreakable runs: [junction, "(", condition…, "+ )"] (see the header). */
  const units = $derived.by(() => {
    const out: Token[][] = [];
    let cur: Token[] = [];
    let prev: Token | null = null;
    for (const t of tokens) {
      const glued = prev && (prev.kind === "junction" || prev.kind === "open" || prev.kind === "word");
      if ((t.kind === "junction" || (t.kind === "property" && !glued)) && cur.length) {
        out.push(cur);
        cur = [];
      }
      cur.push(t);
      prev = t;
    }
    if (cur.length) out.push(cur);
    return out;
  });

  // ---- edit as text ----
  let asText = $state<string | null>(null);
  let textError = $state<string | null>(null);
  let textInput = $state<HTMLInputElement>();

  function startText() {
    menu = null;
    textError = null;
    asText = sentenceText(config, properties, titleOf);
    queueMicrotask(() => textInput?.focus());
  }

  function commitText() {
    if (asText === null) return;
    const r = parseSentence(asText, properties);
    if (!r.ok) {
      textError = r.error;
      return;
    }
    asText = null;
    textError = null;
    onconfig({ ...config, filter: r.filter, sorts: r.sorts });
  }

  function qsKey(e: KeyboardEvent) {
    if (e.key === "/" && asText === null && e.target === e.currentTarget) {
      e.preventDefault();
      startText();
    }
  }
  const sorts = $derived(config.sorts ?? []);
  const filterable = $derived(properties.filter((p) => !["rollup"].includes(p.type)));

  type MenuKind = "property" | "op" | "value" | "add" | "addsort";
  let menu = $state<{ kind: MenuKind; path: number[]; x: number; y: number; group?: number } | null>(null);
  let typed = $state("");

  function open(e: MouseEvent, kind: MenuKind, path: number[], group?: number) {
    e.stopPropagation();
    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
    menu = { kind, path, x: r.left, y: r.bottom + 4, group };
    const c = conditionAt(config.filter, path);
    typed = c && typeof c.value === "string" ? c.value : c && typeof c.value === "number" ? String(c.value) : "";
  }

  function setFilter(f: ViewConfig["filter"]) {
    menu = null;
    onconfig({ ...config, filter: f });
  }

  function update(path: number[], change: Partial<Condition>) {
    const c = conditionAt(config.filter, path);
    if (!c) return;
    setFilter(setCondition(config.filter, path, { ...c, ...change }));
  }

  function propOf(path: number[]): Property | undefined {
    const c = conditionAt(config.filter, path);
    return properties.find((p) => p.id === c?.property);
  }

  function setSorts(s: NonNullable<ViewConfig["sorts"]>) {
    menu = null;
    onconfig({ ...config, sorts: s });
  }

  const nameOf = (id: string) => properties.find((p) => p.id === id)?.name ?? "(deleted)";
  const groupCount = $derived(topGroup(config.filter).items.length);
</script>

<svelte:window onclick={() => (menu = null)} />

{#snippet tok(t: Token)}
  {#if t.kind === "word"}
    <span class="kw2">{t.text}</span>
  {:else if t.kind === "junction"}
    <button class="kw2 j" title="Switch and / or" onclick={() => setFilter(toggleJunction(config.filter, t.path))}>{t.text}</button>
  {:else if t.kind === "open"}
    <span class="kw2">(</span>
  {:else if t.kind === "close"}
    <button class="plus" title="Add a condition inside the brackets" onclick={(e) => open(e, "add", [], t.path[0])}>+</button>
    <span class="kw2">)</span>
  {:else if t.kind === "property"}
    <button class="u" onclick={(e) => open(e, "property", t.path)}>{t.text}</button>
  {:else if t.kind === "op"}
    <button class="op" onclick={(e) => open(e, "op", t.path)}>{t.text}</button>
  {:else if t.kind === "value"}
    <button class="u" onclick={(e) => open(e, "value", t.path)}>{t.text}</button>
  {:else if t.kind === "remove"}
    <button class="x" title="Remove this condition" onclick={() => setFilter(removeCondition(config.filter, t.path))}>×</button>
  {/if}
{/snippet}

<!-- svelte-ignore a11y_no_noninteractive_tabindex -->
<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<div class="qs" tabindex="0" onkeydown={qsKey} role="group" aria-label="Filter and sort (press / to edit as text)">
  {#if asText !== null}
    <div class="line">
      <input
        bind:this={textInput}
        class="astext"
        bind:value={asText}
        spellcheck="false"
        onkeydown={(e) => {
          e.stopPropagation();
          if (e.key === "Enter") commitText();
          if (e.key === "Escape") { asText = null; textError = null; }
        }}
      />
    </div>
    <div class="line hintline">
      {#if textError}<span class="err">✕ {textError}</span>{:else}<span class="kw2">⏎ apply · esc cancel · quote values with “and”/“or”: "Rock and roll"</span>{/if}
    </div>
  {:else}
  <div class="line">
    {#if !tokens.length}
      <span class="kw2">all rows</span>
    {/if}
    {#each units as u, i (i)}
      <span class="unit">{#each u as t, j (j)}{@render tok(t)}{/each}</span>
    {/each}
    <span class="unit">
      <button class="plus" title="Add a condition" onclick={(e) => open(e, "add", [])}>+ {tokens.length ? "and" : "filter"}</button>
      {#if groupCount > 0}
        <button class="plus" title="Add a bracketed group" onclick={() => { const p = filterable[0]; if (p) setFilter(addCondition(config.filter, { or: [newCondition(p)] } as never)); }}>+ ( )</button>
      {/if}
    </span>
  </div>
  <div class="line">
    <span class="kw2">sort</span>
    {#each sorts as s, i (s.property + i)}
      <span class="unit">
        <button class="u" title="Flip direction" onclick={() => setSorts(sorts.map((x, j) => (j === i ? { ...x, direction: x.direction === "asc" ? "desc" : "asc" } : x)))}>{nameOf(s.property)} {s.direction === "asc" ? "↑" : "↓"}</button>
        <button class="x" title="Remove this sort" onclick={() => setSorts(sorts.filter((_, j) => j !== i))}>×</button>{#if i < sorts.length - 1}<span class="kw2 comma">,</span>{/if}
      </span>
    {:else}
      <span class="kw2">by creation</span>
    {/each}
    <button class="plus" onclick={(e) => open(e, "addsort", [])}>+ sort</button>
    <button class="hint" onclick={startText}>· type / to edit as text</button>
  </div>
  {/if}
</div>

{#if menu}
  {@const m = menu}
  <!-- svelte-ignore a11y_click_events_have_key_events -->
  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <div class="menu" style:left="{m.x}px" style:top="{m.y}px" onclick={(e) => e.stopPropagation()}>
    {#if m.kind === "property" || m.kind === "add" || m.kind === "addsort"}
      <div class="ml">{m.kind === "addsort" ? "Sort by" : "Property"}</div>
      {#each filterable as p (p.id)}
        <button class="mi" onclick={() => {
          if (m.kind === "addsort") setSorts([...sorts, { property: p.id, direction: "asc" }]);
          else if (m.kind === "add") setFilter(addCondition(config.filter, newCondition(p), m.group !== undefined && m.group >= 0 ? m.group : undefined));
          else update(m.path, newCondition(p));
        }}>{p.name}<span class="sc">{p.type.replaceAll("_", " ")}</span></button>
      {/each}
    {:else if m.kind === "op"}
      {#each opsFor(propOf(m.path)?.type) as op (op)}
        <button class="mi" onclick={() => update(m.path, { op, value: opNeedsValue(op) ? conditionAt(config.filter, m.path)?.value : undefined })}>{opLabel(op)}</button>
      {/each}
    {:else if m.kind === "value"}
      {@const p = propOf(m.path)}
      {@const c = conditionAt(config.filter, m.path)}
      {#if p && (p.type === "select" || p.type === "multi_select" || (p.type === "status" && c?.op !== "in_group"))}
        {#each options(p) as o (o.id)}
          <button class="mi" onclick={() => update(m.path, { value: o.id })}>{o.glyph ?? "○"} {o.name}</button>
        {/each}
      {:else if p?.type === "status"}
        {#each ["todo", "doing", "done"] as g (g)}
          <button class="mi" onclick={() => update(m.path, { value: g })}>{g}</button>
        {/each}
      {:else if p?.type === "checkbox"}
        <button class="mi" onclick={() => update(m.path, { value: true })}>checked</button>
        <button class="mi" onclick={() => update(m.path, { value: false })}>unchecked</button>
      {:else if p && ["date", "created_time", "last_edited_time"].includes(p.type)}
        <input type="date" bind:value={typed} onchange={() => typed && update(m.path, { value: typed })} />
        <div class="ml">Relative</div>
        {#each RELATIVE_DATES as r (r)}
          <button class="mi" onclick={() => update(m.path, { value: { relative: r } })}>{r.replaceAll("_", " ")}</button>
        {/each}
      {:else}
        <input
          bind:value={typed}
          type={p?.type === "number" ? "number" : "text"}
          placeholder="value, then ⏎"
          onkeydown={(e) => { if (e.key === "Enter") update(m.path, { value: p?.type === "number" ? Number(typed) : typed }); if (e.key === "Escape") menu = null; }}
        />
      {/if}
    {/if}
  </div>
{/if}

<style>
  .qs {
    font: 13px/26px var(--mono);
    color: var(--ink2);
  }
  .line {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    column-gap: 7px;
  }
  .kw2 {
    color: var(--ink3);
  }
  .qs {
    outline: none;
    border-radius: 4px;
  }
  .qs:focus-visible {
    box-shadow: 0 0 0 1.5px var(--hair);
  }
  /* a run of words that must not break apart (see the header) */
  .unit {
    display: inline-flex;
    align-items: baseline;
    column-gap: 7px;
    white-space: nowrap;
  }
  .comma {
    margin-left: -5px;
  }
  .hint {
    color: var(--ink3);
    font-size: 12px;
  }
  .hint:hover {
    color: var(--ink);
  }
  .astext {
    width: 100%;
    height: 28px;
    border: 1px solid var(--ink3);
    border-radius: 6px;
    background: var(--bg);
    padding: 0 8px;
    font: 13px var(--mono);
    color: var(--ink);
    outline: none;
  }
  .hintline {
    font-size: 11.5px;
  }
  .err {
    color: var(--accs);
  }
  button {
    font: inherit;
  }
  .j:hover {
    color: var(--ink);
  }
  .u {
    color: var(--ink);
    text-decoration: underline;
    text-decoration-color: var(--ink3);
    text-underline-offset: 4px;
    text-decoration-thickness: 1px;
  }
  .u:hover {
    text-decoration-color: var(--acc);
  }
  .op {
    color: var(--ink2);
  }
  .op:hover {
    color: var(--ink);
  }
  .x {
    color: var(--ink3);
    opacity: 0;
    margin-left: -4px;
  }
  .line:hover .x {
    opacity: 1;
  }
  .x:hover {
    color: var(--accs);
  }
  .plus {
    color: var(--ink3);
    font-size: 12px;
  }
  .plus:hover {
    color: var(--ink);
  }
</style>
