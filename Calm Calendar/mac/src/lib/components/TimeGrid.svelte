<!--
  The hour grid shared by the Week view (7 days) and the Day view (1 day).
  Placement maths lives in $lib/timeGrid.ts (which uses $lib/daySpans.ts for
  per-day clipping); this file draws it and handles the pointer and keys.

    ┌ day heads (week only) ───────────────────────────────┐
    │ all-day row: ruled banners, lane-packed               │
    ├ scrolling hour grid: thin hour lines, dotted halves ──┤
    │ timed events: glyph + title, thin ink rule on the left │
    │ current-time line (accent) on today only               │
    └────────────────────────────────────────────────────────┘

  Each day column is painted with that day's sky (sunrise and sunset for the
  place the time zone points at, $lib/sun.ts) using the theme's --sky-*
  colours; Paper's are transparent, so it shows nothing there.

  Mouse:
    click empty space     → onCreate(date, minutes snapped down to 15)
    click an event        → onSelect
    drag an event         → move (across days in the week), 15-minute snapping
    drag its bottom edge  → resize
    Esc while dragging    → cancel (handled in the capture phase, so the page's
                            Esc handler doesn't also close the editor)
  Keyboard, on a focused event:
    Alt+↑ / Alt+↓         → move 15 minutes earlier / later
    Alt+← / Alt+→         → move a day earlier / later
    Alt+Shift+↑ / ↓       → end 15 minutes earlier / later
  Every move or resize goes out through onShift; the page asks for a scope
  (repeating events), saves, and keeps it for ⌘Z.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import { dayLabel, formatLongDate, formatTime, pad } from "$lib/dates";
  import { daySegments, type DaySegment } from "$lib/daySpans";
  import {
    DAY_MINUTES, SNAP_MINUTES, dragShift, inBannerRow, isNoShift, layoutBanners, layoutDay, nudgeShift,
    shiftedOccurrence, snapDown, type DragMode, type TimeShift,
  } from "$lib/timeGrid";
  import { occurrenceKey, type Calendar, type ISODate, type Occurrence } from "$lib/types";
  import { clockText, placeForZone, skyGradient, sunTimes } from "$lib/sun";
  import { theme } from "$lib/theme.svelte";

  interface Props {
    days: ISODate[];
    occurrences: Occurrence[];
    calendars: Calendar[];
    today: ISODate;
    /** Minutes since midnight, updated every minute by the page. */
    now: number;
    selectedKey: string | null;
    /** Day view: wider blocks that also show location and a line of notes. */
    detailed?: boolean;
    onSelect: (occ: Occurrence) => void;
    onCreate: (date: ISODate, minutes: number) => void;
    onCreateAllDay: (date: ISODate) => void;
    onShift: (occ: Occurrence, shift: TimeShift) => void;
    /** Click on a day's heading (week view): open that day. */
    onPickDay?: (date: ISODate) => void;
    /** The viewer's IANA time zone: where the sky's light is computed for. */
    timeZone: string;
  }
  let {
    days, occurrences, calendars, today, now, selectedKey, detailed = false, timeZone,
    onSelect, onCreate, onCreateAllDay, onShift, onPickDay,
  }: Props = $props();

  const HOUR = 48; // px per hour; 15 minutes = 12 px
  const px = (minutes: number) => (minutes / 60) * HOUR;
  const hours = Array.from({ length: 24 }, (_, h) => h);
  const hourLabel = (h: number) => (h === 0 ? "" : formatTime(`2000-01-01T${pad(h)}:00`));

  let scroller: HTMLDivElement | undefined = $state();
  let columnsEl: HTMLDivElement | undefined = $state();

  let place = $derived(placeForZone(timeZone));
  let suns = $derived(days.map((d) => sunTimes(d, place, timeZone)));
  /** Daylight names sunrise and sunset in today's column. */
  let showSun = $derived(theme.id === "daylight");

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  const glyph = (o: Occurrence) => calById.get(o.calendar_id)?.glyph ?? "●";
  const tint = (o: Occurrence) => calById.get(o.calendar_id)?.colour ?? "transparent";

  // ---- dragging ----
  interface Drag {
    occ: Occurrence;
    key: string;
    mode: DragMode;
    pointerId: number;
    x0: number;
    y0: number;
    /** Pointer position in content coordinates, so scrolling while dragging counts. */
    top0: number;
    col0: number;
    shift: TimeShift;
    active: boolean;
  }
  let drag = $state<Drag | null>(null);
  /** Set when a drag ended, so the click that follows doesn't open the editor. */
  let swallowClick = false;

  /** What is drawn: the dragged occurrence at its preview position. */
  let shown = $derived(
    drag?.active ? occurrences.map((o) => (occurrenceKey(o) === drag!.key ? shiftedOccurrence(o, drag!.shift) : o)) : occurrences,
  );
  let segments = $derived(daySegments(shown, days));
  let placed = $derived(segments.map((segs) => layoutDay(segs.filter((s) => !inBannerRow(s.occ)))));
  let allDay = $derived(layoutBanners(days, shown));

  function columnAt(clientX: number): number {
    if (!columnsEl) return 0;
    const r = columnsEl.getBoundingClientRect();
    const i = Math.floor(((clientX - r.left) / r.width) * days.length);
    return Math.max(0, Math.min(days.length - 1, i));
  }
  const contentY = (clientY: number) => clientY - (columnsEl?.getBoundingClientRect().top ?? 0);

  function startDrag(e: PointerEvent, occ: Occurrence, date: ISODate, mode: DragMode) {
    if (e.button !== 0 || e.metaKey || e.ctrlKey || e.altKey) return;
    e.preventDefault(); // no text selection
    (e.currentTarget as HTMLElement).focus({ preventScroll: true });
    drag = {
      occ, key: occurrenceKey(occ), mode, pointerId: e.pointerId,
      x0: e.clientX, y0: e.clientY, top0: contentY(e.clientY), col0: days.indexOf(date),
      shift: { startDelta: 0, endDelta: 0 }, active: false,
    };
    window.addEventListener("pointermove", onPointerMove);
    window.addEventListener("pointerup", onPointerUp);
    window.addEventListener("pointercancel", cancelDrag);
  }

  function onPointerMove(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    if (!drag.active) {
      if (Math.hypot(e.clientX - drag.x0, e.clientY - drag.y0) < 4) return;
      drag.active = true;
    }
    // Scroll the grid when dragging near its top or bottom edge.
    if (scroller) {
      const r = scroller.getBoundingClientRect();
      if (e.clientY < r.top + 24) scroller.scrollTop -= 12;
      else if (e.clientY > r.bottom - 24) scroller.scrollTop += 12;
    }
    const minutes = ((contentY(e.clientY) - drag.top0) / HOUR) * 60;
    const dayDelta = drag.mode === "move" ? columnAt(e.clientX) - drag.col0 : 0;
    drag.shift = dragShift(drag.occ, drag.mode, minutes, dayDelta);
  }

  function onPointerUp(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    const d = drag;
    endDrag();
    if (d.active) {
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
      if (!isNoShift(d.shift)) onShift(d.occ, d.shift);
    }
  }

  function endDrag() {
    drag = null;
    window.removeEventListener("pointermove", onPointerMove);
    window.removeEventListener("pointerup", onPointerUp);
    window.removeEventListener("pointercancel", cancelDrag);
  }
  function cancelDrag() {
    if (drag?.active) {
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
    }
    endDrag();
  }

  function clickEvent(occ: Occurrence) {
    if (swallowClick) return;
    onSelect(occ);
  }

  function onEventKeydown(e: KeyboardEvent, occ: Occurrence) {
    if (!e.altKey || e.metaKey || e.ctrlKey) return;
    let shift: TimeShift | null = null;
    if (e.key === "ArrowUp") shift = nudgeShift(e.shiftKey ? "resize" : "move", -SNAP_MINUTES);
    else if (e.key === "ArrowDown") shift = nudgeShift(e.shiftKey ? "resize" : "move", SNAP_MINUTES);
    else if (e.key === "ArrowLeft" && !e.shiftKey) shift = nudgeShift("move", -DAY_MINUTES);
    else if (e.key === "ArrowRight" && !e.shiftKey) shift = nudgeShift("move", DAY_MINUTES);
    if (!shift) return;
    e.preventDefault();
    // Don't let a resize make the event shorter than one step.
    if (shift.endDelta < 0 && shift.startDelta === 0) {
      const len = (Date.parse(occ.end + "Z") - Date.parse(occ.start + "Z")) / 60_000;
      if (len + shift.endDelta < SNAP_MINUTES) return;
    }
    onShift(occ, shift);
  }

  function clickSlot(e: MouseEvent, date: ISODate) {
    if (swallowClick) return;
    const col = e.currentTarget as HTMLElement;
    const y = e.clientY - col.getBoundingClientRect().top;
    const minutes = Math.max(0, Math.min(DAY_MINUTES - SNAP_MINUTES, snapDown((y / HOUR) * 60)));
    onCreate(date, minutes);
  }

  // Esc cancels a drag. Capture phase: runs before the page's dispatcher.
  onMount(() => {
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
      endDrag();
    };
  });

  // Start scrolled to just before now (on today) or to 07:00.
  onMount(() => {
    if (!scroller) return;
    const minutes = days.includes(today) ? Math.max(0, now - 90) : 7 * 60;
    scroller.scrollTop = px(minutes);
  });

  // ---- labels ----
  function timeText(seg: DaySegment): string {
    if (seg.continuesBefore && seg.continuesAfter) return "All day";
    if (seg.continuesBefore) return `← ${formatTime(seg.occ.end)}`;
    if (seg.continuesAfter) return `${formatTime(seg.occ.start)} →`;
    return `${formatTime(seg.occ.start)} – ${formatTime(seg.occ.end)}`;
  }
  const firstLine = (s: string) => s.split("\n").find((l) => l.trim()) ?? "";
  const colLeft = (col: number, cols: number) => `calc(${(col / cols) * 100}% + 1px)`;
  const colWidth = (span: number, cols: number) => `calc(${(span / cols) * 100}% - 3px)`;
  let todayCol = $derived(days.indexOf(today));
