<!--
  Left sidebar (Studio style): mini-month, today's light (Daylight theme), the calendars with show/hide
  toggles, the labels, and at the bottom a quiet sync line plus the settings
  gear. Collapsible with "\".

  Calendars and labels can be managed here: "+" adds one; "Edit" on a row
  opens an inline editor (name, glyph, colour; Delete asks first). After a
  change the sidebar reloads its own lists and calls `api.notifyDataChanged()`
  so the page can reload too. It also reloads on a sync's `data-changed`.

  The footer also opens the Trash (deleted events of the last 30 days).
-->
<script lang="ts">
  import { onMount } from "svelte";
  import MiniMonth from "./MiniMonth.svelte";
  import SettingsPanel from "./SettingsPanel.svelte";
  import TrashPanel from "./TrashPanel.svelte";
  import SyncStatus from "./SyncStatus.svelte";
  import TodaysLight from "./TodaysLight.svelte";
  import { theme } from "$lib/theme.svelte";
  import * as api from "$lib/api";
  import { errorText } from "$lib/errorText";
  import { GLYPHS } from "$lib/settings";
  import type { Calendar, Label } from "$lib/types";

  interface Props {
    year: number;
    month: number;
    today: string;
    calendars: Calendar[];
    labels: Label[];
    timeZone: string;
    /** Minutes since midnight. */
    now: number;
    onPickDate: (date: string) => void;
    onToggleCalendar: (id: string) => void;
  }
  let { year, month, today, calendars, labels, timeZone, now, onPickDate, onToggleCalendar }: Props = $props();

  const COLOURS = ["#3F6C8C", "#8A6A2F", "#4D7A55", "#7A5C8C", "#9A4F3F", "#5E584D"];

  // Lists reloaded here after our own changes or a sync; replaced again by
  // the page's lists whenever those change.
  let ownCalendars = $state<Calendar[] | null>(null);
  let ownLabels = $state<Label[] | null>(null);
  $effect.pre(() => {
    void calendars;
    ownCalendars = null;
  });
  $effect.pre(() => {
    void labels;
    ownLabels = null;
  });
  let shownCalendars = $derived(ownCalendars ?? calendars);
  let shownLabels = $derived(ownLabels ?? labels);

  type Draft = { kind: "calendar" | "label"; id: string | null; name: string; colour: string; glyph: string; confirmDelete: boolean };
  let draft = $state<Draft | null>(null);
  let busy = $state(false);
  let error = $state<string | null>(null);
  let settingsOpen = $state(false);
  let trashOpen = $state(false);

  async function reload() {
    try {
      [ownCalendars, ownLabels] = await Promise.all([api.listCalendars(), api.listLabels()]);
    } catch (e) {
      error = errorText(e);
    }
  }

  onMount(() => api.onDataChanged(reload));

  function newCalendar() {
    const used = new Set(shownCalendars.map((c) => c.glyph));
    const glyph = GLYPHS.find((g) => !used.has(g)) ?? GLYPHS[0];
    draft = { kind: "calendar", id: null, name: "", colour: COLOURS[shownCalendars.length % COLOURS.length], glyph, confirmDelete: false };
    error = null;
  }
  function editCalendar(c: Calendar) {
    draft = { kind: "calendar", id: c.id, name: c.name, colour: c.colour, glyph: c.glyph, confirmDelete: false };
    error = null;
  }
  function newLabel() {
    draft = { kind: "label", id: null, name: "", colour: COLOURS[shownLabels.length % COLOURS.length], glyph: "", confirmDelete: false };
    error = null;
  }
  function editLabel(l: Label) {
    draft = { kind: "label", id: l.id, name: l.name, colour: l.colour, glyph: "", confirmDelete: false };
    error = null;
  }

  async function act(f: () => Promise<unknown>) {
    busy = true;
    error = null;
    try {
      await f();
      draft = null;
      await reload();
      api.notifyDataChanged();
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  function save() {
    const d = draft;
    if (!d || !d.name.trim()) return;
    if (d.kind === "calendar") {
      const old = shownCalendars.find((c) => c.id === d.id);
      const input = {
        name: d.name, colour: d.colour, glyph: d.glyph, sort_order: old?.sort_order ?? null,
        default_reminders: old?.default_reminders ?? [10], hidden: old?.hidden ?? false,
      };
      act(() => (d.id ? api.updateCalendar(d.id, input) : api.createCalendar(input)));
    } else {
      act(() => (d.id ? api.updateLabel(d.id, d.name, d.colour) : api.createLabel(d.name, d.colour)));
    }
  }

  function remove() {
    const d = draft;
    if (!d?.id) return;
    if (!d.confirmDelete) {
      d.confirmDelete = true;
      return;
    }
    const id = d.id;
    act(() => (d.kind === "calendar" ? api.deleteCalendar(id) : api.deleteLabel(id)));
  }

  function onEditorKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      draft = null;
    }
  }
