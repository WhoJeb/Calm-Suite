<!--
  The panel on the right.

  Nothing selected: a small month, the selected day's events, and Up next
  (what is still to come today and over the next two weeks).

  An event selected: its details (from Rust: get_occurrence) with Edit,
  Duplicate, Share (copies a text summary) and Delete. The page does the work;
  this only shows and reports.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { addDays, daysBetween, formatLongDate, formatTime } from "$lib/dates";
  import { daySegments, type DaySegment } from "$lib/daySpans";
  import { errorText } from "$lib/errorText";
  import { describeRule } from "$lib/rrule";
  import { occurrenceKey, type Calendar, type ISODate, type Occurrence, type OccurrenceDetail } from "$lib/types";
  import Icon, { type IconName } from "./Icon.svelte";
  import MiniMonth from "./MiniMonth.svelte";
  import { relativeDay, reminderWords, shortDate, timeRange } from "./look";

  interface Props {
    selectedDate: ISODate;
    today: ISODate;
    now: number;
    timeZone: string;
    weekStartsOn: number;
    occurrences: Occurrence[];
    calendars: Calendar[];
    selected: Occurrence | null;
    /** Bumped by the page after every change so details and Up next reload. */
    version: number;
    onPickDate: (date: ISODate) => void;
    onSelect: (occ: Occurrence) => void;
    onClose: () => void;
    onEdit: (occ: Occurrence) => void;
    onDuplicate: (occ: Occurrence) => void;
    onShare: (occ: Occurrence, detail: OccurrenceDetail | null) => void;
    onDelete: (occ: Occurrence) => void;
  }
  let {
    selectedDate, today, now, timeZone, weekStartsOn, occurrences, calendars, selected, version,
    onPickDate, onSelect, onClose, onEdit, onDuplicate, onShare, onDelete,
  }: Props = $props();

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  const colourOf = (calendarId: string) => calById.get(calendarId)?.colour ?? "#7C8591";

  // ---- the selected day ----
  let daySegs = $derived(daySegments(occurrences, [selectedDate])[0]);

  // ---- up next: its own small query, today → two weeks ----
  let upcoming = $state<Occurrence[]>([]);
  async function loadUpcoming() {
    try {
      upcoming = await api.getOccurrences(today, addDays(today, 15), timeZone);
    } catch {
      upcoming = [];
    }
  }
  $effect(() => {
    void version;
    void today;
    void timeZone;
    loadUpcoming();
  });
  onMount(() => api.onDataChanged(loadUpcoming));
  let nowText = $derived(`${today}T${String(Math.floor(now / 60)).padStart(2, "0")}:${String(now % 60).padStart(2, "0")}:00`);
  let next = $derived(
    upcoming
      .filter((o) => (o.all_day ? o.start.slice(0, 10) > today : o.end > nowText))
      .sort((a, b) => a.start.localeCompare(b.start))
      .slice(0, 5),
  );

  // ---- the selected event's details ----
  let detail = $state<OccurrenceDetail | null>(null);
  let detailError = $state("");
  let seq = 0;
  $effect(() => {
    void version;
    const occ = selected;
    const mine = ++seq;
    detail = null;
    detailError = "";
    if (!occ) return;
    api.getOccurrence(occ.event_id, occ.recurrence_id).then(
      (d) => mine === seq && (detail = d),
      (e) => mine === seq && (detailError = errorText(e)),
    );
  });

  function segText(seg: DaySegment): string {
    if (seg.allDay || (seg.continuesBefore && seg.continuesAfter)) return "All day";
    if (seg.continuesBefore) return `Until ${formatTime(seg.occ.end)}`;
    if (seg.continuesAfter) return `From ${formatTime(seg.occ.start)}`;
    return `${formatTime(seg.occ.start)} – ${formatTime(seg.occ.end)}`;
  }

  function whenLine(o: Occurrence): string {
    const day = o.start.slice(0, 10);
    return `${formatLongDate(day)} · ${timeRange(o.start, o.end, o.all_day)}`;
  }

  const ACTIONS: { label: string; icon: IconName; run: (o: Occurrence) => void }[] = [
    { label: "Edit", icon: "edit", run: (o) => onEdit(o) },
    { label: "Duplicate", icon: "copy", run: (o) => onDuplicate(o) },
    { label: "Share", icon: "share", run: (o) => onShare(o, detail) },
    { label: "Delete", icon: "trash", run: (o) => onDelete(o) },
  ];
</script>

