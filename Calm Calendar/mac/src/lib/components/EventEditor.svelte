<!--
  The event editor: a flat side panel on the right.

  - New event: opened by clicking an empty part of a day (or pressing N).
    `prefill` can fill in the form first: a time slot clicked in the Week/Day
    grid, or what the ⌘K bar understood when it found no date.
  - Edit: opened by clicking an event. The form shows that occurrence's
    effective fields (Rust: get_occurrence). On Save the editor sends only the
    fields that changed, plus a scope; for a repeating event Save and Delete
    first ask "This event / This and following / All events".
    What each scope means (overrides, splitting the series, moving the series
    with its exceptions, rule shifts) is decided in Rust: series_edit.rs.
  - Esc while that question is showing closes just the question (the window's
    Esc handler ignores events we have already handled: defaultPrevented).

  All saving goes through $lib/api.ts; the Rust side validates and stores.
-->
<script lang="ts" module>
  /** Values to start a NEW event with (all optional). Times: "YYYY-MM-DD[THH:MM[:SS]]"; all-day end exclusive. */
  export interface EditorPrefill {
    title?: string;
    allDay?: boolean;
    start?: string;
    end?: string;
    location?: string;
    calendarId?: string | null;
    labelIds?: string[];
    rrule?: string | null;
  }
</script>

