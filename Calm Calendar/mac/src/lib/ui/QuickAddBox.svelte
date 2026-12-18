<!--
  The "New event" box in the header (⌘K focuses it). Typing is parsed on every
  keystroke by $lib/quickAdd (on this Mac) and a card under the box shows
  exactly what Return will do:

    Return  add the event / run the command ("today", "week", "go to 4 March").
            Text with no date or time opens the full editor with the title.
    Esc     clear and leave the box

  This component only parses and previews; the page saves (onSubmit).
-->
<script lang="ts">
  import { addDays, formatTime, nowMinutes, pad } from "$lib/dates";
  import { parseQuickAdd, type QuickAddResult } from "$lib/quickAdd";
  import type { Calendar, ISODate, Label } from "$lib/types";
  import Icon from "./Icon.svelte";
  import { reminderWords, shortDate } from "./look";

  interface Props {
    calendars: Calendar[];
    labels: Label[];
    today: ISODate;
    weekStartsOn: number;
    defaultCalendar: Calendar | undefined;
    onSubmit: (result: QuickAddResult) => void;
  }
  let { calendars, labels, today, weekStartsOn, defaultCalendar, onSubmit }: Props = $props();

  let text = $state("");
  let focused = $state(false);
  let input: HTMLInputElement | undefined = $state();

  export function focus() {
    input?.focus();
    input?.select();
  }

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

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      text = "";
      input?.blur();
    } else if (e.key === "Enter" && !e.isComposing) {
      e.preventDefault();
      if (result.kind === "empty" || result.kind === "invalid") return;
      onSubmit(result);
      text = "";
      input?.blur();
    }
  }

  const VIEW_NAMES = { month: "Month", week: "Week", day: "Day", agenda: "Agenda" };

  function when(start: string, end: string, allDay: boolean): string {
    if (allDay) {
      const last = addDays(end, -1);
      return last > start ? `${shortDate(start)} – ${shortDate(last)} · all day` : `${shortDate(start)} · all day`;
    }
    const sameDay = start.slice(0, 10) === end.slice(0, 10);
    return sameDay
      ? `${shortDate(start.slice(0, 10))} · ${formatTime(start)} – ${formatTime(end)}`
      : `${shortDate(start.slice(0, 10))} ${formatTime(start)} – ${shortDate(end.slice(0, 10))} ${formatTime(end)}`;
  }
</script>

<div class="qa" class:open={focused && text.trim() !== ""}>
  <label class="box">
    <Icon name="plus" size={18} stroke={2.2} />
    <input
      bind:this={input}
      bind:value={text}
      onkeydown={onKeydown}
      onfocus={() => (focused = true)}
      onblur={() => (focused = false)}
      placeholder="New event: dentist tue 2pm #Personal"
      aria-label="New event: describe it, or type a command"
      aria-describedby="qa-card"
      spellcheck="false"
      autocomplete="off"
    />
    <kbd>⌘K</kbd>
  </label>

  {#if focused && text.trim()}
    <div id="qa-card" class="card" aria-live="polite">
      {#if result.kind === "invalid"}
        <p class="warn">{result.message}</p>
      {:else if result.kind === "today"}
        <p class="eyebrow">Return will</p>
        <p class="big">Go to today</p>
      {:else if result.kind === "view"}
        <p class="eyebrow">Return will</p>
        <p class="big">Switch to {VIEW_NAMES[result.view]}</p>
      {:else if result.kind === "goto"}
        <p class="eyebrow">Return will</p>
        <p class="big">Go to {shortDate(result.date, true)}</p>
      {:else if result.kind === "event"}
        {@const d = result.draft}
        {@const cal = calendars.find((c) => c.id === d.calendarId) ?? defaultCalendar}
        {#if !d.dated}
          <p class="eyebrow">Return will open</p>
          <p class="big">{d.title || "Untitled"}</p>
          <p class="hint">No date or time yet: Return opens the full editor with this title.</p>
        {:else}
          <p class="eyebrow">Return will add</p>
          <p class="big">{d.title || "Untitled"}</p>
          <dl>
            <dt>When</dt>
            <dd><span class="chip">{when(d.start, d.end, d.allDay)}</span></dd>
            {#if d.repeatText}<dt>Repeats</dt><dd>{d.repeatText}</dd>{/if}
            {#if d.location}<dt>Where</dt><dd><span class="chip">@{d.location}</span></dd>{/if}
            <dt>Calendar</dt>
            <dd><span class="chip"><span class="dot" style:--c={cal?.colour}></span>{cal?.name ?? "None"}</span>
              {#if !d.calendarId}<span class="muted">{" · default"}</span>{/if}</dd>
            {#if cal?.default_reminders.length}
              <dt>Reminder</dt>
              <dd>{cal.default_reminders.map(reminderWords).join(", ")}<span class="muted">{" · calendar default"}</span></dd>
            {/if}
          </dl>
          {#if d.unknownTags.length}
            <p class="warn">No calendar called {d.unknownTags.map((t) => `#${t}`).join(", ")}, so it's ignored.</p>
          {/if}
        {/if}
      {/if}
      <p class="keys"><kbd>Return</kbd> add · <kbd>Esc</kbd> close · also “every 2 weeks”, “23 Dec – 2 Jan”, “for 45m”, “#calendar”, “@place”</p>
    </div>
  {/if}
</div>

<style>
  .qa {
    position: relative;
    flex: 0 1 480px;
    min-width: 170px;
  }
  .box {
    height: 46px;
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 0 12px;
    border-radius: 12px;
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
    color: var(--color-accent-strong);
    cursor: text;
  }
  .box:focus-within {
    border-color: var(--color-accent);
    box-shadow: var(--shape-glow);
  }
  input {
    flex: 1;
    min-width: 0;
    background: none;
    border: 0;
    padding: 0;
    font-size: 15px;
    color: var(--color-ink);
  }
  input:focus {
    box-shadow: none;
  }
  kbd {
    font: 500 12px var(--font-family-body);
    color: var(--color-ink-secondary);
    border: 1px solid var(--color-hairline);
    border-radius: 6px;
    padding: 1px 6px;
    white-space: nowrap;
  }
  .card {
    position: absolute;
    top: calc(100% + 8px);
    left: 0;
    width: max(100%, 420px);
    z-index: 40;
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
    border-radius: 14px;
    box-shadow: 0 18px 50px rgba(0, 0, 0, 0.35);
    padding: 16px 18px 12px;
  }
  .big {
    margin: 4px 0 10px;
    font-size: 20px;
    font-weight: 800;
    letter-spacing: -0.01em;
  }
  .eyebrow {
    margin: 0;
  }
  dl {
    display: grid;
    grid-template-columns: 84px 1fr;
    row-gap: 8px;
    margin: 0 0 10px;
    align-items: center;
  }
  dt {
    color: var(--color-ink-secondary);
    font-size: 13px;
  }
  dd {
    margin: 0;
    font-size: 14px;
  }
  .chip {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 2px 8px;
    border-radius: 6px;
    background: var(--color-segment-active);
    color: var(--color-accent-strong);
    font-weight: 600;
    font-size: 13px;
  }
  .hint,
  .keys {
    color: var(--color-ink-secondary);
    font-size: 12px;
    margin: 0;
  }
  .keys {
    border-top: 1px solid var(--color-hairline);
    padding-top: 10px;
    margin-top: 4px;
  }
  .keys kbd {
    font-size: 11px;
  }
  .warn {
    margin: 0 0 8px;
    color: #e5747a;
    font-size: 13px;
  }
</style>
