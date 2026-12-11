<!--
  Agenda: upcoming days as a list, grouped under day headings. Days without
  events are skipped. Which day an occurrence touches (and how it is clipped)
  comes from $lib/daySpans, like every other view.

  The page loads [from, from + days) and passes the occurrences in; when the
  end of the list scrolls into view this asks for more (onLoadMore), so the
  list keeps growing as you scroll.

  Today's heading gets the accent date ring, and a current-time marker (accent)
  sits between the events that have started and those still to come.
-->
<script lang="ts">
  import { addDays, formatDayHeading, formatLongDate, formatTime, parts } from "$lib/dates";
  import { daySegments, type DaySegment } from "$lib/daySpans";
  import { occurrenceKey, type Calendar, type ISODate, type Occurrence } from "$lib/types";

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
    /** No more ranges will be loaded. */
    exhausted?: boolean;
    /** Changing this scrolls back to the top. */
    scrollKey?: number;
  }
  let { from, days, occurrences, calendars, today, now, selectedKey, onSelect, onLoadMore, exhausted = false, scrollKey = 0 }: Props = $props();

  let scroller: HTMLDivElement | undefined = $state();
  let sentinel: HTMLDivElement | undefined = $state();

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  const glyph = (o: Occurrence) => calById.get(o.calendar_id)?.glyph ?? "●";

  let dayList = $derived(Array.from({ length: days }, (_, i) => addDays(from, i)));
  let groups = $derived(
    daySegments(occurrences, dayList)
      .map((segs, i) => ({ date: dayList[i], segs }))
      .filter((g) => g.segs.length > 0),
  );
  let last = $derived(addDays(from, days - 1));
  const thisYear = $derived(parts(today).year);

  /** Index in today's list where the now marker goes (after events that have started). */
  function nowIndex(segs: DaySegment[]): number {
    const minutes = (s: string) => Number(s.slice(11, 13)) * 60 + Number(s.slice(14, 16));
    const i = segs.findIndex((s) => !s.allDay && !s.continuesBefore && minutes(s.start) > now);
    return i === -1 ? segs.length : i;
  }

  function timeText(seg: DaySegment): string {
    if (seg.allDay || (seg.continuesBefore && seg.continuesAfter)) return "All day";
    if (seg.continuesBefore) return `← ${formatTime(seg.occ.end)}`;
    if (seg.continuesAfter) return `${formatTime(seg.occ.start)} →`;
    return formatTime(seg.occ.start);
  }
  function endText(seg: DaySegment): string {
    if (seg.allDay || seg.continuesBefore || seg.continuesAfter) return "";
    return formatTime(seg.occ.end);
  }

  // Back to the top when the start date changes (or the page asks).
  $effect(() => {
    void from;
    void scrollKey;
    if (scroller) scroller.scrollTop = 0;
  });

  // Ask for more when the end of the list comes near.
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
  <li>
    <button class="item" class:selected={selectedKey === occurrenceKey(seg.occ)} onclick={() => onSelect(seg.occ)}
      title={seg.occ.title}>
      <span class="time">{timeText(seg)}{#if endText(seg)}<span class="end">&nbsp;– {endText(seg)}</span>{/if}</span>
      <span class="glyph" aria-hidden="true" style:--c={calById.get(seg.occ.calendar_id)?.colour}>{glyph(seg.occ)}</span>
      <span class="title">{seg.occ.title}</span>
      {#if seg.occ.location}<span class="loc">{seg.occ.location}</span>{/if}
    </button>
  </li>
{/snippet}

<div class="agenda" bind:this={scroller}>
  {#each groups as g (g.date)}
    <section aria-label={formatLongDate(g.date)}>
      <h2 class="day" class:is-today={g.date === today}>
        <span class="num">{Number(g.date.slice(8))}</span>
        <span class="name">{formatDayHeading(g.date, parts(g.date).year !== thisYear)}</span>
        {#if g.date === today}<span class="tag">Today</span>{/if}
      </h2>
      <ul>
        {#if g.date === today}
          {@const at = nowIndex(g.segs)}
          {#each g.segs.slice(0, at) as seg (occurrenceKey(seg.occ))}{@render row(seg)}{/each}
          <li class="now" aria-label="Now, {formatTime(`2000-01-01T${String(Math.floor(now / 60)).padStart(2, '0')}:${String(now % 60).padStart(2, '0')}`)}"><span class="dot"></span></li>
          {#each g.segs.slice(at) as seg (occurrenceKey(seg.occ))}{@render row(seg)}{/each}
        {:else}
          {#each g.segs as seg (occurrenceKey(seg.occ))}{@render row(seg)}{/each}
        {/if}
      </ul>
    </section>
  {:else}
    <p class="empty">Nothing planned from {formatDayHeading(from)} to {formatDayHeading(last, true)}.</p>
  {/each}
  <div class="end-note" bind:this={sentinel}>
    {#if exhausted}Showing everything up to {formatDayHeading(last, true)}.{:else}Loading later days…{/if}
  </div>
</div>

<style>
  .agenda {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    padding: 0 var(--space-5) var(--space-5);
  }
  section {
    max-width: 760px;
  }
  /* Day band heading: a band of the sand's darker tone, ruled above. */
  .day {
    position: sticky;
    top: 0;
    z-index: 1;
    display: flex;
    align-items: center;
    gap: var(--space-3);
    margin-top: var(--space-4);
    padding: var(--space-1) var(--space-2);
    background: var(--color-band);
    border-top: var(--size-hairline) solid var(--color-hairline);
    font-size: var(--font-size-section);
  }
  .num {
    font-size: var(--font-size-date);
    width: 30px;
    height: 30px;
    display: grid;
    place-items: center;
    border-radius: 50%;
    border: 1.5px solid transparent;
  }
  /* Accent use: today's date ring. */
  .is-today .num {
    border-color: var(--color-accent);
    background: var(--color-today-fill);
    color: var(--color-today-ink);
  }
  .tag {
    font-family: var(--font-family-body);
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: var(--space-1) 0 0;
  }
  .item {
    display: grid;
    grid-template-columns: 9.5em 1.2em minmax(0, auto) 1fr;
    align-items: baseline;
    column-gap: var(--space-2);
    width: 100%;
    padding: 3px var(--space-2);
    text-align: left;
    font-size: var(--font-size-body);
    border-bottom: var(--size-hairline) solid transparent;
  }
  .item:hover .title {
    text-decoration: underline;
    text-decoration-thickness: 1px;
    text-underline-offset: 3px;
  }
  .time {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-small);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
  }
  .end {
    opacity: 0.8;
  }
  .glyph {
    text-align: center;
    font-size: 0.85em;
    color: color-mix(in srgb, var(--c, currentColor) var(--color-glyph-mix), currentColor);
  }
  .title {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .loc {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-small);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .selected,
  .selected .time,
  .selected .loc {
    background: var(--color-ink);
    color: var(--color-background);
  }
  /* The current-time marker: an accent line with a dot. */
  .now {
    position: relative;
    height: 0;
    margin: 3px 0 3px var(--space-2);
    border-top: 2px solid var(--color-accent);
  }
  .now .dot {
    position: absolute;
    left: -5px;
    top: -6px;
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: var(--color-accent);
  }
  .empty,
  .end-note {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-small);
    padding: var(--space-4) var(--space-2);
  }
</style>
