<!--
  A database as a calendar (month / week). The drawing and the dragging are
  the editor package's `createCalendarView` — framework-free, so Android's
  WebView runs the very same calendar. This component only translates:
  rows → chips (views.ts `calendarItems`), and "moved to that day" → a patch
  on the row's date property (views.ts `datePatches`, keeping times of day).

  Which date property: the view's `date_property`, else the first date
  property (chosen in the view's "date:" tool). Month/week and the month shown
  are this window's own state, not synced.
-->
<script lang="ts">
  import { rowColour } from "$lib/look";
  import { onMount } from "svelte";
  import { createCalendarView, type CalendarMode, type ViewHandle, type CalendarOptions } from "@calm/notes-editor";
  import { app } from "$lib/app.svelte";
  import { calendarItems, dateProperty, datePatches, type ViewContext } from "$lib/views";
  import type { DatabaseData, Page, ViewConfig } from "$lib/types";

  let {
    db,
    config,
    rows,
    ctx,
    compact = false,
    onopen,
    onnew,
    onchanged,
  }: {
    db: DatabaseData;
    config: ViewConfig;
    rows: Page[];
    ctx: ViewContext;
    compact?: boolean;
    onopen: (row: Page) => void;
    onnew?: (values: Record<string, unknown>) => void;
    onchanged: () => void;
  } = $props();

  let el: HTMLDivElement;
  let view: ViewHandle<CalendarOptions> | null = null;
  // Remembered while this view is open (going to next month survives a reload of the rows).
  let mode: CalendarMode = "month";
  let anchor: string | undefined;

  const dateProp = $derived(dateProperty(db.properties, config));
  // A calendar shows the date property's own span (an end property is the timeline's business).
  const calConfig = $derived<ViewConfig>({ ...config, end_property: null });

  async function move(id: string, start: string, end: string | null) {
    const row = db.rows.find((r) => r.id === id);
    if (!row) return;
    const patches = datePatches(row, db.properties, calConfig, start, end);
    // Show it now in every other view; the reload confirms it.
    if (dateProp) row.props = { ...(row.props ?? {}), [dateProp.id]: (patches[0].fields as Record<string, unknown>)[`prop:${dateProp.id}`] };
    await app.patch(patches);
    onchanged();
  }

  function options(): CalendarOptions {
    return {
      items: calendarItems(rows, db.properties, calConfig).map((it) => {
        const row = rows.find((r) => r.id === it.id);
        return { ...it, colour: row ? rowColour(row, db.properties, db.page.id) : null };
      }),
      today: ctx.today,
      compact,
      mode,
      anchor,
      onMove: (id, s, e) => void move(id, s, e),
      onOpen: (id) => {
        const row = rows.find((r) => r.id === id);
        if (row) onopen(row);
      },
      onCreate: onnew && dateProp ? (day) => onnew({ [`prop:${dateProp.id}`]: { start: day, end: null, tz: null } }) : undefined,
      onNavigate: (m, a) => {
        mode = m;
        anchor = a;
      },
    };
  }

  onMount(() => {
    view = createCalendarView(el, options());
    return () => view?.destroy();
  });

  // New rows / config from the parent: redraw (the package keeps the month shown).
  $effect(() => {
    const o = options();
    view?.update(o);
  });
</script>

{#if !dateProp}
  <p class="empty">A calendar needs a date property. Add one from the database’s ⋯ menu, then pick it with the “Dates” chip.</p>
{/if}
<div class="cal" bind:this={el}></div>

<style>
  .empty {
    font-size: 14px;
    color: var(--ink2);
    margin: 0 0 12px;
  }
</style>
