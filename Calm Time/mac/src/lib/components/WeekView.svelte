<!--
  Week: this week's days at a glance (total against the daily goal, today in
  peach), then every recent entry grouped by day, newest first, with a search
  field ("/") and "Show two weeks earlier".
-->
<script lang="ts">
  import { tick } from "svelte";
  import { app } from "$lib/app.svelte";
  import { addDays, daysBetween, hmm, shortWeekday } from "$lib/format";
  import { isoWeek, rangeTitle } from "$lib/period";
  import type { EntryView } from "$lib/types";
  import EntryList from "./EntryList.svelte";
  import Header from "./Header.svelte";
  import Icon from "./Icon.svelte";

  interface Props {
    selectedId: string | null;
    onSelect: (e: EntryView) => void;
    onOpen: (e: EntryView) => void;
    onNew: () => void;
  }
  let { selectedId, onSelect, onOpen, onNew }: Props = $props();

  let search = $state("");
  let searchInput: HTMLInputElement | undefined = $state();

  // The Search button and "/" ask for the field.
  $effect(() => {
    if (!app.wantSearch) return;
    app.wantSearch = false;
    tick().then(() => searchInput?.focus());
  });

  const weekEnd = $derived(addDays(app.weekStart, 6));
  const goal = $derived((app.settings?.daily_goal_minutes ?? 480) * 60);
  const week = $derived(
    daysBetween(app.weekStart, weekEnd).map((day) => {
      const segs = new Map<string, number>();
      for (const e of app.entries) if (e.day === day) segs.set(e.project_id ?? "", (segs.get(e.project_id ?? "") ?? 0) + app.seconds(e));
      const total = [...segs.values()].reduce((a, b) => a + b, 0);
      return { day, total, segs: [...segs.entries()].sort((a, b) => b[1] - a[1]) };
    }),
  );
  const scale = $derived(Math.max(goal, ...week.map((d) => d.total), 1));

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
</script>

<Header eyebrow="Week {isoWeek(app.weekStart)} · {rangeTitle('week', app.weekStart, weekEnd, app.today)}" title="This week">
  <label class="search">
    <Icon name="search" size={18} />
    <input bind:this={searchInput} bind:value={search} type="search" placeholder="Search entries" aria-label="Search entries" spellcheck="false"
      onkeydown={(e) => { if (e.key === "Escape") { search = ""; e.currentTarget.blur(); e.preventDefault(); } }} />
    <kbd>/</kbd>
  </label>
  <button class="btn ghost" onclick={onNew} title="New manual entry (N)"><Icon name="plus" size={17} />Entry</button>
</Header>

<div class="body">
  <div class="inner">
    <div class="days">
      {#each week as d (d.day)}
        <div class="day card" class:today={d.day === app.today} class:future={d.day > app.today}>
          <span class="wd">{d.day === app.today ? "Today" : shortWeekday(d.day)} <span class="muted">{Number(d.day.slice(8))}</span></span>
          <span class="tot num">{d.total ? hmm(d.total) : "–"}</span>
          <span class="track" aria-hidden="true">
            {#each d.segs as [pid, s] (pid)}<i style:width="{(s / scale) * 100}%" style:background={app.colour(pid)}></i>{/each}
          </span>
        </div>
      {/each}
    </div>
    <div class="sum muted small">
      <span><b class="num">{hmm(app.weekTotal)}</b> this week</span>
      <span>daily goal <span class="num">{hmm(goal)}</span></span>
    </div>

    <EntryList entries={shown} {selectedId} {onSelect} {onOpen} />

    <p class="more">
      <button class="btn ghost sm" onclick={() => { app.listFrom = addDays(app.listFrom, -14); app.loadEntries(); }}>Show two weeks earlier</button>
    </p>
  </div>
</div>

<style>
  .search {
    position: relative;
    flex: 1 1 360px;
    max-width: 380px;
    min-width: 200px;
    height: 46px;
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 0 12px 0 14px;
    border-radius: 12px;
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
    color: var(--color-ink-secondary);
  }
  .search:focus-within {
    border-color: var(--color-accent);
    box-shadow: var(--shape-glow);
  }
  .search input {
    flex: 1;
    border: none;
    background: none;
    padding: 0;
    font-size: 16px;
    box-shadow: none;
    color: var(--color-ink);
  }
  .search input::-webkit-search-cancel-button {
    display: none;
  }
  .body {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
  }
  .inner {
    max-width: 1400px;
    padding: 22px 28px 48px;
  }
  .days {
    display: grid;
    grid-template-columns: repeat(7, minmax(0, 1fr));
    gap: 10px;
  }
  .day {
    display: flex;
    flex-direction: column;
    gap: 6px;
    padding: 14px 14px 16px;
    border-radius: 16px;
  }
  .wd {
    font-size: 13px;
    font-weight: 600;
  }
  .today .wd {
    color: var(--color-accent-strong);
    font-weight: 700;
  }
  .tot {
    font-size: 26px;
    font-weight: 900;
    letter-spacing: -0.03em;
  }
  .future .tot {
    color: var(--color-ink-secondary);
  }
  .track {
    height: 6px;
  }
  .sum {
    display: flex;
    justify-content: space-between;
    margin-top: 10px;
  }
  .sum b {
    color: var(--color-ink);
  }
  .more {
    margin-top: 22px;
  }
</style>
