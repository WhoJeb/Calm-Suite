<!--
  A sheet on the right of the window for one entry: description, project, task, tags, billable,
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
  import Icon from "./Icon.svelte";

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
    <div class="head">
      <div class="eyebrow" class:peach={running}>{original ? (running ? "Running entry" : "Edit entry") : "New entry"}</div>
      <h2>{description.trim() || (original ? "(no description)" : "Manual entry")}</h2>
    </div>
    <button class="icon-btn" onclick={onClose} aria-label="Close" title="Close (esc)"><Icon name="close" /></button>
  </header>

  <div class="fields">
    <label class="field">
      <span>Description</span>
      <input bind:this={descInput} type="text" bind:value={description} placeholder="(no description)" spellcheck="false" />
    </label>

    <div class="two">
      <label class="field">
        <span>Project</span>
        <select bind:value={projectId} onchange={() => (taskId = "")}>
          <option value="">No project</option>
          {#each app.projects.filter((p) => p.active || p.id === projectId) as p (p.id)}
            <option value={p.id}>{p.name}</option>
          {/each}
        </select>
      </label>
      {#if tasks.length}
        <label class="field">
          <span>Task</span>
          <select bind:value={taskId}>
            <option value="">No task</option>
            {#each tasks as t (t.id)}<option value={t.id}>{t.name}</option>{/each}
          </select>
        </label>
      {/if}
    </div>

    <div class="field">
      <span>Tags</span>
      <div class="tags">
        {#each app.tags as t (t.id)}
          <button type="button" class="chip" class:on={tagIds.includes(t.id)} aria-pressed={tagIds.includes(t.id)} onclick={() => toggleTag(t.id)}>#{t.name}</button>
        {:else}
          <span class="muted small">No tags yet</span>
        {/each}
      </div>
    </div>

    <label class="switchrow">
      <span><span class="dollar" aria-hidden="true">$</span>Billable</span>
      <input class="switch" type="checkbox" role="switch" bind:checked={billable} onchange={() => (billableTouched = true)} />
    </label>

    <div class="times">
      <label class="field"><span>Date</span><input type="date" bind:value={date} /></label>
      <label class="field"><span>Start</span><input type="text" class="num" bind:value={start} placeholder="09:00" /></label>
      <label class="field"><span>Stop</span><input type="text" class="num" bind:value={stop} placeholder={running ? "running" : "10:00"} /></label>
    </div>

    {#if error}<p class="error" role="alert">{error}</p>{/if}

    <div class="buttons">
      <button class="btn primary" disabled={busy} onclick={save}>{original ? "Save" : "Add entry"}</button>
      <button class="btn quiet" onclick={onClose}>Cancel</button>
    </div>
  </div>

  {#if original}
    <div class="more">
      <div class="splitline">
        <button class="btn ghost sm" onclick={split}><Icon name="split" size={15} />Split at</button>
        <input bind:this={splitInput} data-split type="text" class="num" bind:value={splitAt} aria-label="Split time" />
        <kbd>⌘D</kbd>
      </div>
      <div class="row">
        <button class="btn ghost sm" onclick={continueIt}><Icon name="play" size={13} />Continue <kbd>C</kbd></button>
        <button class="btn danger sm" onclick={remove}><Icon name="trash" size={15} />Delete</button>
      </div>
      {#if original.stopped_by === "conflict"}
        <p class="muted small">Stopped automatically because another timer started (on another device).</p>
      {/if}
      {#if original.overlaps_with.length}
        <p class="muted small">↕ Overlaps {original.overlaps_with.length} other {original.overlaps_with.length === 1 ? "entry" : "entries"}.</p>
      {/if}
      <p class="muted small">Source: {original.source.replace("_", " ")}{original.timezone ? ` · ${original.timezone}` : ""}</p>
    </div>
  {/if}
</aside>

<style>
  .editor {
    position: fixed;
    top: 38px;
    right: 0;
    bottom: 0;
    width: 400px;
    z-index: 40;
    background: var(--color-surface);
    border-left: 1px solid var(--color-hairline);
    box-shadow: -18px 0 50px rgba(0, 0, 0, 0.3);
    padding: 22px 22px 28px;
    display: flex;
    flex-direction: column;
    gap: 18px;
    overflow-y: auto;
  }
  header {
    display: flex;
    align-items: flex-start;
    gap: 12px;
  }
  .head {
    flex: 1;
    min-width: 0;
  }
  h2 {
    font-size: 28px;
    font-weight: 900;
    letter-spacing: -0.025em;
    line-height: 1.1;
    margin-top: 4px;
    overflow-wrap: anywhere;
  }
  .fields {
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  .two {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 12px;
  }
  .two > :only-child {
    grid-column: 1 / -1;
  }
  .tags {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
  }
  .tags .chip {
    height: 28px;
    font-size: 13px;
  }
  .switchrow {
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-size: 14px;
    font-weight: 600;
  }
  .switchrow > span {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .times {
    display: grid;
    grid-template-columns: 1.6fr 1fr 1fr;
    gap: 10px;
  }
  .buttons {
    display: flex;
    gap: 8px;
    align-items: center;
  }
  .more {
    border-top: 1px solid var(--color-hairline);
    padding-top: 16px;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }
  .splitline,
  .row {
    display: flex;
    gap: 8px;
    align-items: center;
  }
  .splitline input {
    width: 5.5em;
  }
  .btn kbd {
    font-size: 11px;
    padding: 0 5px;
  }
</style>