<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { addDays, formatLongDate, viewerTimeZone, normalizeTime24 } from "$lib/dates";
  import { optionKeyFor, repeatOptions, ruleForKey } from "$lib/repeat";
  import type { Attendee, Calendar, EditorTarget, EventChanges, EventInput, Label, OccurrenceDetail, Scope } from "$lib/types";

  interface Props {
    target: EditorTarget;
    calendars: Calendar[];
    labels: Label[];
    onClose: () => void;
    onSaved: () => void;
    prefill?: EditorPrefill | null;
  }
  let { target, calendars, labels, onClose, onSaved, prefill = null }: Props = $props();

  const REMINDER_CHOICES: [number, string][] = [
    [0, "At start"], [5, "5 minutes before"], [10, "10 minutes before"], [15, "15 minutes before"],
    [30, "30 minutes before"], [60, "1 hour before"], [120, "2 hours before"], [1440, "1 day before"],
    [10080, "1 week before"],
  ];
  const reminderLabel = (m: number) =>
    REMINDER_CHOICES.find(([v]) => v === m)?.[1] ?? `${m} minutes before`;

  const allZones: string[] = (Intl as unknown as { supportedValuesOf?: (k: string) => string[] }).supportedValuesOf?.("timeZone") ?? [];

  // ---- form state ----
  let loading = $state(true);
  let error = $state("");
  let detail = $state<OccurrenceDetail | null>(null); // the occurrence being edited

  let title = $state("");
  let description = $state("");
  let location = $state("");
  let allDay = $state(false);
  let startDate = $state("");
  let startTime = $state("09:00");
  let endDate = $state(""); // shown INCLUSIVE for all-day events
  let endTime = $state("10:00");
  let timezone = $state(viewerTimeZone());
  let zoneFilter = $state("");
  let calendarId = $state("");
  let labelIds: string[] = $state([]);
  let attendees: Attendee[] = $state([]);
  let reminders: number[] = $state([]);
  let repeatKey = $state("none");
  let initialRepeatKey = $state("none");
  let existingRule = $state<string | null>(null);

  /** Which confirmation row is showing instead of the normal buttons. */
  let asking = $state<"save" | "delete" | null>(null);

  let isEdit = $derived(target.kind === "edit");
  let isRecurring = $derived(!!detail?.is_recurring);
  let options = $derived(repeatOptions(startDate || "2000-01-01", existingRule));
  let repeatChanged = $derived(repeatKey !== initialRepeatKey);
  /** Zones matching the filter; the chosen zone always stays in the list. */
  let zones = $derived.by(() => {
    const q = zoneFilter.trim().toLowerCase().replaceAll(" ", "_");
    const list = q ? allZones.filter((z) => z.toLowerCase().includes(q)) : allZones;
    return list.includes(timezone) ? list : [timezone, ...list];
  });

  onMount(async () => {
    try {
      if (target.kind === "new") {
        const visible = calendars.find((c) => !c.hidden) ?? calendars[0];
        startDate = endDate = target.date;
        calendarId = visible?.id ?? "";
        reminders = [...(visible?.default_reminders ?? [])];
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
        labelIds = [...d.label_ids];
        attendees = d.attendees.map((a) => ({ ...a }));
        reminders = [...d.reminders];
        existingRule = d.rrule;
        repeatKey = initialRepeatKey = optionKeyFor(startDate, d.rrule);
      }
    } catch (e) {
      error = String(e);
    }
    loading = false;
  });

  // Esc closes the scope question first. Capture phase, so this runs before
  // the window-level handler in +page.svelte, which skips defaultPrevented events.
  onMount(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape" && asking) {
        e.preventDefault();
        asking = null;
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => window.removeEventListener("keydown", onKey, true);
  });

  function applyPrefill(p: EditorPrefill) {
    if (p.title !== undefined) title = p.title;
    if (p.location !== undefined) location = p.location;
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
    if (p.labelIds) labelIds = [...p.labelIds];
    if (p.rrule) {
      existingRule = p.rrule;
      repeatKey = optionKeyFor(startDate, p.rrule);
    }
  }

  // ---- helpers ----
  /** Svelte "action": runs when the element appears; puts the cursor in the title. */
  function focusOnMount(node: HTMLInputElement) {
    node.focus();
  }

  function formTimes(): { start: string; end: string } {
    if (allDay) {
      const last = endDate < startDate ? startDate : endDate;
      return { start: startDate, end: addDays(last, 1) }; // stored end is exclusive
    }
    return { start: `${startDate}T${startTime}:00`, end: `${endDate}T${endTime}:00` };
  }

  function cleanAttendees(): Attendee[] {
    return attendees.filter((a) => a.name.trim() || a.email.trim());
  }

  function newInput(): EventInput {
    const { start, end } = formTimes();
    return {
      calendar_id: calendarId,
      title: title.trim() || "Untitled",
      description,
      location,
      all_day: allDay,
      start,
      end,
      timezone: allDay ? null : timezone,
      rrule: ruleForKey(startDate, repeatKey, existingRule),
      exdates: [],
      label_ids: labelIds,
      attendees: cleanAttendees(),
      reminders,
    };
  }

  /** Only what the user changed, compared with the occurrence as loaded. Rust does the rest. */
  function changes(d: OccurrenceDetail): EventChanges {
    const { start, end } = formTimes();
    const c: EventChanges = {};
    const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);
    const t = title.trim() || "Untitled";
    if (t !== d.title) c.title = t;
    if (description !== d.description) c.description = description;
    if (location !== d.location) c.location = location;
    if (calendarId !== d.calendar_id) c.calendar_id = calendarId;
    if (allDay !== d.all_day) c.all_day = allDay;
    if (start !== d.start) c.start = start;
    if (end !== d.end) c.end = end;
    if (!allDay && timezone !== d.timezone) c.timezone = timezone;
    if (repeatChanged) c.rrule = ruleForKey(startDate, repeatKey, existingRule);
    if (!same([...labelIds].sort(), [...d.label_ids].sort())) c.label_ids = labelIds;
    const people = cleanAttendees();
    if (!same(people, d.attendees)) c.attendees = people;
    if (!same(reminders, d.reminders)) c.reminders = reminders;
    return c;
  }

  async function run(action: () => Promise<unknown>) {
    error = "";
    try {
      await action();
      onSaved();
    } catch (e) {
      error = String(e);
      asking = null;
    }
  }

  // ---- save ----
  function save() {
    const { start, end } = formTimes();
    if (!allDay && end < start) {
      error = "The event ends before it starts.";
      return;
    }
    if (!detail) {
      run(() => api.createEvent(newInput()));
    } else if (Object.keys(changes(detail)).length === 0) {
      onClose();
    } else if (!isRecurring) {
      run(() => api.editOccurrence(detail!.event_id, null, "all", changes(detail!)));
    } else {
      asking = "save";
    }
  }

  const saveWith = (scope: Scope) =>
    run(() => api.editOccurrence(detail!.event_id, detail!.recurrence_id, scope, changes(detail!)));

  // ---- delete ----
  const deleteWith = (scope: Scope) =>
    run(() => api.deleteOccurrence(detail!.event_id, isRecurring ? detail!.recurrence_id : null, scope));

  // ---- small list editors ----
  function toggleLabel(id: string) {
    labelIds = labelIds.includes(id) ? labelIds.filter((x) => x !== id) : [...labelIds, id];
  }
  function addReminder(e: Event) {
    const select = e.currentTarget as HTMLSelectElement;
    const m = Number(select.value);
    if (select.value !== "" && !reminders.includes(m)) reminders = [...reminders, m].sort((a, b) => a - b);
    select.value = "";
  }

  // Keep end sensible when start moves past it.
  function onStartDateChange() {
    if (endDate < startDate) endDate = startDate;
  }
</script>

