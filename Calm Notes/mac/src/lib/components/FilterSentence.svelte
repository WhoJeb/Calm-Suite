<!--
  The view's filter and sorts as a row of chips you click (Meridian):

    [Status is not Done]  and  [Due before Thu 31 Dec]  and ( [Project is Calm Notes] or [Effort ≤ 2] )  [+ Filter]  [Sort: Due ↑]

  Each part of a chip opens a small menu: the property, the operator (bold),
  the value (bold). "and"/"or" between chips flip when clicked. "+ Filter"
  adds a condition ("+" inside a bracket adds one there); × removes one.
  Sorts: click to flip ↑/↓, × to remove, "+ Sort" to add.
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
  import { optionSwatch, shortDate } from "$lib/look";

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

  /** A date value reads "Thu 31 Dec"; anything else as it is. */
  const valueWords = (text: string) => (/^\d{4}-\d{2}-\d{2}$/.test(text) ? shortDate(text) : text);

  type Part = { kind: "loose"; t: Token } | { kind: "cond"; toks: Token[] };
  /** A unit split into its loose words (and/or, brackets) and the condition chip in it. */
  function parts(u: Token[]): Part[] {
    const out: Part[] = [];
    let cond: Token[] | null = null;
    for (const t of u) {
      if (t.kind === "property") {
        cond = [t];
        out.push({ kind: "cond", toks: cond });
      } else if (cond && (t.kind === "op" || t.kind === "value" || t.kind === "remove")) {
        cond.push(t);
        if (t.kind === "remove") cond = null;
      } else if (!(t.kind === "word" && t.text === "where")) {
        out.push({ kind: "loose", t });
      }
    }
    return out;
  }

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
    <button class="u v" onclick={(e) => open(e, "value", t.path)}>{valueWords(t.text)}</button>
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
    {#each units as u, i (i)}
      <span class="unit">
        {#each parts(u) as part, j (j)}
          {#if part.kind === "cond"}
            <span class="fc">{#each part.toks as t, k (k)}{@render tok(t)}{/each}</span>
          {:else}
            {@render tok(part.t)}
          {/if}
        {/each}
      </span>
    {/each}
    <span class="unit">
      <button class="chip mute" title="Add a condition" onclick={(e) => open(e, "add", [])}>+ Filter</button>
      {#if groupCount > 0}
        <button class="chip mute" title="Add a bracketed group" onclick={() => { const p = filterable[0]; if (p) setFilter(addCondition(config.filter, { or: [newCondition(p)] } as never)); }}>+ ( )</button>
      {/if}
    </span>
    {#each sorts as s, i (s.property + i)}
      <span class="fc">
        <span class="kw2 sk">Sort:</span>
        <button class="u v" title="Flip direction" onclick={() => setSorts(sorts.map((x, j) => (j === i ? { ...x, direction: x.direction === "asc" ? "desc" : "asc" } : x)))}>{nameOf(s.property)} {s.direction === "asc" ? "↑" : "↓"}</button>
        <button class="x" title="Remove this sort" onclick={() => setSorts(sorts.filter((_, j) => j !== i))}>×</button>
      </span>
    {/each}
    <button class="chip mute" onclick={(e) => open(e, "addsort", [])}>+ Sort</button>
    <button class="hint" onclick={startText} title="Type / to edit the filter as text">/</button>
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
          <button class="mi" onclick={() => update(m.path, { value: o.id })}><span class="sw" style:background={optionSwatch(o.colour) ?? "var(--ink3)"}></span>{o.name}</button>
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
    outline: none;
    min-width: 0;
  }
  .line {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
  }
  .unit {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    white-space: nowrap;
  }
  /* a condition (or a sort) as one outlined chip */
  .fc {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    height: 34px;
    padding: 0 4px 0 14px;
    border: 1px solid var(--hair);
    border-radius: 999px;
    font-size: 14px;
    white-space: nowrap;
  }
  .fc:hover {
    border-color: var(--ink3);
  }
  .u,
  .op {
    color: var(--ink);
    font-size: 14px;
    padding: 0;
  }
  .op,
  .v {
    font-weight: 700;
  }
  .u:hover,
  .op:hover {
    color: var(--accs);
  }
  .kw2 {
    font-size: 13px;
    color: var(--ink2);
  }
  .sk {
    font-size: 14px;
  }
  .j {
    padding: 0 2px;
  }
  .j:hover {
    color: var(--accs);
  }
  .x {
    width: 24px;
    height: 24px;
    border-radius: 999px;
    color: var(--ink3);
    font-size: 15px;
    line-height: 1;
  }
  .x:hover {
    color: var(--ink);
    background: var(--seg-on);
  }
  .plus {
    font-size: 13px;
    color: var(--ink2);
    padding: 0 4px;
  }
  .plus:hover {
    color: var(--accs);
  }
  .unit .chip,
  .line > .chip {
    height: 34px;
  }
  .hint {
    font-size: 13px;
    color: var(--ink3);
    width: 26px;
    height: 26px;
    border-radius: 8px;
    border: 1px solid transparent;
    opacity: 0;
  }
  .qs:hover .hint,
  .qs:focus-within .hint {
    opacity: 1;
  }
  .hint:hover {
    color: var(--ink);
    border-color: var(--hair);
  }
  .astext {
    flex: 1;
    height: 38px;
    border: 1px solid var(--acc);
    border-radius: 12px;
    padding: 0 14px;
    background: var(--surface);
    font-size: 14px;
    outline: none;
  }
  .hintline {
    margin-top: 6px;
  }
  .err {
    font-size: 13px;
    color: var(--over);
  }
</style>
