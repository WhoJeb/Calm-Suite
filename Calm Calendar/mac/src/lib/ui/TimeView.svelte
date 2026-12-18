<!--
  The hour grid of the Week view (7 days) and the Day view (1 day). Placement
  maths: $lib/timeGrid.ts and $lib/daySpans.ts.

    day heads (week only): weekday + date, today in a peach circle
    all-day lane: filled bars, lane-packed
    scrolling hours: events as filled blocks in their calendar colour,
    the now line (teal) across today, an optional second time zone

  Mouse:
    click empty space        quick create at that time (default length)
    drag down empty space    quick create for that stretch (15-minute steps)
    click an event           select it (the side panel shows it)
    drag an event            move it (across days in the week)
    drag its bottom edge     resize
    Esc while dragging       cancel
  Keys on a focused event: Alt+↑/↓ 15 minutes, Alt+←/→ a day, Alt+Shift+↑/↓ the end.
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
  import { inkOn, zoneCity, zoneOffsetMinutes } from "./look";

  interface Props {
    days: ISODate[];
    occurrences: Occurrence[];
    calendars: Calendar[];
    today: ISODate;
    /** Minutes since midnight. */
    now: number;
    timeZone: string;
    secondZone: string | null;
    selectedKey: string | null;
    /** The stretch a quick create is open for (drawn as a dashed block). */
    ghost: { date: ISODate; start: number; end: number } | null;
    defaultLength: number;
    onSelect: (occ: Occurrence) => void;
    onCreate: (date: ISODate, start: number, end: number, anchor: DOMRect) => void;
    onCreateAllDay: (date: ISODate, anchor: DOMRect) => void;
    onShift: (occ: Occurrence, shift: TimeShift) => void;
    onPickDay?: (date: ISODate) => void;
  }
  let {
    days, occurrences, calendars, today, now, timeZone, secondZone, selectedKey, ghost, defaultLength,
    onSelect, onCreate, onCreateAllDay, onShift, onPickDay,
  }: Props = $props();

  const HOUR = 48;
  const px = (minutes: number) => (minutes / 60) * HOUR;
  const hours = Array.from({ length: 24 }, (_, h) => h);
  const hh = (m: number) => `${pad(Math.floor(((m % 1440) + 1440) % 1440 / 60))}:${pad((((m % 60) + 60) % 60))}`;

  let scroller: HTMLDivElement | undefined = $state();
  let columnsEl: HTMLDivElement | undefined = $state();

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  const colour = (o: Occurrence) => calById.get(o.calendar_id)?.colour ?? "#7C8591";

  // Second zone: offset (minutes) from the viewer's zone, at noon of the first day shown.
  let offset2 = $derived(secondZone ? zoneOffsetMinutes(timeZone, secondZone, Date.parse(`${days[0]}T12:00:00Z`)) : 0);

  // ---- dragging events ----
  interface Drag {
    occ: Occurrence;
    key: string;
    mode: DragMode;
    pointerId: number;
    x0: number;
    y0: number;
    top0: number;
    col0: number;
    shift: TimeShift;
    active: boolean;
  }
  let drag = $state<Drag | null>(null);
  /** Dragging out a new event on empty space. */
  let sweep = $state<{ col: number; from: number; to: number; pointerId: number; y0: number; active: boolean } | null>(null);
  let swallowClick = false;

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
  const minutesAt = (clientY: number) => (contentY(clientY) / HOUR) * 60;

  function listen() {
    window.addEventListener("pointermove", onPointerMove);
    window.addEventListener("pointerup", onPointerUp);
    window.addEventListener("pointercancel", cancelDrag);
  }
  function unlisten() {
    window.removeEventListener("pointermove", onPointerMove);
    window.removeEventListener("pointerup", onPointerUp);
    window.removeEventListener("pointercancel", cancelDrag);
  }

  function startDrag(e: PointerEvent, occ: Occurrence, date: ISODate, mode: DragMode) {
    if (e.button !== 0 || e.metaKey || e.ctrlKey || e.altKey) return;
    e.preventDefault();
    e.stopPropagation();
    (e.currentTarget as HTMLElement).closest<HTMLElement>(".event")?.focus({ preventScroll: true });
    drag = {
      occ, key: occurrenceKey(occ), mode, pointerId: e.pointerId,
      x0: e.clientX, y0: e.clientY, top0: contentY(e.clientY), col0: days.indexOf(date),
      shift: { startDelta: 0, endDelta: 0 }, active: false,
    };
    listen();
  }

  function startSweep(e: PointerEvent, col: number) {
    if (e.button !== 0 || e.metaKey || e.ctrlKey) return;
    const m = Math.max(0, Math.min(DAY_MINUTES - SNAP_MINUTES, snapDown(minutesAt(e.clientY))));
    sweep = { col, from: m, to: m + SNAP_MINUTES, pointerId: e.pointerId, y0: e.clientY, active: false };
    listen();
  }

  function autoScroll(clientY: number) {
    if (!scroller) return;
    const r = scroller.getBoundingClientRect();
    if (clientY < r.top + 24) scroller.scrollTop -= 12;
    else if (clientY > r.bottom - 24) scroller.scrollTop += 12;
  }

  function onPointerMove(e: PointerEvent) {
    if (sweep && e.pointerId === sweep.pointerId) {
      if (!sweep.active && Math.abs(e.clientY - sweep.y0) < 6) return;
      sweep.active = true;
      autoScroll(e.clientY);
      const m = Math.max(0, Math.min(DAY_MINUTES, Math.ceil(minutesAt(e.clientY) / SNAP_MINUTES) * SNAP_MINUTES));
      sweep.to = Math.max(sweep.from + SNAP_MINUTES, m);
      return;
    }
    if (!drag || e.pointerId !== drag.pointerId) return;
    if (!drag.active) {
      if (Math.hypot(e.clientX - drag.x0, e.clientY - drag.y0) < 4) return;
      drag.active = true;
    }
    autoScroll(e.clientY);
    const minutes = ((contentY(e.clientY) - drag.top0) / HOUR) * 60;
    const dayDelta = drag.mode === "move" ? columnAt(e.clientX) - drag.col0 : 0;
    drag.shift = dragShift(drag.occ, drag.mode, minutes, dayDelta);
  }

  function onPointerUp(e: PointerEvent) {
    if (sweep && e.pointerId === sweep.pointerId) {
      const s = sweep;
      sweep = null;
      unlisten();
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
      const end = s.active ? s.to : Math.min(DAY_MINUTES, s.from + defaultLength);
      onCreate(days[s.col], s.from, end, anchorFor(s.col, s.from, end));
      return;
    }
    if (!drag || e.pointerId !== drag.pointerId) return;
    const d = drag;
    drag = null;
    unlisten();
    if (d.active) {
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
      if (!isNoShift(d.shift)) onShift(d.occ, d.shift);
    }
  }

  function cancelDrag() {
    if (drag?.active || sweep) {
      swallowClick = true;
      setTimeout(() => (swallowClick = false), 0);
    }
    drag = null;
    sweep = null;
    unlisten();
  }

  /** Screen rectangle of a stretch, for placing the quick-create card beside it. */
  function anchorFor(col: number, from: number, to: number): DOMRect {
    const r = columnsEl!.getBoundingClientRect();
    const w = r.width / days.length;
    return new DOMRect(r.left + col * w, r.top + px(from), w, px(to - from));
  }

  function clickEvent(e: MouseEvent, occ: Occurrence) {
    e.stopPropagation();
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
    if (shift.endDelta < 0 && shift.startDelta === 0) {
      const len = (Date.parse(occ.end + "Z") - Date.parse(occ.start + "Z")) / 60_000;
      if (len + shift.endDelta < SNAP_MINUTES) return;
    }
    onShift(occ, shift);
  }

  onMount(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape" && (drag || sweep)) {
        e.preventDefault();
        e.stopPropagation();
        cancelDrag();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => {
      window.removeEventListener("keydown", onKey, true);
      unlisten();
    };
  });

  // Start at 07:00, or a little before now when today is shown during the day.
  onMount(() => {
    if (!scroller) return;
    const minutes = days.includes(today) && now > 9 * 60 ? Math.min(now - 120, 15 * 60) : 7 * 60;
    scroller.scrollTop = px(minutes);
  });

  function timeText(seg: DaySegment): string {
    if (seg.continuesBefore && seg.continuesAfter) return "All day";
    if (seg.continuesBefore) return `until ${formatTime(seg.occ.end)}`;
    if (seg.continuesAfter) return `${formatTime(seg.occ.start)} →`;
    return `${formatTime(seg.start)} – ${formatTime(seg.end)}`;
  }
  const firstLine = (s: string) => s.split("\n").find((l) => l.trim()) ?? "";
  const colLeft = (col: number, cols: number) => `calc(${(col / cols) * 100}% + 2px)`;
  const colWidth = (span: number, cols: number) => `calc(${(span / cols) * 100}% - 5px)`;
  let todayCol = $derived(days.indexOf(today));
  let single = $derived(days.length === 1);
