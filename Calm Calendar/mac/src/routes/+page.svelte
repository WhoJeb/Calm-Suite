<!--
  The whole app screen. Holds the app state (which view and date, data from
  Rust, what's selected, which panels are open) and wires keyboard shortcuts.
  Child components only draw and report clicks back up.

  Views: Month (MonthGrid), Week and Day (TimeGrid with 7 or 1 days), Agenda
  (AgendaView). `cursor` is the date the Week/Day/Agenda views show and the
  selected day; `year`/`month` are the month the Month view (and the sidebar's
  mini-month) shows. Both are remembered across launches, with the view.

  Keyboard: this file owns the ONE window-level keydown listener. Components
  that want a key for themselves handle it on their own element and call
  `preventDefault()`; the dispatcher skips any event that is already
  default-prevented. Shortcuts are ignored while typing in a field
  (input/textarea/select/contenteditable), except Esc and ⌘K.

    M W D A    Month / Week / Day / Agenda view
    T          today
    ← / K      previous period     → / J   next period (month, week, day; a week in Agenda)
    N          new event (on the selected day, or today)
    /  or ⌘F   search
    ⌘K         quick add / command bar
    ⌘Z         undo the last change (any edit, move, delete, import …)
    ⇧⌘Z        redo
    \          show / hide sidebar
    Esc        cancel a pending drop, else close the "+ N more" list, else the editor

  Moving and resizing (TimeGrid drag, or Alt+arrows on an event) all go through
  `requestShift`: a repeating event first asks This / This and following / All;
  the change is drawn at once (optimistic), saved with edit_occurrence (only
  start/end), then everything is reloaded. Undo/redo is the Rust undo log
  (`api.undo()` / `api.redo()`): every saved change is one step, including a
  "this and following" move, whose series split is undone too.

  Data reloads after every edit, and when the Rust side emits `data-changed`
  (sync pulled something in). That listener only exists inside Tauri.

  Rust emits `open-occurrence` when a reminder notification or a menu-bar line
  is clicked (it has already shown the window): jump to that day and open the
  editor for that occurrence (`openOccurrence`). Also Tauri-only.
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import * as api from "$lib/api";
  import {
    addDays, daysInMonth, formatDayHeading, formatRange, isoDate, monthName, monthWeeks, nowMinutes, pad, parts,
    shiftMonth, today as getToday, viewerTimeZone,
  } from "$lib/dates";
  import { errorText } from "$lib/errorText";
  import type { QuickAddResult } from "$lib/quickAdd";
  import { onWeekStartChange, weekStartsOn as readWeekStart } from "$lib/settings";
  import {
    shiftChanges, shiftTimes, shiftedOccurrence, weekDays, type TimeShift,
  } from "$lib/timeGrid";
  import {
    occurrenceKey, type Calendar, type EditorTarget, type EventInput, type Label, type Occurrence, type Scope,
    type SearchResult,
  } from "$lib/types";
  import { loadWindowState, saveWindowState, type ViewName } from "$lib/windowState";
  import Header from "$lib/components/Header.svelte";
  import Sidebar from "$lib/components/Sidebar.svelte";
  import MonthGrid from "$lib/components/MonthGrid.svelte";
  import TimeGrid from "$lib/components/TimeGrid.svelte";
  import AgendaView from "$lib/components/AgendaView.svelte";
  import EventEditor, { type EditorPrefill } from "$lib/components/EventEditor.svelte";
  import QuickAdd from "$lib/components/QuickAdd.svelte";
  import SearchPanel from "$lib/components/SearchPanel.svelte";

  const todayAtStart = getToday();
  const initial = loadWindowState({ sidebarOpen: true, ...parts(todayAtStart), view: "month", date: todayAtStart });

  let tz = $state(viewerTimeZone());
  let today = $state(todayAtStart);
  let now = $state(nowMinutes());
  let view = $state<ViewName>(initial.view ?? "month");
  let cursor = $state(initial.date ?? todayAtStart);
  let year = $state(initial.year);
  let month = $state(initial.month);
  /** First day of the week; a setting that can change while the app is open. */
  let weekStartsOn = $state(readWeekStart());

  let calendars: Calendar[] = $state([]);
  let labels: Label[] = $state([]);
  let occurrences: Occurrence[] = $state([]);
  /** A calm notice with a Retry action, shown above the grid. */
  let problem = $state<{ message: string; detail: string; retry: () => void } | null>(null);

  let sidebarOpen = $state(initial.sidebarOpen);
  let selectedKey = $state<string | null>(null);
  let editor = $state<EditorTarget | null>(null);
  let editorPrefill = $state<EditorPrefill | null>(null);
  let editorKey = $state(0); // bumps to give each opening a fresh editor
  let grid: ReturnType<typeof MonthGrid> | undefined = $state();
  let quickOpen = $state(false);
  let searchOpen = $state(false);

  // Agenda: how many days from `cursor` are loaded; grows as you scroll.
  const AGENDA_STEP = 60;
  const AGENDA_MAX = 3 * 365;
  let agendaDays = $state(AGENDA_STEP);
  /** Bumped by T so the agenda scrolls back to the top even if it already starts today. */
  let agendaTop = $state(0);

  // Remember the sidebar, the month, the view and its date across launches.
  $effect(() => saveWindowState({ sidebarOpen, year, month, view, date: cursor }));

  // ---- what is visible ----
  let week = $derived(weekDays(cursor, weekStartsOn));
  let range = $derived.by((): [string, string] => {
    switch (view) {
      case "month": {
        const weeks = monthWeeks(year, month, weekStartsOn);
        return [weeks[0][0], addDays(weeks[weeks.length - 1][6], 1)];
      }
      case "week":
        return [week[0], addDays(week[6], 1)];
      case "day":
        return [cursor, addDays(cursor, 1)];
      case "agenda":
        return [cursor, addDays(cursor, agendaDays)];
    }
  });
  let heading = $derived.by((): { title: string; year: string } => {
    switch (view) {
      case "month":
        return { title: monthName(month), year: String(year) };
      case "week": {
        const r = formatRange(week[0], week[6]);
        return { title: r.main, year: r.year };
      }
      case "day":
        return { title: formatDayHeading(cursor), year: String(parts(cursor).year) };
      case "agenda":
        return { title: `From ${formatDayHeading(cursor)}`, year: String(parts(cursor).year) };
    }
  });

  // ---- loading ----
  async function loadCalendars() {
    try {
      [calendars, labels] = await Promise.all([api.listCalendars(), api.listLabels()]);
      return true;
    } catch (e) {
      problem = { message: "Couldn't load your calendars.", detail: errorText(e), retry: reloadAll };
      return false;
    }
  }

  // Each request gets a number; only the newest one may write its result, so a
  // slow response for a range you've already left can't overwrite the current one.
  let latestLoad = 0;
  async function loadOccurrences() {
    const seq = ++latestLoad;
    const [from, to] = range;
    try {
      const result = await api.getOccurrences(from, to, tz);
      if (seq !== latestLoad) return;
      occurrences = result;
      if (problem?.retry === loadOccurrences) problem = null;
    } catch (e) {
      if (seq !== latestLoad) return;
      problem = { message: "Couldn't load events.", detail: errorText(e), retry: loadOccurrences };
    }
  }

  async function reloadAll() {
    problem = null;
    if (await loadCalendars()) await loadOccurrences();
  }

  /** Re-read the clock and the system time zone (they change while the app is open). */
  function refreshClock() {
    today = getToday();
    now = nowMinutes();
    const zone = viewerTimeZone();
    if (zone !== tz) tz = zone; // the effect below reloads occurrences
  }

  onMount(() => {
    loadCalendars();
    // The current-time line moves every minute: tick on the minute.
    let timer: ReturnType<typeof setTimeout>;
    const tickClock = () => {
      refreshClock();
      timer = setTimeout(tickClock, 60_000 - (Date.now() % 60_000) + 50);
    };
    timer = setTimeout(tickClock, 60_000 - (Date.now() % 60_000) + 50);
    const onVisible = () => document.visibilityState === "visible" && refreshClock();
    window.addEventListener("focus", refreshClock);
    document.addEventListener("visibilitychange", onVisible);

    // Data changed elsewhere (a sync pull, or calendars edited in the sidebar/settings): reload.
    const offData = api.onDataChanged(reloadAll);
    const offWeek = onWeekStartChange((v) => (weekStartsOn = v));
    // A reminder notification or a menu-bar line was clicked.
    const offOpen = api.onOpenOccurrence((t) => void openOccurrence(t));
    return () => {
      offData();
      offOpen();
      offWeek();
      clearTimeout(timer);
      window.removeEventListener("focus", refreshClock);
      document.removeEventListener("visibilitychange", onVisible);
    };
  });

  // Load occurrences at startup and whenever the visible range or time zone changes.
  $effect(() => {
    void range[0];
    void range[1];
    void tz;
    loadOccurrences();
  });

  // ---- navigation ----
  function setCursor(date: string) {
    cursor = date;
    ({ year, month } = parts(date));
  }
  function goPeriod(n: number) {
    switch (view) {
      case "month": {
        ({ year, month } = shiftMonth(year, month, n));
        cursor = isoDate(year, month, Math.min(parts(cursor).day, daysInMonth(year, month)));
        break;
      }
      case "week":
      case "agenda":
        setCursor(addDays(cursor, 7 * n));
        break;
      case "day":
        setCursor(addDays(cursor, n));
        break;
    }
  }
  function goToday() {
    today = getToday();
    setCursor(today);
    agendaTop++;
  }
  function goDate(date: string) {
    setCursor(date);
  }
  function setView(v: ViewName) {
    if (v === view) return;
    // Entering a view shows the selected day (or, from Month, the month on screen).
    if (view === "month" && (parts(cursor).year !== year || parts(cursor).month !== month)) {
      cursor = parts(today).year === year && parts(today).month === month ? today : isoDate(year, month, 1);
    }
    if (v === "agenda") agendaDays = AGENDA_STEP;
    view = v;
    ({ year, month } = parts(cursor));
  }

  // ---- editor ----
  function openNew(date: string, prefill: EditorPrefill | null = null) {
    cursor = date;
    selectedKey = null;
    editorPrefill = prefill;
    editor = { kind: "new", date };
    editorKey++;
  }
  function openNewAt(date: string, minutes: number) {
    const start = `${date}T${pad(Math.floor(minutes / 60))}:${pad(minutes % 60)}:00`;
    const end = shiftTimes({ start, end: start }, { startDelta: 0, endDelta: 60 }).end;
    openNew(date, { start, end, allDay: false });
  }
  function openNewAllDay(date: string) {
    openNew(date, { start: date, end: addDays(date, 1), allDay: true });
  }
  function openEdit(occ: Occurrence) {
    selectedKey = occurrenceKey(occ);
    cursor = occ.start.slice(0, 10);
    editorPrefill = null;
    editor = { kind: "edit", occ };
    editorKey++;
  }
  function closeEditor() {
    editor = null;
    selectedKey = null;
  }
  async function afterSave() {
    closeEditor();
    await loadOccurrences();
  }

  async function toggleCalendar(id: string) {
    try {
      await api.toggleCalendarHidden(id);
    } catch (e) {
      const name = calendars.find((c) => c.id === id)?.name ?? "this calendar";
      problem = { message: `Couldn't show or hide ${name}.`, detail: errorText(e), retry: () => toggleCalendar(id) };
      await loadCalendars(); // put the checkbox back to the stored state
      return;
    }
    problem = null;
    if (await loadCalendars()) await loadOccurrences();
  }

  // ---- moving and resizing ----
  /** A drop on a repeating event waiting for its scope. */
  let pendingShift = $state<{ occ: Occurrence; shift: TimeShift } | null>(null);
  let scopeBar: HTMLDivElement | undefined = $state();

  /** Draw the occurrence at its new place right away (the reload confirms it). */
  function drawShifted(occ: Occurrence, shift: TimeShift) {
    const key = occurrenceKey(occ);
    occurrences = occurrences.map((o) => (occurrenceKey(o) === key ? shiftedOccurrence(o, shift) : o));
  }

  async function requestShift(occ: Occurrence, shift: TimeShift) {
    drawShifted(occ, shift);
    if (occ.is_recurring && occ.recurrence_id) {
      pendingShift = { occ, shift };
      await tick();
      scopeBar?.querySelector<HTMLButtonElement>("button")?.focus();
      return;
    }
    await saveShift(occ, shift, "all");
  }

  function cancelShift() {
    pendingShift = null;
    loadOccurrences(); // put it back where it was
  }

  async function saveShift(occ: Occurrence, shift: TimeShift, scope: Scope) {
    pendingShift = null;
    const rid = occ.is_recurring ? occ.recurrence_id : null;
    try {
      await api.editOccurrence(occ.event_id, rid, scope, shiftChanges(occ, shift));
      problem = null;
    } catch (e) {
      problem = { message: `Couldn't move “${occ.title}”.`, detail: errorText(e), retry: () => saveShift(occ, shift, scope) };
    }
    await loadOccurrences();
  }

  /** ⌘Z / ⇧⌘Z: undo or redo the last change through the Rust undo log. */
  async function undoRedo(redo: boolean) {
    try {
      const r = redo ? await api.redo() : await api.undo();
      if (r.done) problem = null;
    } catch (e) {
      problem = { message: redo ? "Couldn't redo the change." : "Couldn't undo the change.", detail: errorText(e), retry: loadOccurrences };
    }
    if (editor) closeEditor(); // what it shows may be gone or changed
    await reloadAll();
  }

  // ---- quick add and search ----
  let defaultCalendar = $derived(calendars.find((c) => !c.hidden) ?? calendars[0]);

  async function onQuick(result: QuickAddResult) {
    quickOpen = false;
    switch (result.kind) {
      case "today":
        goToday();
        return;
      case "view":
        setView(result.view);
        return;
      case "goto":
        goDate(result.date);
        return;
      case "event": {
        const d = result.draft;
        if (!d.dated) {
          openNew(cursor ?? today, { title: d.title, location: d.location, calendarId: d.calendarId, labelIds: d.labelIds });
          return;
        }
        const cal = calendars.find((c) => c.id === d.calendarId) ?? defaultCalendar;
        if (!cal) {
          problem = { message: "There is no calendar to add the event to.", detail: "", retry: reloadAll };
          return;
        }
        const input: EventInput = {
          calendar_id: cal.id,
          title: d.title || "Untitled",
          description: "",
          location: d.location,
          all_day: d.allDay,
          start: d.start,
          end: d.end,
          timezone: d.allDay ? null : tz,
          rrule: d.rrule,
          exdates: [],
          label_ids: d.labelIds,
          attendees: [],
          reminders: [...cal.default_reminders],
        };
        try {
          await api.createEvent(input);
          problem = null;
          setCursor(d.start.slice(0, 10));
        } catch (e) {
          problem = { message: `Couldn't create “${input.title}”.`, detail: errorText(e), retry: () => onQuick(result) };
        }
        await loadOccurrences();
        return;
      }
    }
  }

  function openSearchResult(r: SearchResult) {
    searchOpen = false;
    const date = r.start.slice(0, 10);
    setCursor(date);
    // The editor only needs the ids; the rest is filled from get_occurrence.
    const occ: Occurrence = {
      event_id: r.event_id, calendar_id: r.calendar_id, recurrence_id: r.recurrence_id, title: r.title,
      description: "", location: r.location, all_day: r.all_day, start: r.start, end: r.end,
      event_start: r.start, event_end: r.end, timezone: r.timezone, is_recurring: r.recurrence_id !== null,
      overridden: false, label_ids: [],
    };
    openEdit(occ);
  }

  /** Open one occurrence by its ids (from Rust): show its day, then the editor. */
  async function openOccurrence(t: api.OpenTarget) {
    let d;
    try {
      d = await api.getOccurrence(t.event_id, t.recurrence_id);
    } catch (e) {
      problem = { message: "Couldn't open that event.", detail: errorText(e), retry: () => void openOccurrence(t) };
      return;
    }
    problem = null;
    quickOpen = false;
    searchOpen = false;
    const date = t.date || d.start.slice(0, 10);
    // The editor only needs the ids; it fills the rest from get_occurrence.
    const occ: Occurrence = {
      event_id: d.event_id, calendar_id: d.calendar_id, recurrence_id: d.recurrence_id, title: d.title,
      description: d.description, location: d.location, all_day: d.all_day, start: date + d.start.slice(10),
      end: d.end, event_start: d.start, event_end: d.end, timezone: d.timezone, is_recurring: d.is_recurring,
      overridden: d.overridden, label_ids: d.label_ids,
    };
    openEdit(occ);
    setCursor(date);
  }

  // ---- keyboard ----
  function isTyping(t: EventTarget | null) {
    const el = t as HTMLElement | null;
    return !!el && (el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName));
  }

  /** The app's single window-level keyboard dispatcher. */
  function onKeydown(e: KeyboardEvent) {
    if (e.defaultPrevented) return;
    const mod = e.metaKey || e.ctrlKey;
    if (mod && !e.altKey && !e.shiftKey && e.key.toLowerCase() === "k") {
      searchOpen = false;
      quickOpen = !quickOpen;
      e.preventDefault();
      return;
    }
    if (e.key === "Escape") {
      if (pendingShift) {
        cancelShift();
        e.preventDefault();
      } else if (quickOpen || searchOpen) {
        quickOpen = searchOpen = false;
        e.preventDefault();
      } else if (grid?.closePopover()) {
        e.preventDefault();
      } else if (editor) {
        closeEditor();
        e.preventDefault();
      }
      return;
    }
    if (isTyping(e.target)) return;
    if (mod && !e.altKey && e.key.toLowerCase() === "z") {
      if (!pendingShift) undoRedo(e.shiftKey);
      e.preventDefault();
      return;
    }
    if (mod && !e.altKey && e.key.toLowerCase() === "f") {
      quickOpen = false;
      searchOpen = true;
      e.preventDefault();
      return;
    }
    if (mod || e.altKey) return;
    switch (e.key) {
      case "t":
      case "T":
        goToday();
        break;
      case "ArrowLeft":
      case "k":
      case "K":
        goPeriod(-1);
        break;
      case "ArrowRight":
      case "j":
      case "J":
        goPeriod(1);
        break;
      case "m":
      case "M":
        setView("month");
        break;
      case "w":
      case "W":
        setView("week");
        break;
      case "d":
      case "D":
        setView("day");
        break;
      case "a":
      case "A":
        setView("agenda");
        break;
      case "n":
      case "N":
        openNew(cursor ?? today);
        break;
      case "/":
        quickOpen = false;
        searchOpen = true;
        break;
      case "\\":
        sidebarOpen = !sidebarOpen;
        break;
      default:
        return;
    }
    e.preventDefault();
  }
