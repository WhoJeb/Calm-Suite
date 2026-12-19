<!-- Meridian's phone "Shift" screen: the shift as a calendar day view, top to
     bottom. Tracked entries as filled swatch blocks and gaps hatched rose in the
     main column, calendar events outlined in a narrow column on the right
     (coming plans dashed in their colour), a teal now-line. Opens scrolled to now. -->
<script lang="ts">
  import { onMount } from "svelte";
  import { clock, hm, localDate, weekdayShort } from "../../format";
  import type { Snapshot } from "../../snapshot";
  import { hourTicks } from "../../time";
  import { laneShown, shiftPlan } from "./look";

  let { snapshot: s, now }: { snapshot: Snapshot; now: number } = $props();

  const PER_HOUR = 72;
  const plan = $derived(shiftPlan(s, now));
  const hours = $derived((plan.axis.to - plan.axis.from) / 3_600_000);
  const height = $derived(Math.round(hours * PER_HOUR));
  const y = (f: number) => f * height;
  const showCal = $derived(laneShown(s, "calendar"));

  const ticks = $derived(
    hourTicks(plan.axis, s.tz).map((t) => ({
      key: t.at,
      y: y((t.at - plan.axis.from) / (plan.axis.to - plan.axis.from)),
      midnight: t.midnight,
      text: t.midnight ? `00:00 ${weekdayShort(localDate(t.at, s.tz))}` : `${String(t.hour).padStart(2, "0")}:00`,
    })),
  );

  const blocks = $derived(plan.entries.map((e) => ({ ...e, top: y(e.from), h: Math.max(4, y(e.to) - y(e.from)) })));
  const gaps = $derived(plan.gaps.map((g) => ({ ...g, top: y(g.from), h: Math.max(4, y(g.to) - y(g.from)) })));
  const events = $derived(plan.events.map((e) => ({ ...e, top: y(e.from), h: Math.max(26, y(e.to) - y(e.from)) })));
  const nowY = $derived(plan.now === null ? null : y(plan.now));

  let scroller: HTMLElement | undefined = $state();
  onMount(() => {
    // open on now, a little below the middle of the view
    if (scroller && nowY !== null) scroller.scrollTop = Math.max(0, nowY + 14 - scroller.clientHeight * 0.75);
  });
</script>

<div class="scroller" bind:this={scroller}>
<div class="vt" class:nocal={!showCal} style="height:{height}px">
  {#each ticks as t (t.key)}
    <span class="hl" style="top:{t.y}px"></span>
    {#if nowY === null || Math.abs(t.y - nowY) > 22}<span class="hr num" class:mn={t.midnight} style="top:{t.y - 8}px">{t.text}</span>{/if}
  {/each}

  {#if showCal}
    {#each events as e (e.key)}
      <div class="cal {e.tone}" style="top:{e.top}px;height:{e.h}px;--c:{e.colour}" title={e.title}>{e.title}</div>
    {/each}
  {/if}

  {#each blocks as b (b.key)}
    <div class="blk" class:run={b.running} class:held={b.held} class:short={b.h < 40} style="top:{b.top}px;height:{b.h - 3}px;--c:{b.colour}">
      {#if b.h >= 18}
        <span class="bt">{b.title}</span>
        {#if b.h >= 40}<small>{b.running ? "running" : (b.project ?? "No project")} · {hm(b.seconds)}{b.held ? " · held out" : ""}</small>{/if}
      {/if}
    </div>
  {/each}

  {#each gaps as g (g.key)}
    <div class="gapb" class:longest={g.longest} style="top:{g.top}px;height:{g.h - 3}px">
      {#if g.h >= 18}
        {hm(g.seconds)}{g.longest ? " · longest" : " untracked"}
        {#if g.overlap && g.h >= 44}<span class="ov">{g.overlap}</span>{/if}
      {/if}
    </div>
  {/each}

  {#if !plan.entries.length && !plan.gaps.length}
    <div class="empty">Nothing tracked this shift yet</div>
  {/if}

  {#if nowY !== null}
    <span class="nowl" style="top:{nowY}px"><span class="tag num">{clock(now, s.tz)}</span></span>
  {/if}
</div>
</div>

<style>
  .scroller {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    overscroll-behavior: contain;
  }
  .vt {
    position: relative;
    margin: 14px 20px 24px 64px;
    border-left: 1px solid var(--line);
  }
  .hr {
    position: absolute;
    left: -52px;
    font-size: 12px;
    color: var(--ink2);
  }
  .hr.mn {
    color: var(--ink);
    font-weight: 600;
    left: -58px;
    font-size: 11px;
  }
  .hl {
    position: absolute;
    left: 0;
    right: 0;
    height: 1px;
    background: var(--grid);
  }
  .blk,
  .gapb {
    position: absolute;
    left: 8px;
    right: 92px;
    border-radius: 9px;
    padding: 6px 10px;
    overflow: hidden;
  }
  .nocal .blk,
  .nocal .gapb {
    right: 0;
  }
  .blk {
    background: var(--c);
    color: var(--on-swatch);
    font-size: 13px;
    font-weight: 600;
  }
  .blk.short {
    padding-top: 2px;
  }
  .blk .bt {
    display: block;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .blk small {
    display: block;
    font-weight: 500;
    font-size: 12px;
    opacity: 0.8;
  }
  .blk.run {
    background: repeating-linear-gradient(135deg, var(--c) 0 8px, color-mix(in srgb, var(--c) 82%, #000) 8px 16px);
  }
  .blk.held {
    background: none;
    border: 1.5px dashed var(--ochre);
    color: var(--ochre);
  }
  .gapb {
    background: repeating-linear-gradient(135deg, var(--gap-fill) 0 6px, transparent 6px 12px);
    border: 1px solid var(--gap-line);
    font-size: 12.5px;
    font-weight: 700;
    color: var(--gap-ink);
    padding: 5px 10px;
  }
  .gapb.longest {
    background: repeating-linear-gradient(135deg, var(--gap-fill-strong) 0 6px, transparent 6px 12px);
    border-color: var(--rose);
  }
  .gapb .ov {
    display: block;
    font-weight: 500;
  }
  .cal {
    position: absolute;
    right: 0;
    width: 84px;
    border-radius: 9px;
    border: 1.5px solid var(--line);
    padding: 5px 8px;
    font-size: 12px;
    color: var(--ink2);
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
    background: var(--bg);
  }
  .cal.plan,
  .cal.now {
    border-color: var(--c);
    color: var(--c);
  }
  .cal.plan {
    border-style: dashed;
  }
  .cal.missed {
    border-color: var(--gap-line);
  }
  .empty {
    position: absolute;
    top: 12px;
    left: 16px;
    color: var(--ink2);
    font-size: 14px;
  }
  .nowl {
    position: absolute;
    left: -6px;
    right: 0;
    height: 2px;
    background: var(--now);
    z-index: 2;
  }
  .nowl::before {
    content: "";
    position: absolute;
    left: -4px;
    top: -4px;
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: var(--now);
  }
  .tag {
    position: absolute;
    left: -54px;
    top: -10px;
    background: var(--peach);
    color: var(--on-peach);
    font-size: 11.5px;
    font-weight: 800;
    border-radius: 6px;
    padding: 2px 6px;
  }
</style>
