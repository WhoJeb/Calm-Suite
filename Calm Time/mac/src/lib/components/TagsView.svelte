<!--
  Tags: rename in place (Enter or leaving the field saves), a colour hint
  (a Meridian swatch), delete, and add. Tags are only ever created here or in
  the editor — never from a "#name" typed in quick entry.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { errorText } from "$lib/errorText";
  import { swatchFor } from "$lib/look";
  import Header from "./Header.svelte";
  import Icon from "./Icon.svelte";
  import SwatchPicker from "./SwatchPicker.svelte";

  let name = $state("");
  let error = $state("");
  let colourFor = $state<string | null>(null);

  async function run(f: () => Promise<unknown>) {
    error = "";
    try {
      await f();
      await app.loadCatalogue();
    } catch (e) {
      error = errorText(e);
    }
  }
  const counts = $derived.by(() => {
    const m = new Map<string, number>();
    for (const e of app.entries) for (const t of e.tag_ids) m.set(t, (m.get(t) ?? 0) + 1);
    return m;
  });
  function add() {
    if (name.trim()) run(() => api.createTag({ name: name.trim().replace(/^#/, "") })).then(() => (name = ""));
  }
</script>

<svelte:window onclick={() => (colourFor = null)} />

<Header eyebrow="{app.tags.length} {app.tags.length === 1 ? 'tag' : 'tags'}" title="Tags">
  <form class="mid" onsubmit={(e) => { e.preventDefault(); add(); }}>
    <input type="text" bind:value={name} placeholder="New tag" aria-label="New tag" spellcheck="false" />
    <button class="btn primary" type="submit" disabled={!name.trim()}><Icon name="plus" size={17} stroke={2.2} />Add</button>
  </form>
</Header>

<div class="body">
  <div class="inner">
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <div class="card list">
      {#each app.tags as t (t.id)}
        <div class="row">
          <span class="cpick">
            <button class="sw big" style:--c={t.colour ? swatchFor(t.colour) : "transparent"} class:unset={!t.colour} title="Colour hint" aria-label="Colour hint"
              onclick={(e) => { e.stopPropagation(); colourFor = colourFor === t.id ? null : t.id; }}></button>
            {#if colourFor === t.id}
              <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
              <div class="pop swpop" onclick={(e) => e.stopPropagation()}>
                <SwatchPicker value={t.colour} label="Colour hint" onPick={(hex) => { colourFor = null; run(() => api.updateTag(t.id, { colour: hex })); }} />
              </div>
            {/if}
          </span>
          <span class="hash">#</span>
          <input type="text" value={t.name} aria-label="Tag name" spellcheck="false"
            onchange={(e) => { const v = e.currentTarget.value.trim().replace(/^#/, ""); if (v && v !== t.name) run(() => api.updateTag(t.id, { name: v })); }}
            onkeydown={(e) => e.key === "Enter" && e.currentTarget.blur()} />
          <span class="muted small count num">{counts.get(t.id) ?? 0} recent</span>
          <button class="icon-btn small" title="Delete #{t.name}" aria-label="Delete #{t.name}"
            onclick={() => confirm(`Delete #${t.name}? Entries keep their time.`) && run(() => api.deleteTag(t.id))}><Icon name="trash" size={17} /></button>
        </div>
      {:else}
        <p class="muted none">No tags yet. Add one above — then type #name in quick entry.</p>
      {/each}
    </div>
  </div>
</div>

<style>
  .mid {
    flex: 1;
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    max-width: 420px;
    margin-left: auto;
  }
  .mid input {
    height: 40px;
    border-radius: 12px;
    font-size: 15px;
    background: var(--color-surface);
  }
  .mid .btn {
    height: 40px;
  }
  .body {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
  }
  .inner {
    max-width: 760px;
    padding: 22px 28px 40px;
  }
  .list {
    padding: 6px 18px;
  }
  .row {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 8px 0;
    border-bottom: 1px solid var(--color-grid-line);
  }
  .row:last-child {
    border-bottom: none;
  }
  .cpick {
    position: relative;
    display: flex;
    align-items: center;
    width: 22px;
    justify-content: center;
  }
  .sw.big {
    flex: none;
    width: 16px;
    height: 16px;
    border-radius: 5px;
  }
  .sw.unset {
    border: 1.5px dashed var(--color-ink-secondary);
  }
  .swpop {
    top: 26px;
    left: -8px;
    width: 196px;
    padding: 12px;
  }
  .hash {
    color: var(--color-ink-secondary);
    font-weight: 600;
  }
  .row input {
    flex: 1;
    border-color: transparent;
    background: none;
    font-size: 15px;
    font-weight: 600;
    padding-left: 4px;
  }
  .row input:hover {
    border-color: var(--color-hairline);
  }
  .count {
    white-space: nowrap;
  }
  .none {
    padding: 14px 0;
  }
  .error {
    margin-bottom: 10px;
  }
</style>