</script>

{#snippet editor(d: Draft)}
  <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
  <form class="editor" onsubmit={(e) => { e.preventDefault(); save(); }} onkeydown={onEditorKeydown}>
    <!-- svelte-ignore a11y_autofocus -->
    <input type="text" bind:value={d.name} placeholder={d.kind === "calendar" ? "Calendar name" : "Label name"} aria-label="Name" autofocus />
    {#if d.kind === "calendar"}
      <div class="row" role="radiogroup" aria-label="Glyph">
        {#each GLYPHS as g (g)}
          <button type="button" class="glyph-pick" class:on={d.glyph === g} role="radio" aria-checked={d.glyph === g} onclick={() => { d.glyph = g; }}>{g}</button>
        {/each}
      </div>
    {/if}
    <div class="row" role="radiogroup" aria-label="Colour">
      {#each COLOURS as c (c)}
        <button type="button" class="colour-pick" class:on={d.colour.toLowerCase() === c.toLowerCase()} style:--c={c} role="radio"
          aria-checked={d.colour.toLowerCase() === c.toLowerCase()} aria-label={c} onclick={() => { d.colour = c; }}></button>
      {/each}
      <input type="color" bind:value={d.colour} aria-label="Other colour" />
    </div>
    <div class="row buttons">
      <button type="submit" class="primary" disabled={busy || !d.name.trim()}>{d.id ? "Save" : "Add"}</button>
      <button type="button" class="link" onclick={() => (draft = null)}>Cancel</button>
      {#if d.id}
        <button type="button" class="link danger" onclick={remove} disabled={busy}>{d.confirmDelete ? "Really delete?" : "Delete"}</button>
      {/if}
    </div>
    {#if d.confirmDelete}
      <p class="note">
        {d.kind === "calendar" ? "This deletes the calendar and all its events, on every synced device." : "The label is removed from every event."}
      </p>
    {/if}
  </form>
{/snippet}

<aside>
  <MiniMonth {year} {month} {today} onPick={onPickDate} />

  {#if theme.id === "daylight"}
    <TodaysLight {today} {timeZone} {now} />
  {/if}

  <section>
    <div class="heading">
      <h2>Calendars</h2>
      <button class="add" onclick={newCalendar} aria-label="New calendar" title="New calendar">+</button>
    </div>
    <ul>
      {#each shownCalendars as cal (cal.id)}
        <li>
          {#if draft?.kind === "calendar" && draft.id === cal.id}
            {@render editor(draft)}
          {:else}
            <div class="item">
              <label class:hidden={cal.hidden}>
                <input type="checkbox" checked={!cal.hidden} onchange={() => onToggleCalendar(cal.id)} />
                <span class="glyph" style:--c={cal.colour} aria-hidden="true">{cal.glyph}</span>
                <span class="name">{cal.name}</span>
              </label>
              <button class="edit" onclick={() => editCalendar(cal)} aria-label={`Edit ${cal.name}`}>Edit</button>
            </div>
          {/if}
        </li>
      {/each}
      {#if draft?.kind === "calendar" && draft.id === null}
        <li>{@render editor(draft)}</li>
      {/if}
    </ul>
  </section>

  <section>
    <div class="heading">
      <h2>Labels</h2>
      <button class="add" onclick={newLabel} aria-label="New label" title="New label">+</button>
    </div>
    {#if shownLabels.length === 0 && !(draft?.kind === "label")}
      <p class="empty">No labels yet</p>
    {/if}
    <ul>
      {#each shownLabels as label (label.id)}
        <li>
          {#if draft?.kind === "label" && draft.id === label.id}
            {@render editor(draft)}
          {:else}
            <div class="item">
              <span class="label">
                <span class="swatch" style:--c={label.colour} aria-hidden="true"></span>
                {label.name}
              </span>
              <button class="edit" onclick={() => editLabel(label)} aria-label={`Edit ${label.name}`}>Edit</button>
            </div>
          {/if}
        </li>
      {/each}
      {#if draft?.kind === "label" && draft.id === null}
        <li>{@render editor(draft)}</li>
      {/if}
    </ul>
  </section>

  {#if error}
    <p class="note" role="alert">{error}</p>
  {/if}

  <footer>
    <SyncStatus onOpen={() => (settingsOpen = true)} />
    <button class="gear" onclick={() => (trashOpen = true)} aria-label="Trash" title="Trash (deleted events)">Trash</button>
    <button class="gear" onclick={() => (settingsOpen = true)} aria-label="Settings" title="Settings">⚙︎</button>
  </footer>
</aside>

{#if settingsOpen}
  <SettingsPanel onClose={() => (settingsOpen = false)} />
{/if}
{#if trashOpen}
  <TrashPanel onClose={() => (trashOpen = false)} />
{/if}

<style>
  aside {
    width: var(--size-sidebar);
    flex: none;
    background: var(--color-band);
    padding: var(--space-5) var(--space-4) var(--space-3);
    display: flex;
    flex-direction: column;
    gap: var(--space-5);
    overflow-y: auto;
  }
  .heading {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    padding-bottom: var(--space-1);
    margin-bottom: var(--space-2);
  }
  h2 {
    font-size: var(--font-size-small);
    font-weight: var(--font-weight-medium);
  }
  .add {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-body);
    line-height: 1;
    padding: 0 var(--space-1);
  }
  .add:hover {
    color: var(--color-ink);
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
    font-size: var(--font-size-small);
  }
  li {
    padding: 3px 0;
  }
  .item {
    display: flex;
    align-items: center;
    gap: var(--space-2);
  }
  .item > :first-child {
    flex: 1;
    min-width: 0;
  }
  .edit {
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
    opacity: 0;
  }
  .item:hover .edit,
  .edit:focus-visible {
    opacity: 1;
  }
  .edit:hover {
    color: var(--color-ink);
  }
  label {
    display: flex;
    align-items: center;
    gap: var(--space-2);
    cursor: pointer;
  }
  .name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  label.hidden .name,
  label.hidden .glyph {
    color: var(--color-ink-secondary);
    opacity: 0.6;
  }
  /* Glyph in ink on a faint wash of the calendar colour: shape identifies, colour only hints. */
  .glyph {
    width: 1.4em;
    height: 1.4em;
    flex: none;
    display: grid;
    place-items: center;
    background: color-mix(in srgb, var(--c) var(--tint-strength), transparent);
  }
  .label {
    display: flex;
    align-items: center;
    gap: var(--space-2);
  }
  .swatch {
    width: 10px;
    height: 10px;
    flex: none;
    border: var(--size-hairline) solid var(--color-ink-secondary);
    background: color-mix(in srgb, var(--c) var(--tint-strength), transparent);
  }
  .empty,
  .note {
    margin: 0;
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
  }
  .editor {
    display: flex;
    flex-direction: column;
    gap: var(--space-2);
    padding: var(--space-2) 0;
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  .row {
    display: flex;
    gap: var(--space-1);
    align-items: center;
    flex-wrap: wrap;
  }
  .glyph-pick {
    width: 1.6em;
    height: 1.6em;
    display: grid;
    place-items: center;
    border: var(--size-hairline) solid transparent;
  }
  .glyph-pick.on {
    border-color: var(--color-ink);
  }
  .colour-pick {
    width: 16px;
    height: 16px;
    background: var(--c);
    border: var(--size-hairline) solid var(--color-hairline);
  }
  .colour-pick.on {
    outline: 1px solid var(--color-ink);
    outline-offset: 2px;
  }
  input[type="color"] {
    width: 22px;
    height: 18px;
    padding: 0;
    border: var(--size-hairline) solid var(--color-hairline);
    background: none;
  }
  .buttons {
    gap: var(--space-3);
  }
  .primary {
    border: var(--size-hairline) solid var(--color-ink);
    padding: 0 var(--space-2);
    font-size: var(--font-size-caption);
  }
  .primary:hover:not(:disabled) {
    background: var(--color-ink);
    color: var(--color-background);
  }
  .primary:disabled {
    opacity: 0.5;
  }
  .link {
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
    text-decoration: underline;
    text-underline-offset: 3px;
  }
  .link:hover,
  .danger {
    color: var(--color-ink);
  }
  footer {
    margin-top: auto;
    display: flex;
    align-items: flex-end;
    gap: var(--space-2);
  }
  footer :global(.sync) {
    flex: 1;
  }
  .gear {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-small);
    padding-top: var(--space-2);
  }
  .gear:hover {
    color: var(--color-ink);
  }
</style>
