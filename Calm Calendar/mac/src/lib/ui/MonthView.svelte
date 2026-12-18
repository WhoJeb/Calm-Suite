<!--
  Month view. Week rows share the height of the window; each row shows as many
  event lines as fit (layout maths: $lib/monthLayout). All-day and long events
  are filled bars in their calendar's colour, timed events a dot and the title,
  and a day with more than fits says "+N more".

  Mouse:
    click a day            select it (the side panel lists it)
    double-click a day     new event that day
    click an event         select it (the side panel shows it)
    drag an event          move it to another day
  Keys on a focused event: Alt+← / Alt+→ move it a day.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import { addDays, daysBetween, formatLongDate, formatTime, monthWeeks, weekdayNames } from "$lib/dates";
  import { layoutWeek } from "$lib/monthLayout";
  import { dayShift, type TimeShift } from "$lib/timeGrid";
  import { occurrenceKey, type Calendar, type ISODate, type Occurrence } from "$lib/types";
  import { inkOn, isoWeek } from "./look";

  interface Props {
    year: number;
    month: number;
    today: ISODate;
    occurrences: Occurrence[];
    calendars: Calendar[];
    weekStartsOn: number;
    weekNumbers: boolean;
    selectedDate: ISODate;
    selectedKey: string | null;
    onPickDay: (date: ISODate) => void;
    onCreate: (date: ISODate, anchor: DOMRect) => void;
    onSelect: (occ: Occurrence) => void;
    onShift: (occ: Occurrence, shift: TimeShift) => void;
  }
  let {
    year, month, today, occurrences, calendars, weekStartsOn, weekNumbers, selectedDate, selectedKey,
    onPickDay, onCreate, onSelect, onShift,
  }: Props = $props();

  const LINE = 19;
  const GAP = 2;
  const DATE_ROW = 30;

  let weeks = $derived(monthWeeks(year, month, weekStartsOn));
  let heads = $derived(weekdayNames(weekStartsOn));
  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  const colour = (o: Occurrence) => calById.get(o.calendar_id)?.colour ?? "#7C8591";

  // How many lines fit in a row, from the measured height.
  let bodyHeight = $state(600);
  let body: HTMLDivElement | undefined = $state();
  onMount(() => {
    if (!body) return;
    const ro = new ResizeObserver(([e]) => (bodyHeight = e.contentRect.height));
    ro.observe(body);
    return () => ro.disconnect();
  });
  let rowHeight = $derived(bodyHeight / weeks.length);
  let maxLines = $derived(Math.max(1, Math.floor((rowHeight - DATE_ROW - 6) / (LINE + GAP))));

  // ---- dragging an event to another day ----
  let drag = $state<{ occ: Occurrence; key: string; from: ISODate; over: ISODate; x0: number; y0: number; active: boolean; id: number } | null>(null);
  let swallowClick = false;

  /** What is drawn: while dragging, the event at its new day. */
  let shown = $derived.by(() => {
    if (!drag?.active || drag.over === drag.from) return occurrences;
    const days = daysBetween(drag.from, drag.over);
    const d = drag;
    return occurrences.map((o) => (occurrenceKey(o) === d.key ? { ...o, start: addDays(o.start.slice(0, 10), days) + o.start.slice(10), end: addDays(o.end.slice(0, 10), days) + o.end.slice(10) } : o));
  });
  let layouts = $derived(weeks.map((w) => layoutWeek(w, shown, { month, today, maxLines })));

  function dayAt(x: number, y: number): ISODate | null {
    const el = document.elementFromPoint(x, y)?.closest<HTMLElement>("[data-date]");
    return el?.dataset.date ?? null;
  }

  function startDrag(e: PointerEvent, occ: Occurrence, date: ISODate) {
    if (e.button !== 0 || e.metaKey || e.ctrlKey) return;
    drag = { occ, key: occurrenceKey(occ), from: date, over: date, x0: e.clientX, y0: e.clientY, active: false, id: e.pointerId };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", stop);
  }
  function onMove(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.id) return;
    if (!drag.active && Math.hypot(e.clientX - drag.x0, e.clientY - drag.y0) < 5) return;
    drag.active = true;
    const d = dayAt(e.clientX, e.clientY);
    if (d) drag.over = d;
  }
  function onUp(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.id) return;
    const d = drag;
    stop();
    if (d.active) {
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
      const days = daysBetween(d.from, d.over);
      if (days) onShift(d.occ, dayShift(days));
    }
  }
  function stop() {
    drag = null;
    window.removeEventListener("pointermove", onMove);
    window.removeEventListener("pointerup", onUp);
    window.removeEventListener("pointercancel", stop);
  }
  onMount(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape" && drag) {
        e.preventDefault();
        e.stopPropagation();
        stop();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => {
      window.removeEventListener("keydown", onKey, true);
      stop();
    };
  });

  function onEventKey(e: KeyboardEvent, occ: Occurrence) {
    if (!e.altKey || e.metaKey || e.ctrlKey) return;
    if (e.key === "ArrowLeft" || e.key === "ArrowRight") {
      e.preventDefault();
      onShift(occ, dayShift(e.key === "ArrowLeft" ? -1 : 1));
    }
  }
  function pick(occ: Occurrence) {
    if (!swallowClick) onSelect(occ);
  }

  const inMonth = (d: ISODate) => Number(d.slice(5, 7)) === month;
