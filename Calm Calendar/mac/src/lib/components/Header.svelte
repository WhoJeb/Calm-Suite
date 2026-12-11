<!--
  Top bar: sidebar toggle, the big title for what is shown (month, week range,
  day, or agenda start), ‹ Today › navigation by the current view's period,
  the "M W D A" view switcher (current underlined) and search.
-->
<script lang="ts">
  import type { ViewName } from "$lib/windowState";

  interface Props {
    /** Title text, and the year part shown in secondary ink. */
    title: string;
    year: string;
    view: ViewName;
    sidebarOpen: boolean;
    onPrev: () => void;
    onNext: () => void;
    onToday: () => void;
    onView: (view: ViewName) => void;
    onSearch: () => void;
    onToggleSidebar: () => void;
  }
  let { title, year, view, sidebarOpen, onPrev, onNext, onToday, onView, onSearch, onToggleSidebar }: Props = $props();

  const views: { v: ViewName; letter: string; name: string }[] = [
    { v: "month", letter: "M", name: "Month" },
    { v: "week", letter: "W", name: "Week" },
    { v: "day", letter: "D", name: "Day" },
    { v: "agenda", letter: "A", name: "Agenda" },
  ];
  const period: Record<ViewName, string> = { month: "month", week: "week", day: "day", agenda: "week" };
</script>

<header>
  <button
    class="icon"
    onclick={onToggleSidebar}
    aria-label={sidebarOpen ? "Hide sidebar" : "Show sidebar"}
    aria-pressed={sidebarOpen}
    title="Toggle sidebar (\)"
  >
    <svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true">
      <rect x="1.5" y="2.5" width="15" height="13" fill="none" stroke="currentColor" />
      <line x1="6.5" y1="2.5" x2="6.5" y2="15.5" stroke="currentColor" />
    </svg>
  </button>

  <h1 class="title">
    <span class="main">{title}</span>
    <span class="year">{year}</span>
  </h1>

  <nav class="nav" aria-label="Change {period[view]}">
    <button onclick={onPrev} aria-label="Previous {period[view]}" title="Previous {period[view]} (← or K)">‹</button>
    <button class="today" onclick={onToday} title="Today (T)">Today</button>
    <button onclick={onNext} aria-label="Next {period[view]}" title="Next {period[view]} (→ or J)">›</button>
  </nav>

  <div class="spacer"></div>

  <div class="views" role="group" aria-label="View">
    {#each views as x (x.v)}
      <button class:active={x.v === view} aria-current={x.v === view ? "page" : undefined} aria-label="{x.name} view"
        title="{x.name} ({x.letter})" onclick={() => onView(x.v)}>{x.letter}</button>
    {/each}
  </div>

  <button class="icon" onclick={onSearch} aria-label="Search" title="Search (/) · Quick add (⌘K)">
    <svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true">
      <circle cx="7.5" cy="7.5" r="5" fill="none" stroke="currentColor" />
      <line x1="11.2" y1="11.2" x2="16" y2="16" stroke="currentColor" />
    </svg>
  </button>
</header>

<style>
  header {
    display: flex;
    align-items: baseline;
    gap: var(--space-5);
    padding: var(--space-4) var(--space-5) var(--space-3);
    white-space: nowrap;
  }
  .title {
    font-size: var(--font-size-title);
    line-height: 1.1;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
  }
  .year {
    color: var(--color-ink-secondary);
  }
  .nav {
    display: flex;
    align-items: baseline;
    gap: var(--space-3);
  }
  .nav button {
    font-size: var(--font-size-body);
    padding: 0 var(--space-1);
  }
  .nav button:not(.today) {
    font-size: 22px;
  }
  .spacer {
    flex: 1;
  }
  /* Paper: letters with the current one underlined. Other themes: a
     segmented control (the --color-segment* and --shape-* tokens). */
  .views {
    display: flex;
    gap: var(--space-3);
    font-family: var(--font-family-display);
    align-self: center;
    background: var(--color-segment);
    border-radius: calc(var(--shape-radius) + 2px);
  }
  :global(:root:not([data-theme="paper"])) .views {
    gap: 2px;
    padding: 3px;
  }
  :global(:root:not([data-theme="paper"])) .views button {
    padding: 3px 10px;
    border-bottom: none;
  }
  .views button {
    color: var(--color-ink-secondary);
    min-width: 1.2em;
    padding-bottom: 2px;
    border-bottom: var(--size-rule) solid transparent;
    border-radius: var(--shape-radius);
  }
  .views button:hover {
    color: var(--color-ink);
  }
  .views button.active {
    color: var(--color-ink);
    border-bottom-color: var(--shape-segment-rule);
    background: var(--color-segment-active);
    box-shadow: var(--shape-shadow);
  }
  .icon {
    align-self: center;
    display: grid;
    place-items: center;
    width: 28px;
    height: 28px;
  }
</style>
