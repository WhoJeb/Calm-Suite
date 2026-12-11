<!--
  The small month in the sidebar. Shows the month being viewed; clicking a
  date jumps the big grid there. Keyboard: one Tab stop (roving tabindex),
  arrow keys move between the visible days, Enter/Space picks.
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import { addDays, formatLongDate, monthName, monthWeeks, parts, weekdayNames } from "$lib/dates";
  import { onWeekStartChange, weekStartsOn } from "$lib/settings";

  interface Props {
    year: number;
    month: number;
    today: string;
    onPick: (date: string) => void;
  }
  let { year, month, today, onPick }: Props = $props();

  // The week start is a setting: follow it while the app is open.
  let weekStart = $state(weekStartsOn());
  onMount(() => onWeekStartChange((v) => (weekStart = v)));
  let names = $derived(weekdayNames(weekStart, "narrow"));
  let weeks = $derived(monthWeeks(year, month, weekStart));
  let visible = $derived(new Set(weeks.flat()));
  let gridEl: HTMLDivElement | undefined = $state();

  let chosen = $state<string | null>(null);
  const inMonth = (d: string) => parts(d).year === year && parts(d).month === month;
  let active = $derived(chosen && visible.has(chosen) ? chosen : inMonth(today) ? today : weeks[0].find(inMonth)!);

  async function onKeydown(e: KeyboardEvent) {
    if (e.metaKey || e.ctrlKey || e.altKey) return;
    const step = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 }[e.key];
    if (step === undefined) return;
    e.preventDefault(); // keeps the page's ←/→ month shortcuts out of it
    const next = addDays(active, step);
    if (!visible.has(next)) return;
    chosen = next;
    await tick();
    gridEl?.querySelector<HTMLElement>(`[data-date="${next}"]`)?.focus();
  }
</script>

<section aria-label="Mini calendar">
  <h2>{monthName(month)} <span class="year">{year}</span></h2>
  <!-- svelte-ignore a11y_interactive_supports_focus -->
  <div class="grid" role="grid" aria-label="{monthName(month)} {year}" bind:this={gridEl} onkeydown={onKeydown}>
    <div class="row" role="row">
      {#each names as n}
        <span class="dow" role="columnheader">{n}</span>
      {/each}
    </div>
    {#each weeks as week (week[0])}
      <div class="row" role="row">
        {#each week as date (date)}
          <span role="gridcell" class="cell">
            <button
              class:out={!inMonth(date)}
              class:today={date === today}
              data-date={date}
              tabindex={date === active ? 0 : -1}
              onfocus={() => (chosen = date)}
              onclick={() => onPick(date)}
              aria-label="{formatLongDate(date)}{date === today ? ', today' : ''}"
            >{Number(date.slice(8))}</button>
          </span>
        {/each}
      </div>
    {/each}
  </div>
</section>

<style>
  h2 {
    font-size: var(--font-size-small);
    font-weight: var(--font-weight-medium);
    margin-bottom: var(--space-2);
  }
  .year {
    color: var(--color-ink-secondary);
  }
  .grid {
    display: grid;
    grid-template-columns: repeat(7, 1fr);
    gap: 2px 0;
    font-size: var(--font-size-caption);
    text-align: center;
  }
  .row,
  .cell {
    display: contents;
  }
  .dow {
    color: var(--color-ink-secondary);
  }
  button {
    font-family: var(--font-family-display);
    height: 24px;
    width: 24px;
    margin: 0 auto;
    border-radius: 50%;
    border: 1.5px solid transparent;
    font-size: var(--font-size-caption);
  }
  button.out {
    color: var(--color-ink-secondary);
    opacity: 0.6;
  }
  button.today {
    border-color: var(--color-accent);
    background: var(--color-today-fill);
    color: var(--color-today-ink);
  }
  button:hover {
    background: var(--color-ink);
    color: var(--color-background);
  }
</style>