</script>

<div class="tg" class:single class:two-zones={!!secondZone} class:dragging={drag?.active || sweep?.active}
  style:--cols={days.length} style:--hour="{HOUR}px">
  <div class="heads" role="row">
    <span class="gutter zones">
      {#if secondZone}<span class="z">{zoneCity(timeZone)}</span><span class="z">{zoneCity(secondZone)}</span>{/if}
    </span>
    {#each days as d (d)}
      {@const l = dayLabel(d)}
      <button class="head" role="columnheader" onclick={() => onPickDay?.(d)} disabled={single}
        aria-label="{formatLongDate(d)}{d === today ? ', today' : ''}">
        <span class="dname">{l.name}</span>
        <span class="dnum" class:today={d === today}>{l.day}</span>
      </button>
    {/each}
  </div>

  <div class="allday" style:grid-template-rows="repeat({Math.max(1, allDay.lanes)}, 24px)">
    <span class="gutter label" style:grid-row="1 / -1">all-day</span>
    {#each days as d, i (d)}
      <button class="hit" style:grid-column={i + 2} style:grid-row="1 / -1"
        onclick={(e) => onCreateAllDay(d, (e.currentTarget as HTMLElement).getBoundingClientRect())}
        aria-label="New all-day event on {formatLongDate(d)}"></button>
    {/each}
    {#each allDay.banners as b (occurrenceKey(b.occ))}
      {@const c = colour(b.occ)}
      <button
        class="banner"
        class:selected={selectedKey === occurrenceKey(b.occ)}
        class:cont-before={b.continuesBefore}
        class:cont-after={b.continuesAfter}
        style:grid-row={b.lane + 1}
        style:grid-column="{b.startCol + 2} / {b.endCol + 2}"
        style:background={c}
        style:color={inkOn(c)}
        onclick={() => onSelect(b.occ)}
        title={b.occ.title}
      >{#if !b.occ.all_day && !b.continuesBefore}<span class="t">{formatTime(b.occ.start)}</span>{/if}{b.occ.title}</button>
    {/each}
  </div>

  <div class="scroller" bind:this={scroller}>
    <div class="body" style:height="{px(DAY_MINUTES)}px">
      <div class="gutter hours" aria-hidden="true">
        {#each hours as h}
          {#if h > 0}
            <span class="hour-label" style:top="{px(h * 60)}px">
              <span>{pad(h)}:00</span>
              {#if secondZone}<span class="second">{hh(h * 60 + offset2)}</span>{/if}
            </span>
          {/if}
        {/each}
      </div>

      <div class="columns" bind:this={columnsEl}>
        {#each days as d, i (d)}
          <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
          <div class="col" class:today={d === today} onpointerdown={(e) => e.target === e.currentTarget && startSweep(e, i)}
            aria-label={formatLongDate(d)}>
            {#each hours as h}
              <span class="line" style:top="{px(h * 60)}px"></span>
            {/each}

            {#each placed[i] as p (occurrenceKey(p.seg.occ))}
              {@const occ = p.seg.occ}
              {@const key = occurrenceKey(occ)}
              {@const height = px(p.drawnBottom - p.top)}
              {@const c = colour(occ)}
              <button
                class="event"
                class:selected={selectedKey === key}
                class:moving={drag?.active && drag.key === key}
                class:short={height < 40}
                style:top="{px(p.top)}px"
                style:height="{Math.max(height - 2, 12)}px"
                style:left={colLeft(p.col, p.cols)}
                style:width={colWidth(p.span, p.cols)}
                style:background={c}
                style:color={inkOn(c)}
                onpointerdown={(e) => startDrag(e, occ, d, "move")}
                onclick={(e) => clickEvent(e, occ)}
                onkeydown={(e) => onEventKeydown(e, occ)}
                title="{occ.title}, {timeText(p.seg)}{occ.location ? ` · ${occ.location}` : ''}"
                aria-label="{occ.title}, {formatLongDate(d)}, {timeText(p.seg)}{occ.location ? `, ${occ.location}` : ''}"
              >
                {#if height < 40}
                  <span class="one"><span class="title">{occ.title}</span> <span class="time">{p.seg.continuesBefore ? timeText(p.seg) : formatTime(p.seg.start)}</span></span>
                {:else}
                  <span class="title">{occ.title}</span>
                  <span class="time">{timeText(p.seg)}</span>
                  {#if occ.location && (single || height >= 70)}<span class="sub">{occ.location}</span>{/if}
                  {#if single && occ.description && height >= 90}<span class="sub">{firstLine(occ.description)}</span>{/if}
                {/if}
                {#if !p.seg.continuesAfter}
                  <!-- svelte-ignore a11y_no_static_element_interactions -->
                  <span class="resize" onpointerdown={(e) => startDrag(e, occ, d, "resize")} aria-hidden="true"></span>
                {/if}
              </button>
            {/each}

            {#if sweep && sweep.col === i}
              <div class="ghost" style:top="{px(sweep.from)}px" style:height="{px(sweep.to - sweep.from)}px">
                <span>{hh(sweep.from)} – {hh(sweep.to)}</span>
              </div>
            {:else if ghost && ghost.date === d}
              <div class="ghost" style:top="{px(ghost.start)}px" style:height="{px(ghost.end - ghost.start)}px">
                <span>New event · {hh(ghost.start)} – {hh(ghost.end)}</span>
              </div>
            {/if}

            {#if i === todayCol}
              <div class="now" style:top="{px(now)}px" aria-hidden="true"><span class="knob"></span></div>
            {/if}
          </div>
        {/each}
      </div>
    </div>
  </div>
</div>

<style>
  .tg {
    --gutter: 58px;
    flex: 1;
    min-width: 0;
    min-height: 0;
    display: flex;
    flex-direction: column;
    padding: 0 16px 0 8px;
    isolation: isolate;
  }
  .tg.two-zones {
    --gutter: 104px;
  }
  .tg.dragging,
  .tg.dragging * {
    cursor: grabbing !important;
  }
  .gutter {
    width: var(--gutter);
    flex: none;
  }
  .heads {
    display: grid;
    grid-template-columns: var(--gutter) repeat(var(--cols), minmax(0, 1fr));
    height: 62px;
    align-items: center;
    flex: none;
  }
  .zones {
    display: flex;
    justify-content: flex-end;
    gap: 6px;
    padding-right: 8px;
    align-self: end;
    padding-bottom: 6px;
  }
  .z {
    font-size: 10px;
    font-weight: 600;
    letter-spacing: 0.05em;
    color: var(--color-ink-secondary);
    width: 40px;
    text-align: right;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .head {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 2px;
    padding: 4px 0;
    border-radius: 10px;
  }
  .head:hover:not(:disabled) {
    background: var(--color-surface);
  }
  .head:disabled {
    opacity: 1;
  }
  .dname {
    font-size: 12px;
    font-weight: 600;
    letter-spacing: 0.12em;
    text-transform: uppercase;
    color: var(--color-ink-secondary);
  }
  .dnum {
    width: 32px;
    height: 32px;
    border-radius: 50%;
    display: grid;
    place-items: center;
    font-size: 17px;
    font-weight: 700;
  }
  .dnum.today {
    background: var(--color-accent);
    color: var(--ink-on-accent);
  }
  .single .heads {
    display: none;
  }

  .allday {
    display: grid;
    grid-template-columns: var(--gutter) repeat(var(--cols), minmax(0, 1fr));
    row-gap: 2px;
    padding: 4px 0;
    border-top: 1px solid var(--color-grid-line);
    border-bottom: 1px solid var(--color-hairline);
    min-height: 34px;
    flex: none;
  }
  .label {
    grid-column: 1;
    align-self: center;
    text-align: right;
    padding-right: 10px;
    font-size: 11px;
    color: var(--color-ink-secondary);
  }
  .hit {
    border-radius: 6px;
  }
  .hit:hover {
    background: color-mix(in srgb, var(--color-surface) 60%, transparent);
  }
  .banner {
    z-index: 1;
    margin: 0 3px;
    padding: 0 8px;
    border-radius: 6px;
    height: 22px;
    font-size: 12px;
    font-weight: 600;
    text-align: left;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
  }
  .banner .t {
    font-weight: 500;
    margin-right: 5px;
  }
  .banner.cont-before {
    margin-left: 0;
    border-top-left-radius: 0;
    border-bottom-left-radius: 0;
  }
  .banner.cont-after {
    margin-right: 0;
    border-top-right-radius: 0;
    border-bottom-right-radius: 0;
  }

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
    right: 10px;
    transform: translateY(-50%);
    display: flex;
    gap: 6px;
    font-size: 12px;
    color: var(--color-ink-secondary);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
  }
  .hour-label > span {
    width: 40px;
    text-align: right;
  }
  .second {
    opacity: 0.7;
  }
  .columns {
    flex: 1;
    min-width: 0;
    display: grid;
    grid-template-columns: repeat(var(--cols), minmax(0, 1fr));
  }
  .col {
    position: relative;
    border-left: 1px solid var(--color-grid-line);
    cursor: cell;
  }
  .col.today {
    background: color-mix(in srgb, var(--color-accent) 4%, transparent);
  }
  .line {
    position: absolute;
    left: 0;
    right: 0;
    border-top: 1px solid var(--color-grid-line);
    pointer-events: none;
  }

  .event {
    position: absolute;
    z-index: 1;
    display: flex;
    flex-direction: column;
    align-items: stretch;
    min-width: 0;
    overflow: hidden;
    padding: 4px 8px;
    border-radius: 8px;
    text-align: left;
    font-size: 12px;
    line-height: 1.3;
    cursor: grab;
  }
  .event.short {
    justify-content: center;
    padding-top: 0;
    padding-bottom: 0;
  }
  .one {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .title {
    font-weight: 700;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .time,
  .sub {
    opacity: 0.85;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    font-variant-numeric: tabular-nums;
  }
  .one .time {
    font-weight: 500;
  }
  .event.selected,
  .banner.selected {
    box-shadow: 0 0 0 2px var(--color-background), 0 0 0 4px var(--color-accent);
    z-index: 2;
  }
  .event.moving {
    z-index: 3;
    opacity: 0.85;
    box-shadow: 0 8px 20px rgba(0, 0, 0, 0.3);
  }
  .resize {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    height: 7px;
    cursor: ns-resize;
  }
  .ghost {
    position: absolute;
    left: 2px;
    right: 3px;
    z-index: 2;
    border: 2px dashed var(--color-accent);
    border-radius: 8px;
    background: color-mix(in srgb, var(--color-accent) 18%, transparent);
    padding: 3px 8px;
    font-size: 12px;
    font-weight: 600;
    color: var(--color-accent-strong);
    pointer-events: none;
    overflow: hidden;
  }
  .now {
    position: absolute;
    left: 0;
    right: 0;
    z-index: 3;
    border-top: 2px solid var(--color-now);
    pointer-events: none;
  }
  .knob {
    position: absolute;
    left: -6px;
    top: -7px;
    width: 12px;
    height: 12px;
    border-radius: 50%;
    background: var(--color-now);
  }
</style>
