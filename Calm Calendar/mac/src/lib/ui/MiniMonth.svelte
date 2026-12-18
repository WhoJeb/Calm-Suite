<!-- A small month for jumping to a date. Shows the month of `selected` until you page it. -->
<script lang="ts">
  import { untrack } from "svelte";
  import { formatLongDate, monthName, monthWeeks, parts, shiftMonth, weekdayNames } from "$lib/dates";
  import type { ISODate } from "$lib/types";
  import Icon from "./Icon.svelte";

  interface Props {
    selected: ISODate;
    today: ISODate;
    weekStartsOn: number;
    onPick: (date: ISODate) => void;
  }
  let { selected, today, weekStartsOn, onPick }: Props = $props();

  let shown = $state(untrack(() => parts(selected)));
  $effect(() => {
    shown = parts(selected);
  });
  let weeks = $derived(monthWeeks(shown.year, shown.month, weekStartsOn));
  let heads = $derived(weekdayNames(weekStartsOn, "narrow"));

  function page(n: number) {
    const m = shiftMonth(shown.year, shown.month, n);
    shown = { ...shown, ...m };
  }
</script>

<div class="mini">
  <div class="top">
    <span class="name">{monthName(shown.month)} {shown.year}</span>
    <span class="arrows">
      <button class="icon-btn small" onclick={() => page(-1)} aria-label="Previous month"><Icon name="chevronLeft" size={16} /></button>
      <button class="icon-btn small" onclick={() => page(1)} aria-label="Next month"><Icon name="chevronRight" size={16} /></button>
    </span>
  </div>
  <div class="grid">
    {#each heads as h, i (i)}<span class="h">{h}</span>{/each}
    {#each weeks as w (w[0])}
      {#each w as d (d)}
        <button
          class="d"
          class:out={parts(d).month !== shown.month}
          class:today={d === today}
          class:sel={d === selected}
          onclick={() => onPick(d)}
          aria-label={formatLongDate(d)}
          aria-current={d === today ? "date" : undefined}
        ><span>{parts(d).day}</span></button>
      {/each}
    {/each}
  </div>
</div>

<style>
  .top {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 6px;
  }
  .arrows {
    display: flex;
    gap: 2px;
  }
  .name {
    font-size: 15px;
    font-weight: 700;
  }
  .grid {
    display: grid;
    grid-template-columns: repeat(7, minmax(0, 1fr));
    row-gap: 1px;
    text-align: center;
    font-size: 12px;
  }
  .h {
    height: 24px;
    line-height: 24px;
    color: var(--color-ink-secondary);
    font-weight: 600;
  }
  .d {
    height: 30px;
    display: grid;
    place-items: center;
  }
  .d span {
    width: 26px;
    height: 26px;
    border-radius: 50%;
    display: grid;
    place-items: center;
    font-weight: 500;
  }
  .d:hover span {
    background: var(--color-surface);
  }
  .d.out {
    color: var(--color-ink-secondary);
    opacity: 0.55;
  }
  .d.sel span {
    background: var(--color-segment-active);
    color: var(--color-accent-strong);
    font-weight: 700;
  }
  .d.today span {
    background: var(--color-accent);
    color: var(--ink-on-accent);
    font-weight: 700;
  }
</style>