<aside class="editor" aria-label={isEdit ? "Edit event" : "New event"}>
  <div class="head">
    <h2>{isEdit ? "Edit event" : "New event"}</h2>
    <button class="close" onclick={onClose} aria-label="Close editor" title="Close (Esc)">×</button>
  </div>

  {#if loading}
    <p class="muted">Loading…</p>
  {:else}
    <form onsubmit={(e) => { e.preventDefault(); save(); }}>
      <input class="title" type="text" placeholder="Title" bind:value={title} use:focusOnMount aria-label="Title" />

      {#if detail?.is_recurring && detail.recurrence_id}
        <p class="muted small">Repeating event · this occurrence: {formatLongDate(detail.recurrence_id.slice(0, 10))}</p>
      {/if}

      <label class="check">
        <input type="checkbox" bind:checked={allDay} /> All day
      </label>

      <div class="row">
        <span class="lbl">Starts</span>
        <input type="date" bind:value={startDate} onchange={onStartDateChange} aria-label="Start date" required />
        {#if !allDay}<input type="text" class="time24" inputmode="numeric" maxlength="5" placeholder="HH:MM" pattern="([01][0-9]|2[0-3]):[0-5][0-9]" title="24-hour time, e.g. 14:30" bind:value={startTime} onblur={() => (startTime = normalizeTime24(startTime) ?? startTime)} aria-label="Start time" required />{/if}
      </div>
      <div class="row">
        <span class="lbl">Ends</span>
        <input type="date" bind:value={endDate} min={startDate} aria-label="End date" required />
        {#if !allDay}<input type="text" class="time24" inputmode="numeric" maxlength="5" placeholder="HH:MM" pattern="([01][0-9]|2[0-3]):[0-5][0-9]" title="24-hour time, e.g. 14:30" bind:value={endTime} onblur={() => (endTime = normalizeTime24(endTime) ?? endTime)} aria-label="End time" required />{/if}
      </div>

      {#if !allDay}
        <div class="row">
          <label class="lbl" for="tz">Time zone</label>
          <select id="tz" bind:value={timezone}>
            {#each zones as z (z)}<option value={z}>{z.replaceAll("_", " ")}</option>{/each}
          </select>
          <input class="zone-filter" type="search" placeholder="Find…" bind:value={zoneFilter} aria-label="Find a time zone" />
        </div>
      {/if}

      <div class="row">
        <label class="lbl" for="repeat">Repeat</label>
        <select id="repeat" bind:value={repeatKey}>
          {#each options as o (o.key)}<option value={o.key}>{o.label}</option>{/each}
        </select>
      </div>

      <div class="row">
        <label class="lbl" for="cal">Calendar</label>
        <select id="cal" bind:value={calendarId}>
          {#each calendars as c (c.id)}<option value={c.id}>{c.glyph}  {c.name}</option>{/each}
        </select>
      </div>

      {#if labels.length}
        <fieldset>
          <legend class="lbl">Labels</legend>
          <div class="chips">
            {#each labels as l (l.id)}
              <label class="check">
                <input type="checkbox" checked={labelIds.includes(l.id)} onchange={() => toggleLabel(l.id)} />
                {l.name}
              </label>
            {/each}
          </div>
        </fieldset>
      {/if}

      <div class="row">
        <label class="lbl" for="loc">Location</label>
        <input id="loc" type="text" bind:value={location} />
      </div>

      <div class="block">
        <label class="lbl" for="desc">Notes</label>
        <textarea id="desc" rows="3" bind:value={description}></textarea>
      </div>

      <fieldset>
        <legend class="lbl">People</legend>
        {#each attendees as a, i}
          <div class="person">
            <input type="text" placeholder="Name" bind:value={a.name} aria-label="Name" />
            <input type="email" placeholder="Email" bind:value={a.email} aria-label="Email" />
            <button type="button" class="x" onclick={() => (attendees = attendees.filter((_, j) => j !== i))} aria-label="Remove person">×</button>
          </div>
        {/each}
        <button type="button" class="link" onclick={() => (attendees = [...attendees, { name: "", email: "" }])}>+ Add person</button>
      </fieldset>

      <fieldset>
        <legend class="lbl">Reminders</legend>
        {#each reminders as m (m)}
          <div class="reminder">
            <span>{reminderLabel(m)}</span>
            <button type="button" class="x" onclick={() => (reminders = reminders.filter((x) => x !== m))} aria-label="Remove reminder">×</button>
          </div>
        {/each}
        <select onchange={addReminder} aria-label="Add reminder">
          <option value="">+ Add reminder</option>
          {#each REMINDER_CHOICES as [v, label]}
            {#if !reminders.includes(v)}<option value={v}>{label}</option>{/if}
          {/each}
        </select>
      </fieldset>

      {#if error}<p class="error" role="alert">{error}</p>{/if}

      <div class="actions">
        {#if asking === "save"}
          <span class="ask">Save changes to</span>
          <button type="button" class="primary" onclick={() => saveWith("this")} disabled={repeatChanged}
            title={repeatChanged ? "A new repeat applies to this and following, or all events" : undefined}>This event</button>
          <button type="button" class="primary" onclick={() => saveWith("following")}>This and following</button>
          <button type="button" class="primary" onclick={() => saveWith("all")}>All events</button>
          <button type="button" onclick={() => (asking = null)}>Cancel</button>
        {:else if asking === "delete"}
          <span class="ask">Delete</span>
          {#if isRecurring}
            <button type="button" class="primary" onclick={() => deleteWith("this")}>This event</button>
            <button type="button" class="primary" onclick={() => deleteWith("following")}>This and following</button>
            <button type="button" class="primary" onclick={() => deleteWith("all")}>All events</button>
          {:else}
            <button type="button" class="primary" onclick={() => deleteWith("all")}>Delete event</button>
          {/if}
          <button type="button" onclick={() => (asking = null)}>Cancel</button>
        {:else}
          <button type="submit" class="primary">Save</button>
          <button type="button" onclick={onClose}>Cancel</button>
          {#if detail}
            <button type="button" class="delete" onclick={() => (asking = "delete")}>Delete…</button>
          {/if}
        {/if}
      </div>
      {#if asking === "save"}
        <p class="muted small">“This event” changes this occurrence only; “This and following” starts a new series here.</p>
      {/if}
    </form>
  {/if}
</aside>

<style>
  .editor {
    width: var(--size-editor);
    flex: none;
    border-left: var(--size-hairline) solid var(--color-hairline);
    background: var(--color-background);
    padding: var(--space-4) var(--space-5);
    overflow-y: auto;
  }
  /* On narrower windows the panel floats over the grid instead of squeezing it. */
  @media (max-width: 1439px) {
    .editor {
      position: fixed;
      top: 0;
      right: 0;
      bottom: 0;
      z-index: 10;
      border-left-color: var(--color-ink);
    }
  }
  .head {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin-bottom: var(--space-3);
  }
  h2 {
    font-size: var(--font-size-section);
  }
  .close {
    font-size: 22px;
    line-height: 1;
  }
  form {
    display: flex;
    flex-direction: column;
    gap: var(--space-3);
    font-size: var(--font-size-small);
  }
  .title {
    font-family: var(--font-family-display);
    font-size: var(--font-size-section);
  }
  .row {
    display: grid;
    grid-template-columns: 80px 1fr auto;
    align-items: baseline;
    gap: var(--space-2);
  }
  .row input.time24,
  .row .zone-filter {
    width: 7.5em;
  }
  .row > :nth-child(2):last-child {
    grid-column: 2 / 4;
  }
  .lbl {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
  }
  .block {
    display: flex;
    flex-direction: column;
    gap: var(--space-1);
  }
  textarea {
    resize: vertical;
  }
  fieldset {
    border: none;
    padding: 0;
    margin: 0;
    display: flex;
    flex-direction: column;
    gap: var(--space-1);
  }
  legend {
    padding: 0;
    margin-bottom: var(--space-1);
  }
  .check {
    display: flex;
    align-items: center;
    gap: var(--space-2);
  }
  .chips {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-1) var(--space-4);
  }
  .person {
    display: grid;
    grid-template-columns: 1fr 1.4fr auto;
    gap: var(--space-2);
  }
  .reminder {
    display: flex;
    justify-content: space-between;
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    padding: 2px 0;
  }
  .x {
    color: var(--color-ink-secondary);
    padding: 0 var(--space-1);
  }
  .link {
    align-self: flex-start;
    color: var(--color-ink-secondary);
  }
  .link:hover,
  .x:hover {
    color: var(--color-ink);
  }
  .actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-3);
    padding-top: var(--space-3);
    border-top: var(--size-hairline) solid var(--color-hairline);
  }
  .actions button {
    padding: var(--space-1) var(--space-3);
    border: var(--size-hairline) solid transparent;
  }
  .actions .primary {
    border-color: var(--color-ink);
  }
  .actions .primary:hover:not(:disabled),
  .actions .primary:focus-visible {
    background: var(--color-ink);
    color: var(--color-background);
  }
  .actions button:disabled {
    opacity: 0.4;
  }
  .delete {
    margin-left: auto;
    color: var(--color-ink-secondary);
  }
  .delete:hover {
    color: var(--color-ink);
    text-decoration: underline;
  }
  .ask {
    color: var(--color-ink-secondary);
  }
  .muted {
    color: var(--color-ink-secondary);
    margin: 0;
  }
  .small {
    font-size: var(--font-size-caption);
  }
  /* Errors stay in ink (accent is reserved), marked with a rule instead of colour. */
  .error {
    margin: 0;
    padding-left: var(--space-2);
    border-left: 2px solid var(--color-ink);
  }
</style>
