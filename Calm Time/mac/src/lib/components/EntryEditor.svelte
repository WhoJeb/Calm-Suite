<!--
  Side panel for one entry: description, project, task, tags, billable,
  date, start, stop. For an existing entry also Split, Continue and Delete
  (Delete shows an Undo toast, handled by the page).

  Also used for a NEW manual entry ("N"): same fields, Save creates it.

  Times are typed as HH:MM in the Mac's time zone. A stop time at or before
  the start means "the next day" (an entry across midnight).
-->
<script lang="ts">
  import { onMount, untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { addDays, clock, dayOf, isoFromLocal, normaliseClock } from "$lib/format";
  import { errorText } from "$lib/errorText";
  import type { EditorTarget, Entry } from "$lib/types";

  interface Props {
    target: EditorTarget;
    focusSplit?: boolean;
    onClose: () => void;
    onDeleted: (e: Entry) => void;
    onToast: (text: string) => void;
  }
  let { target, focusSplit = false, onClose, onDeleted, onToast }: Props = $props();

  // A fresh manual entry: the hour that just ended, on 5-minute marks.
  function defaults() {
    const end = new Date(Math.floor(Date.now() / 300_000) * 300_000);
    const start = new Date(end.getTime() - 3_600_000);
    return { start: start.toISOString(), stop: end.toISOString() };
  }

  // The form starts from the entry as it was when the panel opened (the page
  // gives each opening a fresh editor), so read `target` once, untracked.
  const original = untrack(() => (target.kind === "edit" ? target.entry : null));
  const d = defaults();
  let description = $state(original?.description ?? "");
  let projectId = $state(original?.project_id ?? "");
  let taskId = $state(original?.task_id ?? "");
  let tagIds = $state<string[]>(original ? [...original.tag_ids] : []);
  let billable = $state(original?.billable ?? false);
  let billableTouched = $state(original !== null);
  let date = $state(dayOf(original?.start_at ?? d.start));
  let start = $state(clock(original?.start_at ?? d.start));
  let stop = $state(original ? (original.stop_at ? clock(original.stop_at) : "") : clock(d.stop));
  let splitAt = $state("");
  let error = $state("");
  let busy = $state(false);
  let descInput: HTMLInputElement | undefined = $state();
  let splitInput: HTMLInputElement | undefined = $state();

  const running = $derived(original?.running ?? false);
  const tasks = $derived(app.tasks.filter((t) => t.project_id === projectId && (!t.done || t.id === taskId)));

  // The project's billable default, until billable is changed by hand.
  $effect(() => {
    if (!billableTouched) billable = app.project(projectId)?.billable_default ?? false;
  });

  onMount(() => {
    if (original) {
      const s = Date.parse(original.start_at);
      const e = original.stop_at ? Date.parse(original.stop_at) : Date.now();
      splitAt = clock(new Date(Math.round((s + (e - s) / 2) / 60_000) * 60_000).toISOString());
    }
    if (focusSplit) splitInput?.focus();
    else descInput?.focus();
  });

  /** The typed date/times as ISO instants, or an error sentence. */
  function times(): { start_at: string; stop_at: string | null } | string {
    const s = normaliseClock(start);
    if (!s) return "Start isn't a time (use HH:MM).";
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return "Pick a date.";
    const start_at = isoFromLocal(date, s);
    if (running && !stop.trim()) return { start_at, stop_at: null };
    const e = normaliseClock(stop);
    if (!e) return "Stop isn't a time (use HH:MM).";
    return { start_at, stop_at: isoFromLocal(e <= s ? addDays(date, 1) : date, e) };
  }

  async function save() {
    const t = times();
    if (typeof t === "string") return void (error = t);
    busy = true;
    error = "";
    try {
      if (!original) {
        await api.createEntry({
          description, project_id: projectId || null, task_id: taskId || null, tag_ids: tagIds, billable, start_at: t.start_at, stop_at: t.stop_at!,
        });
        onToast("Entry saved.");
      } else {
        const changes: Record<string, unknown> = {};
        if (description !== original.description) changes.description = description;
        if ((projectId || null) !== original.project_id) changes.project_id = projectId || null;
        if ((taskId || null) !== original.task_id) changes.task_id = taskId || null;
        if (JSON.stringify(tagIds) !== JSON.stringify(original.tag_ids)) changes.tag_ids = tagIds;
        if (billable !== original.billable) changes.billable = billable;
        if (Date.parse(t.start_at) !== Date.parse(original.start_at)) changes.start_at = t.start_at;
        // Stop: only when changed by hand (Rust then marks it stopped_by "user").
        if (t.stop_at !== null && (original.stop_at === null || Date.parse(t.stop_at) !== Date.parse(original.stop_at))) changes.stop_at = t.stop_at;
        if (Object.keys(changes).length) await api.updateEntry(original.id, changes);
      }
      await app.afterEntryChange();
      onClose();
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function split() {
    if (!original) return;
    const at = normaliseClock(splitAt);
    if (!at) return void (error = "Split time isn't a time (use HH:MM).");
    // The split time is on the entry's start day, or the next day if earlier than the start.
    const startClock = clock(original.start_at);
    const iso = isoFromLocal(at <= startClock ? addDays(dayOf(original.start_at), 1) : dayOf(original.start_at), at);
    try {
      await api.splitEntry(original.id, iso);
      await app.afterEntryChange();
      onToast(`Split at ${at}.`);
      onClose();
    } catch (e) {
      error = errorText(e);
    }
  }

  async function continueIt() {
    if (!original) return;
    try {
      await api.continueEntry(original.id);
      await app.afterEntryChange();
      onClose();
    } catch (e) {
      error = errorText(e);
    }
  }

  async function remove() {
    if (!original) return;
    try {
      const gone = await api.deleteEntry(original.id);
      await app.afterEntryChange();
      onDeleted(gone);
      onClose();
    } catch (e) {
      error = errorText(e);
    }
  }

  function toggleTag(id: string) {
    tagIds = tagIds.includes(id) ? tagIds.filter((t) => t !== id) : [...tagIds, id];
  }

  function onKey(e: KeyboardEvent) {
    if (e.key === "Enter" && (e.metaKey || (e.target as HTMLElement).tagName === "INPUT") && !e.defaultPrevented) {
      if ((e.target as HTMLElement).dataset.split !== undefined) split();
      else save();
      e.preventDefault();
    }
  }
</script>

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<aside class="editor" aria-label={original ? "Edit entry" : "New entry"} onkeydown={onKey}>
  <header>
    <h2>{original ? (running ? "Running entry" : "Entry") : "New entry"}</h2>
    <button class="action quiet" onclick={onClose} aria-label="Close">Close <kbd>esc</kbd></button>
  </header>

  <label>
    <span class="caption">Description</span>
    <input bind:this={descInput} type="text" bind:value={description} placeholder="(no description)" />
  </label>

  <label>
    <span class="caption">Project</span>
    <select bind:value={projectId} onchange={() => (taskId = "")}>
      <option value="">No project</option>
      {#each app.projects.filter((p) => p.active || p.id === projectId) as p (p.id)}
        <option value={p.id}>{p.glyph} {p.name}</option>
      {/each}
    </select>
  </label>

  {#if tasks.length}
    <label>
      <span class="caption">Task</span>
      <select bind:value={taskId}>
        <option value="">No task</option>
        {#each tasks as t (t.id)}<option value={t.id}>{t.name}</option>{/each}
      </select>
    </label>
  {/if}

  <fieldset>
    <legend class="caption">Tags</legend>
    {#each app.tags as t (t.id)}
      <label class="check"><input type="checkbox" checked={tagIds.includes(t.id)} onchange={() => toggleTag(t.id)} /> #{t.name}</label>
    {:else}
      <span class="caption">No tags yet</span>
    {/each}
  </fieldset>

  <label class="check">
    <input type="checkbox" bind:checked={billable} onchange={() => (billableTouched = true)} /> Billable ($)
  </label>

  <div class="times">
    <label><span class="caption">Date</span><input type="date" bind:value={date} /></label>
    <label><span class="caption">Start</span><input type="text" class="num" bind:value={start} placeholder="09:00" /></label>
    <label><span class="caption">Stop</span><input type="text" class="num" bind:value={stop} placeholder={running ? "running" : "10:00"} /></label>
  </div>

  {#if error}<p class="error small" role="alert">{error}</p>{/if}

  <div class="buttons">
    <button class="button" disabled={busy} onclick={save}>{original ? "Save" : "Add entry"}</button>
    <button class="action quiet" onclick={onClose}>Cancel</button>
  </div>

  {#if original}
    <div class="more">
      <div class="splitline">
        <button class="action" onclick={split}>Split at</button>
        <input bind:this={splitInput} data-split type="text" class="num" bind:value={splitAt} aria-label="Split time" />
        <kbd>⌘D</kbd>
      </div>
      <button class="action" onclick={continueIt}>Continue <kbd>C</kbd></button>
      <button class="action" onclick={remove}>Delete</button>
      {#if original.stopped_by === "conflict"}
        <p class="caption">Stopped automatically because another timer started (on another device).</p>
      {/if}
      {#if original.overlaps_with.length}
        <p class="caption">↕ Overlaps {original.overlaps_with.length} other {original.overlaps_with.length === 1 ? "entry" : "entries"}.</p>
      {/if}
      <p class="caption">Source: {original.source.replace("_", " ")}{original.timezone ? ` · ${original.timezone}` : ""}</p>
    </div>
  {/if}
</aside>

<style>
  .editor {
    width: var(--size-editor);
    flex: none;
    border-left: var(--size-hairline) solid var(--color-hairline);
    background: var(--color-surface);
    box-shadow: var(--shape-shadow);
    padding: var(--space-5) var(--space-4);
    display: flex;
    flex-direction: column;
    gap: var(--space-3);
    overflow-y: auto;
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
  }
  h2 {
    font-size: var(--font-size-section);
  }
  label {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  label.check {
    flex-direction: row;
    align-items: center;
    gap: var(--space-2);
    font-size: var(--font-size-small);
  }
  fieldset {
    border: none;
    margin: 0;
    padding: 0;
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-1) var(--space-3);
  }
  legend {
    padding: 0;
    margin-bottom: 2px;
    width: 100%;
  }
  .times {
    display: grid;
    grid-template-columns: 1.6fr 1fr 1fr;
    gap: var(--space-3);
  }
  .buttons {
    display: flex;
    gap: var(--space-4);
    align-items: center;
  }
  .more {
    border-top: var(--size-hairline) solid var(--color-hairline);
    padding-top: var(--space-3);
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: var(--space-2);
  }
  .splitline {
    display: flex;
    gap: var(--space-2);
    align-items: center;
  }
  .splitline input {
    width: 4.5em;
  }
  .error {
    margin: 0;
  }
</style>
