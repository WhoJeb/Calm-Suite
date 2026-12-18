<!--
  Calendars: a sheet on the right. Show or hide each calendar (a switch), and
  click one to change its name, colour and default reminders, or delete it.
  "+ New" adds one. Below: .ics import and export, the Trash and Settings.

  Changes go through $lib/api; afterwards `api.notifyDataChanged()` tells the
  page to reload. Show/hide is per device and never synced.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { errorText } from "$lib/errorText";
  import { GLYPHS } from "$lib/settings";
  import type { Calendar, IcsFile, ImportSummary } from "$lib/types";
  import { onMount } from "svelte";
  import Icon from "./Icon.svelte";
  import { REMINDER_CHOICES, SWATCHES, reminderWords } from "./look";
  import { showToast } from "./toasts.svelte";

  interface Props {
    calendars: Calendar[];
    onClose: () => void;
    onTrash: () => void;
    onSettings: () => void;
  }
  let { calendars, onClose, onTrash, onSettings }: Props = $props();

  type Draft = { id: string | null; name: string; colour: string; reminders: number[]; confirmDelete: boolean };
  let draft = $state<Draft | null>(null);
  let busy = $state(false);
  let error = $state<string | null>(null);

  // ---- .ics ----
  let icsFile = $state<IcsFile | null>(null);
  let importTarget = $state("");
  let newCalendarName = $state("");
  let summary = $state<ImportSummary | null>(null);

  onMount(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        if (draft) draft = null;
        else if (icsFile) icsFile = null;
        else onClose();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => window.removeEventListener("keydown", onKey, true);
  });

  async function act(f: () => Promise<unknown>) {
    busy = true;
    error = null;
    try {
      await f();
      api.notifyDataChanged();
      return true;
    } catch (e) {
      error = errorText(e);
      return false;
    } finally {
      busy = false;
    }
  }

  function newCalendar() {
    const used = new Set(calendars.map((c) => c.colour.toUpperCase()));
    const colour = SWATCHES.find((s) => !used.has(s.hex))?.hex ?? SWATCHES[0].hex;
    draft = { id: null, name: "", colour, reminders: [10], confirmDelete: false };
  }
  function edit(c: Calendar) {
    draft = { id: c.id, name: c.name, colour: c.colour, reminders: [...c.default_reminders], confirmDelete: false };
  }

  async function save() {
    const d = draft;
    if (!d || !d.name.trim()) return;
    const old = calendars.find((c) => c.id === d.id);
    const used = new Set(calendars.map((c) => c.glyph));
    const input = {
      name: d.name.trim(),
      colour: d.colour,
      glyph: old?.glyph ?? GLYPHS.find((g) => !used.has(g)) ?? GLYPHS[0],
      sort_order: old?.sort_order ?? null,
      default_reminders: [...d.reminders].sort((a, b) => a - b),
      hidden: old?.hidden ?? false,
    };
    if (await act(() => (d.id ? api.updateCalendar(d.id, input) : api.createCalendar(input)))) draft = null;
  }

  async function remove() {
    const d = draft;
    if (!d?.id) return;
    if (!d.confirmDelete) {
      d.confirmDelete = true;
      return;
    }
    const id = d.id;
    const name = d.name;
    if (await act(() => api.deleteCalendar(id))) {
      draft = null;
      showToast(`Deleted “${name}”`);
    }
  }

  const toggle = (c: Calendar) => act(() => api.toggleCalendarHidden(c.id));

  async function pickIcs() {
    summary = null;
    await act(async () => {
      const f = await api.pickIcsFile();
      if (!f) return;
      icsFile = f;
      importTarget = "";
      newCalendarName = f.preview.suggested_name;
    });
  }
  async function importIcs() {
    const f = icsFile;
    if (!f) return;
    await act(async () => {
      summary = await api.importIcs(f.path, importTarget ? { calendarId: importTarget } : { newCalendarName: newCalendarName.trim() || f.preview.suggested_name });
      icsFile = null;
    });
  }
  async function exportIcs(calendarId: string | null) {
    await act(async () => {
      const r = await api.exportIcs(calendarId);
      if (r) showToast(`Saved ${r.events === 1 ? "1 event" : `${r.events} events`} to ${r.path.split("/").pop()}`, false);
    });
  }

  const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="scrim" onclick={onClose}></div>
