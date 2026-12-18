<!--
  The whole window. Holds the app state (view, date, data from Rust, what is
  selected, which sheet or dialog is open), does every save through $lib/api,
  and owns the one window-level keyboard listener. Components draw and report.

  Layout: Header (title band, title, New event box, views, tools) over the
  view (Month / Week / Day / Agenda) and the side panel (day list, up next,
  or the selected event).

  Every change (create, edit, move, duplicate, delete) shows a toast with
  Undo, which goes through the Rust undo log; ⌘Z / ⇧⌘Z do the same. A change
  to a repeating event first asks This / This and following / All
  (ScopeDialog); Rust works out what each means (series_edit.rs).

  Keyboard (ignored while typing in a field, except Esc and ⌘ shortcuts):
    M W D A      Month / Week / Day / Agenda       T  today
    ← → / K J    previous / next period            N  new event
    ⌘K           New event box                     ⌘F or /  search
    Return       edit the selected event           ⌫  delete it   ⌘D  duplicate it
    ⌘Z  ⇧⌘Z      undo / redo                       ⌘,  settings
    Esc          close what is open, else clear the selection
-->
<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import {
    addDays, daysInMonth, formatTime, fromNaiveMinutes, isoDate, monthName, monthWeeks, naiveMinutes, nowMinutes, pad, parts,
    shiftMonth, today as getToday, viewerTimeZone,
  } from "$lib/dates";
  import { errorText } from "$lib/errorText";
  import { applyAppearance, prefs } from "$lib/prefs.svelte";
  import type { QuickAddResult } from "$lib/quickAdd";
  import { shiftChanges, shiftedOccurrence, weekDays, type TimeShift } from "$lib/timeGrid";
  import {
    occurrenceKey, type Calendar, type EditorTarget, type EventChanges, type EventInput, type Label, type Occurrence,
    type OccurrenceDetail, type Scope, type SearchResult,
  } from "$lib/types";
  import { loadWindowState, saveWindowState, type ViewName } from "$lib/windowState";
  import AgendaView from "$lib/ui/AgendaView.svelte";
  import CalendarsSheet from "$lib/ui/CalendarsSheet.svelte";
  import EventEditor, { type EditorPrefill, type EditorResult } from "$lib/ui/EventEditor.svelte";
  import Header from "$lib/ui/Header.svelte";
  import MonthView from "$lib/ui/MonthView.svelte";
  import QuickCreate, { type QuickDraftSlot } from "$lib/ui/QuickCreate.svelte";
  import ScopeDialog from "$lib/ui/ScopeDialog.svelte";
  import SearchDialog from "$lib/ui/SearchDialog.svelte";
  import SettingsDialog from "$lib/ui/SettingsDialog.svelte";
  import SidePanel from "$lib/ui/SidePanel.svelte";
  import TimeView from "$lib/ui/TimeView.svelte";
  import Toast from "$lib/ui/Toast.svelte";
  import TrashDialog from "$lib/ui/TrashDialog.svelte";
  import { isoWeek, shortDate } from "$lib/ui/look";
  import { showToast } from "$lib/ui/toasts.svelte";

  const todayAtStart = getToday();
  const saved = loadWindowState({ sidebarOpen: true, ...parts(todayAtStart), view: "month", date: todayAtStart });
  const startView: ViewName = prefs.openOn === "last" ? (saved.view ?? "month") : prefs.openOn;

  let tz = $state(viewerTimeZone());
  let today = $state(todayAtStart);
  let now = $state(nowMinutes());
  let view = $state<ViewName>(startView);
  /** The selected day: what Week/Day/Agenda show and the side panel lists. */
  let cursor = $state(prefs.openOn === "last" ? (saved.date ?? todayAtStart) : todayAtStart);
  let year = $state(prefs.openOn === "last" ? saved.year : parts(todayAtStart).year);
  let month = $state(prefs.openOn === "last" ? saved.month : parts(todayAtStart).month);

  let calendars: Calendar[] = $state([]);
  let labels: Label[] = $state([]);
  let occurrences: Occurrence[] = $state([]);
  let problem = $state<{ message: string; detail: string; retry: () => void } | null>(null);
  /** Bumped after every change, so the side panel reloads what it shows. */
  let version = $state(0);

  let selected = $state<Occurrence | null>(null);
  let selectedKey = $derived(selected ? occurrenceKey(selected) : null);

  let editor = $state<{ target: EditorTarget; prefill: EditorPrefill | null; key: number } | null>(null);
  let quick = $state<{ slot: QuickDraftSlot; anchor: DOMRect; calendarId: string } | null>(null);
  let scopeAsk = $state<{ action: "move" | "edit" | "delete"; title: string; date: string; allowThis: boolean; run: (s: Scope) => void; cancel?: () => void } | null>(null);
  let searchOpen = $state(false);
  let calendarsOpen = $state(false);
  let settingsOpen = $state(false);
  let trashOpen = $state(false);
  let header: ReturnType<typeof Header> | undefined = $state();

  const AGENDA_STEP = 60;
  const AGENDA_MAX = 3 * 365;
  let agendaDays = $state(AGENDA_STEP);
  let agendaTop = $state(0);

  $effect(() => saveWindowState({ sidebarOpen: true, year, month, view, date: cursor }));

  // ---- what is visible ----
  let week = $derived(weekDays(cursor, prefs.weekStartsOn));
  let range = $derived.by((): [string, string] => {
    switch (view) {
      case "month": {
        const weeks = monthWeeks(year, month, prefs.weekStartsOn);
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
  let titles = $derived.by((): { eyebrow: string; heading: string } => {
    const p = parts(cursor);
    switch (view) {
      case "month":
        return { eyebrow: String(year), heading: monthName(month) };
      case "week": {
        const a = parts(week[0]);
        const b = parts(week[6]);
        const heading = a.month === b.month ? monthName(a.month) : `${monthName(a.month, "short")} – ${monthName(b.month, "short")}`;
        return { eyebrow: `${b.year} · Week ${isoWeek(week[prefs.weekStartsOn === 0 ? 1 : 0])}`, heading };
      }
      case "day": {
        const wd = new Intl.DateTimeFormat(undefined, { weekday: "long", timeZone: "UTC" }).format(new Date(Date.UTC(p.year, p.month - 1, p.day)));
        return { eyebrow: `${wd} ${p.day}${p.year !== parts(today).year ? ` · ${p.year}` : ""}`, heading: monthName(p.month) };
      }
      case "agenda":
        return { eyebrow: cursor === today ? String(p.year) : `From ${shortDate(cursor, true)}`, heading: "Upcoming" };
    }
  });
  let visibleCalendars = $derived(calendars.filter((c) => !c.hidden));
  let defaultCalendar = $derived(
    calendars.find((c) => c.id === prefs.defaultCalendarId && !c.hidden) ?? visibleCalendars[0] ?? calendars[0],
  );
  let ghost = $derived(quick && !quick.slot.allDay ? { date: quick.slot.date, start: quick.slot.start, end: quick.slot.end } : null);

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

  let latestLoad = 0;
  async function loadOccurrences() {
    const seq = ++latestLoad;
    const [from, to] = range;
    try {
      const result = await api.getOccurrences(from, to, tz);
      if (seq !== latestLoad) return;
      occurrences = result;
      if (problem?.retry === loadOccurrences) problem = null;
      // Keep the selection pointing at fresh data.
      if (selected) {
        const key = occurrenceKey(selected);
        const fresh = result.find((o) => occurrenceKey(o) === key);
        if (fresh) selected = fresh;
      }
    } catch (e) {
      if (seq !== latestLoad) return;
      problem = { message: "Couldn't load events.", detail: errorText(e), retry: loadOccurrences };
    }
  }

  async function reloadAll() {
    problem = null;
    version++;
    if (await loadCalendars()) await loadOccurrences();
  }

  /** After a change: reload, and drop the selection if what it pointed at is gone. */
  async function afterChange() {
    version++;
    await loadOccurrences();
    if (selected && !occurrences.some((o) => occurrenceKey(o) === occurrenceKey(selected!))) {
      const first = range[0];
      const sel = selected.start.slice(0, 10);
      if (sel >= first && sel < range[1]) selected = null;
    }
  }

  function refreshClock() {
    today = getToday();
    now = nowMinutes();
    const zone = viewerTimeZone();
    if (zone !== tz) tz = zone;
  }

  onMount(() => {
    void applyAppearance();
    loadCalendars();
    let timer: ReturnType<typeof setTimeout>;
    const tickClock = () => {
      refreshClock();
      timer = setTimeout(tickClock, 60_000 - (Date.now() % 60_000) + 50);
    };
    timer = setTimeout(tickClock, 60_000 - (Date.now() % 60_000) + 50);
    const onVisible = () => document.visibilityState === "visible" && refreshClock();
    window.addEventListener("focus", refreshClock);
    document.addEventListener("visibilitychange", onVisible);
    const offData = api.onDataChanged(reloadAll);
    const offOpen = api.onOpenOccurrence((t) => void openOccurrence(t));
    return () => {
      offData();
      offOpen();
      clearTimeout(timer);
      window.removeEventListener("focus", refreshClock);
      document.removeEventListener("visibilitychange", onVisible);
    };
  });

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
  function setView(v: ViewName) {
    if (v === view) return;
    if (view === "month" && (parts(cursor).year !== year || parts(cursor).month !== month)) {
      cursor = parts(today).year === year && parts(today).month === month ? today : isoDate(year, month, 1);
    }
    if (v === "agenda") agendaDays = AGENDA_STEP;
    view = v;
    ({ year, month } = parts(cursor));
  }
  function pickDay(date: string) {
    selected = null;
    if (view === "month" && parts(date).month !== month) setCursor(date);
    else cursor = date;
  }
  function select(occ: Occurrence) {
    selected = occ;
    cursor = occ.start.slice(0, 10) < range[0] ? cursor : occ.start.slice(0, 10);
  }

  // ---- creating ----
  function startQuick(date: string, allDay: boolean, start: number, end: number, anchor: DOMRect) {
    editor = null;
    selected = null;
    cursor = date;
    quick = { slot: { date, allDay, start, end }, anchor, calendarId: defaultCalendar?.id ?? "" };
  }
  function slotTimes(s: QuickDraftSlot, allDay: boolean): { start: string; end: string } {
    if (allDay) return { start: s.date, end: addDays(s.date, 1) };
    const base = naiveMinutes(`${s.date}T00:00`);
    return { start: fromNaiveMinutes(base + s.start), end: fromNaiveMinutes(base + s.end) };
  }
  async function saveQuick(title: string, calendarId: string, allDay: boolean) {
    if (!quick) return;
    const cal = calendars.find((c) => c.id === calendarId) ?? defaultCalendar;
    const { start, end } = slotTimes(quick.slot, allDay);
    quick = null;
    if (!cal) return;
    await createEvent({
      calendar_id: cal.id, title: title.trim() || "Untitled", description: "", location: "", all_day: allDay, start, end,
      timezone: allDay ? null : tz, rrule: null, exdates: [], label_ids: [], attendees: [], reminders: [...cal.default_reminders],
    });
  }
  function moreFromQuick(title: string, calendarId: string, allDay: boolean) {
    if (!quick) return;
    const { start, end } = slotTimes(quick.slot, allDay);
    const date = quick.slot.date;
    quick = null;
    openNew(date, { title, calendarId, allDay, start, end });
  }

  function openNew(date: string, prefill: EditorPrefill | null = null) {
    quick = null;
    selected = null;
    cursor = date;
    editor = { target: { kind: "new", date }, prefill, key: (editor?.key ?? 0) + 1 };
  }
  function openNewHere() {
    const date = view === "month" ? cursor : cursor;
    const start = Math.min(23 * 60, Math.ceil((date === today ? now : 9 * 60) / 30) * 30);
    const s = fromNaiveMinutes(naiveMinutes(`${date}T00:00`) + start);
    const e = fromNaiveMinutes(naiveMinutes(s) + prefs.defaultLength);
    openNew(date, { start: s, end: e, allDay: false });
  }
  function openEdit(occ: Occurrence) {
    quick = null;
    selected = occ;
    editor = { target: { kind: "edit", occ }, prefill: null, key: (editor?.key ?? 0) + 1 };
  }

  async function createEvent(input: EventInput, verb = "Added") {
    try {
      await api.createEvent(input);
      problem = null;
      showToast(`${verb} “${input.title}” · ${shortDate(input.start.slice(0, 10))}${input.all_day ? "" : ` ${formatTime(input.start)}`}`);
    } catch (e) {
      problem = { message: `Couldn't add “${input.title}”.`, detail: errorText(e), retry: () => createEvent(input, verb) };
    }
    await afterChange();
  }

  // ---- the editor's result ----
  async function onEditorSave(r: EditorResult) {
    if (r.kind === "create") {
      editor = null;
      setCursor(r.input.start.slice(0, 10));
      await createEvent(r.input);
      return;
    }
    const { detail, changes, repeatChanged } = r;
    if (detail.is_recurring && detail.recurrence_id) {
      scopeAsk = {
        action: "edit", title: detail.title, date: shortDate(detail.recurrence_id.slice(0, 10)), allowThis: !repeatChanged,
        run: (scope) => void saveEdit(detail, changes, scope),
      };
      return;
    }
    await saveEdit(detail, changes, "all");
  }
  async function saveEdit(detail: OccurrenceDetail, changes: EventChanges, scope: Scope) {
    scopeAsk = null;
    editor = null;
    const rid = detail.is_recurring ? detail.recurrence_id : null;
    const title = changes.title ?? detail.title;
    try {
      await api.editOccurrence(detail.event_id, rid, scope, changes);
      problem = null;
      showToast(`Saved “${title}”`);
    } catch (e) {
      problem = { message: `Couldn't save “${title}”.`, detail: errorText(e), retry: () => saveEdit(detail, changes, scope) };
    }
    await afterChange();
  }

  // ---- delete, duplicate, share ----
  function askDelete(occ: Pick<Occurrence, "event_id" | "recurrence_id" | "is_recurring" | "title" | "start">) {
    if (occ.is_recurring && occ.recurrence_id) {
      scopeAsk = {
        action: "delete", title: occ.title, date: shortDate(occ.recurrence_id.slice(0, 10)), allowThis: true,
        run: (scope) => void doDelete(occ, scope),
      };
      return;
    }
    void doDelete(occ, "all");
  }
  async function doDelete(occ: Pick<Occurrence, "event_id" | "recurrence_id" | "is_recurring" | "title">, scope: Scope) {
    scopeAsk = null;
    editor = null;
    selected = null;
    try {
      await api.deleteOccurrence(occ.event_id, occ.is_recurring ? occ.recurrence_id : null, scope);
      problem = null;
      showToast(`Deleted “${occ.title}”${occ.is_recurring ? (scope === "this" ? " (this one)" : scope === "following" ? " (this and following)" : " (all)") : ""}`);
    } catch (e) {
      problem = { message: `Couldn't delete “${occ.title}”.`, detail: errorText(e), retry: () => doDelete(occ, scope) };
    }
    await afterChange();
  }
  async function duplicate(occ: Occurrence) {
    let d: OccurrenceDetail;
    try {
      d = await api.getOccurrence(occ.event_id, occ.recurrence_id);
    } catch (e) {
      problem = { message: `Couldn't duplicate “${occ.title}”.`, detail: errorText(e), retry: () => duplicate(occ) };
      return;
    }
    // A copy of this one occurrence, on the same day; it doesn't repeat.
    await createEvent(
      {
        calendar_id: d.calendar_id, title: d.title, description: d.description, location: d.location, all_day: d.all_day,
        start: d.start, end: d.end, timezone: d.timezone, rrule: null, exdates: [], label_ids: d.label_ids,
        attendees: d.attendees, reminders: d.reminders,
      },
      "Duplicated",
    );
  }
  async function share(occ: Occurrence, d: OccurrenceDetail | null) {
    const day = shortDate(occ.start.slice(0, 10), true);
    const when = occ.all_day ? `${day}, all day` : `${day}, ${formatTime(occ.start)}–${formatTime(occ.end)}`;
    const text = [occ.title, when, occ.location, d?.description?.trim()].filter(Boolean).join("\n");
    try {
      await navigator.clipboard.writeText(text);
      showToast("Copied the event to the clipboard", false, 3000);
    } catch {
      showToast("Couldn't reach the clipboard", false, 3000);
    }
  }

  // ---- moving and resizing ----
  function requestShift(occ: Occurrence, shift: TimeShift) {
    const key = occurrenceKey(occ);
    const before = occurrences;
    occurrences = occurrences.map((o) => (occurrenceKey(o) === key ? shiftedOccurrence(o, shift) : o));
    if (occ.is_recurring && occ.recurrence_id) {
      scopeAsk = {
        action: "move", title: occ.title, date: shortDate(occ.recurrence_id.slice(0, 10)), allowThis: true,
        run: (scope) => void saveShift(occ, shift, scope),
        cancel: () => (occurrences = before),
      };
      return;
    }
    void saveShift(occ, shift, "all");
  }
  async function saveShift(occ: Occurrence, shift: TimeShift, scope: Scope) {
    scopeAsk = null;
    const moved = shiftedOccurrence(occ, shift);
    try {
      await api.editOccurrence(occ.event_id, occ.is_recurring ? occ.recurrence_id : null, scope, shiftChanges(occ, shift));
      problem = null;
      const where = moved.all_day ? shortDate(moved.start.slice(0, 10)) : `${shortDate(moved.start.slice(0, 10))} ${formatTime(moved.start)}`;
      showToast(`${shift.startDelta === 0 ? "Changed" : "Moved"} “${occ.title}” · ${where}`);
    } catch (e) {
      problem = { message: `Couldn't move “${occ.title}”.`, detail: errorText(e), retry: () => saveShift(occ, shift, scope) };
    }
    await afterChange();
  }

  async function undoRedo(redo: boolean) {
    try {
      const r = redo ? await api.redo() : await api.undo();
      if (r.done) {
        problem = null;
        showToast(`${redo ? "Redid" : "Undid"}: ${r.label ?? "last change"}`, false, 3000);
      } else showToast(redo ? "Nothing to redo" : "Nothing to undo", false, 2000);
    } catch (e) {
      problem = { message: redo ? "Couldn't redo the change." : "Couldn't undo the change.", detail: errorText(e), retry: loadOccurrences };
    }
    editor = null;
    await reloadAll();
  }

  // ---- quick add, search, notifications ----
  async function onQuick(result: QuickAddResult) {
    switch (result.kind) {
      case "today":
        goToday();
        return;
      case "view":
        setView(result.view);
        return;
      case "goto":
        setCursor(result.date);
        return;
      case "event": {
        const d = result.draft;
        if (!d.dated) {
          openNew(cursor, { title: d.title, location: d.location, calendarId: d.calendarId, labelIds: d.labelIds });
          return;
        }
        const cal = calendars.find((c) => c.id === d.calendarId) ?? defaultCalendar;
        if (!cal) {
          problem = { message: "There is no calendar to add the event to.", detail: "", retry: reloadAll };
          return;
        }
        setCursor(d.start.slice(0, 10));
        await createEvent({
          calendar_id: cal.id, title: d.title || "Untitled", description: "", location: d.location, all_day: d.allDay,
          start: d.start, end: d.end, timezone: d.allDay ? null : tz, rrule: d.rrule, exdates: [], label_ids: d.labelIds,
          attendees: [], reminders: [...cal.default_reminders],
        });
        return;
      }
    }
  }

  function occFromIds(r: { event_id: string; recurrence_id: string | null; calendar_id: string; title: string; location: string; all_day: boolean; start: string; end: string; timezone: string | null }): Occurrence {
    return {
      event_id: r.event_id, calendar_id: r.calendar_id, recurrence_id: r.recurrence_id, title: r.title, description: "",
      location: r.location, all_day: r.all_day, start: r.start, end: r.end, event_start: r.start, event_end: r.end,
      timezone: r.timezone, is_recurring: r.recurrence_id !== null, overridden: false, label_ids: [],
    };
  }
  function openSearchResult(r: SearchResult) {
    searchOpen = false;
    setCursor(r.start.slice(0, 10));
    selected = occFromIds(r);
  }
  async function openOccurrence(t: api.OpenTarget) {
    let d: OccurrenceDetail;
    try {
      d = await api.getOccurrence(t.event_id, t.recurrence_id);
    } catch (e) {
      problem = { message: "Couldn't open that event.", detail: errorText(e), retry: () => void openOccurrence(t) };
      return;
    }
    closeOverlays();
    const date = t.date || d.start.slice(0, 10);
    setCursor(date);
    selected = { ...occFromIds({ ...d, start: date + d.start.slice(10) }), description: d.description, is_recurring: d.is_recurring };
  }

  function closeOverlays() {
    quick = null;
    searchOpen = calendarsOpen = settingsOpen = trashOpen = false;
  }

  // ---- keyboard ----
  function isTyping(t: EventTarget | null) {
    const el = t as HTMLElement | null;
    return !!el && (el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName));
  }
  let modalOpen = $derived(!!(editor || scopeAsk || searchOpen || calendarsOpen || settingsOpen || trashOpen || quick));

  function onKeydown(e: KeyboardEvent) {
    if (e.defaultPrevented) return;
    const mod = e.metaKey || e.ctrlKey;
    const key = e.key.toLowerCase();
    if (mod && !e.altKey && !e.shiftKey && key === "k") {
      if (modalOpen) return;
      header?.focusQuickAdd();
      e.preventDefault();
      return;
    }
    if (e.key === "Escape") {
      if (editor) editor = null;
      else if (selected) selected = null;
      else return;
      e.preventDefault();
      return;
    }
    if (mod && !e.altKey && key === "z" && !isTyping(e.target)) {
      if (!scopeAsk) void undoRedo(e.shiftKey);
      e.preventDefault();
      return;
    }
    if (modalOpen) return;
    if (mod && !e.altKey && key === "f") {
      searchOpen = true;
      e.preventDefault();
      return;
    }
    if (mod && !e.altKey && e.key === ",") {
      settingsOpen = true;
      e.preventDefault();
      return;
    }
    if (mod && !e.altKey && key === "d" && selected) {
      void duplicate(selected);
      e.preventDefault();
      return;
    }
    if (isTyping(e.target) || mod || e.altKey) return;
    if (selected && (e.key === "Backspace" || e.key === "Delete")) {
      askDelete(selected);
      e.preventDefault();
      return;
    }
    if (selected && e.key === "Enter" && !(e.target instanceof HTMLButtonElement)) {
      openEdit(selected);
      e.preventDefault();
      return;
    }
    switch (key) {
      case "t":
        goToday();
        break;
      case "arrowleft":
      case "k":
        goPeriod(-1);
        break;
      case "arrowright":
      case "j":
        goPeriod(1);
        break;
      case "m":
        setView("month");
        break;
      case "w":
        setView("week");
        break;
      case "d":
        setView("day");
        break;
      case "a":
        setView("agenda");
        break;
      case "n":
        openNewHere();
        break;
      case "/":
        searchOpen = true;
        break;
      default:
        return;
    }
    e.preventDefault();
  }
</script>

<svelte:window onkeydown={onKeydown} />

<div class="app">
  <Header
    bind:this={header}
    eyebrow={titles.eyebrow}
    heading={titles.heading}
    {view}
    todayDay={parts(today).day}
    {calendars}
    {labels}
    {today}
    weekStartsOn={prefs.weekStartsOn}
    {defaultCalendar}
    {calendarsOpen}
    onView={setView}
    onPrev={() => goPeriod(-1)}
    onNext={() => goPeriod(1)}
    onToday={goToday}
    onSearch={() => (searchOpen = true)}
    onCalendars={() => (calendarsOpen = !calendarsOpen)}
    onSettings={() => (settingsOpen = true)}
    onQuick={(r) => void onQuick(r)}
  />

  {#if problem}
    <div class="notice" role="alert">
      <span><b>{problem.message}</b>{#if problem.detail} <span class="muted">{problem.detail}</span>{/if}</span>
      <button class="btn outline" onclick={() => problem?.retry()}>Try again</button>
      <button class="icon-btn small" onclick={() => (problem = null)} aria-label="Dismiss">×</button>
    </div>
  {/if}

  <div class="body">
    <main>
      {#if view === "month"}
        <MonthView
          {year}
          {month}
          {today}
          {occurrences}
          {calendars}
          weekStartsOn={prefs.weekStartsOn}
          weekNumbers={prefs.weekNumbers}
          selectedDate={cursor}
          {selectedKey}
          onPickDay={pickDay}
          onCreate={(date, anchor) => startQuick(date, true, 9 * 60, 9 * 60 + prefs.defaultLength, anchor)}
          onSelect={select}
          onShift={requestShift}
        />
      {:else if view === "week" || view === "day"}
        {#key view}
          <TimeView
            days={view === "week" ? week : [cursor]}
            {occurrences}
            {calendars}
            {today}
            {now}
            timeZone={tz}
            secondZone={prefs.secondZone}
            {selectedKey}
            {ghost}
            defaultLength={prefs.defaultLength}
            onSelect={select}
            onCreate={(date, start, end, anchor) => startQuick(date, false, start, end, anchor)}
            onCreateAllDay={(date, anchor) => startQuick(date, true, 9 * 60, 10 * 60, anchor)}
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
          onSelect={select}
          exhausted={agendaDays >= AGENDA_MAX}
          onLoadMore={() => {
            if (agendaDays < AGENDA_MAX) agendaDays = Math.min(AGENDA_MAX, agendaDays + AGENDA_STEP);
          }}
        />
      {/if}
    </main>

    <SidePanel
      selectedDate={cursor}
      {today}
      {now}
      timeZone={tz}
      weekStartsOn={prefs.weekStartsOn}
      {occurrences}
      {calendars}
      {selected}
      {version}
      onPickDate={(d) => {
        selected = null;
        setCursor(d);
      }}
      onSelect={select}
      onClose={() => (selected = null)}
      onEdit={openEdit}
      onDuplicate={(o) => void duplicate(o)}
      onShare={(o, d) => void share(o, d)}
      onDelete={askDelete}
    />
  </div>
</div>

{#if quick}
  <QuickCreate slot={quick.slot} anchor={quick.anchor} calendars={calendars} calendarId={quick.calendarId}
    onSave={(t, c, a) => void saveQuick(t, c, a)} onMore={moreFromQuick} onCancel={() => (quick = null)} />
{/if}

{#if editor}
  {#key editor.key}
    <EventEditor
      target={editor.target}
      prefill={editor.prefill}
      {calendars}
      defaultCalendarId={defaultCalendar?.id ?? null}
      defaultLength={prefs.defaultLength}
      onSave={(r) => void onEditorSave(r)}
      onDelete={(d) => askDelete({ event_id: d.event_id, recurrence_id: d.recurrence_id, is_recurring: d.is_recurring, title: d.title, start: d.start })}
      onClose={() => (editor = null)}
    />
  {/key}
{/if}

{#if calendarsOpen}
  <CalendarsSheet
    {calendars}
    onClose={() => (calendarsOpen = false)}
    onTrash={() => ((calendarsOpen = false), (trashOpen = true))}
    onSettings={() => ((calendarsOpen = false), (settingsOpen = true))}
  />
{/if}
{#if settingsOpen}
  <SettingsDialog {calendars} timeZone={tz} onClose={() => (settingsOpen = false)} />
{/if}
{#if trashOpen}
  <TrashDialog onClose={() => (trashOpen = false)} />
{/if}
{#if searchOpen}
  <SearchDialog {calendars} {today} onOpen={openSearchResult} onClose={() => (searchOpen = false)} />
{/if}
{#if scopeAsk}
  {@const ask = scopeAsk}
  <ScopeDialog action={ask.action} title={ask.title} dateText={ask.date} allowThis={ask.allowThis} onPick={ask.run}
    onCancel={() => {
      ask.cancel?.();
      scopeAsk = null;
    }} />
{/if}

<Toast onUndo={() => void undoRedo(false)} />

<style>
  .app {
    display: flex;
    flex-direction: column;
    height: 100vh;
  }
  .body {
    flex: 1;
    min-height: 0;
    display: flex;
  }
  main {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    padding-top: 4px;
  }
  .notice {
    display: flex;
    align-items: center;
    gap: 12px;
    margin: 8px 24px 0;
    padding: 8px 10px 8px 14px;
    border-radius: 12px;
    background: color-mix(in srgb, #e5747a 18%, var(--color-surface));
    font-size: 13px;
  }
  .notice > span {
    flex: 1;
    min-width: 0;
  }
</style>
