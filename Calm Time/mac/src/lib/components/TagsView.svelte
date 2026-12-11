<!--
  Tags: rename in place (Enter or leaving the field saves), a colour hint,
  delete, and add. Tags are only ever created here or in the editor — never
  from a "#name" typed in quick entry.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { errorText } from "$lib/errorText";

  let name = $state("");
  let error = $state("");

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
</script>

<div class="tags panel">
  <h1>Tags</h1>
  <ul>
    {#each app.tags as t (t.id)}
      <li>
        <span class="hash secondary">#</span>
        <input type="text" value={t.name} aria-label="Tag name"
          onchange={(e) => { const v = e.currentTarget.value.trim().replace(/^#/, ""); if (v && v !== t.name) run(() => api.updateTag(t.id, { name: v })); }}
          onkeydown={(e) => e.key === "Enter" && e.currentTarget.blur()} />
        <input type="color" value={t.colour ?? "#5E584D"} title="Colour hint" onchange={(e) => run(() => api.updateTag(t.id, { colour: e.currentTarget.value }))} />
        <span class="caption">{counts.get(t.id) ?? 0} recent</span>
        <button class="action quiet" onclick={() => confirm(`Delete #${t.name}? Entries keep their time.`) && run(() => api.deleteTag(t.id))}>Delete</button>
      </li>
    {:else}
      <li class="caption">No tags yet.</li>
    {/each}
  </ul>
  <form onsubmit={(e) => { e.preventDefault(); if (name.trim()) run(() => api.createTag({ name })).then(() => (name = "")); }}>
    <input type="text" bind:value={name} placeholder="New tag, then Enter" />
  </form>
  {#if error}<p class="small" role="alert">{error}</p>{/if}
</div>

<style>
  .tags {
    max-width: 560px;
    margin: var(--space-4);
    padding: var(--space-5) var(--space-6);
  }
  h1 {
    font-size: var(--font-size-title);
    border-bottom: var(--size-hairline) solid var(--color-ink);
    padding-bottom: var(--space-1);
  }
  ul {
    list-style: none;
    padding: 0;
    margin: 0 0 var(--space-4);
  }
  li {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    padding: 3px 0;
  }
  li input[type="text"] {
    flex: 1;
    border-bottom-color: transparent;
  }
  .hash {
    width: 0.8em;
  }
</style>
