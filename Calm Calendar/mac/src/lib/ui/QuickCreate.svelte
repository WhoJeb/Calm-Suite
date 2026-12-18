<!--
  The small "New event" card beside a clicked or dragged-out time (or a
  double-clicked day): a title, when, which calendar. Return saves, Esc
  cancels, "More options" opens the full editor with everything filled in.
-->
<script lang="ts" module>
  export interface QuickDraftSlot {
    date: string;
    allDay: boolean;
    /** Minutes from midnight (timed events). */
    start: number;
    end: number;
  }
</script>

<script lang="ts">
  import { onMount, tick, untrack } from "svelte";
  import type { Calendar } from "$lib/types";
  import { shortDate } from "./look";

  interface Props {
    slot: QuickDraftSlot;
    anchor: DOMRect;
    calendars: Calendar[];
    calendarId: string;
    onSave: (title: string, calendarId: string, allDay: boolean) => void;
    onMore: (title: string, calendarId: string, allDay: boolean) => void;
    onCancel: () => void;
  }
  let { slot, anchor, calendars, calendarId, onSave, onMore, onCancel }: Props = $props();

  let title = $state("");
  let calId = $state(untrack(() => calendarId));
  let allDay = $state(untrack(() => slot.allDay));
  let card: HTMLDivElement | undefined = $state();
  let input: HTMLInputElement | undefined = $state();

  const W = 300;
  let pos = $state({ top: 0, left: 0 });

  onMount(() => {
    tick().then(() => {
      const h = card?.offsetHeight ?? 220;
      const vw = window.innerWidth;
      const vh = window.innerHeight;
      let left = anchor.right + 12;
      if (left + W > vw - 12) left = anchor.left - W - 12;
      if (left < 12) left = Math.min(vw - W - 12, Math.max(12, anchor.left + 12));
      const top = Math.max(130, Math.min(vh - h - 16, anchor.top - 8));
      pos = { top, left };
      input?.focus();
    });
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        onCancel();
      }
    };
    const onDown = (e: PointerEvent) => {
      if (card && !card.contains(e.target as Node)) onCancel();
    };
    window.addEventListener("keydown", onKey, true);
    setTimeout(() => window.addEventListener("pointerdown", onDown, true), 0);
    return () => {
      window.removeEventListener("keydown", onKey, true);
      window.removeEventListener("pointerdown", onDown, true);
    };
  });

  const hm = (m: number) => `${String(Math.floor(m / 60) % 24).padStart(2, "0")}:${String(m % 60).padStart(2, "0")}`;
  let when = $derived(allDay ? `${shortDate(slot.date)} · all day` : `${shortDate(slot.date)} · ${hm(slot.start)} – ${hm(slot.end)}`);
  let cal = $derived(calendars.find((c) => c.id === calId));
</script>

<div class="qc dialog" role="dialog" aria-label="New event" bind:this={card} style:top="{pos.top}px" style:left="{pos.left}px" style:width="{W}px">
  <form onsubmit={(e) => { e.preventDefault(); onSave(title, calId, allDay); }}>
    <p class="eyebrow">New event</p>
    <input class="title" bind:this={input} bind:value={title} placeholder="Add title" aria-label="Title" />
    <p class="chip">{when}</p>
    <label class="row">
      <span class="dot" style:--c={cal?.colour}></span>
      <select bind:value={calId} aria-label="Calendar">
        {#each calendars.filter((c) => !c.hidden || c.id === calId) as c (c.id)}<option value={c.id}>{c.name}</option>{/each}
      </select>
    </label>
    <label class="row toggle">
      <span>All day</span>
      <input type="checkbox" class="switch" role="switch" bind:checked={allDay} />
    </label>
    <div class="buttons">
      <button type="button" class="btn quiet" onclick={() => onMore(title, calId, allDay)}>More options</button>
      <button type="submit" class="btn primary">Save</button>
    </div>
    <p class="hint">Return saves · Esc cancels</p>
  </form>
</div>

<style>
  .qc {
    position: fixed;
    z-index: 45;
    padding: 14px 16px 10px;
  }
  .eyebrow {
    margin: 0 0 4px;
    font-size: 11px;
  }
  .title {
    font-size: 18px;
    font-weight: 700;
    border: 0;
    border-bottom: 1px solid var(--color-hairline);
    border-radius: 0;
    background: none;
    padding: 4px 0 8px;
  }
  .title:focus {
    box-shadow: none;
    border-color: var(--color-accent);
  }
  .chip {
    display: inline-block;
    margin: 10px 0 6px;
    padding: 3px 9px;
    border-radius: 6px;
    background: var(--color-segment-active);
    color: var(--color-accent-strong);
    font-size: 13px;
    font-weight: 600;
  }
  .row {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 40px;
  }
  .toggle {
    justify-content: space-between;
    font-size: 14px;
    cursor: pointer;
  }
  .buttons {
    display: flex;
    justify-content: space-between;
    margin-top: 8px;
  }
  .hint {
    margin: 8px 0 0;
    font-size: 11px;
    color: var(--color-ink-secondary);
    text-align: center;
  }
</style>