</script>

<svelte:window onkeydown={onKeydown} />

<div class="app">
  {#if sidebarOpen}
    <Sidebar {year} {month} {today} {calendars} {labels} timeZone={tz} {now} onPickDate={goDate} onToggleCalendar={toggleCalendar} />
  {/if}

  <main>
    <Header
      title={heading.title}
      year={heading.year}
      {view}
      {sidebarOpen}
      onPrev={() => goPeriod(-1)}
      onNext={() => goPeriod(1)}
      onToday={goToday}
      onView={setView}
      onSearch={() => ((quickOpen = false), (searchOpen = true))}
      onToggleSidebar={() => (sidebarOpen = !sidebarOpen)}
    />
    {#if problem}
      <div class="notice" role="alert">
        <p class="message">{problem.message}</p>
        {#if problem.detail}<p class="detail">{problem.detail}</p>{/if}
        <button class="retry" onclick={() => problem?.retry()}>Retry</button>
      </div>
    {/if}

    {#if view === "month"}
      <MonthGrid
        bind:this={grid}
        {year}
        {month}
        {today}
        {occurrences}
        {calendars}
        {selectedKey}
        selectedDate={cursor}
        onSelect={openEdit}
        onCreate={openNew}
        onNavigate={(d) => ({ year, month } = parts(d))}
        onFocusDay={(d) => (cursor = d)}
        onShift={requestShift}
        {weekStartsOn}
      />
    {:else if view === "week" || view === "day"}
      {#key view}
        <TimeGrid
          days={view === "week" ? week : [cursor]}
          {occurrences}
          {calendars}
          {today}
          {now}
          {selectedKey}
          timeZone={tz}
          detailed={view === "day"}
          onSelect={openEdit}
          onCreate={openNewAt}
          onCreateAllDay={openNewAllDay}
          onShift={requestShift}
          onPickDay={(d) => {
            setCursor(d);
            setView("day");
          }}
        />
      {/key}
    {:else}
      <AgendaView
        from={cursor}
        days={agendaDays}
        scrollKey={agendaTop}
        {occurrences}
        {calendars}
        {today}
        {now}
        {selectedKey}
        onSelect={openEdit}
        exhausted={agendaDays >= AGENDA_MAX}
        onLoadMore={() => {
          if (agendaDays < AGENDA_MAX) agendaDays = Math.min(AGENDA_MAX, agendaDays + AGENDA_STEP);
        }}
      />
    {/if}

    {#if pendingShift}
      <div class="scope" role="dialog" aria-label="Move a repeating event" bind:this={scopeBar}>
        <span class="ask">Move “{pendingShift.occ.title}” —</span>
        <button onclick={() => pendingShift && saveShift(pendingShift.occ, pendingShift.shift, "this")}>This event</button>
        <button onclick={() => pendingShift && saveShift(pendingShift.occ, pendingShift.shift, "following")}>This and following</button>
        <button onclick={() => pendingShift && saveShift(pendingShift.occ, pendingShift.shift, "all")}>All events</button>
        <button class="cancel" onclick={cancelShift}>Cancel</button>
      </div>
    {/if}
  </main>

  {#if editor}
    {#key editorKey}
      <EventEditor target={editor} prefill={editorPrefill} {calendars} {labels} onClose={closeEditor} onSaved={afterSave} />
    {/key}
  {/if}
</div>

{#if quickOpen}
  <QuickAdd {calendars} {labels} {today} {weekStartsOn} onSubmit={onQuick} onClose={() => (quickOpen = false)} />
{/if}
{#if searchOpen}
  <SearchPanel {calendars} onOpen={openSearchResult} onClose={() => (searchOpen = false)} />
{/if}

<style>
  .app {
    display: flex;
    height: 100vh;
  }
  main {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    position: relative;
  }
  /* Paper notice: hairline frame, ink text, no colour, no shadow. */
  .notice {
    margin: 0 var(--space-5) var(--space-3);
    padding: var(--space-3) var(--space-4);
    border-top: var(--size-rule) solid var(--color-ink);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    display: grid;
    grid-template-columns: 1fr auto;
    column-gap: var(--space-4);
    align-items: baseline;
  }
  .message {
    margin: 0;
    font-family: var(--font-family-display);
    font-size: var(--font-size-body);
  }
  .detail {
    grid-column: 1;
    margin: var(--space-1) 0 0;
    font-size: var(--font-size-small);
    color: var(--color-ink-secondary);
    overflow-wrap: anywhere;
  }
  .retry {
    grid-column: 2;
    grid-row: 1;
    font-size: var(--font-size-small);
    padding-bottom: 1px;
    border-bottom: var(--size-rule) solid var(--color-ink);
  }
  .retry:hover {
    background: var(--color-ink);
    color: var(--color-background);
  }
  /* The scope question after dropping a repeating event: a ruled bar. */
  .scope {
    position: absolute;
    left: 50%;
    bottom: var(--space-5);
    transform: translateX(-50%);
    z-index: 5;
    display: flex;
    align-items: center;
    gap: var(--space-3);
    padding: var(--space-2) var(--space-4);
    background: var(--color-background);
    border: var(--size-hairline) solid var(--color-ink);
    font-size: var(--font-size-small);
    white-space: nowrap;
  }
  .scope .ask {
    color: var(--color-ink-secondary);
  }
  .scope button {
    padding: var(--space-1) var(--space-3);
    border: var(--size-hairline) solid var(--color-ink);
  }
  .scope button:hover,
  .scope button:focus-visible {
    background: var(--color-ink);
    color: var(--color-background);
  }
  .scope .cancel {
    border-color: transparent;
  }
</style>
