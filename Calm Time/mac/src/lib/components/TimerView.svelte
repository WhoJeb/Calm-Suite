<!--
  The Timer home screen.

  While a timer runs:
    ● Calm Time API          ■ Calm Time  / Sync   #dev   $
       1:42                                        Stop ⌃⌥␣
    ━━━━━━━━━━━━━━━━━━━━━━━━──────────────   5:10 of 8:00 today
    since 09:58 · A$71 so far

  When nothing runs: one big "What are you working on?" line (Enter starts;
  the quick-entry grammar works here), then favourites and recent entries as
  plain lines (click = start).

  Below either: the entries list (grouped by day), with a search field ("/").
  The big number changes once a minute, without animation.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock, hmm, addDays, moneyShort } from "$lib/format";
  import { parseLine, submitLine } from "$lib/quick";
  import { errorText } from "$lib/errorText";
  import type { EntryView, Recent } from "$lib/types";
  import EntryList from "./EntryList.svelte";
  import ProjectName from "./ProjectName.svelte";
  import QuickPreview from "./QuickPreview.svelte";

  interface Props {
    selectedId: string | null;
    onSelect: (e: EntryView) => void;
    onOpen: (e: EntryView) => void;
    onToast: (text: string) => void;
  }
  let { selectedId, onSelect, onOpen, onToast }: Props = $props();

  let quick = $state("");
  let quickError = $state("");
  let search = $state("");
  let quickInput: HTMLInputElement | undefined = $state();
  let searchInput: HTMLInputElement | undefined = $state();
  let tagsOpen = $state(false);

  const parsed = $derived(parseLine(quick));
  const run = $derived(app.running);
  const runSeconds = $derived(run ? app.seconds(run) : 0);
  const todaySeconds = $derived(app.dayTotal(app.today));
  const goalSeconds = $derived((app.settings?.daily_goal_minutes ?? 480) * 60);
  const runEarnings = $derived(run && run.billable && run.rate_cents ? Math.floor((2 * runSeconds * run.rate_cents + 3600) / 7200) : 0);
  const runTasks = $derived(app.tasks.filter((t) => t.project_id === run?.project_id && !t.done));

  const shown = $derived.by(() => {
    const q = search.trim().toLowerCase();
    if (!q) return app.entries;
    return app.entries.filter((e) => {
      const hay = [e.description, app.project(e.project_id)?.name, app.task(e.task_id)?.name, ...e.tag_ids.map((t) => app.tag(t)?.name)]
        .join(" ")
        .toLowerCase();
      return hay.includes(q);
    });
  });

  export function focusQuick() {
    if (run) return;
    quickInput?.focus();
  }
  export function focusSearch() {
    searchInput?.focus();
  }

  async function onQuickKey(e: KeyboardEvent) {
    if (e.key === "Enter" && quick.trim()) {
      e.preventDefault();
      try {
        onToast(await submitLine(quick));
        quick = "";
        quickError = "";
      } catch (err) {
        quickError = errorText(err);
      }
    } else if (e.key === "Escape") {
      quick = "";
      (e.target as HTMLInputElement).blur();
      e.preventDefault();
    }
  }

  async function act(what: string, f: () => Promise<unknown>) {
    try {
      await f();
      await app.afterEntryChange();
    } catch (err) {
      app.fail(`Couldn't ${what}.`, err);
    }
  }

  const stop = () => act("stop the timer", () => api.stopTimer());
  const edit = (changes: Record<string, unknown>) => run && act("change the running entry", () => api.updateEntry(run.id, changes));
  const startFrom = (r: Pick<Recent, "description" | "project_id" | "task_id" | "tag_ids" | "billable">) =>
    act("start the timer", () =>
      api.startTimer({ description: r.description, project_id: r.project_id, task_id: r.task_id, tag_ids: r.tag_ids, billable: r.billable }),
    );
  async function favourite(r: Recent) {
    try {
      await api.createFavourite({ description: r.description, project_id: r.project_id, task_id: r.task_id, tag_ids: r.tag_ids, billable: r.billable });
      app.favourites = await api.listFavourites();
    } catch (err) {
      app.fail("Couldn't add the favourite.", err);
    }
  }
  async function unfavourite(id: string) {
    try {
      await api.deleteFavourite(id);
      app.favourites = await api.listFavourites();
    } catch (err) {
      app.fail("Couldn't remove the favourite.", err);
    }
  }
  function toggleTag(id: string) {
    if (!run) return;
    edit({ tag_ids: run.tag_ids.includes(id) ? run.tag_ids.filter((t) => t !== id) : [...run.tag_ids, id] });
  }
  const tagLine = (ids: string[]) => ids.map((t) => app.tag(t)).filter(Boolean).map((t) => `#${t!.name}`).join(" ");
