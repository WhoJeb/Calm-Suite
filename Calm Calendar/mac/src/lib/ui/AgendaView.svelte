<!--
  Agenda: what's coming, as a list grouped by day (days with nothing are
  skipped). Each row: a bar in the calendar's colour, the title, the time and
  place. The list grows as you scroll (onLoadMore); today gets a now line
  between what has started and what is still to come.
-->
<script lang="ts">
  import { addDays, formatTime, pad } from "$lib/dates";
  import { daySegments, type DaySegment } from "$lib/daySpans";
  import { occurrenceKey, type Calendar, type ISODate, type Occurrence } from "$lib/types";
  import { relativeDay, shortDate } from "./look";

  interface Props {
    from: ISODate;
    days: number;
    occurrences: Occurrence[];
    calendars: Calendar[];
    today: ISODate;
    now: number;
    selectedKey: string | null;
    onSelect: (occ: Occurrence) => void;
    onLoadMore: () => void;
    exhausted?: boolean;
    scrollKey?: number;
  }
  let { from, days, occurrences, calendars, today, now, selectedKey, onSelect, onLoadMore, exhausted = false, scrollKey = 0 }: Props = $props();

  let scroller: HTMLDivElement | undefined = $state();
  let sentinel: HTMLDivElement | undefined = $state();

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  let dayList = $derived(Array.from({ length: days }, (_, i) => addDays(from, i)));
  let groups = $derived(
    daySegments(occurrences, dayList)
      .map((segs, i) => ({ date: dayList[i], segs }))
      .filter((g) => g.segs.length > 0),
  );
  let last = $derived(addDays(from, days - 1));

  function nowIndex(segs: DaySegment[]): number {
    const minutes = (s: string) => Number(s.slice(11, 13)) * 60 + Number(s.slice(14, 16));
    const i = segs.findIndex((s) => !s.allDay && !s.continuesBefore && minutes(s.start) > now);
    return i === -1 ? segs.length : i;
  }

  function timeText(seg: DaySegment): string {
    if (seg.allDay || (seg.continuesBefore && seg.continuesAfter)) return "All day";
    if (seg.continuesBefore) return `Until ${formatTime(seg.occ.end)}`;
    if (seg.continuesAfter) return `From ${formatTime(seg.occ.start)}`;
    return `${formatTime(seg.occ.start)} – ${formatTime(seg.occ.end)}`;
  }

  $effect(() => {
    void from;
    void scrollKey;
    if (scroller) scroller.scrollTop = 0;
  });

  $effect(() => {
    if (!sentinel || !scroller || exhausted) return;
    const io = new IntersectionObserver((entries) => entries.some((e) => e.isIntersecting) && onLoadMore(), {
      root: scroller,
      rootMargin: "0px 0px 400px 0px",
    });
    io.observe(sentinel);
    return () => io.disconnect();
  });
</script>

{#snippet row(seg: DaySegment)}
  {@const cal = calById.get(seg.occ.calendar_id)}
  <li>
    <button class="item" class:selected={selectedKey === occurrenceKey(seg.occ)} onclick={() => onSelect(seg.occ)}>
      <span class="bar" style:background={cal?.colour ?? "#7C8591"}></span>
      <span class="what">
        <span class="title">{seg.occ.title}</span>
        <span class="meta">{timeText(seg)}{#if seg.occ.location}{" · "}{seg.occ.location}{/if}</span>
      </span>
      <span class="cal">{cal?.name ?? ""}</span>
    </button>
  </li>
{/snippet}

<div class="agenda" bind:this={scroller}>
  {#each groups as g (g.date)}
    <section aria-label={shortDate(g.date, true)}>
      <h2 class="eyebrow" class:today={g.date === today}>
        {#if g.date === today || g.date === addDays(today, 1)}{relativeDay(g.date, today)}{" · "}{/if}{shortDate(g.date, g.date.slice(0, 4) !== today.slice(0, 4))}
      </h2>
      <ul>
        {#if g.date === today}
          {@const at = nowIndex(g.segs)}
          {#each g.segs.slice(0, at) as seg (occurrenceKey(seg.occ))}{@render row(seg)}{/each}
          <li class="now" aria-label="Now, {pad(Math.floor(now / 60))}:{pad(now % 60)}"><span class="knob"></span></li>
          {#each g.segs.slice(at) as seg (occurrenceKey(seg.occ))}{@render row(seg)}{/each}
        {:else}
          {#each g.segs as seg (occurrenceKey(seg.occ))}{@render row(seg)}{/each}
        {/if}
      </ul>
    </section>
  {:else}
    <p class="empty">Nothing planned from {shortDate(from)} to {shortDate(last, true)}.</p>
  {/each}
  <div class="end-note" bind:this={sentinel}>
    {#if exhausted}That's everything up to {shortDate(last, true)}.{:else}Loading later days…{/if}
  </div>
</div>

<style>
  .agenda {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
    padding: 4px 48px 24px 58px;
  }
  section {
    max-width: 760px;
  }
  h2 {
    padding: 18px 0 4px;
  }
  h2.today {
    color: var(--color-accent-strong);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  .item {
    width: 100%;
    display: flex;
    align-items: center;
    gap: 14px;
    min-height: 58px;
    padding: 8px 12px;
    margin: 0 -12px;
    border-radius: 12px;
    text-align: left;
    box-sizing: content-box;
  }
  .item:hover {
    background: color-mix(in srgb, var(--color-surface) 60%, transparent);
  }
  .item.selected {
    background: var(--color-surface);
  }
  .bar {
    width: 4px;
    align-self: stretch;
    border-radius: 2px;
    flex: none;
  }
  .what {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .title {
    font-size: 15px;
    font-weight: 600;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .meta,
  .cal {
    font-size: 13px;
    color: var(--color-ink-secondary);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .cal {
    flex: none;
    max-width: 30%;
  }
  .now {
    position: relative;
    height: 2px;
    margin: 4px 0;
    background: var(--color-now);
  }
  .knob {
    position: absolute;
    left: -6px;
    top: -5px;
    width: 12px;
    height: 12px;
    border-radius: 50%;
    background: var(--color-now);
  }
  .empty,
  .end-note {
    color: var(--color-ink-secondary);
    font-size: 13px;
    padding: 24px 0;
  }
</style>