<aside class="panel" aria-label={selected ? "Event" : "Day"}>
  {#if selected}
    {@const o = selected}
    <div class="ev-top">
      <span class="swatch" style:background={colourOf(o.calendar_id)}></span>
      <div class="ev-head">
        <h2>{o.title || "Untitled"}</h2>
        <p class="muted">{whenLine(o)}</p>
      </div>
      <button class="icon-btn small" onclick={onClose} aria-label="Close" title="Close (Esc)"><Icon name="close" size={16} /></button>
    </div>

    <div class="actions">
      {#each ACTIONS as a (a.label)}
        <button onclick={() => a.run(o)}><span class="ic"><Icon name={a.icon} /></span>{a.label}</button>
      {/each}
    </div>

    <ul class="details">
      <li><Icon name="calendar" size={18} /><span><span class="dot" style:--c={colourOf(o.calendar_id)}></span> {calById.get(o.calendar_id)?.name ?? "Calendar"}</span></li>
      {#if o.location}<li><Icon name="pin" size={18} /><span>{o.location}</span></li>{/if}
      {#if detail}
        {#if detail.rrule}<li><Icon name="repeat" size={18} /><span>{describeRule(detail.rrule, detail.start.slice(0, 10))}</span></li>{/if}
        {#if detail.timezone && detail.timezone !== timeZone && !detail.all_day}
          <li><Icon name="globe" size={18} /><span>{detail.timezone.replaceAll("_", " ")} · {formatTime(detail.start)} – {formatTime(detail.end)} there</span></li>
        {/if}
        {#each detail.reminders as m (m)}<li><Icon name="bell" size={18} /><span>{reminderWords(m)}</span></li>{/each}
        {#if detail.attendees.length}
          <li><Icon name="people" size={18} /><span>{detail.attendees.map((a) => a.name || a.email).join(", ")}</span></li>
        {/if}
        {#if detail.description.trim()}<li class="notes"><Icon name="notes" size={18} /><span>{detail.description}</span></li>{/if}
      {:else if detailError}
        <li class="muted">{detailError}</li>
      {/if}
    </ul>
  {:else}
    <MiniMonth selected={selectedDate} {today} {weekStartsOn} onPick={onPickDate} />

    <div class="rule"></div>
    <h2 class="eyebrow">{#if Math.abs(daysBetween(today, selectedDate)) <= 1}{relativeDay(selectedDate, today)}{" · "}{/if}{shortDate(selectedDate, selectedDate.slice(0, 4) !== today.slice(0, 4))}</h2>
    {#if daySegs.length === 0}
      <p class="empty">Nothing planned. Double-click the day, or type in New event.</p>
    {:else}
      <ul class="list">
        {#each daySegs as seg (occurrenceKey(seg.occ))}
          <li>
            <button onclick={() => onSelect(seg.occ)}>
              <span class="bar" style:background={colourOf(seg.occ.calendar_id)}></span>
              <span class="what">
                <span class="t">{seg.occ.title}</span>
                <span class="m">{segText(seg)}{#if seg.occ.location}{" · "}{seg.occ.location}{/if}</span>
              </span>
            </button>
          </li>
        {/each}
      </ul>
    {/if}

    {#if next.length}
      <div class="rule"></div>
      <h2 class="eyebrow">Up next</h2>
      <ul class="list">
        {#each next as o (occurrenceKey(o))}
          <li>
            <button onclick={() => onSelect(o)}>
              <span class="bar" style:background={colourOf(o.calendar_id)}></span>
              <span class="what">
                <span class="t">{o.title}</span>
                <span class="m">{relativeDay(o.start.slice(0, 10), today)} · {o.all_day ? "All day" : `${formatTime(o.start)} – ${formatTime(o.end)}`}</span>
              </span>
            </button>
          </li>
        {/each}
      </ul>
    {/if}
  {/if}
</aside>

<style>
  .panel {
    width: var(--panel-width);
    flex: none;
    border-left: 1px solid var(--color-hairline);
    padding: 18px 20px;
    overflow-y: auto;
  }
  .rule {
    height: 1px;
    background: var(--color-hairline);
    margin: 14px 0 14px;
  }
  h2.eyebrow {
    margin-bottom: 4px;
  }
  .empty {
    color: var(--color-ink-secondary);
    font-size: 13px;
    margin: 6px 0;
  }
  .list {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  .list button {
    width: calc(100% + 20px);
    display: flex;
    gap: 12px;
    padding: 9px 10px;
    margin: 0 -10px;
    border-radius: 10px;
    text-align: left;
  }
  .list button:hover {
    background: var(--color-surface);
  }
  .bar {
    width: 4px;
    border-radius: 2px;
    flex: none;
  }
  .what {
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .t {
    font-size: 14px;
    font-weight: 600;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .m {
    font-size: 12px;
    color: var(--color-ink-secondary);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .ev-top {
    display: flex;
    gap: 10px;
    align-items: flex-start;
  }
  .swatch {
    width: 14px;
    height: 14px;
    border-radius: 4px;
    flex: none;
    margin-top: 7px;
  }
  .ev-head {
    flex: 1;
    min-width: 0;
  }
  .ev-head h2 {
    font-size: 22px;
    font-weight: 800;
    letter-spacing: -0.01em;
    line-height: 1.2;
    overflow-wrap: anywhere;
    user-select: text;
  }
  .ev-head p {
    margin: 4px 0 0;
    font-size: 13px;
  }
  .actions {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    margin: 14px -6px 8px;
  }
  .actions button {
    height: 60px;
    border-radius: 10px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 4px;
    font-size: 12px;
    font-weight: 500;
  }
  .actions button:hover {
    background: var(--color-surface);
  }
  .ic {
    color: var(--color-accent-strong);
    display: grid;
  }
  .details {
    list-style: none;
    margin: 0;
    padding: 6px 0 0;
    border-top: 1px solid var(--color-hairline);
  }
  .details li {
    display: flex;
    gap: 14px;
    align-items: flex-start;
    padding: 8px 0;
    font-size: 14px;
    color: var(--color-ink);
  }
  .details li :global(svg) {
    flex: none;
    color: var(--color-ink-secondary);
    margin-top: 1px;
  }
  .details li span {
    min-width: 0;
    overflow-wrap: anywhere;
    user-select: text;
  }
  .details .notes span {
    white-space: pre-wrap;
  }
  .details .dot {
    margin-right: 4px;
  }
</style>