</script>

<div class="timer">
  {#if run}
    <div class="line1">
      <span class="accent dot" aria-label="running">●</span>
      <input
        class="desc"
        type="text"
        value={run.description}
        placeholder="(no description)"
        aria-label="Description"
        onchange={(e) => edit({ description: e.currentTarget.value })}
        onkeydown={(e) => e.key === "Enter" && e.currentTarget.blur()}
      />
      <div class="pickers small">
        <label class="picker" title="Project (@)">
          <select value={run.project_id ?? ""} onchange={(e) => edit({ project_id: e.currentTarget.value || null, task_id: null })}>
            <option value="">@ no project</option>
            {#each app.projects.filter((p) => p.active || p.id === run.project_id) as p (p.id)}
              <option value={p.id}>{p.glyph} {p.name}</option>
            {/each}
          </select>
        </label>
        {#if runTasks.length || run.task_id}
          <label class="picker" title="Task (/)">
            <select value={run.task_id ?? ""} onchange={(e) => edit({ task_id: e.currentTarget.value || null })}>
              <option value="">/ no task</option>
              {#each app.tasks.filter((t) => t.project_id === run.project_id && (!t.done || t.id === run.task_id)) as t (t.id)}
                <option value={t.id}>/ {t.name}</option>
              {/each}
            </select>
          </label>
        {/if}
        <span class="tagpick">
          <button class="action" onclick={() => (tagsOpen = !tagsOpen)} aria-expanded={tagsOpen} title="Tags (#)">
            {tagLine(run.tag_ids) || "# tags"}
          </button>
          {#if tagsOpen}
            <span class="taglist">
              {#each app.tags as t (t.id)}
                <label><input type="checkbox" checked={run.tag_ids.includes(t.id)} onchange={() => toggleTag(t.id)} /> #{t.name}</label>
              {/each}
            </span>
          {/if}
        </span>
        <button class="action" class:off={!run.billable} title="Billable ($)" aria-pressed={run.billable} onclick={() => edit({ billable: !run.billable })}>$</button>
      </div>
    </div>
    <div class="line2">
      <span class="big num" aria-label="Running for {hmm(runSeconds)}">{hmm(runSeconds)}</span>
      <button class="button" onclick={stop}>Stop <kbd>⌃⌥␣</kbd></button>
    </div>
  {:else}
    <input
      bind:this={quickInput}
      bind:value={quick}
      class="quick"
      type="text"
      placeholder="What are you working on?"
      aria-label="What are you working on?"
      onkeydown={onQuickKey}
      oninput={() => (quickError = "")}
    />
    {#if quickError}
      <p class="caption">{quickError}</p>
    {:else if quick.trim()}
      <QuickPreview q={parsed} />
    {:else}
      <p class="caption hint">@project /task #tag $ — or a time like 45m, 9:00-10:30, yesterday</p>
    {/if}
  {/if}

  <div class="goal">
    <div class="bar" aria-hidden="true"><div class="fill" style:width="{Math.min(100, (todaySeconds / goalSeconds) * 100)}%"></div></div>
    <span class="small num">{hmm(todaySeconds)} of {hmm(goalSeconds)} <span class="accent">today</span></span>
  </div>
  {#if run}
    <p class="since small secondary">
      since {clock(run.start_at)}{#if run.day !== app.today}{` (${run.day})`}{/if}{#if run.billable && runEarnings >= 50}{` · ${moneyShort(runEarnings)} so far`}{/if}
    </p>
  {/if}

  {#if !run && (app.favourites.length || app.recent.length)}
    <div class="starts">
      {#if app.favourites.length}
        <h2 class="label">Favourites</h2>
        <ul>
          {#each app.favourites as f (f.id)}
            <li>
              <button class="start" onclick={() => startFrom(f)}>
                <span>{f.description || "(no description)"}</span>
                <ProjectName projectId={f.project_id} taskId={f.task_id} />
                <span class="secondary">{tagLine(f.tag_ids)}{f.billable ? " $" : ""}</span>
              </button>
              <button class="action quiet" title="Remove from favourites" onclick={() => unfavourite(f.id)}>★</button>
            </li>
          {/each}
        </ul>
      {/if}
      {#if app.recent.length}
        <h2 class="label">Recent</h2>
        <ul>
          {#each app.recent.slice(0, 6) as r (r.last_start_at + r.description)}
            <li>
              <button class="start" onclick={() => startFrom(r)}>
                <span>{r.description || "(no description)"}</span>
                <ProjectName projectId={r.project_id} taskId={r.task_id} />
                <span class="secondary">{tagLine(r.tag_ids)}{r.billable ? " $" : ""}</span>
              </button>
              <button class="action quiet" title="Add to favourites" onclick={() => favourite(r)}>☆</button>
            </li>
          {/each}
        </ul>
      {/if}
    </div>
  {/if}

  <div class="searchline">
    <input bind:this={searchInput} bind:value={search} type="search" placeholder="Search entries  /" aria-label="Search entries"
      onkeydown={(e) => { if (e.key === "Escape") { search = ""; e.currentTarget.blur(); e.preventDefault(); } }} />
  </div>

  <EntryList entries={shown} {selectedId} {onSelect} {onOpen} />

  <p class="more">
    <button class="action quiet" onclick={() => { app.listFrom = addDays(app.listFrom, -14); app.loadEntries(); }}>Show two weeks earlier</button>
  </p>
</div>

<style>
  .timer {
    max-width: 960px;
    padding: var(--space-5) var(--space-6) var(--space-6);
  }
  .line1 {
    display: flex;
    align-items: center;
    gap: var(--space-2);
  }
  .dot {
    font-size: var(--font-size-section);
  }
  .desc {
    flex: 1;
    font-size: var(--font-size-section);
    font-family: var(--font-family-display);
    border-bottom-color: transparent !important;
  }
  .desc:focus {
    border-bottom-color: var(--color-ink) !important;
  }
  .pickers {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    flex: none;
  }
  .picker select {
    width: auto;
    max-width: 13em;
    border-bottom-color: transparent;
    cursor: pointer;
  }
  .tagpick {
    position: relative;
  }
  .taglist {
    position: absolute;
    right: 0;
    top: 1.8em;
    z-index: 5;
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 10em;
    padding: var(--space-2) var(--space-3);
    background: var(--color-background);
    border: var(--size-hairline) solid var(--color-ink);
  }
  .off {
    color: var(--color-ink-secondary);
    text-decoration: line-through;
  }
  .line2 {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    padding-left: 1.4em;
  }
  .big {
    font-size: 72px;
    line-height: 1.1;
  }
  .quick {
    font-family: var(--font-family-display);
    font-size: var(--font-size-title);
    padding: var(--space-2) 0;
  }
  .hint {
    margin: var(--space-1) 0 0;
  }
  .goal {
    display: flex;
    align-items: center;
    gap: var(--space-4);
    margin-top: var(--space-4);
  }
  /* The goal hairline: an ink rule filling toward the daily goal. */
  .bar {
    flex: 1;
    height: 3px;
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    position: relative;
  }
  .fill {
    position: absolute;
    left: 0;
    bottom: -1px;
    height: 3px;
    background: var(--color-ink);
  }
  .since {
    margin: var(--space-1) 0 0;
  }
  .starts {
    margin-top: var(--space-5);
  }
  .starts h2 {
    margin: var(--space-3) 0 var(--space-1);
  }
  .starts ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  .starts li {
    display: flex;
    gap: var(--space-2);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  .start {
    flex: 1;
    display: flex;
    gap: var(--space-4);
    padding: 5px 0;
    text-align: left;
    font-size: var(--font-size-line);
  }
  .start:hover > span:first-child {
    text-decoration: underline;
  }
  .searchline {
    margin-top: var(--space-5);
    max-width: 20em;
  }
  .searchline input {
    font-size: var(--font-size-small);
  }
  .more {
    margin-top: var(--space-4);
  }
</style>
