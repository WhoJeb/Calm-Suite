<!--
  The Timer home screen (Meridian):

    SAT 19 DEC   [▶ Start: fix sync bug @calm #dev $   ⌘K]   (Timer|Week|Reports|Projects)  🔍 ⚙
    Today
    ┌ ● RUNNING SINCE 13:58 ──────────────────────────────┐  THIS WEEK
    │ 0:50:12   Dashboard design read                 [■] │  37:40 of 40:00
    │           (■ Calm Suite) (#design) (Not billable)   │  ━━━━━━━━━━━━━━──
    └─────────────────────────────────────────────────────┘  BY PROJECT …
    [ ███ ████ ▒▒▒│              ] day ribbon, now line    START AGAIN …
    08:00   10:00   12:00 …
    TODAY                          tracked 6:00 · billable 2:40
    ▌ Tower deploy fix              11:45–13:30   1:45  ▶
      Calm Suite · #ops

  The quick-entry box in the header starts a timer on Enter (or logs a manual
  entry when a time is typed: "45m", "9:00-10:30", "yesterday"). While a timer
  runs, the card's description, project, task, tags and billable can be
  changed in place. When nothing runs, the card shows today's total.
  The right panel (this week, by project, favourites and recent) hides with "\".
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock, hmm, moneyShort, shortDate, shortWeekday } from "$lib/format";
  import { parseLine, submitLine } from "$lib/quick";
  import { errorText } from "$lib/errorText";
  import type { EntryView, Recent } from "$lib/types";
  import Header from "./Header.svelte";
  import Icon from "./Icon.svelte";
  import EntryRow from "./EntryRow.svelte";
  import QuickPreview from "./QuickPreview.svelte";
  import Ribbon from "./Ribbon.svelte";

  interface Props {
    selectedId: string | null;
    onSelect: (e: EntryView) => void;
    onOpen: (e: EntryView) => void;
    onNew: () => void;
    onToast: (text: string) => void;
  }
  let { selectedId, onSelect, onOpen, onNew, onToast }: Props = $props();

  let quick = $state("");
  let quickError = $state("");
  let quickFocused = $state(false);
  let quickInput: HTMLInputElement | undefined = $state();
  let scroller: HTMLElement | undefined = $state();
  let tagsOpen = $state(false);

  const parsed = $derived(parseLine(quick));
  const run = $derived(app.running);

  // The running card counts seconds; everything else moves once a minute (app.now).
  let tickNow = $state(Date.now());
  $effect(() => {
    if (!run) return;
    tickNow = Date.now();
    const t = setInterval(() => (tickNow = Date.now()), 1000);
    return () => clearInterval(t);
  });
  const runSeconds = $derived(run ? Math.max(0, Math.floor((tickNow - Date.parse(run.start_at)) / 1000)) : 0);
  const runEarnings = $derived(run && run.billable && run.rate_cents ? Math.floor((2 * runSeconds * run.rate_cents + 3600) / 7200) : 0);
  const runTasks = $derived(app.tasks.filter((t) => t.project_id === run?.project_id && !t.done));
  const runProject = $derived(app.project(run?.project_id));
  const runTask = $derived(app.task(run?.task_id));

  /** Everything the ribbon may show: the entries, plus the running one if it isn't among them. */
  const all = $derived(run && !app.entries.some((e) => e.id === run.id) ? [run, ...app.entries] : app.entries);
  const todayAll = $derived(all.filter((e) => e.day === app.today || (e.running && e.day < app.today)));
  const todayRows = $derived(all.filter((e) => e.day === app.today && !e.running).sort((a, b) => b.start_at.localeCompare(a.start_at)));
  const todaySeconds = $derived(app.dayTotal(app.today));
  const todayBillable = $derived(all.filter((e) => e.day === app.today && e.billable).reduce((s, e) => s + app.seconds(e), 0));
  const goalSeconds = $derived((app.settings?.daily_goal_minutes ?? 480) * 60);

  const weekGoal = $derived((app.settings?.weekly_goal_minutes ?? 2400) * 60);
  const weekEarnings = $derived.by(() => {
    let cents = 0;
    for (const e of app.entries) if (e.day >= app.weekStart && !e.running) cents += e.earnings_cents;
    return cents + (run && run.day >= app.weekStart ? runEarnings : 0);
  });
  const weekScale = $derived(Math.max(weekGoal, app.weekTotal, 1));
  /** Recent entries to start again: not the favourites, not what is running now. */
  const sameAs = (a: Pick<Recent, "description" | "project_id" | "task_id">, b: Pick<Recent, "description" | "project_id" | "task_id">) =>
    a.description.trim().toLowerCase() === b.description.trim().toLowerCase() && a.project_id === b.project_id && a.task_id === b.task_id;
  const recentStarts = $derived(
    app.recent.filter((r) => !app.favourites.some((f) => sameAs(f, r)) && !(run && sameAs(run, r))).slice(0, 5),
  );

  export function focusQuick() {
    quickInput?.focus();
  }
  export function scrollTop() {
    scroller?.scrollTo({ top: 0 });
  }

  async function submitQuick() {
    if (!quick.trim()) return;
    try {
      onToast(await submitLine(quick));
      quick = "";
      quickError = "";
    } catch (err) {
      quickError = errorText(err);
    }
  }
  function onQuickKey(e: KeyboardEvent) {
    if (e.key === "Enter" && quick.trim()) {
      e.preventDefault();
      submitQuick();
    } else if (e.key === "Escape") {
      quick = "";
      quickError = "";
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
  const subLine = (r: Pick<Recent, "project_id" | "task_id" | "tag_ids" | "billable">) => {
    const p = app.project(r.project_id);
    const t = app.task(r.task_id);
    return [p ? (t ? `${p.name} / ${t.name}` : p.name) : "No project", tagLine(r.tag_ids)].filter(Boolean).join(" · ");
  };
  /** "1:42" → ["1:42", ":07"]: the big minutes and the small seconds. */
  const secs = (s: number) => `:${String(s % 60).padStart(2, "0")}`;
</script>

<svelte:window onclick={() => (tagsOpen = false)} />

<Header eyebrow="{shortWeekday(app.today)} {shortDate(app.today)}" title="Today">
  <div class="qa" class:focused={quickFocused}>
    <button class="go" onclick={() => (quick.trim() ? submitQuick() : quickInput?.focus())} aria-label="Start" title="Start (Enter)">
      <Icon name="play" size={18} />
    </button>
    <input
      bind:this={quickInput}
      bind:value={quick}
      type="text"
      placeholder={run ? "Switch to: next thing @project #tag $" : "Start: fix sync bug @calm #dev $"}
      aria-label="What are you working on?"
      spellcheck="false"
      autocomplete="off"
      onkeydown={onQuickKey}
      oninput={() => (quickError = "")}
      onfocus={() => (quickFocused = true)}
      onblur={() => (quickFocused = false)}
    />
    <kbd>⌘K</kbd>
    {#if quickError || quick.trim() || quickFocused}
      <div class="qpop">
        {#if quickError}
          <p class="error">{quickError}</p>
        {:else if quick.trim()}
          <QuickPreview q={parsed} />
        {:else}
          <p class="muted small">@project /task #tag $ — or a time like 45m, 9:00-10:30, yesterday. Enter starts.</p>
        {/if}
      </div>
    {/if}
  </div>
</Header>

<div class="body">
  <div class="left" bind:this={scroller}>
    {#if run}
      <section class="run card" aria-label="Running timer">
        <div class="clock">
          <div class="eyebrow peach since">
            <span class="dot" aria-hidden="true"></span>Running since <span class="num">{clock(run.start_at)}</span>{#if run.day !== app.today}&nbsp;· {shortDate(run.day)}{/if}
          </div>
          <div class="big num" aria-label="Running for {hmm(runSeconds)}">{hmm(runSeconds)}<small>{secs(runSeconds)}</small></div>
        </div>
        <div class="what">
          <input
            class="desc"
            type="text"
            value={run.description}
            placeholder="(no description)"
            aria-label="Description"
            spellcheck="false"
            onchange={(e) => edit({ description: e.currentTarget.value })}
            onkeydown={(e) => e.key === "Enter" && e.currentTarget.blur()}
          />
          <div class="chips">
            <label class="chip pick" title="Project (@)">
              {#if runProject}
                <span class="sw" style:--c={app.colour(runProject.id)} aria-hidden="true"></span>{runProject.name}
              {:else}
                <span class="muted">@ No project</span>
              {/if}
              <select aria-label="Project" value={run.project_id ?? ""} onchange={(e) => edit({ project_id: e.currentTarget.value || null, task_id: null })}>
                <option value="">No project</option>
                {#each app.projects.filter((p) => p.active || p.id === run.project_id) as p (p.id)}
                  <option value={p.id}>{p.name}</option>
                {/each}
              </select>
            </label>
            {#if runTasks.length || run.task_id}
              <label class="chip pick" class:muted={!runTask} title="Task (/)">
                / {runTask?.name ?? "No task"}
                <select aria-label="Task" value={run.task_id ?? ""} onchange={(e) => edit({ task_id: e.currentTarget.value || null })}>
                  <option value="">No task</option>
                  {#each app.tasks.filter((t) => t.project_id === run.project_id && (!t.done || t.id === run.task_id)) as t (t.id)}
                    <option value={t.id}>{t.name}</option>
                  {/each}
                </select>
              </label>
            {/if}
            <span class="tagpick">
              <button class="chip" class:muted={!run.tag_ids.length} onclick={(e) => { e.stopPropagation(); tagsOpen = !tagsOpen; }} aria-expanded={tagsOpen} title="Tags (#)">
                {tagLine(run.tag_ids) || "# Tags"}
              </button>
              {#if tagsOpen}
                <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
                <div class="pop taglist" onclick={(e) => e.stopPropagation()}>
                  {#each app.tags as t (t.id)}
                    <label class="item"><input type="checkbox" checked={run.tag_ids.includes(t.id)} onchange={() => toggleTag(t.id)} /> #{t.name}</label>
                  {:else}
                    <p class="muted small empty">No tags yet — add them under Tags.</p>
                  {/each}
                </div>
              {/if}
            </span>
            <button class="chip" class:muted={!run.billable} title="Billable ($)" aria-pressed={run.billable} onclick={() => edit({ billable: !run.billable })}>
              {#if run.billable}<span class="dollar" aria-hidden="true">$</span>Billable{#if runEarnings >= 50}<span class="muted num">· {moneyShort(runEarnings)}</span>{/if}{:else}Not billable{/if}
            </button>
          </div>
        </div>
        <div class="acts">
          <button class="icon-btn small" onclick={() => onOpen(run)} aria-label="Edit running entry" title="Edit (E)"><Icon name="edit" size={18} /></button>
          <button class="stop" onclick={stop} aria-label="Stop timer" title="Stop (S, or ⌃⌥Space anywhere)"><Icon name="stop" size={24} /></button>
        </div>
      </section>
    {:else}
      <section class="run card idle" aria-label="Today so far">
        <div class="clock">
          <div class="eyebrow">Nothing running</div>
          <div class="big num" aria-label="{hmm(todaySeconds)} today">{hmm(todaySeconds)}<small class="of">of {hmm(goalSeconds)}</small></div>
        </div>
        <div class="what">
          <div class="prompt">What are you working on?</div>
          <p class="muted hint">Type it in the box above and press Enter — or pick something under Start again.</p>
        </div>
        <div class="acts">
          <button class="icon-btn small" onclick={onNew} aria-label="New manual entry" title="New manual entry (N)"><Icon name="plus" size={18} /></button>
          <button class="stop start" onclick={() => quickInput?.focus()} aria-label="Start a timer" title="Start (S)"><Icon name="play" size={28} /></button>
        </div>
      </section>
    {/if}

    <div class="ribbonbox">
      <Ribbon day={app.today} entries={todayAll} now={app.now} {selectedId} {onSelect} {onOpen} />
    </div>

    <div class="daycap">
      <span class="eyebrow">Today</span>
      <span class="muted small">tracked <b class="num">{hmm(todaySeconds)}</b> · billable <span class="num">{hmm(todayBillable)}</span></span>
    </div>
    {#each todayRows as e (e.id)}
      <EntryRow entry={e} selected={e.id === selectedId} {onSelect} {onOpen} />
    {:else}
      <p class="empty muted">{run ? "Nothing else tracked today." : "Nothing tracked yet today."}</p>
    {/each}
  </div>

  {#if app.panelOpen}
    <aside class="panel" aria-label="This week">
      <div class="eyebrow">This week</div>
      <div class="wk"><span class="num">{hmm(app.weekTotal)}</span><span class="muted">of {hmm(weekGoal)}</span></div>
      <div class="track" aria-hidden="true">
        {#each app.weekByProject as [pid, s] (pid)}<i style:width="{(s / weekScale) * 100}%" style:background={app.colour(pid)}></i>{/each}
      </div>
      <p class="muted small wknote">
        {#if app.weekTotal >= weekGoal}{hmm(app.weekTotal - weekGoal)} over goal{:else}{hmm(weekGoal - app.weekTotal)} to go{/if}{#if weekEarnings > 0}&nbsp;· {moneyShort(weekEarnings)} billable{/if}
      </p>

      <div class="hair"></div>
      <div class="eyebrow">By project</div>
      {#each app.weekByProject as [pid, s] (pid)}
        <div class="pr"><span class="sw" style:--c={app.colour(pid)}></span><span class="nm">{app.project(pid)?.name ?? "No project"}</span><span class="v num">{hmm(s)}</span></div>
      {:else}
        <p class="muted small">Nothing tracked this week yet.</p>
      {/each}

      {#if app.favourites.length || recentStarts.length}
        <div class="hair"></div>
        <div class="eyebrow">Start again</div>
        <ul class="starts">
          {#each app.favourites as f (f.id)}
            <li>
              <button class="start" onclick={() => startFrom(f)} title="Start “{f.description || '(no description)'}”">
                <span class="bar" style:--c={app.colour(f.project_id)}></span>
                <span class="text"><span class="t">{f.description || "(no description)"}{#if f.billable}<span class="dollar">$</span>{/if}</span><span class="s">{subLine(f)}</span></span>
              </button>
              <button class="icon-btn small fav on" title="Remove from favourites" aria-label="Remove from favourites" onclick={() => unfavourite(f.id)}><Icon name="star" size={16} fill /></button>
            </li>
          {/each}
          {#each recentStarts as r (r.last_start_at + r.description)}
            <li>
              <button class="start" onclick={() => startFrom(r)} title="Start “{r.description || '(no description)'}”">
                <span class="bar" style:--c={app.colour(r.project_id)}></span>
                <span class="text"><span class="t">{r.description || "(no description)"}{#if r.billable}<span class="dollar">$</span>{/if}</span><span class="s">{subLine(r)}</span></span>
              </button>
              <button class="icon-btn small fav" title="Add to favourites" aria-label="Add to favourites" onclick={() => favourite(r)}><Icon name="star" size={16} /></button>
            </li>
          {/each}
        </ul>
      {/if}
    </aside>
  {/if}
</div>

<style>
  /* ---- quick entry (in the header) ---- */
  .qa {
    position: relative;
    flex: 1 1 440px;
    max-width: 470px;
    min-width: 240px;
    height: 46px;
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 0 12px 0 6px;
    border-radius: 12px;
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
  }
  .qa.focused {
    border-color: var(--color-accent);
    box-shadow: var(--shape-glow);
  }
  .qa .go {
    width: 34px;
    height: 34px;
    border-radius: 9px;
    display: grid;
    place-items: center;
    color: var(--color-accent);
    flex: none;
  }
  .qa .go:hover {
    background: var(--color-segment);
  }
  .qa input {
    flex: 1;
    border: none;
    background: none;
    padding: 0;
    font-size: 16px;
    box-shadow: none;
  }
  .qpop {
    position: absolute;
    left: -1px;
    right: -1px;
    top: 52px;
    z-index: 25;
    padding: 12px 14px;
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
    border-radius: 12px;
    box-shadow: 0 18px 50px rgba(0, 0, 0, 0.3);
  }

  /* ---- layout ---- */
  .body {
    flex: 1;
    min-height: 0;
    display: flex;
  }
  .left {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
    padding: 22px 28px 40px;
  }
  .panel {
    width: var(--panel-width);
    flex: none;
    border-left: 1px solid var(--color-hairline);
    padding: 24px 22px;
    overflow-y: auto;
    display: flex;
    flex-direction: column;
  }

  /* ---- the running card ---- */
  .run {
    display: flex;
    align-items: center;
    gap: 28px;
    padding: 22px 24px 22px 26px;
    border-radius: 20px;
  }
  .clock {
    flex: none;
  }
  .since {
    display: flex;
    align-items: center;
    gap: 8px;
    white-space: nowrap;
  }
  .since .dot {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--color-accent);
  }
  .big {
    margin-top: 8px;
    font-size: 76px;
    font-weight: 900;
    letter-spacing: -0.04em;
    line-height: 1;
    white-space: nowrap;
  }
  .big small {
    font-size: 40px;
    font-weight: 800;
    color: var(--color-ink-secondary);
  }
  .big small.of {
    font-size: 18px;
    font-weight: 600;
    letter-spacing: 0;
    margin-left: 10px;
  }
  .what {
    flex: 1;
    min-width: 0;
  }
  .desc {
    font-size: 24px;
    font-weight: 800;
    letter-spacing: -0.015em;
    background: none;
    border: 1px solid transparent;
    margin-left: -10px;
    padding: 2px 9px;
  }
  .desc:hover {
    border-color: var(--color-hairline);
  }
  .chips {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin-top: 10px;
  }
  .chips .chip {
    cursor: pointer;
  }
  /* Project / task: the chip shows the choice; an invisible select on top does the picking. */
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
    outline: 2px solid var(--color-accent);
    outline-offset: 2px;
  }
  .tagpick {
    position: relative;
  }
  .taglist {
    left: 0;
    top: 36px;
    min-width: 180px;
    max-height: 260px;
    overflow-y: auto;
  }
  .taglist .item {
    cursor: pointer;
  }
  .taglist .empty {
    padding: 6px 10px;
  }
  .acts {
    margin-left: auto;
    display: flex;
    align-items: center;
    gap: 10px;
    flex: none;
  }
  .stop {
    width: 72px;
    height: 72px;
    border-radius: 20px;
    background: var(--color-accent);
    color: var(--ink-on-accent);
    display: grid;
    place-items: center;
    flex: none;
  }
  .stop:hover {
    filter: brightness(1.05);
  }
  .prompt {
    font-size: 24px;
    font-weight: 800;
    letter-spacing: -0.015em;
  }
  .hint {
    margin-top: 6px;
    font-size: 14px;
  }

  /* ---- ribbon + today ---- */
  .ribbonbox {
    margin-top: 22px;
  }
  .daycap {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin: 20px 0 2px;
  }
  .daycap b {
    color: var(--color-ink);
  }
  .empty {
    padding: 14px 0;
  }

  /* ---- right panel ---- */
  .wk {
    display: flex;
    align-items: baseline;
    gap: 8px;
    margin: 8px 0 10px;
  }
  .wk .num {
    font-size: 34px;
    font-weight: 900;
    letter-spacing: -0.03em;
  }
  .wk .muted {
    font-size: 14px;
  }
  .wknote {
    margin-top: 8px;
  }
  .panel .hair {
    margin: 18px 0 14px;
    flex: none;
  }
  .panel > .eyebrow {
    margin-bottom: 4px;
  }
  .pr {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 6px 0;
    font-size: 14.5px;
  }
  .pr .nm {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .pr .v {
    font-weight: 600;
  }
  .starts li {
    display: flex;
    align-items: center;
    gap: 4px;
  }
  .start {
    flex: 1;
    min-width: 0;
    display: flex;
    gap: 12px;
    padding: 8px 6px 8px 0;
    border-radius: 10px;
    text-align: left;
  }
  .start:hover .t {
    color: var(--color-accent-strong);
  }
  .start .text {
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .start .t {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 14.5px;
    font-weight: 600;
  }
  .start .t,
  .start .s {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .start .s {
    font-size: 12.5px;
    color: var(--color-ink-secondary);
  }
  .start .dollar {
    width: 16px;
    height: 16px;
    font-size: 10px;
  }
  .fav {
    opacity: 0;
  }
  .starts li:hover .fav,
  .fav:focus-visible,
  .fav.on {
    opacity: 1;
  }
  .fav.on {
    color: var(--color-accent-strong);
  }

  @media (max-width: 1180px) {
    .big {
      font-size: 60px;
    }
    .big small {
      font-size: 32px;
    }
    .run {
      gap: 20px;
    }
  }
</style>
