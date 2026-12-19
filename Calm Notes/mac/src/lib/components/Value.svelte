<!--
  How one property value reads (views.ts `display` decides; this only draws
  it, Meridian style): a status as a filled pill in its colour; select and
  tag values as plain words, with a small square in the option's colour when
  it has one; dates as "Sat 12 Dec" (overdue in rose); a checkbox as a peach
  box; numbers in tabular figures.
-->
<script lang="ts">
  import { dateRangeWords, optionSwatch } from "$lib/look";
  import type { Display } from "$lib/views";

  let { d, small = false }: { d: Display; small?: boolean } = $props();

  const STATUS = new Set(["c-doing", "c-done", "c-todo"]);
  const swatch = (cls: string) => (cls === "c-grey" || cls === "c-default" ? null : optionSwatch(cls.replace(/^c-/, "")));
</script>

{#if d.kind === "chips"}
  {#each d.chips as c, i (c.text + i)}
    {#if STATUS.has(c.cls)}
      <span class="pill {c.cls}" class:small>{c.text}</span>
    {:else}
      <span class="opt">{#if swatch(c.cls)}<i style:background={swatch(c.cls)}></i>{/if}{c.text}{i < d.chips.length - 1 ? "," : ""}</span>
    {/if}
  {/each}
{:else if d.kind === "check"}
  <span class="cb" class:on={d.checked}></span>
{:else if d.kind === "link"}
  <a href={d.href} target="_blank" rel="noreferrer" onclick={(e) => e.stopPropagation()}>{d.text}</a>
{:else}
  <span class:num={d.mono} class:over={d.overdue}>{d.mono && /^\d{4}-\d{2}-\d{2}/.test(d.text) ? dateRangeWords(d.text) : d.text}</span>
{/if}

<style>
  .opt {
    display: inline-flex;
    align-items: center;
    gap: 7px;
    white-space: nowrap;
  }
  .opt i {
    width: 9px;
    height: 9px;
    border-radius: 3px;
    flex: none;
  }
  .over {
    color: var(--over);
    font-weight: 600;
  }
  .cb {
    display: inline-block;
    width: 18px;
    height: 18px;
    border: 2px solid var(--ink3);
    border-radius: 5px;
    vertical-align: -4px;
  }
  .cb.on {
    background: var(--acc);
    border-color: var(--acc);
    box-shadow: inset 0 0 0 3px var(--surface);
  }
  a {
    color: var(--accs);
    text-decoration-color: color-mix(in srgb, var(--accs) 40%, transparent);
    text-underline-offset: 3px;
  }
</style>
