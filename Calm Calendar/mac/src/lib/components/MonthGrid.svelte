<!--
  The month grid. Placement maths lives in $lib/monthLayout.ts (which uses
  $lib/daySpans.ts for "which days does this event cover"); this file only
  draws it and handles keyboard movement.

  Each week is its own CSS grid with 7 columns:
    row 1        date numbers
    rows 2..n    banners: all-day and long timed events (ruled top and bottom)
    last row     timed events as "glyph  time  title" text lines
  A transparent button behind each day catches clicks on empty space
  ("click a day to create").

  Accessibility: role="grid" with rows and gridcells (the cells use
  display: contents so their children still sit in the week's CSS grid).
  Roving tabindex: only the active day (and its events) are in the Tab order.
  Arrow keys move between days (crossing into the next/previous month),
  Home/End go to the start/end of the week, Page Up/Down change month,
  Enter on a day creates an event. Arrow keys handled here are
  preventDefault-ed so the page's shortcut dispatcher ignores them.

  Drag an event line or banner onto another day to move it there (the time of
  day is kept); Esc while dragging cancels. The move goes out through onShift,
  like a drag in the Week/Day grid.

  Escape is NOT handled here (except during a drag): the page's single keyboard dispatcher calls
  `closePopover()` first and only closes the editor if that returned false.
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import { addDays, daysBetween, daysInMonth, formatLongDate, formatTime, isoDate, monthName, monthWeeks, parts, shiftMonth, weekdayNames } from "$lib/dates";
  import type { DaySegment } from "$lib/daySpans";
  import { layoutWeek } from "$lib/monthLayout";
  import { dayShift, type TimeShift } from "$lib/timeGrid";
  import { MONTH_LINE_HEIGHT, weekStartsOn as readWeekStart } from "$lib/settings";
  import { occurrenceKey, type Calendar, type Occurrence } from "$lib/types";

  interface Props {
    year: number;
    month: number;
    today: string;
    occurrences: Occurrence[];
    calendars: Calendar[];
    selectedKey: string | null;
    /** The day the page considers selected (used as the initial keyboard focus). */
    selectedDate?: string | null;
    onSelect: (occ: Occurrence) => void;
    onCreate: (date: string) => void;
    /** Keyboard moved to a date outside the visible grid: show its month. */
    onNavigate?: (date: string) => void;
    /** A day received keyboard focus. */
    onFocusDay?: (date: string) => void;
    /** An event was dragged to another day. */
    onShift?: (occ: Occurrence, shift: TimeShift) => void;
    /** First day of the week (0 = Sunday, 1 = Monday). */
    weekStartsOn?: number;
  }
  let {
    year, month, today, occurrences, calendars, selectedKey,
    selectedDate = null, onSelect, onCreate, onNavigate, onFocusDay, onShift, weekStartsOn = readWeekStart(),
  }: Props = $props();

  let names = $derived(weekdayNames(weekStartsOn));
  const DATE_ROW = 34; // px taken by the date number row

  let gridEl: HTMLDivElement | undefined = $state();
  let weeksHeight = $state(600);

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  let weeks = $derived(monthWeeks(year, month, weekStartsOn));
  let visible = $derived(new Set(weeks.flat()));
  // How many event lines fit in one week row at the current window size.
  let maxLines = $derived(Math.max(1, Math.floor((weeksHeight / weeks.length - DATE_ROW - 4) / MONTH_LINE_HEIGHT)));
  let layouts = $derived(weeks.map((w) => layoutWeek(w, occurrences, { month, today, maxLines })));

  // "+ N more" popover. Remembered together with the month it was opened in, so
  // changing month closes it (instead of reopening if that date is visible again).
  const ymKey = (y: number, m: number) => `${y}-${m}`;
  let more = $state<{ date: string; ym: string } | null>(null);
  let moreDate = $derived(more && more.ym === ymKey(year, month) ? more.date : null);
  // ...and forget it entirely once the month changes, so coming back doesn't reopen it.
  $effect(() => {
    if (more && more.ym !== ymKey(year, month)) more = null;
  });

  // Roving tabindex: the one day that is in the Tab order.
  let chosen = $state<string | null>(null);
  const inMonth = (d: string | null): d is string => !!d && parts(d).year === year && parts(d).month === month;
  let activeDate = $derived(
    chosen && visible.has(chosen)
      ? chosen
      : inMonth(selectedDate) ? selectedDate : inMonth(today) ? today : isoDate(year, month, 1),
  );
  let activeCol = $derived(weeks.find((w) => w.includes(activeDate))?.indexOf(activeDate) ?? -1);
  let activeWeek = $derived(weeks.find((w) => w.includes(activeDate))?.[0] ?? "");

  // Note: CSS `repeat(0, …)` is invalid, so lanes are written out one by one.
  const rowTemplate = (lanes: number) => [`${DATE_ROW}px`, ...Array(lanes).fill("var(--line)"), "1fr"].join(" ");
  const glyph = (o: Occurrence) => calById.get(o.calendar_id)?.glyph ?? "●";
  const tint = (o: Occurrence) => calById.get(o.calendar_id)?.colour ?? "transparent";
  const countLabel = (n: number) => (n === 0 ? "no events" : n === 1 ? "1 event" : `${n} events`);

  /** Closes the "+ N more" popover if open. Returns true if it was open. */
  export function closePopover(): boolean {
    if (!moreDate) return false;
    const date = moreDate;
    more = null;
    tick().then(() => gridEl?.querySelector<HTMLElement>(`[data-more="${date}"]`)?.focus());
    return true;
  }

  async function openMore(date: string) {
    more = { date, ym: ymKey(year, month) };
    await tick();
    gridEl?.querySelector<HTMLElement>(".popover li button")?.focus();
  }

  async function focusDay(date: string) {
    chosen = date;
    if (!visible.has(date)) onNavigate?.(date);
    await tick();
    gridEl?.querySelector<HTMLElement>(`[data-date="${date}"]`)?.focus();
  }

  function onGridKeydown(e: KeyboardEvent) {
    if (e.defaultPrevented || e.metaKey || e.ctrlKey || e.altKey) return;
    const target = e.target as HTMLElement;
    if (target.closest(".popover")) return;
    const from = activeDate;
    const col = activeCol < 0 ? 0 : activeCol;
    let to: string | null = null;
    switch (e.key) {
      case "ArrowLeft": to = addDays(from, -1); break;
      case "ArrowRight": to = addDays(from, 1); break;
      case "ArrowUp": to = addDays(from, -7); break;
      case "ArrowDown": to = addDays(from, 7); break;
      case "Home": to = addDays(from, -col); break;
      case "End": to = addDays(from, 6 - col); break;
      case "PageUp":
      case "PageDown": {
        const { year: y, month: m } = shiftMonth(parts(from).year, parts(from).month, e.key === "PageUp" ? -1 : 1);
        to = isoDate(y, m, Math.min(parts(from).day, daysInMonth(y, m)));
        if (!inMonth(to)) onNavigate?.(to);
        break;
      }
      default: return;
    }
    e.preventDefault();
    focusDay(to);
  }

  function onDayFocus(date: string) {
    chosen = date;
    onFocusDay?.(date);
  }

  // ---- dragging an event to another day ----
  let drag = $state<{ occ: Occurrence; from: string; over: string | null; x0: number; y0: number; id: number; active: boolean } | null>(null);
  let swallowClick = false;

  function dateAt(x: number, y: number): string | null {
    for (const el of document.elementsFromPoint(x, y)) {
      const d = (el as HTMLElement).dataset?.date;
      if (d) return d;
    }
    return null;
  }
  function startDrag(e: PointerEvent, occ: Occurrence) {
    if (!onShift || e.button !== 0 || e.metaKey || e.ctrlKey || e.altKey || e.shiftKey) return;
    const from = dateAt(e.clientX, e.clientY);
    if (!from) return;
    drag = { occ, from, over: from, x0: e.clientX, y0: e.clientY, id: e.pointerId, active: false };
    window.addEventListener("pointermove", onDragMove);
    window.addEventListener("pointerup", onDragEnd);
    window.addEventListener("pointercancel", cancelDrag);
  }
  function onDragMove(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.id) return;
    if (!drag.active) {
      if (Math.hypot(e.clientX - drag.x0, e.clientY - drag.y0) < 5) return;
      drag.active = true;
    }
    drag.over = dateAt(e.clientX, e.clientY);
  }
  function onDragEnd(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.id) return;
    const d = drag;
    cancelDrag();
    if (d.active && d.over && d.over !== d.from) onShift?.(d.occ, dayShift(daysBetween(d.from, d.over)));
  }
  function cancelDrag() {
    if (drag?.active) {
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
    }
    drag = null;
    window.removeEventListener("pointermove", onDragMove);
    window.removeEventListener("pointerup", onDragEnd);
    window.removeEventListener("pointercancel", cancelDrag);
  }
  const select = (occ: Occurrence) => !swallowClick && onSelect(occ);
  onMount(() => {
    // Esc cancels a drag; capture phase, before the page's dispatcher.
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape" && drag) {
        e.preventDefault();
        e.stopPropagation();
        cancelDrag();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => {
      window.removeEventListener("keydown", onKey, true);
      cancelDrag();
    };
  });
  let dropDate = $derived(drag?.active ? drag.over : null);
  let draggingKey = $derived(drag?.active ? occurrenceKey(drag.occ) : null);

  // Event buttons are tabbable only on the active day; others are reachable by
  // moving there with the arrow keys (or by mouse).
  const bannerTab = (weekStart: string, startCol: number, endCol: number) =>
    weekStart === activeWeek && startCol <= activeCol && activeCol < endCol ? 0 : -1;
  const dayTab = (date: string) => (date === activeDate ? 0 : -1);