</script>

<div class="tg" class:single={days.length === 1} class:dragging={drag?.active} style:--cols={days.length} style:--hour="{HOUR}px">
  {#if days.length > 1}
    <div class="heads" role="row">
      <span class="gutter"></span>
      {#each days as d (d)}
        {@const l = dayLabel(d)}
        <button class="head" role="columnheader" onclick={() => onPickDay?.(d)} title="Open {formatLongDate(d)}"
          aria-label="{formatLongDate(d)}{d === today ? ', today' : ''}">
          <span class="dname">{l.name}</span>
          <span class="dnum" class:today={d === today}>{l.day}</span>
        </button>
      {/each}
    </div>
  {/if}

  <div class="allday" style:grid-template-rows="repeat({Math.max(1, allDay.lanes)}, var(--line))">
    <span class="gutter label" style:grid-row="1 / -1">all-day</span>
    {#each days as d, i (d)}
      <button class="hit" style:grid-column={i + 2} style:grid-row="1 / -1" onclick={() => onCreateAllDay(d)}
        aria-label="New all-day event on {formatLongDate(d)}"></button>
    {/each}
    {#each allDay.banners as b (occurrenceKey(b.occ))}
      <button
        class="banner"
        class:selected={selectedKey === occurrenceKey(b.occ)}
        class:cont-before={b.continuesBefore}
        class:cont-after={b.continuesAfter}
        style:grid-row={b.lane + 1}
        style:grid-column="{b.startCol + 2} / {b.endCol + 2}"
        style:--c={tint(b.occ)}
        onclick={() => onSelect(b.occ)}
        title={b.occ.title}
      >
        <span class="glyph" aria-hidden="true">{glyph(b.occ)}</span>
        {#if !b.occ.all_day && !b.continuesBefore}<span class="time">{formatTime(b.occ.start)}</span>{/if}
        <span class="title">{b.occ.title}</span>
      </button>
    {/each}
  </div>

  <div class="scroller" bind:this={scroller}>
    <div class="body" style:height="{px(DAY_MINUTES)}px">
      <div class="gutter hours" aria-hidden="true">
        {#each hours as h}
          <span class="hour-label" style:top="{px(h * 60)}px">{hourLabel(h)}</span>
        {/each}
      </div>

      <div class="columns" bind:this={columnsEl}>
        {#each days as d, i (d)}
          <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
          <div class="col" class:today={d === today} onclick={(e) => clickSlot(e, d)} aria-label={formatLongDate(d)}
            style:background={skyGradient(suns[i])}>
            {#if showSun && i === todayCol && suns[i].kind === "normal"}
              {@const sun = suns[i] as { rise: number; set: number }}
              <span class="sunmark" style:top="{px(sun.rise)}px">sunrise {clockText(sun.rise)}</span>
              <span class="sunmark" style:top="{px(sun.set)}px">sunset {clockText(sun.set)}</span>
            {/if}
            {#each hours as h}
              <span class="line hour" style:top="{px(h * 60)}px"></span>
              <span class="line half" style:top="{px(h * 60 + 30)}px"></span>
            {/each}

            {#each placed[i] as p (occurrenceKey(p.seg.occ))}
              {@const occ = p.seg.occ}
              {@const key = occurrenceKey(occ)}
              {@const height = px(p.drawnBottom - p.top)}
              <button
                class="event"
                class:selected={selectedKey === key}
                class:moving={drag?.active && drag.key === key}
                class:short={height < 34}
                style:top="{px(p.top)}px"
                style:height="{Math.max(height - 1, 10)}px"
                style:left={colLeft(p.col, p.cols)}
                style:width={colWidth(p.span, p.cols)}
                style:--c={tint(occ)}
                onpointerdown={(e) => startDrag(e, occ, d, "move")}
                onclick={(e) => { e.stopPropagation(); clickEvent(occ); }}
                onkeydown={(e) => onEventKeydown(e, occ)}
                title="{occ.title}, {timeText(p.seg)}{occ.location ? ` · ${occ.location}` : ''}"
                aria-label="{occ.title}, {formatLongDate(d)}, {timeText(p.seg)}{occ.location ? `, ${occ.location}` : ''}"
              >
                <span class="row1">
                  <span class="glyph" aria-hidden="true">{glyph(occ)}</span>
                  <span class="title">{occ.title}</span>
                  {#if height < 34}<span class="time inline">{p.seg.continuesBefore ? timeText(p.seg) : formatTime(p.seg.start)}</span>{/if}
                </span>
                {#if height >= 34}<span class="time">{timeText(p.seg)}</span>{/if}
                {#if occ.location && (detailed || height >= 64)}<span class="sub">{occ.location}</span>{/if}
                {#if detailed && occ.description && height >= 80}<span class="sub notes">{firstLine(occ.description)}</span>{/if}
                {#if !p.seg.continuesAfter}
                  <!-- svelte-ignore a11y_no_static_element_interactions -->
                  <span class="resize" onpointerdown={(e) => { e.stopPropagation(); startDrag(e, occ, d, "resize"); }} aria-hidden="true"></span>
                {/if}
              </button>
            {/each}

            {#if i === todayCol}
              <div class="now" style:top="{px(now)}px" aria-hidden="true"><span class="dot"></span></div>
            {/if}
          </div>
        {/each}
      </div>
    </div>
  </div>
</div>

<style>
  .tg {
    --gutter: 56px;
    --line: 22px;
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
    padding: 0 var(--space-5) var(--space-3);
    user-select: none;
    -webkit-user-select: none;
  }
  .tg.dragging,
  .tg.dragging * {
    cursor: grabbing !important;
  }
  .gutter {
    width: var(--gutter);
    flex: none;
  }

  /* ---- day heads ---- */
  .heads {
    display: grid;
    grid-template-columns: var(--gutter) repeat(var(--cols), minmax(0, 1fr));
    padding-bottom: var(--space-2);
  }
  .head {
    display: flex;
    align-items: center;
    gap: var(--space-2);
    padding: 0 var(--space-2);
    font-size: var(--font-size-small);
    text-align: left;
  }
  .head:hover .dname {
    text-decoration: underline;
    text-underline-offset: 3px;
  }
  .dname {
    color: var(--color-ink-secondary);
  }
  .dnum {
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
  /* Accent use 1 of 2: today's date ring. */
  .dnum.today {
    border-color: var(--color-accent);
    background: var(--color-today-fill);
    color: var(--color-today-ink);
  }

  /* ---- all-day row ---- */
  .allday {
    display: grid;
    grid-template-columns: var(--gutter) repeat(var(--cols), minmax(0, 1fr));
    border-top: var(--size-hairline) solid var(--color-hairline);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    padding: 2px 0;
    min-height: calc(var(--line) + 4px);
  }
  .label {
    grid-column: 1;
    align-self: center;
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
  }
  .hit {
    z-index: 0;
  }
  .hit:hover {
    background: color-mix(in srgb, var(--color-band) 60%, transparent);
  }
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
    white-space: nowrap;
  }
  .banner.cont-before {
    margin-left: 0;
  }
  .banner.cont-after {
    margin-right: 0;
  }

  /* ---- hour grid ---- */
  .scroller {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    overscroll-behavior: contain;
  }
  .body {
    position: relative;
    display: flex;
  }
  .hours {
    position: relative;
  }
  .hour-label {
    position: absolute;
    right: var(--space-2);
    transform: translateY(-50%);
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
  }
  .columns {
    flex: 1;
    min-width: 0;
    display: grid;
    grid-template-columns: repeat(var(--cols), minmax(0, 1fr));
  }
  .col {
    position: relative;
    border-left: var(--size-hairline) solid var(--color-grid-line);
    cursor: cell;
  }
  .col:last-child {
    border-right: var(--size-hairline) solid var(--color-grid-line);
  }
  /* Today's column gets a faint wash of the today colour (none in Paper). */
  .col.today {
    box-shadow: inset 0 0 0 100vmax color-mix(in srgb, var(--color-today-fill) 7%, transparent);
  }
  .sunmark {
    position: absolute;
    right: var(--space-2);
    transform: translateY(-120%);
    font-size: 11px;
    color: var(--color-ink-secondary);
    pointer-events: none;
    white-space: nowrap;
  }
  .single .col {
    border-left: none;
    border-right: none;
  }
  .line {
    position: absolute;
    left: 0;
    right: 0;
    pointer-events: none;
  }
  .line.hour {
    border-top: var(--size-hairline) solid var(--color-grid-line);
  }
  .line.half {
    border-top: var(--size-hairline) dotted var(--color-grid-line);
  }

  /* An event. Paper: text with a thin ink rule on the left; the sand background
     only hides the hour lines behind the text (no fill or shadow). Daylight: a
     frosted rounded card. Both come from the --shape-event-* tokens. */
  .event {
    position: absolute;
    z-index: 1;
    display: flex;
    flex-direction: column;
    align-items: stretch;
    gap: 0;
    min-width: 0;
    overflow: hidden;
    padding: 2px var(--space-1) 2px 6px;
    border: var(--shape-event-border);
    border-left: var(--shape-event-rule);
    border-radius: var(--shape-radius);
    box-shadow: var(--shape-shadow);
    background: var(--color-event);
    -webkit-backdrop-filter: blur(6px);
    backdrop-filter: blur(6px);
    text-align: left;
    font-size: var(--font-size-line);
    line-height: 1.25;
    cursor: grab;
  }
  .event.short {
    justify-content: center;
    padding-top: 0;
    padding-bottom: 0;
  }
  .row1 {
    display: flex;
    align-items: baseline;
    gap: 6px;
    min-width: 0;
    white-space: nowrap;
  }
  .event:hover .title {
    text-decoration: underline;
    text-decoration-thickness: 1px;
    text-underline-offset: 3px;
  }
  .event.moving {
    z-index: 3;
    outline: 1px dashed var(--color-ink);
    outline-offset: -1px;
  }
  /* Glyphs take their calendar's colour by --color-glyph-mix (0% in Paper). */
  .glyph {
    flex: none;
    width: 1em;
    text-align: center;
    font-size: 0.85em;
    color: color-mix(in srgb, var(--c, currentColor) var(--color-glyph-mix), currentColor);
  }
  .title {
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
  }
  .time {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
  }
  /* In a one-line block the title wins the space; the time gives way first. */
  .row1 .title {
    flex: 0 1 auto;
  }
  .time.inline {
    flex: 0 100 auto;
    min-width: 0;
    overflow: hidden;
  }
  .sub {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .notes {
    font-style: italic;
  }
  .resize {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    height: 6px;
    cursor: ns-resize;
  }
  .event:hover .resize {
    border-bottom: var(--size-rule) solid var(--color-ink);
  }
  /* Selection is inverted: ink block, background-coloured text. */
  .selected,
  .selected .time,
  .selected .sub {
    background: var(--color-ink);
    color: var(--color-background);
  }

  /* Accent use 2 of 2: the current-time line, a line with a dot. */
  .now {
    position: absolute;
    left: 0;
    right: 0;
    z-index: 2;
    border-top: 2px solid var(--color-accent);
    pointer-events: none;
  }
  .dot {
    position: absolute;
    left: -5px;
    top: -6px;
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: var(--color-accent);
    box-shadow: var(--shape-glow);
  }
</style>
