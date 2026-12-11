<!--
  Search ("/" or ⌘F): an input under the header with results as an
  agenda-style list. Results come from Rust (api.searchEvents): titles,
  locations, notes and people; for a series, the next occurrence.

    typing        searches (debounced)
    ↑ / ↓         move through the results
    Return        open the result: the page jumps to its date and opens it
    Esc           close
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { formatDayHeading, formatTime, parts, today as getToday } from "$lib/dates";
  import { errorText } from "$lib/errorText";
  import type { Calendar, SearchResult } from "$lib/types";

  interface Props {
    calendars: Calendar[];
    onOpen: (result: SearchResult) => void;
    onClose: () => void;
  }
  let { calendars, onOpen, onClose }: Props = $props();

  let query = $state("");
  let results: SearchResult[] = $state([]);
  let active = $state(0);
  let searching = $state(false);
  let error = $state("");
  let list: HTMLUListElement | undefined = $state();

  let calById = $derived(new Map(calendars.map((c) => [c.id, c])));
  const thisYear = parts(getToday()).year;

  // Debounced search; only the newest request may write its result.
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
        const found = await api.searchEvents(q, 50);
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
    }, 150);
    return () => clearTimeout(timer);
  });

  function focus(node: HTMLInputElement) {
    node.focus();
  }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      onClose();
    } else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      if (!results.length) return;
      active = (active + (e.key === "ArrowDown" ? 1 : -1) + results.length) % results.length;
      list?.children[active]?.scrollIntoView({ block: "nearest" });
    } else if (e.key === "Enter" && !e.isComposing) {
      e.preventDefault();
      if (results[active]) onOpen(results[active]);
    }
  }

  function when(r: SearchResult): string {
    const date = r.start.slice(0, 10);
    const day = formatDayHeading(date, parts(date).year !== thisYear);
    return r.all_day ? day : `${day} · ${formatTime(r.start)}`;
  }
  /** Which calendar, for screen readers and as a grayscale cue: the glyph. */
  const glyph = (r: SearchResult) => calById.get(r.calendar_id)?.glyph ?? "●";
  const hidden = (r: SearchResult) => !!calById.get(r.calendar_id)?.hidden;
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="backdrop" onclick={onClose}></div>
<div class="panel" role="dialog" aria-label="Search">
  <input
    type="search"
    bind:value={query}
    use:focus
    onkeydown={onKeydown}
    placeholder="Search titles, places, notes, people"
    aria-label="Search events"
    aria-controls="search-results"
    aria-activedescendant={results.length ? `sr-${active}` : undefined}
    autocomplete="off"
    spellcheck="false"
  />
  {#if error}
    <p class="note warn" role="alert">{error}</p>
  {:else if query.trim() && !searching && results.length === 0}
    <p class="note">Nothing matches “{query.trim()}”.</p>
  {/if}
  <ul id="search-results" role="listbox" bind:this={list} aria-label="Results">
    {#each results as r, i (`${r.event_id}|${r.recurrence_id ?? ""}`)}
      <li id="sr-{i}" role="option" aria-selected={i === active}>
        <button class="item" class:active={i === active} onclick={() => onOpen(r)} onmouseenter={() => (active = i)} tabindex="-1">
          <span class="when">{when(r)}</span>
          <span class="glyph" aria-hidden="true">{glyph(r)}</span>
          <span class="title">{r.title}{#if hidden(r)}<span class="muted"> · hidden calendar</span>{/if}</span>
          {#if r.location}<span class="loc">{r.location}</span>{/if}
        </button>
      </li>
    {/each}
  </ul>
  <p class="note keys">↑ ↓ to choose · Return to open · Esc to close</p>
</div>

<style>
  .backdrop {
    position: fixed;
    inset: 0;
    z-index: 20;
  }
  .panel {
    position: fixed;
    z-index: 21;
    top: 64px;
    right: var(--space-5);
    width: min(560px, calc(100vw - 48px));
    max-height: calc(100vh - 96px);
    display: flex;
    flex-direction: column;
    background: var(--color-surface);
    border: var(--size-hairline) solid var(--color-ink);
    border-radius: var(--shape-radius-large);
    box-shadow: var(--shape-shadow);
    padding: var(--space-3) var(--space-4);
  }
  input {
    font-size: var(--font-size-body);
    border-bottom-color: var(--color-ink) !important;
  }
  ul {
    list-style: none;
    margin: var(--space-2) 0 0;
    padding: 0;
    overflow-y: auto;
    min-height: 0;
  }
  .item {
    display: grid;
    grid-template-columns: 12em 1.2em minmax(0, 1fr);
    column-gap: var(--space-2);
    align-items: baseline;
    width: 100%;
    padding: 3px var(--space-2);
    text-align: left;
    font-size: var(--font-size-small);
  }
  .item.active {
    background: var(--color-ink);
    color: var(--color-background);
  }
  .item.active .when,
  .item.active .loc,
  .item.active .muted {
    color: var(--color-background);
  }
  .when {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .glyph {
    text-align: center;
    font-size: 0.85em;
  }
  .title {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .loc {
    grid-column: 3;
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .muted {
    color: var(--color-ink-secondary);
  }
  .note {
    margin: var(--space-2) 0 0;
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
  }
  .warn {
    color: var(--color-ink);
    padding-left: var(--space-2);
    border-left: 2px solid var(--color-ink);
  }
</style>
