<!-- How one property value reads (views.ts `display` decides; this only draws it). -->
<script lang="ts">
  import type { Display } from "$lib/views";

  let { d, small = false }: { d: Display; small?: boolean } = $props();
</script>

{#if d.kind === "chips"}
  {#each d.chips as c (c.text)}
    <span class="chip {c.cls}" class:small>{#if c.glyph}<span class="gl">{c.glyph}</span>{/if}{c.text}</span>
  {/each}
{:else if d.kind === "check"}
  <span class="cb" class:on={d.checked}>{d.checked ? "✓" : ""}</span>
{:else if d.kind === "link"}
  <a href={d.href} target="_blank" rel="noreferrer" onclick={(e) => e.stopPropagation()}>{d.text}</a>
{:else}
  <span class:mono={d.mono} class:over={d.overdue}>{d.text}</span>
{/if}

<style>
  .small {
    height: 17px;
    font-size: 10.5px;
    padding: 0 5px;
  }
  .over {
    color: var(--accs);
  }
  .cb {
    display: inline-flex;
    width: 15px;
    height: 15px;
    border: 1.5px solid var(--ink2);
    border-radius: 4px;
    align-items: center;
    justify-content: center;
    font-size: 10px;
    line-height: 1;
    vertical-align: -2px;
  }
  .cb.on {
    background: var(--ink);
    border-color: var(--ink);
    color: var(--surface);
  }
  a {
    color: var(--ink);
    text-decoration-color: var(--ink3);
    text-underline-offset: 3px;
  }
</style>