</script>

<div class="month" class:numbers={weekNumbers} class:dragging={drag?.active}>
  <div class="heads" aria-hidden="true">
    {#if weekNumbers}<span></span>{/if}
    {#each heads as h (h)}<span>{h}</span>{/each}
  </div>

  <div class="body" bind:this={body} style:--rows={weeks.length}>
    {#each weeks as week, wi (week[0])}
      {@const L = layouts[wi]}
      <div class="week" role="row" style:grid-template-rows="{DATE_ROW}px repeat({maxLines}, {LINE}px)">
        {#if weekNumbers}
          {@const wn = isoWeek(week[weekStartsOn === 0 ? 1 : 0])}
          <span class="wn" title="Week {wn}">{wn}</span>
        {/if}
        {#each week as date, col (date)}
          <button
            class="day"
            class:out={!inMonth(date)}
            class:selected={date === selectedDate}
            class:drop={drag?.active && drag.over === date}
            data-date={date}
            style:grid-column={col + (weekNumbers ? 2 : 1)}
            onclick={() => onPickDay(date)}
            ondblclick={(e) => onCreate(date, (e.currentTarget as HTMLElement).getBoundingClientRect())}
            aria-label="{formatLongDate(date)}{date === today ? ', today' : ''}"
            aria-pressed={date === selectedDate}
          >
            <span class="num" class:today={date === today}>{Number(date.slice(8))}</span>
          </button>
        {/each}

        {#each L.banners as b (occurrenceKey(b.occ))}
          {@const c = colour(b.occ)}
          <button
            class="pill bar"
            class:cont-before={b.continuesBefore}
            class:cont-after={b.continuesAfter}
            class:selected={selectedKey === occurrenceKey(b.occ)}
            class:moving={drag?.active && drag.key === occurrenceKey(b.occ)}
            style:grid-row={b.lane + 2}
            style:grid-column="{b.startCol + (weekNumbers ? 2 : 1)} / {b.endCol + (weekNumbers ? 2 : 1)}"
            style:background={c}
            style:color={inkOn(c)}
            onpointerdown={(e) => startDrag(e, b.occ, week[b.startCol])}
            onclick={() => pick(b.occ)}
            onkeydown={(e) => onEventKey(e, b.occ)}
            title={b.occ.title}
          >{#if b.showTime}<span class="t">{formatTime(b.occ.start)}</span>{/if}{b.occ.title}</button>
        {/each}

        {#each L.days as cell, col (cell.date)}
          {#each cell.timed as seg, i (occurrenceKey(seg.occ))}
            <button
              class="pill line"
              class:selected={selectedKey === occurrenceKey(seg.occ)}
              class:moving={drag?.active && drag.key === occurrenceKey(seg.occ)}
              style:grid-row={L.lanes + i + 2}
              style:grid-column={col + (weekNumbers ? 2 : 1)}
              style:--c={colour(seg.occ)}
              onpointerdown={(e) => startDrag(e, seg.occ, cell.date)}
              onclick={() => pick(seg.occ)}
              onkeydown={(e) => onEventKey(e, seg.occ)}
              title="{formatTime(seg.start)} {seg.occ.title}"
            ><span class="dot"></span>{seg.occ.title}</button>
          {/each}
          {#if cell.more}
            <button class="more" style:grid-row={L.lanes + cell.timed.length + 2} style:grid-column={col + (weekNumbers ? 2 : 1)}
              onclick={() => onPickDay(cell.date)}>+{cell.more} more</button>
          {/if}
        {/each}
      </div>
    {/each}
  </div>
</div>

<style>
  .month {
    --wn: 0px;
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    padding: 0 12px 8px;
    position: relative;
    isolation: isolate;
  }
  .month.numbers {
    --wn: 40px;
  }
  .month.dragging,
  .month.dragging * {
    cursor: grabbing !important;
  }
  .heads {
    display: grid;
    grid-template-columns: var(--wn) repeat(7, minmax(0, 1fr));
    height: 34px;
    align-items: center;
    text-align: center;
    font-size: 13px;
    font-weight: 500;
    color: var(--color-ink-secondary);
    flex: none;
  }
  .body {
    flex: 1;
    min-height: 0;
    display: grid;
    grid-template-rows: repeat(var(--rows), minmax(0, 1fr));
  }
  .week {
    display: grid;
    grid-template-columns: var(--wn) repeat(7, minmax(0, 1fr));
    row-gap: 2px;
    border-top: 1px solid var(--color-grid-line);
    overflow: hidden;
    align-content: start;
    min-height: 0;
  }
  .month:not(.numbers) .week {
    grid-template-columns: repeat(7, minmax(0, 1fr));
  }
  .month:not(.numbers) .heads {
    grid-template-columns: repeat(7, minmax(0, 1fr));
  }
  .wn {
    grid-column: 1;
    grid-row: 1 / -1;
    font-size: 12px;
    color: var(--color-ink-secondary);
    text-align: center;
    padding-top: 9px;
  }
  .day {
    grid-row: 1 / -1;
    margin: 2px 2px 0;
    border-radius: 10px;
    padding-top: 3px;
    display: flex;
    justify-content: center;
    align-items: flex-start;
    min-height: 0;
  }
  .day:hover {
    background: color-mix(in srgb, var(--color-surface) 55%, transparent);
  }
  .day.selected {
    background: var(--color-surface);
  }
  .day.drop {
    box-shadow: inset 0 0 0 2px var(--color-accent);
  }
  .num {
    width: 28px;
    height: 28px;
    border-radius: 50%;
    display: grid;
    place-items: center;
    font-size: 15px;
    font-weight: 500;
  }
  .day.out .num {
    color: var(--color-ink-secondary);
    opacity: 0.6;
  }
  .num.today {
    background: var(--color-accent);
    color: var(--ink-on-accent);
    font-weight: 700;
    opacity: 1 !important;
  }
  .pill {
    z-index: 1;
    margin: 0 5px;
    border-radius: 6px;
    padding: 0 7px;
    font-size: 12px;
    line-height: 19px;
    height: 19px;
    text-align: left;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
  }
  .pill.bar {
    font-weight: 600;
  }
  .pill.bar.cont-before {
    margin-left: 0;
    border-top-left-radius: 0;
    border-bottom-left-radius: 0;
  }
  .pill.bar.cont-after {
    margin-right: 0;
    border-top-right-radius: 0;
    border-bottom-right-radius: 0;
  }
  .pill .t {
    font-weight: 500;
    margin-right: 5px;
    opacity: 0.8;
  }
  .pill.line {
    font-weight: 500;
    color: var(--color-ink);
    padding-left: 5px;
  }
  .pill.line:hover {
    background: var(--color-surface);
  }
  .pill.line .dot {
    width: 7px;
    height: 7px;
    margin-right: 6px;
    vertical-align: 1px;
  }
  .pill.selected {
    box-shadow: 0 0 0 2px var(--color-accent);
  }
  .pill.moving {
    opacity: 0.75;
  }
  .more {
    z-index: 1;
    font-size: 11px;
    line-height: 19px;
    color: var(--color-ink-secondary);
    text-align: left;
    padding-left: 10px;
  }
  .more:hover {
    color: var(--color-ink);
  }
</style>