</script>

{#snippet timeLabel(seg: DaySegment)}
  {#if seg.allDay || (seg.continuesBefore && seg.continuesAfter)}
    All day
  {:else if seg.continuesBefore}
    <span aria-hidden="true">←</span><span class="visually-hidden">until</span> {formatTime(seg.occ.end)}
  {:else}
    {formatTime(seg.occ.start)}{#if seg.continuesAfter}<span aria-hidden="true">&nbsp;→</span><span class="visually-hidden">, continues next day</span>{/if}
  {/if}
{/snippet}

<div class="month" class:dragging={!!drag?.active} style:--line="{MONTH_LINE_HEIGHT}px">
  <!-- svelte-ignore a11y_interactive_supports_focus -->
  <div
    class="grid"
    role="grid"
    aria-label="{monthName(month)} {year}"
    bind:this={gridEl}
    onkeydown={onGridKeydown}
  >
    <div class="dow" role="row">
      {#each names as n, i}
        <span role="columnheader" class:weekend={(i + weekStartsOn) % 7 === 0 || (i + weekStartsOn) % 7 === 6}>{n}</span>
      {/each}
    </div>

    <div class="weeks" role="rowgroup" bind:clientHeight={weeksHeight} style:grid-template-rows="repeat({weeks.length}, 1fr)">
      {#each layouts as wk (wk.days[0].date)}
        <div class="week" role="row" style:grid-template-rows={rowTemplate(wk.lanes)}>
          {#each wk.days as d, col (d.date)}
            <div class="cell" role="gridcell" aria-selected={d.date === activeDate}>
              <button
                class="hit"
                class:drop={dropDate === d.date}
                data-date={d.date}
                tabindex={dayTab(d.date)}
                style:grid-column={col + 1}
                onclick={() => onCreate(d.date)}
                onfocus={() => onDayFocus(d.date)}
                aria-label="{formatLongDate(d.date)}{d.isToday ? ', today' : ''}, {countLabel(d.all.length)}. New event"
              ></button>
              <span
                class="num"
                class:out={!d.inMonth}
                class:weekend={d.isWeekend}
                class:today={d.isToday}
                style:grid-column={col + 1}
                aria-hidden="true">{Number(d.date.slice(8))}</span
              >

              {#each wk.banners.filter((b) => b.startCol === col) as b (occurrenceKey(b.occ))}
                <button
                  class="banner"
                  class:selected={selectedKey === occurrenceKey(b.occ)}
                  class:moving={draggingKey === occurrenceKey(b.occ)}
                  class:cont-before={b.continuesBefore}
                  class:cont-after={b.continuesAfter}
                  tabindex={bannerTab(wk.days[0].date, b.startCol, b.endCol)}
                  style:grid-row={b.lane + 2}
                  style:grid-column="{b.startCol + 1} / {b.endCol + 1}"
                  style:--c={tint(b.occ)}
                  onclick={() => select(b.occ)}
                  onpointerdown={(e) => startDrag(e, b.occ)}
                >
                  <span class="glyph" aria-hidden="true" style:--c={calById.get(b.occ.calendar_id)?.colour}>{glyph(b.occ)}</span>
                  {#if b.continuesBefore}<span class="visually-hidden">continued:</span>{/if}
                  {#if b.showTime}<span class="time">{formatTime(b.occ.start)}</span>{/if}
                  <span class="title">{b.occ.title}</span>
                </button>
              {/each}

              <ul class="timed" style:grid-row={wk.lanes + 2} style:grid-column={col + 1}>
                {#each d.timed as seg (occurrenceKey(seg.occ))}
                  <li>
                    <button
                      class="line"
                      class:selected={selectedKey === occurrenceKey(seg.occ)}
                      class:moving={draggingKey === occurrenceKey(seg.occ)}
                      tabindex={dayTab(d.date)}
                      onclick={() => select(seg.occ)}
                      onpointerdown={(e) => startDrag(e, seg.occ)}
                    >
                      <span class="glyph" aria-hidden="true" style:--c={calById.get(seg.occ.calendar_id)?.colour}>{glyph(seg.occ)}</span>
                      <span class="time">{@render timeLabel(seg)}</span>
                      <span class="title">{seg.occ.title}</span>
                    </button>
                  </li>
                {/each}
                {#if d.more > 0}
                  <li>
                    <button class="more" data-more={d.date} tabindex={dayTab(d.date)} onclick={() => openMore(d.date)}
                      aria-haspopup="dialog" aria-expanded={moreDate === d.date}>+ {d.more} more</button>
                  </li>
                {/if}
              </ul>

              {#if moreDate === d.date}
                <div class="popover" style:grid-column={col + 1} style:justify-self={col >= 4 ? "end" : "start"} role="dialog" aria-label="All events on {formatLongDate(d.date)}">
                  <div class="pop-head">
                    <span>{formatLongDate(d.date)}</span>
                    <button onclick={closePopover} aria-label="Close" title="Close (Esc)">×</button>
                  </div>
                  <ul>
                    {#each d.all as seg (occurrenceKey(seg.occ))}
                      <li>
                        <button class="line" class:selected={selectedKey === occurrenceKey(seg.occ)} onclick={() => onSelect(seg.occ)}>
                          <span class="glyph" aria-hidden="true" style:--c={calById.get(seg.occ.calendar_id)?.colour}>{glyph(seg.occ)}</span>
                          <span class="time">{@render timeLabel(seg)}</span>
                          <span class="title">{seg.occ.title}</span>
                        </button>
                      </li>
                    {/each}
                  </ul>
                </div>
              {/if}
            </div>
          {/each}
        </div>
      {/each}
    </div>
  </div>
</div>

<style>
  .month {
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
    padding: 0 var(--space-5) var(--space-3);
  }
  .grid {
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
  }
  .dow {
    display: grid;
    grid-template-columns: repeat(7, 1fr);
    font-size: var(--font-size-small);
    color: var(--color-ink);
    padding: 0 var(--space-2) var(--space-2);
  }
  .dow .weekend {
    color: var(--color-ink-secondary);
  }
  .weeks {
    flex: 1;
    min-height: 0;
    display: grid;
  }
  /* Weeks are separated by horizontal hairlines only — no vertical lines. */
  .week {
    display: grid;
    grid-template-columns: repeat(7, minmax(0, 1fr));
    border-top: var(--size-hairline) solid var(--color-hairline);
    min-height: 0;
    overflow: hidden;
    position: relative;
  }
  .week:last-child {
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  /* A gridcell is only a grouping for assistive tech; its children sit in the week's grid. */
  .cell {
    display: contents;
  }
  .hit {
    grid-row: 1 / -1;
    z-index: 0;
  }
  /* Drop target while dragging an event: a dashed ink frame, no fill colour. */
  .hit.drop {
    outline: 1px dashed var(--color-ink);
    outline-offset: -3px;
  }
  .dragging,
  .dragging * {
    cursor: grabbing !important;
    user-select: none;
    -webkit-user-select: none;
  }
  .moving {
    opacity: 0.45;
  }
  .hit:focus-visible {
    outline-offset: -2px;
  }
  .hit:hover {
    background: color-mix(in srgb, var(--color-band) 60%, transparent);
  }
  .num {
    grid-row: 1;
    z-index: 1;
    pointer-events: none;
    justify-self: start;
    align-self: center;
    margin-left: var(--space-1);
    font-family: var(--font-family-display);
    font-size: var(--font-size-date);
    line-height: 1;
    width: 30px;
    height: 30px;
    display: grid;
    place-items: center;
    border-radius: 50%;
    border: 1.5px solid transparent;
  }
  .num.weekend {
    color: var(--color-ink-secondary);
  }
  .num.out {
    color: var(--color-ink-secondary);
    opacity: 0.5;
  }
  /* The accent is used ONLY here (and for the future current-time line). */
  .num.today {
    border-color: var(--color-accent);
    background: var(--color-today-fill);
    color: var(--color-today-ink);
  }

  /* All-day banner: a ruled band (1px ink rule top and bottom), faint tint. */
  .banner {
    z-index: 1;
    display: flex;
    align-items: center;
    gap: 6px;
    min-width: 0;
    height: calc(var(--line) - 3px);
    margin: 1px var(--space-1) 2px;
    padding: 0 var(--space-1);
    border-top: var(--size-rule) solid var(--color-ink);
    border-bottom: var(--size-rule) solid var(--color-ink);
    background: color-mix(in srgb, var(--c) var(--tint-strength), transparent);
    font-size: var(--font-size-line);
    text-align: left;
  }
  .banner.cont-before {
    margin-left: 0;
  }
  .banner.cont-after {
    margin-right: 0;
  }

  .timed {
    z-index: 1;
    list-style: none;
    margin: 0;
    padding: 0 var(--space-1);
    min-width: 0;
    pointer-events: none;
  }
  .timed > li > button {
    pointer-events: auto;
  }
  .line {
    display: flex;
    align-items: baseline;
    gap: 6px;
    width: 100%;
    height: var(--line);
    line-height: var(--line);
    padding: 0 var(--space-1);
    font-size: var(--font-size-line);
    text-align: left;
    white-space: nowrap;
  }
  .glyph {
    flex: none;
    width: 1em;
    text-align: center;
    font-size: 0.85em;
    color: color-mix(in srgb, var(--c, currentColor) var(--color-glyph-mix), currentColor);
  }
  .time {
    flex: none;
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
    font-variant-numeric: tabular-nums;
  }
  .title {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    min-width: 0;
  }
  .line:hover .title,
  .banner:hover .title {
    text-decoration: underline;
    text-decoration-thickness: 1px;
    text-underline-offset: 3px;
  }
  /* Selection is inverted: ink block, background-coloured text. */
  .selected,
  .selected .time {
    background: var(--color-ink);
    color: var(--color-background);
  }
  .more {
    height: var(--line);
    padding: 0 var(--space-1);
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
  }
  .more:hover {
    color: var(--color-ink);
  }

  .popover {
    grid-row: 1 / -1;
    z-index: 2;
    width: max(100%, 230px);
    background: var(--color-background);
    border: var(--size-hairline) solid var(--color-ink);
    padding: var(--space-2);
    overflow-y: auto;
  }
  .pop-head {
    display: flex;
    justify-content: space-between;
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
    padding-bottom: var(--space-1);
    margin-bottom: var(--space-1);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  .popover ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
</style>
