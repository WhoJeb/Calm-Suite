<!--
  The full editor: a sheet that slides over the right of the window.

  New event: opened from "More options", N, or quick add without a date;
  `prefill` fills the form. Edit: the form shows the occurrence's effective
  fields (Rust: get_occurrence); Save sends only what changed. For a repeating
  event the page asks which occurrences (This / This and following / All) —
  the editor hands its changes up with onSave and the page does the rest.

  Moving the start keeps the length (the end moves with it). The repeat menu
  offers presets for the start date and "Custom…" (RepeatDialog).
-->
<script lang="ts" module>
  /** Values to start a NEW event with. Times "YYYY-MM-DD[THH:MM[:SS]]"; all-day end exclusive. */
  export interface EditorPrefill {
    title?: string;
    allDay?: boolean;
    start?: string;
    end?: string;
    location?: string;
    description?: string;
    calendarId?: string | null;
    labelIds?: string[];
    rrule?: string | null;
    reminders?: number[];
    attendees?: { name: string; email: string }[];
    timezone?: string | null;
  }

  export type EditorResult =
    | { kind: "create"; input: import("$lib/types").EventInput }
    | { kind: "edit"; detail: import("$lib/types").OccurrenceDetail; changes: import("$lib/types").EventChanges; repeatChanged: boolean };
</script>

