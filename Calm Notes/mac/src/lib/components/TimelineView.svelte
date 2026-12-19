<!--
  A database as a timeline (Gantt): one bar per row from its start to its end
  day. Drag a bar to move it, drag an edge to change its start or end, click an
  empty track to give a dateless row a day. Day / week / month is the view's
  `timeline_scale` (saved, so it syncs).

  The drawing and dragging are the editor package's `createTimelineView`
  (shared with Android); this component maps rows to bars and bar changes back
  to patches (views.ts `timelineItems` / `datePatches`). The end comes from the
  view's `end_property` if set, else from the date value's own `end`.
-->
<script lang="ts">
  import { rowColour } from "$lib/look";
  import { onMount } from "svelte";
  import { createTimelineView, type TimelineOptions, type ViewHandle } from "@calm/notes-editor";
  import { app } from "$lib/app.svelte";
  import { dateProperty, datePatches, timelineItems, type ViewContext } from "$lib/views";
  import type { DatabaseData, Page, ViewConfig } from "$lib/types";

  let {
    db,
    config,
    rows,
    ctx,
    compact = false,
    onopen,
    onconfig,
    onchanged,
  }: {
    db: DatabaseData;
    config: ViewConfig;
    rows: Page[];
    ctx: ViewContext;
    compact?: boolean;
    onopen: (row: Page) => void;
    onconfig?: (c: ViewConfig) => void;
    onchanged: () => void;
  } = $props();

  let el: HTMLDivElement;
  let view: ViewHandle<TimelineOptions> | null = null;
  const dateProp = $derived(dateProperty(db.properties, config));

  async function change(id: string, start: string, end: string) {
    const row = db.rows.find((r) => r.id === id);
    if (!row) return;
    const patches = datePatches(row, db.properties, config, start, end);
    if (!patches.length) return;
    for (const p of patches) for (const [k, v] of Object.entries(p.fields)) row.props = { ...(row.props ?? {}), [k.slice(5)]: v };
    await app.patch(patches);
    onchanged();
  }

  function options(): TimelineOptions {
    return {
      items: timelineItems(rows, db.properties, config).map((it) => {
        const row = rows.find((r) => r.id === it.id);
        return { ...it, colour: row ? rowColour(row, db.properties, db.page.id) : null };
      }),
      today: ctx.today,
      scale: config.timeline_scale ?? "week",
      compact,
      onChange: dateProp ? (id, s, e) => void change(id, s, e) : undefined,
      onOpen: (id) => {
        const row = rows.find((r) => r.id === id);
        if (row) onopen(row);
      },
      onScale: (s) => onconfig?.({ ...config, timeline_scale: s }),
    };
  }

  onMount(() => {
    view = createTimelineView(el, options());
    return () => view?.destroy();
  });

  $effect(() => {
    const o = options();
    view?.update({ ...o, scale: undefined }); // the package already shows the scale the person picked
  });
</script>

{#if !dateProp}
  <p class="empty">A timeline needs a date property. Add one from the database’s ⋯ menu, then pick it with the “Dates” chip.</p>
{/if}
<div class="tl" bind:this={el}></div>

<style>
  .empty {
    font-size: 14px;
    color: var(--ink2);
    margin: 0 0 12px;
  }
</style>
