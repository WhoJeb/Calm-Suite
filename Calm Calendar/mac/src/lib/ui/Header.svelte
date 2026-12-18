<!--
  Top of the window: a thin title band (the window can be dragged by it; the
  Mac's traffic lights sit on its left) with the sync state on the right, then
  the main row: eyebrow + big title, previous/next, the New event box, the view
  switch, and Today / Search / Calendars.
-->
<script lang="ts">
  import type { QuickAddResult } from "$lib/quickAdd";
  import { sync, watchSyncStatus } from "$lib/syncStatus.svelte";
  import { syncLine } from "$lib/syncText";
  import type { Calendar, ISODate, Label } from "$lib/types";
  import type { ViewName } from "$lib/windowState";
  import { onMount } from "svelte";
  import Icon from "./Icon.svelte";
  import QuickAddBox from "./QuickAddBox.svelte";

  interface Props {
    eyebrow: string;
    heading: string;
    view: ViewName;
    todayDay: number;
    calendars: Calendar[];
    labels: Label[];
    today: ISODate;
    weekStartsOn: number;
    defaultCalendar: Calendar | undefined;
    calendarsOpen: boolean;
    onView: (v: ViewName) => void;
    onPrev: () => void;
    onNext: () => void;
    onToday: () => void;
    onSearch: () => void;
    onCalendars: () => void;
    onSettings: () => void;
    onQuick: (r: QuickAddResult) => void;
  }
  let {
    eyebrow, heading, view, todayDay, calendars, labels, today, weekStartsOn, defaultCalendar, calendarsOpen,
    onView, onPrev, onNext, onToday, onSearch, onCalendars, onSettings, onQuick,
  }: Props = $props();

  let qa: ReturnType<typeof QuickAddBox> | undefined = $state();
  export function focusQuickAdd() {
    qa?.focus();
  }

  const VIEWS: [ViewName, string, string][] = [
    ["month", "Month", "M"],
    ["week", "Week", "W"],
    ["day", "Day", "D"],
    ["agenda", "Agenda", "A"],
  ];

  let now = $state(new Date());
  onMount(() => {
    watchSyncStatus();
    const t = setInterval(() => (now = new Date()), 30_000);
    return () => clearInterval(t);
  });
  let status = $derived(sync.status);
  let syncText = $derived(syncLine(status, now));
  let syncTone = $derived(!status || status.state === "unpaired" ? "off" : status.state === "idle" ? "ok" : status.state === "syncing" ? "busy" : "warn");
</script>

<header>
  <div class="band" data-tauri-drag-region>
    <span class="app-name" data-tauri-drag-region>Calm Calendar</span>
    {#if syncText}
      <button class="sync {syncTone}" onclick={onSettings} title={status?.message ?? "Sync settings"}>
        <span class="led"></span>{syncText}
      </button>
    {/if}
  </div>

  <div class="row" data-tauri-drag-region>
    <div class="title" data-tauri-drag-region>
      <div class="eyebrow" data-tauri-drag-region>{eyebrow}</div>
      <h1 data-tauri-drag-region>{heading}</h1>
    </div>
    <div class="nav">
      <button class="icon-btn" onclick={onPrev} aria-label="Previous" title="Previous (←)"><Icon name="chevronLeft" /></button>
      <button class="icon-btn" onclick={onNext} aria-label="Next" title="Next (→)"><Icon name="chevronRight" /></button>
    </div>

    <QuickAddBox bind:this={qa} {calendars} {labels} {today} {weekStartsOn} {defaultCalendar} onSubmit={onQuick} />

    <div class="seg" role="group" aria-label="View">
      {#each VIEWS as [id, label, key] (id)}
        <button aria-pressed={view === id} class:on={view === id} onclick={() => onView(id)} title="{label} ({key})">{label}</button>
      {/each}
    </div>

    <div class="tools">
      <button class="icon-btn big" onclick={onToday} aria-label="Today" title="Today (T)">
        <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
          <rect x="3.5" y="5" width="17" height="15.5" rx="2"></rect><path d="M8 3v4M16 3v4M3.5 9.5h17"></path>
          <text x="12" y="18.2" font-size="7.5" font-weight="700" text-anchor="middle" fill="currentColor" stroke="none">{todayDay}</text>
        </svg>
      </button>
      <button class="icon-btn big" onclick={onSearch} aria-label="Search" title="Search (⌘F)"><Icon name="search" size={22} stroke={2} /></button>
      <button class="icon-btn big" class:active={calendarsOpen} onclick={onCalendars} aria-label="Calendars" title="Calendars">
        <Icon name="sliders" size={22} stroke={2} />
      </button>
    </div>
  </div>
</header>

<style>
  header {
    flex: none;
    background: var(--color-background);
    border-bottom: 1px solid var(--color-hairline);
  }
  .band {
    height: 38px;
    display: flex;
    align-items: center;
    justify-content: center;
    position: relative;
    background: var(--color-band);
    border-bottom: 1px solid var(--color-hairline);
    padding: 0 14px 0 84px;
  }
  .app-name {
    font-size: 13px;
    font-weight: 600;
    color: var(--color-ink-secondary);
  }
  .sync {
    position: absolute;
    right: 14px;
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 12px;
    color: var(--color-ink-secondary);
    padding: 3px 8px;
    border-radius: 6px;
  }
  .sync:hover {
    background: var(--color-segment);
  }
  .led {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--color-ink-secondary);
  }
  .sync.ok .led {
    background: var(--color-now);
  }
  .sync.busy .led {
    background: var(--color-accent);
  }
  .sync.warn .led {
    background: #e5a04a;
  }
  .row {
    height: 86px;
    display: flex;
    align-items: center;
    gap: 16px;
    padding: 0 20px 0 24px;
  }
  .title {
    flex: none;
  }
  .eyebrow {
    font-size: 13px;
    font-weight: 600;
    letter-spacing: 0.3em;
    white-space: nowrap;
  }
  h1 {
    font-size: 40px;
    font-weight: 900;
    letter-spacing: -0.03em;
    line-height: 1.05;
    white-space: nowrap;
  }
  .nav {
    display: flex;
    gap: 2px;
    color: var(--color-ink-secondary);
    margin-left: -6px;
  }
  .seg {
    margin-left: auto;
    flex: none;
    display: flex;
    padding: 4px;
    border-radius: var(--radius-pill);
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
  }
  .seg button {
    border-radius: var(--radius-pill);
    padding: 0 14px;
    height: 34px;
    font-weight: 600;
    font-size: 14px;
    color: var(--color-ink-secondary);
  }
  .seg button:hover:not(.on) {
    color: var(--color-ink);
  }
  .seg button.on {
    background: var(--color-segment-active);
    color: var(--color-accent-strong);
  }
  .tools {
    flex: none;
    display: flex;
    gap: 2px;
  }
  .icon-btn.big {
    width: 42px;
    height: 42px;
  }
  .icon-btn.active {
    background: var(--color-surface);
  }
  @media (max-width: 1180px) {
    .seg button {
      padding: 0 10px;
    }
    h1 {
      font-size: 34px;
    }
  }
</style>