<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { addDays, formatLongDate, fromNaiveMinutes, naiveMinutes, normalizeTime24, viewerTimeZone } from "$lib/dates";
  import { errorText } from "$lib/errorText";
  import { describeRule, followStart, repeatPresets } from "$lib/rrule";
  import type { Attendee, Calendar, EditorTarget, EventChanges, EventInput, OccurrenceDetail } from "$lib/types";
  import Icon from "./Icon.svelte";
  import RepeatDialog from "./RepeatDialog.svelte";
  import { REMINDER_CHOICES, reminderWords } from "./look";

  interface Props {
    target: EditorTarget;
    calendars: Calendar[];
    defaultCalendarId: string | null;
    defaultLength: number;
    prefill?: EditorPrefill | null;
    onSave: (r: EditorResult) => void;
    onDelete: (detail: OccurrenceDetail) => void;
    onClose: () => void;
  }
  let { target, calendars, defaultCalendarId, defaultLength, prefill = null, onSave, onDelete, onClose }: Props = $props();

  const allZones: string[] = (Intl as unknown as { supportedValuesOf?: (k: string) => string[] }).supportedValuesOf?.("timeZone") ?? [];

  let loading = $state(true);
  let error = $state("");
  let detail = $state<OccurrenceDetail | null>(null);

  let title = $state("");
  let description = $state("");
  let location = $state("");
  let allDay = $state(false);
  let startDate = $state("");
  let startTime = $state("09:00");
  let endDate = $state(""); // INCLUSIVE for all-day events
  let endTime = $state("10:00");
  let timezone = $state(viewerTimeZone());
  let zoneText = $state("");
  let calendarId = $state("");
  let attendees: Attendee[] = $state([]);
  let reminders: number[] = $state([]);
  let rrule = $state<string | null>(null);
  let initialRule = $state<string | null>(null);
  let customOpen = $state(false);
  let addingReminder = $state(false);

  let isEdit = $derived(target.kind === "edit");
  let presets = $derived(repeatPresets(startDate || "2000-01-01"));
  let repeatKey = $derived(presets.find((p) => p.rule === rrule)?.key ?? "custom");

  const firstCalendar = () =>
    calendars.find((c) => c.id === defaultCalendarId && !c.hidden) ?? calendars.find((c) => !c.hidden) ?? calendars[0];

  onMount(async () => {
    try {
      if (target.kind === "new") {
        const cal = firstCalendar();
        startDate = endDate = target.date;
        const end = naiveMinutes(`${target.date}T09:00`) + defaultLength;
        endTime = fromNaiveMinutes(end).slice(11, 16);
        calendarId = cal?.id ?? "";
        reminders = [...(cal?.default_reminders ?? [])];
        if (prefill) applyPrefill(prefill);
      } else {
        const d = await api.getOccurrence(target.occ.event_id, target.occ.recurrence_id);
        detail = d;
        title = d.title;
        description = d.description;
        location = d.location;
        allDay = d.all_day;
        startDate = d.start.slice(0, 10);
        endDate = d.all_day ? addDays(d.end.slice(0, 10), -1) : d.end.slice(0, 10);
        if (!d.all_day) {
          startTime = d.start.slice(11, 16);
          endTime = d.end.slice(11, 16);
        }
        timezone = d.timezone ?? viewerTimeZone();
        calendarId = d.calendar_id;
        attendees = d.attendees.map((a) => ({ ...a }));
        reminders = [...d.reminders];
        rrule = initialRule = d.rrule;
      }
      zoneText = timezone.replaceAll("_", " ");
    } catch (e) {
      error = errorText(e);
    }
    loading = false;
  });

  function applyPrefill(p: EditorPrefill) {
    if (p.title !== undefined) title = p.title;
    if (p.location !== undefined) location = p.location;
    if (p.description !== undefined) description = p.description;
    if (p.allDay !== undefined) allDay = p.allDay;
    if (p.start) {
      startDate = p.start.slice(0, 10);
      if (p.start.length > 10) startTime = p.start.slice(11, 16);
    }
    if (p.end) {
      const endDay = p.end.slice(0, 10);
      endDate = allDay ? (endDay > startDate ? addDays(endDay, -1) : startDate) : endDay;
      if (p.end.length > 10) endTime = p.end.slice(11, 16);
    } else if (p.start) {
      endDate = startDate;
    }
    const cal = p.calendarId ? calendars.find((c) => c.id === p.calendarId) : undefined;
    if (cal) {
      calendarId = cal.id;
      reminders = [...cal.default_reminders];
    }
    if (p.reminders) reminders = [...p.reminders];
    if (p.attendees) attendees = p.attendees.map((a) => ({ ...a }));
    if (p.timezone) timezone = p.timezone;
    if (p.rrule !== undefined) rrule = p.rrule;
  }

  function focusOnMount(node: HTMLInputElement) {
    if (target.kind === "new") node.focus();
  }

  // ---- keeping times sensible ----
  let lastStart = { date: "", time: "" };
  $effect(() => {
    if (!loading && !lastStart.date) lastStart = { date: startDate, time: startTime };
  });
  /** The start moved: move the end by as much, and let a preset repeat follow the date. */
  function startChanged() {
    const t = normalizeTime24(startTime);
    if (!startDate || (!allDay && !t)) return;
    if (t) startTime = t;
    const before = naiveMinutes(`${lastStart.date}T${allDay ? "00:00" : lastStart.time}`);
    const after = naiveMinutes(`${startDate}T${allDay ? "00:00" : startTime}`);
    const delta = after - before;
    if (delta && endDate) {
      const end = fromNaiveMinutes(naiveMinutes(`${endDate}T${allDay ? "00:00" : endTime}`) + delta);
      endDate = end.slice(0, 10);
      if (!allDay) endTime = end.slice(11, 16);
    }
    if (lastStart.date !== startDate) rrule = followStart(rrule, lastStart.date, startDate);
    lastStart = { date: startDate, time: startTime };
  }

  function chooseZone() {
    const typed = zoneText.trim().replaceAll(" ", "_");
    const exact = allZones.find((z) => z.toLowerCase() === typed.toLowerCase());
    const loose = exact ?? allZones.find((z) => z.toLowerCase().endsWith("/" + typed.toLowerCase()));
    if (loose) timezone = loose;
    zoneText = timezone.replaceAll("_", " ");
  }

  function onRepeatChange(e: Event) {
    const key = (e.currentTarget as HTMLSelectElement).value;
    if (key === "custom") return;
    if (key === "__custom") {
      customOpen = true;
      (e.currentTarget as HTMLSelectElement).value = repeatKey;
      return;
    }
    rrule = presets.find((p) => p.key === key)?.rule ?? null;
  }

  function onCalendarChange() {
    // A new event takes the new calendar's default reminders.
    if (!isEdit) reminders = [...(calendars.find((c) => c.id === calendarId)?.default_reminders ?? reminders)];
  }

  // ---- building the result ----
  function formTimes(): { start: string; end: string } {
    if (allDay) {
      const last = endDate < startDate ? startDate : endDate;
      return { start: startDate, end: addDays(last, 1) };
    }
    return { start: `${startDate}T${startTime}:00`, end: `${endDate}T${endTime}:00` };
  }
  const cleanAttendees = () =>
    attendees.map((a) => ({ name: a.name.trim(), email: a.email.trim() })).filter((a) => a.name || a.email);

  function newInput(): EventInput {
    const { start, end } = formTimes();
    return {
      calendar_id: calendarId,
      title: title.trim() || "Untitled",
      description,
      location: location.trim(),
      all_day: allDay,
      start,
      end,
      timezone: allDay ? null : timezone,
      rrule,
      exdates: [],
      label_ids: prefill?.labelIds ?? [],
      attendees: cleanAttendees(),
      reminders,
    };
  }

  function changes(d: OccurrenceDetail): EventChanges {
    const { start, end } = formTimes();
    const c: EventChanges = {};
    const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);
    const t = title.trim() || "Untitled";
    if (t !== d.title) c.title = t;
    if (description !== d.description) c.description = description;
    if (location.trim() !== d.location) c.location = location.trim();
    if (calendarId !== d.calendar_id) c.calendar_id = calendarId;
    if (allDay !== d.all_day) c.all_day = allDay;
    if (start !== d.start) c.start = start;
    if (end !== d.end) c.end = end;
    if (!allDay && timezone !== d.timezone) c.timezone = timezone;
    if (rrule !== initialRule) c.rrule = rrule;
    const people = cleanAttendees();
    if (!same(people, d.attendees)) c.attendees = people;
    if (!same(reminders, d.reminders)) c.reminders = reminders;
    return c;
  }

  function save() {
    error = "";
    if (!allDay) {
      const s = normalizeTime24(startTime);
      const e = normalizeTime24(endTime);
      if (!s || !e) {
        error = "Times are 24-hour, like 09:30 or 14:00.";
        return;
      }
      startTime = s;
      endTime = e;
    }
    const { start, end } = formTimes();
    if (!allDay && end <= start) {
      error = "The event ends before it starts.";
      return;
    }
    if (!calendarId) {
      error = "Choose a calendar.";
      return;
    }
    if (!detail) {
      onSave({ kind: "create", input: newInput() });
      return;
    }
    const c = changes(detail);
    if (Object.keys(c).length === 0) {
      onClose();
      return;
    }
    onSave({ kind: "edit", detail, changes: c, repeatChanged: rrule !== initialRule });
  }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "Enter" && (e.metaKey || e.ctrlKey)) {
      e.preventDefault();
      save();
    }
  }

  function addReminder(m: number) {
    if (!reminders.includes(m)) reminders = [...reminders, m].sort((a, b) => a - b);
    addingReminder = false;
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="scrim" onclick={onClose}></div>
<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<div class="sheet" role="dialog" tabindex="-1" aria-modal="true" aria-label={isEdit ? "Edit event" : "New event"} onkeydown={onKeydown}>
  <header>
    <button class="icon-btn" onclick={onClose} aria-label="Close" title="Close (Esc)"><Icon name="close" /></button>
    <span class="what">{isEdit ? "Edit event" : "New event"}</span>
    <button class="btn primary" onclick={save} disabled={loading} title="Save (⌘Return)">Save</button>
  </header>

  {#if loading}
    <p class="muted pad">Loading…</p>
  {:else}
    <form onsubmit={(e) => { e.preventDefault(); save(); }}>
      <input class="title" type="text" placeholder="Add title" bind:value={title} use:focusOnMount aria-label="Title" />
      {#if detail?.is_recurring && detail.recurrence_id}
        <p class="muted small">Repeating event · editing the one on {formatLongDate(detail.recurrence_id.slice(0, 10))}</p>
      {/if}

      <div class="cols">
        <div class="col">
          <label class="row switch-row">
            <span>All day</span>
            <input type="checkbox" class="switch" role="switch" bind:checked={allDay} onchange={() => (lastStart = { date: startDate, time: startTime })} />
          </label>

          <div class="row when">
            <span class="lbl">Starts</span>
            <input type="date" bind:value={startDate} onchange={startChanged} aria-label="Start date" required />
            {#if !allDay}<input type="text" class="time" inputmode="numeric" maxlength="5" placeholder="09:00" bind:value={startTime} onblur={startChanged} aria-label="Start time" />{/if}
          </div>
          <div class="row when">
            <span class="lbl">Ends</span>
            <input type="date" bind:value={endDate} min={startDate} aria-label="End date" required />
            {#if !allDay}<input type="text" class="time" inputmode="numeric" maxlength="5" placeholder="10:00" bind:value={endTime} onblur={() => (endTime = normalizeTime24(endTime) ?? endTime)} aria-label="End time" />{/if}
          </div>

          {#if !allDay}
            <label class="row icon-row">
              <Icon name="globe" size={18} />
              <input type="text" list="zones" bind:value={zoneText} onchange={chooseZone} onblur={chooseZone} aria-label="Time zone" spellcheck="false" />
              <datalist id="zones">{#each allZones as z (z)}<option value={z.replaceAll("_", " ")}></option>{/each}</datalist>
            </label>
          {/if}

          <label class="row icon-row">
            <Icon name="repeat" size={18} />
            <select value={repeatKey} onchange={onRepeatChange} aria-label="Repeat">
              {#each presets as p (p.key)}<option value={p.key}>{p.label}</option>{/each}
              {#if repeatKey === "custom"}<option value="custom">{describeRule(rrule, startDate)}</option>{/if}
              <option value="__custom">Custom…</option>
            </select>
          </label>
          {#if rrule && repeatKey === "custom"}
            <button type="button" class="link" onclick={() => (customOpen = true)}>Change custom repeat</button>
          {/if}

          <label class="row icon-row">
            <span class="dot big" style:--c={calendars.find((c) => c.id === calendarId)?.colour}></span>
            <select bind:value={calendarId} onchange={onCalendarChange} aria-label="Calendar">
              {#each calendars as c (c.id)}<option value={c.id}>{c.name}{c.hidden ? " (hidden)" : ""}</option>{/each}
            </select>
          </label>
        </div>

        <div class="col">
          <label class="row icon-row">
            <Icon name="pin" size={18} />
            <input type="text" placeholder="Add location" bind:value={location} aria-label="Location" />
          </label>

          <div class="block">
            <div class="block-head"><Icon name="bell" size={18} /><span>Reminders</span></div>
            {#each reminders as m (m)}
              <div class="item">
                <span>{reminderWords(m)}</span>
                <button type="button" class="icon-btn small" onclick={() => (reminders = reminders.filter((x) => x !== m))} aria-label="Remove reminder"><Icon name="close" size={14} /></button>
              </div>
            {/each}
            {#if addingReminder}
              <!-- svelte-ignore a11y_autofocus -->
              <select autofocus onchange={(e) => addReminder(Number(e.currentTarget.value))} onblur={() => (addingReminder = false)} aria-label="Add reminder">
                <option value="" selected disabled>Choose…</option>
                {#each REMINDER_CHOICES.filter((m) => !reminders.includes(m)) as m (m)}<option value={m}>{allDay && m >= 1440 ? `${reminderWords(m)} at 09:00` : reminderWords(m)}</option>{/each}
              </select>
            {:else}
              <button type="button" class="link" onclick={() => (addingReminder = true)}>+ Add reminder</button>
            {/if}
          </div>

          <div class="block">
            <div class="block-head"><Icon name="people" size={18} /><span>Guests</span></div>
            {#each attendees as a, i (i)}
              <div class="person">
                <input type="text" placeholder="Name" bind:value={a.name} aria-label="Name" />
                <input type="email" placeholder="Email" bind:value={a.email} aria-label="Email" />
                <button type="button" class="icon-btn small" onclick={() => (attendees = attendees.filter((_, j) => j !== i))} aria-label="Remove guest"><Icon name="close" size={14} /></button>
              </div>
            {/each}
            <button type="button" class="link" onclick={() => (attendees = [...attendees, { name: "", email: "" }])}>+ Add guest</button>
          </div>

          <div class="block">
            <div class="block-head"><Icon name="notes" size={18} /><span>Notes</span></div>
            <textarea rows="5" bind:value={description} aria-label="Notes" placeholder="Add notes"></textarea>
          </div>
        </div>
      </div>

      {#if error}<p class="error" role="alert">{error}</p>{/if}

      {#if detail}
        <div class="foot">
          <button type="button" class="btn danger" onclick={() => detail && onDelete(detail)}><Icon name="trash" size={16} />Delete event</button>
        </div>
      {/if}
      <button type="submit" hidden>Save</button>
    </form>
  {/if}
</div>

{#if customOpen}
  <RepeatDialog start={startDate} rule={rrule} onDone={(r) => { rrule = r; customOpen = false; }} onCancel={() => (customOpen = false)} />
{/if}

<style>
  .scrim {
    z-index: 30;
  }
  .sheet {
    position: fixed;
    top: 0;
    right: 0;
    bottom: 0;
    width: min(700px, 100vw - 120px);
    z-index: 31;
    background: var(--color-surface);
    border-left: 1px solid var(--color-hairline);
    box-shadow: -24px 0 60px rgba(0, 0, 0, 0.3);
    display: flex;
    flex-direction: column;
    animation: slide 160ms ease-out;
  }
  @keyframes slide {
    from {
      transform: translateX(40px);
      opacity: 0;
    }
  }
  header {
    flex: none;
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 46px 22px 10px 14px;
  }
  .what {
    flex: 1;
    font-weight: 700;
    font-size: 15px;
  }
  .pad {
    padding: 22px;
  }
  form {
    flex: 1;
    overflow-y: auto;
    padding: 4px 26px 26px;
  }
  .title {
    font-size: 28px;
    font-weight: 800;
    letter-spacing: -0.02em;
    border: 0;
    background: none;
    padding: 6px 0 10px;
    border-bottom: 1px solid var(--color-hairline);
    border-radius: 0;
    margin-bottom: 6px;
  }
  .title:focus {
    box-shadow: none;
    border-color: var(--color-accent);
  }
  .small {
    font-size: 12px;
    margin: 4px 0 0;
  }
  .cols {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    gap: 26px;
    margin-top: 14px;
  }
  .row {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 44px;
  }
  .switch-row {
    justify-content: space-between;
    font-weight: 600;
    cursor: pointer;
  }
  .lbl {
    width: 46px;
    flex: none;
    color: var(--color-ink-secondary);
    font-size: 13px;
  }
  .when input[type="date"] {
    flex: 1;
  }
  .time {
    width: 72px;
    flex: none;
    text-align: center;
    font-variant-numeric: tabular-nums;
  }
  .icon-row :global(svg) {
    flex: none;
    color: var(--color-ink-secondary);
  }
  .dot.big {
    width: 14px;
    height: 14px;
    margin: 0 2px;
  }
  .link {
    color: var(--color-accent-strong);
    font-weight: 600;
    font-size: 13px;
    padding: 6px 0;
  }
  .block {
    margin-top: 10px;
  }
  .block:first-of-type {
    margin-top: 4px;
  }
  .block-head {
    display: flex;
    align-items: center;
    gap: 10px;
    color: var(--color-ink-secondary);
    font-size: 13px;
    font-weight: 600;
    margin: 8px 0 4px;
  }
  .item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 6px 10px;
    margin: 4px 0;
    border-radius: 8px;
    background: var(--color-background);
    font-size: 14px;
  }
  .person {
    display: grid;
    grid-template-columns: 1fr 1.3fr auto;
    gap: 6px;
    margin: 4px 0;
    align-items: center;
  }
  .error {
    color: #e5747a;
    margin: 14px 0 0;
  }
  .foot {
    margin-top: 24px;
    padding-top: 14px;
    border-top: 1px solid var(--color-hairline);
  }
</style>
