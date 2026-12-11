<!--
  The Timer home screen ("Instrument" layout; every theme draws it from the
  same variables, so in Paper the cards are flat and square).

    ┌ dial panel ─────────────┐  ┌ Today ── 6:36 / 8:00 ┐
    │   24-hour dial: today's │  │ ━━━━━━━━━━━━──────── │
    │   entries as arcs, the  │  │ 14:24–now ■ API  1:56│
    │   running one in accent │  │ 13:15–14:00 ▲ …  0:45│
    │    since 14:24 · 1:56   │  └──────────────────────┘
    │ Calm Time API      (■)  │  ┌ This week ───────────┐
    │ ■ Calm / Sync #dev $    │  │ ◔ ◑ ◕ ○ ◔ ○ ○        │
    └─────────────────────────┘  └──────────────────────┘

  While a timer runs, below the dial: the editable description, the project /
  task / tags / billable chips and a big Stop button. When nothing runs: one
  big "What are you working on?" line (Enter starts; the quick-entry grammar
  works here), then favourites and recent entries (click = start); the dial
  centre shows today's total.

  Below: the entries list (grouped by day), with a search field ("/").
  The numbers change once a minute, without animation.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock, hmm, addDays, dayHeading, daysBetween, moneyShort, shortWeekday } from "$lib/format";
  import { dialArcs, dialGradient, ringGradient } from "$lib/dial";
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

  const runProject = $derived(app.project(run?.project_id));
  const runTask = $derived(app.task(run?.task_id));

  /** Everything the dial and the Today card may show: the entries, plus the running one if it isn't among them. */
  const all = $derived(run && !app.entries.some((e) => e.id === run.id) ? [run, ...app.entries] : app.entries);
  const colourOf = (e: EntryView) => (e.running ? "var(--color-accent)" : (app.project(e.project_id)?.colour ?? "var(--color-ink-secondary)"));
  const ring = $derived(
    dialGradient(
      dialArcs(all.map((e) => ({ start_at: e.start_at, stop_at: e.running ? null : e.stop_at, colour: colourOf(e) })), app.today, app.now),
      "var(--color-track)",
    ),
  );
  const todayEntries = $derived(all.filter((e) => e.day === app.today).sort((a, b) => b.start_at.localeCompare(a.start_at)));
  const range = (e: EntryView) => `${clock(e.start_at)}–${e.running || !e.stop_at ? "now" : clock(e.stop_at)}`;

  const weekGoal = $derived((app.settings?.weekly_goal_minutes ?? 2400) * 60);
  const week = $derived(
    daysBetween(app.weekStart, addDays(app.weekStart, 6)).map((day) => {
      const total = app.dayTotal(day);
      const fill = day === app.today ? "var(--color-ink)" : "var(--color-ink-secondary)";
      return { day, total, ring: ringGradient(day > app.today ? 0 : total / goalSeconds, fill, "var(--color-track)") };
    }),
  );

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
  <div class="home">
    <section class="panel dialpanel" aria-label="Timer">
      <header class="cardhead">
        <span class="label">{dayHeading(app.today, app.today)}</span>
        <span class="label num">24 h</span>
      </header>

      <div class="dialbox">
        <div class="dial">
          <div class="ticks" aria-hidden="true"></div>
          <div class="ring" role="img" aria-label="Today's tracked time on a 24-hour dial" style:background={ring}></div>
          <span class="hour num n00" aria-hidden="true">00</span>
          <span class="hour num n06" aria-hidden="true">06</span>
          <span class="hour num n12" aria-hidden="true">12</span>
          <span class="hour num n18" aria-hidden="true">18</span>
          <div class="centre">
            {#if run}
              <span class="since">
                <span class="dot" aria-label="running"></span>since <span class="num">{clock(run.start_at)}</span>{#if run.day !== app.today}{` (${run.day})`}{/if}
              </span>
              <span class="big num" aria-label="Running for {hmm(runSeconds)}">{hmm(runSeconds)}</span>
              {#if run.billable && runEarnings >= 50}<span class="since num">{moneyShort(runEarnings)} so far</span>{/if}
            {:else}
              <span class="since">today</span>
              <span class="big num" aria-label="{hmm(todaySeconds)} today">{hmm(todaySeconds)}</span>
              <span class="since num">of {hmm(goalSeconds)}</span>
            {/if}
          </div>
        </div>
      </div>

      {#if run}
        <div class="running">
          <div class="what">
            <input
              class="desc"
              type="text"
              value={run.description}
              placeholder="(no description)"
              aria-label="Description"
              onchange={(e) => edit({ description: e.currentTarget.value })}
              onkeydown={(e) => e.key === "Enter" && e.currentTarget.blur()}
            />
            <div class="chips small">
              <label class="chip pick" title="Project (@)">
                {#if runProject}
                  <span aria-hidden="true" style:color={runProject.colour}>{runProject.glyph}</span><span>{runProject.name}</span>
                {:else}
                  <span class="secondary">@ no project</span>
                {/if}
                <select aria-label="Project" value={run.project_id ?? ""} onchange={(e) => edit({ project_id: e.currentTarget.value || null, task_id: null })}>
                  <option value="">@ no project</option>
                  {#each app.projects.filter((p) => p.active || p.id === run.project_id) as p (p.id)}
                    <option value={p.id}>{p.glyph} {p.name}</option>
                  {/each}
                </select>
              </label>
              {#if runTasks.length || run.task_id}
                <label class="chip pick" title="Task (/)">
                  <span class:secondary={!runTask}>/ {runTask?.name ?? "no task"}</span>
                  <select aria-label="Task" value={run.task_id ?? ""} onchange={(e) => edit({ task_id: e.currentTarget.value || null })}>
                    <option value="">/ no task</option>
                    {#each app.tasks.filter((t) => t.project_id === run.project_id && (!t.done || t.id === run.task_id)) as t (t.id)}
                      <option value={t.id}>/ {t.name}</option>
                    {/each}
                  </select>
                </label>
              {/if}
              <span class="tagpick">
                <button class="chip" class:secondary={!run.tag_ids.length} onclick={() => (tagsOpen = !tagsOpen)} aria-expanded={tagsOpen} title="Tags (#)">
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
              <button class="chip" class:off={!run.billable} title="Billable ($)" aria-pressed={run.billable} onclick={() => edit({ billable: !run.billable })}>
                $ billable
              </button>
            </div>
          </div>
          <button class="stop" onclick={stop} aria-label="Stop timer" title="Stop (⌃⌥Space)"><span aria-hidden="true"></span></button>
        </div>
      {:else}
        <div class="idle">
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

          {#if app.favourites.length || app.recent.length}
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
        </div>
      {/if}
    </section>

    <div class="side">
      <section class="panel card" aria-label="Today">
        <header class="cardhead">
          <h2 class="label">Today</h2>
          <span class="num total">{hmm(todaySeconds)} <span class="secondary">/ {hmm(goalSeconds)}</span></span>
        </header>
        <div class="bar" aria-hidden="true"><div class="fill" style:width="{goalSeconds ? Math.min(100, (todaySeconds / goalSeconds) * 100) : 0}%"></div></div>
        <ul class="ledger">
          {#each todayEntries as e (e.id)}
            {@const p = app.project(e.project_id)}
            <li>
              <button class="lrow" class:live={e.running} class:selected={e.id === selectedId} onclick={() => onSelect(e)} ondblclick={() => onOpen(e)}>
                <span class="num range">{range(e)}</span>
                <span class="lglyph" aria-hidden="true" style:color={p?.colour}>{p?.glyph ?? "·"}</span>
                <span class="ldesc">{e.description || "(no description)"}{#if p}<span class="secondary">{` · ${p.name}`}</span>{/if}</span>
                <span class="num ldur">{hmm(app.seconds(e))}</span>
              </button>
            </li>
          {:else}
            <li class="caption empty">Nothing tracked yet today.</li>
          {/each}
        </ul>
      </section>

      <section class="panel card" aria-label="This week">
        <header class="cardhead">
          <h2 class="label">This week</h2>
          <span class="num">{hmm(app.weekTotal)} <span class="secondary">/ {hmm(weekGoal)}</span></span>
        </header>
        <ul class="week">
          {#each week as d (d.day)}
            <li title="{dayHeading(d.day, app.today)}: {hmm(d.total)}">
              <span class="miniring" aria-hidden="true" style:background={d.ring}></span>
              <span class="wday" class:today={d.day === app.today}>{shortWeekday(d.day).slice(0, 1)}</span>
              <span class="num wtot">{d.total ? hmm(d.total) : "—"}</span>
            </li>
          {/each}
        </ul>
      </section>
    </div>
  </div>

  <section class="panel entries" aria-label="Entries">
    <div class="searchline">
      <input bind:this={searchInput} bind:value={search} type="search" placeholder="Search entries  /" aria-label="Search entries"
        onkeydown={(e) => { if (e.key === "Escape") { search = ""; e.currentTarget.blur(); e.preventDefault(); } }} />
    </div>

    <EntryList entries={shown} {selectedId} {onSelect} {onOpen} />

    <p class="more">
      <button class="action quiet" onclick={() => { app.listFrom = addDays(app.listFrom, -14); app.loadEntries(); }}>Show two weeks earlier</button>
    </p>
  </section>
</div>

<style>
  .timer {
    max-width: 1240px;
    padding: var(--space-4);
    container-type: inline-size;
  }
  .home {
    display: flex;
    flex-direction: column;
    gap: var(--space-4);
  }
  @container (min-width: 900px) {
    .home {
      flex-direction: row;
      align-items: flex-start;
    }
    .dialpanel {
      flex: 0 0 540px;
    }
  }
  .side {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: var(--space-4);
  }
  .dialpanel {
    padding: 28px 32px;
    display: flex;
    flex-direction: column;
    align-items: center;
  }
  .card {
    padding: 22px var(--space-5);
  }
  .cardhead {
    align-self: stretch;
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    gap: var(--space-3);
  }
  .cardhead h2 {
    font-family: var(--font-family-body);
  }
  .total {
    font-size: 22px;
    font-weight: var(--font-weight-medium);
  }
  .total .secondary {
    font-size: var(--font-size-caption);
  }

  /* ---- the 24-hour dial ---- */
  .dialbox {
    width: 100%;
    display: flex;
    justify-content: center;
    padding: 22px 20px;
  }
  .dial {
    position: relative;
    width: min(420px, 100%);
    aspect-ratio: 1;
    container-type: inline-size;
  }
  /* 24 hour ticks around the outside. */
  .ticks {
    position: absolute;
    inset: 0;
    border-radius: 50%;
    background: repeating-conic-gradient(from -0.6deg, var(--color-ink) 0 1.2deg, transparent 1.2deg 15deg);
    -webkit-mask: radial-gradient(closest-side, transparent 0 93%, #000 93.5% 99%, transparent 99.5%);
    mask: radial-gradient(closest-side, transparent 0 93%, #000 93.5% 99%, transparent 99.5%);
  }
  /* The day: a conic gradient (built in dial.ts) cut into a ring. */
  .ring {
    position: absolute;
    inset: 6.2%;
    border-radius: 50%;
    -webkit-mask: radial-gradient(closest-side, transparent 0 79%, #000 79.5%);
    mask: radial-gradient(closest-side, transparent 0 79%, #000 79.5%);
  }
  .hour {
    position: absolute;
    font-size: 11px;
    color: var(--color-ink-secondary);
    line-height: 1;
  }
  .n00 {
    top: -6px;
    left: 50%;
    transform: translate(-50%, -100%);
  }
  .n06 {
    right: -8px;
    top: 50%;
    transform: translate(100%, -50%);
  }
  .n12 {
    bottom: -6px;
    left: 50%;
    transform: translate(-50%, 100%);
  }
  .n18 {
    left: -8px;
    top: 50%;
    transform: translate(-100%, -50%);
  }
  .centre {
    position: absolute;
    inset: 22.8%;
    border-radius: 50%;
    background: color-mix(in srgb, var(--color-surface) 55%, var(--color-band));
    border: var(--shape-event-border);
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 4px;
    text-align: center;
  }
  .since {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
  }
  .dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--color-accent);
    box-shadow: var(--shape-glow);
  }
  .big {
    font-size: clamp(32px, 17cqw, 72px);
    font-weight: var(--font-weight-medium);
    letter-spacing: -0.04em;
    line-height: 1;
  }

  /* ---- below the dial: running ---- */
  .running {
    align-self: stretch;
    display: flex;
    align-items: center;
    gap: var(--space-4);
    margin-top: var(--space-3);
  }
  .what {
    flex: 1;
    min-width: 0;
  }
  .desc {
    font-size: var(--font-size-section);
    font-family: var(--font-family-display);
    font-weight: var(--font-weight-medium);
    border-bottom-color: transparent !important;
  }
  .desc:focus {
    border-bottom-color: var(--color-ink) !important;
  }
  .chips {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-2);
    margin-top: var(--space-2);
  }
  .chips .chip {
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
    cursor: pointer;
    white-space: nowrap;
  }
  /* The project / task chips: the chip shows the choice; an invisible select on top does the picking. */
  .pick {
    position: relative;
  }
  .pick select {
    position: absolute;
    inset: 0;
    opacity: 0;
    width: 100%;
    padding: 0;
    border: 0;
    cursor: pointer;
  }
  .pick:focus-within {
    outline: 1px solid var(--color-ink);
    outline-offset: 2px;
  }
  .tagpick {
    position: relative;
  }
  .taglist {
    position: absolute;
    left: 0;
    top: 2em;
    z-index: 5;
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 10em;
    padding: var(--space-2) var(--space-3);
    background: var(--color-surface);
    border: var(--size-hairline) solid var(--color-hairline);
    border-radius: var(--shape-radius);
    box-shadow: var(--shape-shadow);
  }
  .off {
    text-decoration: line-through;
  }
  /* Stop: a big dark disc (square in Paper, whose radius is 0) with the accent square. */
  .stop {
    width: 72px;
    height: 72px;
    flex: none;
    border-radius: calc(var(--shape-radius) * 10);
    background: var(--color-today-fill);
    border: var(--size-hairline) solid var(--color-ink);
    display: grid;
    place-items: center;
    box-shadow: var(--shape-shadow);
  }
  .stop span {
    width: 20px;
    height: 20px;
    border-radius: calc(var(--shape-radius) * 0.4);
    background: var(--color-accent);
  }
  .stop:hover span {
    background: var(--color-accent-strong);
  }
  @media (prefers-color-scheme: dark) {
    .stop {
      background: var(--color-segment-active);
      border-color: var(--color-hairline);
    }
  }

  /* ---- below the dial: idle ---- */
  .idle {
    align-self: stretch;
    margin-top: var(--space-3);
  }
  .quick {
    font-family: var(--font-family-display);
    font-size: var(--font-size-section);
    padding: var(--space-2) 0;
  }
  .hint {
    margin: var(--space-1) 0 0;
  }
  .starts {
    margin-top: var(--space-4);
  }
  .starts h2 {
    margin: var(--space-3) 0 var(--space-1);
  }
  .starts ul,
  .ledger,
  .week {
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
    min-width: 0;
    display: flex;
    gap: var(--space-3);
    padding: 5px 0;
    text-align: left;
    font-size: var(--font-size-line);
  }
  .start > span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .start:hover > span:first-child {
    text-decoration: underline;
  }

  /* ---- Today ---- */
  .bar {
    height: 6px;
    margin: var(--space-3) 0 6px;
    border-radius: calc(var(--shape-radius) * 0.3);
    background: var(--color-track);
    overflow: hidden;
  }
  .fill {
    height: 100%;
    background: var(--color-ink);
  }
  .ledger li {
    border-bottom: var(--size-hairline) solid var(--color-grid-line);
  }
  .ledger li:last-child {
    border-bottom: none;
  }
  .lrow {
    display: grid;
    grid-template-columns: 6.5em 1.1em minmax(0, 1fr) auto;
    gap: 10px;
    align-items: center;
    width: 100%;
    padding: 10px 0;
    text-align: left;
    font-size: var(--font-size-small);
  }
  .range {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .ldesc {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .ldur {
    text-align: right;
  }
  .live .range,
  .live .ldur {
    color: var(--color-accent-strong);
    font-weight: var(--font-weight-medium);
  }
  .empty {
    padding: 10px 0;
  }

  /* ---- This week ---- */
  .week {
    display: grid;
    grid-template-columns: repeat(7, minmax(0, 1fr));
    gap: var(--space-2);
    margin-top: var(--space-4);
    text-align: center;
  }
  .week li {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 6px;
  }
  .miniring {
    width: 46px;
    max-width: 100%;
    aspect-ratio: 1;
    border-radius: 50%;
    -webkit-mask: radial-gradient(closest-side, transparent 0 66%, #000 67%);
    mask: radial-gradient(closest-side, transparent 0 66%, #000 67%);
  }
  .wday {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .wday.today {
    color: var(--color-ink);
    font-weight: var(--font-weight-bold);
  }
  .wtot {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }

  /* ---- entries ---- */
  .entries {
    margin-top: var(--space-4);
    padding: var(--space-4) var(--space-5) var(--space-5);
  }
  .searchline {
    max-width: 20em;
  }
  .searchline input {
    font-size: var(--font-size-small);
  }
  .more {
    margin: var(--space-4) 0 0;
  }
</style>