<div class="sheet" role="dialog" aria-modal="true" aria-label="Calendars">
  <header>
    <h2>Calendars</h2>
    <button class="icon-btn" onclick={onClose} aria-label="Close"><Icon name="close" /></button>
  </header>

  <div class="scroll">
    <div class="section-head">
      <span class="eyebrow">Yours</span>
      <button class="link" onclick={newCalendar}>+ New</button>
    </div>

    <ul>
      {#each calendars as c (c.id)}
        <li>
          {#if draft?.id === c.id}
            {@render editor(draft)}
          {:else}
            <div class="cal">
              <button class="name" onclick={() => edit(c)} title="Change {c.name}">
                <span class="dot" style:--c={c.colour}></span>
                <span class="n" class:off={c.hidden}>{c.name}</span>
                {#if c.default_reminders.length}<span class="rem" title="Reminds {c.default_reminders.map(reminderWords).join(', ')}"><Icon name="bell" size={14} /></span>{/if}
              </button>
              <input type="checkbox" class="switch" role="switch" checked={!c.hidden} onchange={() => toggle(c)}
                aria-label="Show {c.name}" disabled={busy} />
            </div>
          {/if}
        </li>
      {/each}
      {#if draft && draft.id === null}<li>{@render editor(draft)}</li>{/if}
    </ul>
    <p class="hint">The switch shows or hides a calendar on this Mac only. Hidden calendars don't remind you.</p>

    <div class="rule"></div>
    <p class="eyebrow">Files</p>
    {#if icsFile}
      <form class="import" onsubmit={(e) => { e.preventDefault(); importIcs(); }}>
        <p><b>{icsFile.file_name}</b>: {plural(icsFile.preview.events, "event")}{#if icsFile.preview.exceptions}, {plural(icsFile.preview.exceptions, "changed occurrence")}{/if}{#if icsFile.preview.skipped}; {plural(icsFile.preview.skipped, "item")} can't be imported{/if}.</p>
        <label>Into
          <select bind:value={importTarget}>
            <option value="">A new calendar</option>
            {#each calendars as c (c.id)}<option value={c.id}>{c.name}</option>{/each}
          </select>
        </label>
        {#if importTarget === ""}
          <label>Name <input type="text" bind:value={newCalendarName} spellcheck="false" /></label>
        {/if}
        <div class="buttons">
          <button type="button" class="btn quiet" onclick={() => (icsFile = null)}>Cancel</button>
          <button type="submit" class="btn primary" disabled={busy}>{busy ? "Importing…" : "Import"}</button>
        </div>
      </form>
    {:else}
      <div class="files">
        <button class="btn outline" onclick={pickIcs} disabled={busy}><Icon name="download" size={16} />Import .ics</button>
        <button class="btn outline" onclick={() => exportIcs(null)} disabled={busy}><Icon name="upload" size={16} />Export everything</button>
      </div>
    {/if}
    {#if summary}
      <div class="summary" role="status">
        <p>Into {summary.calendar_name}{summary.created_calendar ? " (new)" : ""}: {plural(summary.imported, "new event")}{#if summary.updated}, {summary.updated} updated{/if}{#if summary.unchanged}, {summary.unchanged} unchanged{/if}.</p>
        {#if summary.skipped.length}<p>Skipped: {summary.skipped.map((k) => `${k.title} (${k.reason})`).join("; ")}</p>{/if}
        {#if summary.unsupported}<p>{plural(summary.unsupported, "detail")} Calm doesn't use went to the end of the notes, under “Imported details”.</p>{/if}
        {#each summary.notes as n, i (i)}<p>{n}</p>{/each}
        <p class="muted">⌘Z undoes the whole import.</p>
      </div>
    {/if}

    {#if error}<p class="error" role="alert">{error}</p>{/if}
  </div>

  <footer>
    <button class="btn quiet" onclick={onTrash}><Icon name="trash" size={16} />Trash</button>
    <button class="btn quiet" onclick={onSettings}><Icon name="gear" size={16} />Settings</button>
  </footer>
</div>

{#snippet editor(d: Draft)}
  <form class="editor" onsubmit={(e) => { e.preventDefault(); save(); }}>
    <!-- svelte-ignore a11y_autofocus -->
    <input type="text" bind:value={d.name} placeholder="Calendar name" aria-label="Name" autofocus />
    <div class="swatches" role="radiogroup" aria-label="Colour">
      {#each SWATCHES as s (s.hex)}
        <button type="button" role="radio" aria-checked={d.colour.toUpperCase() === s.hex} aria-label={s.name} title={s.name}
          class:on={d.colour.toUpperCase() === s.hex} style:background={s.hex} onclick={() => (d.colour = s.hex)}></button>
      {/each}
    </div>
    <p class="eyebrow small">Remind me by default</p>
    <div class="chips">
      {#each d.reminders as m (m)}
        <span class="chip">{reminderWords(m)}<button type="button" onclick={() => (d.reminders = d.reminders.filter((x) => x !== m))} aria-label="Remove"><Icon name="close" size={12} /></button></span>
      {/each}
      <select class="add" value="" onchange={(e) => { const m = Number(e.currentTarget.value); if (!d.reminders.includes(m)) d.reminders = [...d.reminders, m].sort((a, b) => a - b); e.currentTarget.value = ""; }} aria-label="Add a default reminder">
        <option value="" disabled>+ Add</option>
        {#each REMINDER_CHOICES.filter((m) => !d.reminders.includes(m)) as m (m)}<option value={m}>{reminderWords(m)}</option>{/each}
      </select>
    </div>
    <div class="buttons">
      {#if d.id}
        <button type="button" class="btn danger" onclick={remove} disabled={busy}>{d.confirmDelete ? "Delete it and its events?" : "Delete"}</button>
      {/if}
      <span class="grow"></span>
      <button type="button" class="btn quiet" onclick={() => (draft = null)}>Cancel</button>
      <button type="submit" class="btn primary" disabled={busy || !d.name.trim()}>{d.id ? "Save" : "Add"}</button>
    </div>
    {#if d.confirmDelete}<p class="hint">This deletes the calendar and all its events on every synced device. ⌘Z brings it back.</p>{/if}
  </form>
{/snippet}

<style>
  .scrim {
    z-index: 30;
  }
  .sheet {
    position: fixed;
    top: 0;
    right: 0;
    bottom: 0;
    width: 420px;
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
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 46px 18px 8px 24px;
  }
  h2 {
    font-size: 22px;
    font-weight: 900;
    letter-spacing: -0.02em;
  }
  .scroll {
    flex: 1;
    overflow-y: auto;
    padding: 6px 24px 20px;
  }
  .section-head {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin: 6px 0 4px;
  }
  .link {
    color: var(--color-accent-strong);
    font-weight: 600;
    font-size: 13px;
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  .cal {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 44px;
  }
  .name {
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 8px 8px;
    margin-left: -8px;
    border-radius: 8px;
    text-align: left;
  }
  .name:hover {
    background: var(--color-background);
  }
  .name .dot {
    width: 12px;
    height: 12px;
  }
  .n {
    font-size: 15px;
    font-weight: 500;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .n.off {
    color: var(--color-ink-secondary);
  }
  .rem {
    color: var(--color-ink-secondary);
    display: grid;
  }
  .hint {
    font-size: 12px;
    color: var(--color-ink-secondary);
    margin: 8px 0 0;
  }
  .rule {
    height: 1px;
    background: var(--color-hairline);
    margin: 18px 0 14px;
  }
  .eyebrow {
    margin: 0 0 8px;
    font-size: 11px;
  }
  .eyebrow.small {
    margin: 12px 0 6px;
  }
  .files {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
  }
  .editor {
    background: var(--color-background);
    border-radius: 12px;
    padding: 12px;
    margin: 6px 0;
  }
  .swatches {
    display: grid;
    grid-template-columns: repeat(6, 1fr);
    gap: 8px;
    margin-top: 12px;
  }
  .swatches button {
    aspect-ratio: 1;
    border-radius: 50%;
    max-width: 30px;
  }
  .swatches button.on {
    box-shadow: 0 0 0 2px var(--color-background), 0 0 0 4px var(--color-ink);
  }
  .chips {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    align-items: center;
  }
  .chip {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    padding: 3px 4px 3px 10px;
    border-radius: 999px;
    background: var(--color-surface);
    font-size: 12px;
  }
  .chip button {
    width: 20px;
    height: 20px;
    display: grid;
    place-items: center;
    border-radius: 50%;
  }
  select.add {
    width: auto;
    padding: 3px 26px 3px 10px;
    border-radius: 999px;
    font-size: 12px;
  }
  .buttons {
    display: flex;
    gap: 6px;
    align-items: center;
    margin-top: 12px;
  }
  .grow {
    flex: 1;
  }
  .import label {
    display: flex;
    align-items: center;
    gap: 10px;
    margin: 8px 0;
    font-size: 13px;
    color: var(--color-ink-secondary);
  }
  .import p,
  .summary p {
    font-size: 13px;
    margin: 6px 0;
  }
  .summary {
    margin-top: 10px;
    padding: 10px 12px;
    border-radius: 10px;
    background: var(--color-background);
  }
  .error {
    color: #e5747a;
    font-size: 13px;
  }
  footer {
    display: flex;
    justify-content: space-between;
    padding: 10px 16px 16px;
    border-top: 1px solid var(--color-hairline);
  }
</style>
