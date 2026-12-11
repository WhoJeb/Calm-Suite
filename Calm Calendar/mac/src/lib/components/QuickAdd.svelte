<!--
  The ⌘K command bar: one input, parsed on every keystroke by $lib/quickAdd
  (on-device), with a live preview of exactly what Return will do.

    Return  create the event / run the command (an input with no date in it
            opens the full editor with the title filled in)
    Esc     close

  This component only parses and previews; the page creates the event or runs
  the command (onSubmit), so all saving still goes through one place.
-->
<script lang="ts">
  import { addDays, formatDayHeading, formatLongDate, formatTime, nowMinutes, pad } from "$lib/dates";
  import { parseQuickAdd, type QuickAddResult } from "$lib/quickAdd";
  import type { Calendar, ISODate, Label } from "$lib/types";

  interface Props {
    calendars: Calendar[];
    labels: Label[];
    today: ISODate;
    weekStartsOn: number;
    onSubmit: (result: QuickAddResult) => void;
    onClose: () => void;
  }
  let { calendars, labels, today, weekStartsOn, onSubmit, onClose }: Props = $props();

  let text = $state("");
  let result = $derived.by(() => {
    const n = nowMinutes();
    return parseQuickAdd(text, {
      today,
      now: `${pad(Math.floor(n / 60))}:${pad(n % 60)}`,
      weekStartsOn,
      calendars: calendars.filter((c) => !c.hidden).concat(calendars.filter((c) => c.hidden)),
      labels,
    });
  });
  let defaultCalendar = $derived(calendars.find((c) => !c.hidden) ?? calendars[0]);

  function focus(node: HTMLInputElement) {
    node.focus();
  }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      onClose();
    } else if (e.key === "Enter" && !e.isComposing) {
      e.preventDefault();
      if (result.kind !== "empty" && result.kind !== "invalid") onSubmit(result);
    }
  }

  const VIEW_NAMES = { month: "Month", week: "Week", day: "Day", agenda: "Agenda" };

  function when(start: string, end: string, allDay: boolean): string {
    if (allDay) {
      const last = addDays(end, -1);
      return last > start ? `${formatDayHeading(start)} – ${formatDayHeading(last, true)} · all day` : `${formatLongDate(start)} · all day`;
    }
    const sameDay = start.slice(0, 10) === end.slice(0, 10);
    return sameDay
      ? `${formatLongDate(start.slice(0, 10))} · ${formatTime(start)} – ${formatTime(end)}`
      : `${formatDayHeading(start.slice(0, 10))} ${formatTime(start)} – ${formatDayHeading(end.slice(0, 10))} ${formatTime(end)}`;
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="backdrop" onclick={onClose}></div>
<div class="bar" role="dialog" aria-label="Quick add">
  <input
    type="text"
    bind:value={text}
    use:focus
    onkeydown={onKeydown}
    placeholder="Lunch with Sam fri 13:00 #personal @Café Nero"
    aria-label="Quick add: describe an event, or type a command"
    aria-describedby="qa-preview"
    spellcheck="false"
    autocomplete="off"
  />
  <div id="qa-preview" class="preview" aria-live="polite">
    {#if result.kind === "empty"}
      <p class="hint">Type an event — “Dentist tomorrow 9:30 for 45m”, “Standup every weekday 09:00 #work”,
        “Holiday 23 Dec – 2 Jan” — or a command: “go to 4 March”, “week”, “today”.</p>
    {:else if result.kind === "invalid"}
      <p class="warn">{result.message}</p>
    {:else if result.kind === "today"}
      <p><span class="verb">Go to</span> today, {formatLongDate(today)}</p>
    {:else if result.kind === "view"}
      <p><span class="verb">Switch to</span> {VIEW_NAMES[result.view]} view</p>
    {:else if result.kind === "goto"}
      <p><span class="verb">Go to</span> {formatLongDate(result.date)}</p>
    {:else}
      {@const d = result.draft}
      {@const cal = calendars.find((c) => c.id === d.calendarId) ?? defaultCalendar}
      {#if !d.dated}
        <p class="title">{d.title || "Untitled"}</p>
        <p class="hint">No date or time found — Return opens the editor with this title.</p>
      {:else}
        <dl>
          <dt>New</dt>
          <dd class="title"><span class="glyph" aria-hidden="true">{cal?.glyph}</span> {d.title || "Untitled"}</dd>
          <dt>When</dt>
          <dd>{when(d.start, d.end, d.allDay)}</dd>
          {#if d.repeatText}<dt>Repeats</dt><dd>{d.repeatText}</dd>{/if}
          {#if d.location}<dt>Where</dt><dd>{d.location}</dd>{/if}
          <dt>Calendar</dt>
          <dd>{cal?.name ?? "—"}{#if !d.calendarId}<span class="muted"> (default)</span>{/if}</dd>
          {#if d.labelIds.length}
            <dt>Labels</dt>
            <dd>{d.labelIds.map((id) => labels.find((l) => l.id === id)?.name).join(", ")}</dd>
          {/if}
        </dl>
        {#if d.unknownTags.length}
          <p class="warn">No calendar or label called {d.unknownTags.map((t) => `#${t}`).join(", ")} — ignored.</p>
        {/if}
        <p class="hint">Return to create · Esc to close</p>
      {/if}
    {/if}
  </div>
</div>

<style>
  .backdrop {
    position: fixed;
    inset: 0;
    z-index: 20;
  }
  .bar {
    position: fixed;
    z-index: 21;
    top: 72px;
    left: 50%;
    transform: translateX(-50%);
    width: min(620px, calc(100vw - 48px));
    background: var(--color-surface);
    border: var(--size-hairline) solid var(--color-ink);
    border-radius: var(--shape-radius-large);
    box-shadow: var(--shape-shadow);
    padding: var(--space-3) var(--space-4) var(--space-3);
  }
  input {
    font-family: var(--font-family-display);
    font-size: var(--font-size-section);
    border-bottom-color: var(--color-ink) !important;
  }
  .preview {
    padding-top: var(--space-3);
    font-size: var(--font-size-small);
    min-height: 3em;
  }
  p {
    margin: 0 0 var(--space-1);
  }
  dl {
    display: grid;
    grid-template-columns: 5.5em 1fr;
    gap: 2px var(--space-3);
    margin: 0 0 var(--space-2);
  }
  dt {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
    align-self: baseline;
  }
  dd {
    margin: 0;
  }
  .title {
    font-family: var(--font-family-display);
    font-size: var(--font-size-body);
  }
  .glyph {
    font-size: 0.85em;
  }
  .verb,
  .muted {
    color: var(--color-ink-secondary);
  }
  .hint {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
  }
  /* Warnings stay in ink (accent is reserved), marked with a rule. */
  .warn {
    padding-left: var(--space-2);
    border-left: 2px solid var(--color-ink);
  }
</style>
