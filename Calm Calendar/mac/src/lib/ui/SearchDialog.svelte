<!--
  Search (⌘F or /): titles, places, notes and guests, on this Mac (Rust:
  search_events). Upcoming first, then past. ↑/↓ choose, Return opens.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { formatTime } from "$lib/dates";
  import { errorText } from "$lib/errorText";
  import type { Calendar, ISODate, SearchResult } from "$lib/types";
  import Dialog from "./Dialog.svelte";
  import Icon from "./Icon.svelte";
  import { relativeDay } from "./look";

  interface Props {
    calendars: Calendar[];
    today: ISODate;
    onOpen: (r: SearchResult) => void;
    onClose: () => void;
  }
  let { calendars, today, onOpen, onClose }: Props = $props();

  let query = $state("");
  let results: SearchResult[] = $state([]);
  let active = $state(0);
  let searching = $state(false);
  let error = $state("");
  let list: HTMLDivElement | undefined = $state();

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  let upcoming = $derived(results.filter((r) => (r.all_day ? r.end.slice(0, 10) > today : r.end.slice(0, 10) >= today)));
  let past = $derived(results.filter((r) => !upcoming.includes(r)));
  let ordered = $derived([...upcoming, ...past]);

  let seq = 0;
  $effect(() => {
    const q = query.trim();
    const mine = ++seq;
    if (!q) {
      results = [];
      error = "";
      searching = false;
      return;
    }
    searching = true;
    const timer = setTimeout(async () => {
      try {
        const found = await api.searchEvents(q, 60);
        if (mine !== seq) return;
        results = found;
        active = 0;
        error = "";
      } catch (e) {
        if (mine !== seq) return;
        error = errorText(e);
        results = [];
      }
      searching = false;
    }, 120);
    return () => clearTimeout(timer);
  });

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      if (!ordered.length) return;
      active = (active + (e.key === "ArrowDown" ? 1 : -1) + ordered.length) % ordered.length;
      list?.querySelector(`#sr-${active}`)?.scrollIntoView({ block: "nearest" });
    } else if (e.key === "Enter" && !e.isComposing) {
      e.preventDefault();
      if (ordered[active]) onOpen(ordered[active]);
    }
  }

  function when(r: SearchResult): string {
    const day = relativeDay(r.start.slice(0, 10), today);
    return r.all_day ? `${day} · all day` : `${day} · ${formatTime(r.start)} – ${formatTime(r.end)}`;
  }
</script>

{#snippet row(r: SearchResult, i: number)}
  {@const cal = calById.get(r.calendar_id)}
  <button id="sr-{i}" class="item" class:active={i === active} role="option" aria-selected={i === active}
    onclick={() => onOpen(r)} onmouseenter={() => (active = i)} tabindex="-1">
    <span class="bar" style:background={cal?.colour ?? "#7C8591"}></span>
    <span class="what">
      <span class="t">{r.title}</span>
      <span class="m">{when(r)}{#if r.location}{" · "}{r.location}{/if}{#if cal}{" · "}{cal.name}{cal.hidden ? " (hidden)" : ""}{/if}</span>
    </span>
  </button>
{/snippet}

<Dialog label="Search" width={660} at={{ top: 90, left: Math.max(20, (window.innerWidth - 660) / 2) }} onClose={onClose}>
  <div class="search">
    <label class="box">
      <Icon name="search" size={20} />
      <!-- svelte-ignore a11y_autofocus -->
      <input type="search" bind:value={query} onkeydown={onKeydown} placeholder="Search events" aria-label="Search events"
        aria-controls="search-results" autocomplete="off" spellcheck="false" data-autofocus autofocus />
      {#if query.trim() && !searching}<span class="count">{results.length} found</span>{/if}
    </label>

    <div id="search-results" class="results" role="listbox" bind:this={list} aria-label="Results">
      {#if error}
        <p class="note warn">{error}</p>
      {:else if query.trim() && !searching && results.length === 0}
        <p class="note">Nothing matches “{query.trim()}”.</p>
      {:else if !query.trim()}
        <p class="note">Searches titles, places, notes and guests, in every calendar.</p>
      {/if}
      {#if upcoming.length}
        <p class="eyebrow">Upcoming</p>
        {#each upcoming as r, i (`${r.event_id}|${r.recurrence_id ?? ""}`)}{@render row(r, i)}{/each}
      {/if}
      {#if past.length}
        <p class="eyebrow">Past</p>
        {#each past as r, i (`${r.event_id}|${r.recurrence_id ?? ""}`)}{@render row(r, upcoming.length + i)}{/each}
      {/if}
    </div>

    <p class="keys"><kbd>↑</kbd><kbd>↓</kbd> move · <kbd>Return</kbd> open · <kbd>Esc</kbd> close</p>
  </div>
</Dialog>

<style>
  .search {
    padding: 14px 16px 10px;
  }
  .box {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 0 6px 12px;
    border-bottom: 1px solid var(--color-hairline);
    color: var(--color-ink-secondary);
  }
  .box input {
    flex: 1;
    border: 0;
    background: none;
    font-size: 18px;
    font-weight: 600;
    padding: 4px 0;
    color: var(--color-ink);
  }
  .box input:focus {
    box-shadow: none;
  }
  .count {
    font-size: 12px;
    white-space: nowrap;
  }
  .results {
    max-height: min(460px, 60vh);
    overflow-y: auto;
    padding: 4px 0;
  }
  .eyebrow {
    margin: 12px 6px 4px;
    font-size: 11px;
  }
  .note {
    color: var(--color-ink-secondary);
    font-size: 13px;
    margin: 14px 6px;
  }
  .warn {
    color: #e5747a;
  }
  .item {
    width: 100%;
    display: flex;
    gap: 12px;
    padding: 8px 10px;
    border-radius: 10px;
    text-align: left;
  }
  .item.active {
    background: var(--color-background);
  }
  .bar {
    width: 4px;
    border-radius: 2px;
    flex: none;
  }
  .what {
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .t {
    font-weight: 600;
    font-size: 14px;
  }
  .m {
    font-size: 12px;
    color: var(--color-ink-secondary);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .keys {
    margin: 6px 6px 0;
    padding-top: 10px;
    border-top: 1px solid var(--color-hairline);
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  kbd {
    font: 500 11px var(--font-family-body);
    border: 1px solid var(--color-hairline);
    border-radius: 5px;
    padding: 0 5px;
    margin-right: 2px;
  }
</style>
