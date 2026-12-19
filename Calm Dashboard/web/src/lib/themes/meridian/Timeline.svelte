<!-- Meridian's shift timeline: one rounded band from the active start to the
     shift end, with lanes for Calendar (outlined pills, coming plans dashed in
     their colour), Tracked (filled swatch pills, the running one striped),
     Untracked (gaps hatched rose, the longest stronger) and Screen time; a teal
     now-line with a peach time tag and the hour axis underneath. Calendar and
     Screen lanes hide when their source isn't connected. -->
<script lang="ts">
  import { clock, hm, localDate, localParts, weekdayShort } from "../../format";
  import type { Snapshot } from "../../snapshot";
  import { freshness } from "../../status";
import { hourTicks } from "../../time";
  import { freshNote, laneShown, shiftPlan } from "./look";

  let { snapshot: s, now }: { snapshot: Snapshot; now: number } = $props();

  let width = $state(1368);
  const plan = $derived(shiftPlan(s, now));
  const px = (f: number) => f * width;

  type Lane = { id: "cal" | "trk" | "gap" | "scr"; label: string; tone: string | null };
  const lanes = $derived.by(() => {
    const out: Lane[] = [];
    if (laneShown(s, "calendar")) out.push({ id: "cal", label: "Calendar", tone: freshNote(s.sources.calendar, s.tz)?.tone ?? null });
    out.push({ id: "trk", label: "Tracked", tone: null });
    out.push({ id: "gap", label: "Untracked", tone: null });
    if (laneShown(s, "screen")) out.push({ id: "scr", label: "Screen time", tone: freshNote(s.sources.screen, s.tz)?.tone ?? null });
    return out;
  });
  const LANE_H = $derived(lanes.length >= 4 ? 49 : 60);
  const bandH = $derived(lanes.length * LANE_H);
  const top = (id: Lane["id"]) => lanes.findIndex((l) => l.id === id) * LANE_H;
  const mid = (id: Lane["id"], h: number) => top(id) + (LANE_H - h) / 2;

  // calendar pills widen to fit their title when there's room before the next event
  const events = $derived(
    plan.events.map((e, i) => {
      const x = px(e.from);
      const w = Math.max(6, px(e.to) - x);
      const nextX = i + 1 < plan.events.length ? px(plan.events[i + 1].from) : width;
      const want = e.title.length * 7 + 22;
      return { ...e, x, w: Math.max(w, Math.min(want, nextX - x - 6)) };
    }),
  );

  const entries = $derived(
    plan.entries.map((e) => {
      const x = px(e.from);
      const w = Math.max(3, px(e.to) - x);
      const dur = hm(e.seconds);
      // the title (ellipsised) only when a few letters of it fit beside the duration
      const room = w - 16 - dur.length * 7;
      return { ...e, x, w, dur, showTitle: room >= 56, showDur: room >= 0 };
    }),
  );

  const fits = (text: string, w: number) => text.length * 6.8 + 14 <= w;
  const gaps = $derived(
    plan.gaps.map((g) => {
      const x = px(g.from);
      const w = Math.max(2, px(g.to) - x);
      const d = hm(g.seconds);
      const label = g.longest && fits(`${d} · longest`, w) ? `${d} · longest` : fits(d, w) ? d : "";
      return { ...g, x, w, label };
    }),
  );

  const screen = $derived(plan.screen.map((b) => ({ ...b, x: px(b.from), w: Math.max(4, px(b.to) - px(b.from)) })));

  const nowX = $derived(plan.now === null ? null : px(plan.now));

  const ticks = $derived.by(() => {
    const list = hourTicks(plan.axis, s.tz)
      .filter((t) => t.midnight || t.hour % 2 === 0)
      .map((t) => ({
        key: t.at,
        x: px((t.at - plan.axis.from) / (plan.axis.to - plan.axis.from)),
        midnight: t.midnight,
        text: t.midnight ? `00:00 ${weekdayShort(localDate(t.at, s.tz))}` : `${String(t.hour).padStart(2, "0")}:00`,
      }));
    // the shift's end, when it falls on the hour
    if (localParts(plan.axis.to, s.tz).minute === 0) list.push({ key: plan.axis.to, x: width, midnight: false, text: clock(plan.axis.to, s.tz) });
    return list.filter((t) => nowX === null || Math.abs(t.x - nowX) > (t.midnight ? 70 : 48));
  });

  const nothing = $derived(!plan.entries.length && !plan.gaps.length && !plan.events.length);
</script>

<div class="tl" bind:clientWidth={width}>
  <div class="band" style="height:{bandH}px">
    {#each lanes as l, i (l.id)}
      {#if i > 0}<span class="lane" style="top:{i * LANE_H}px"></span>{/if}
      <span class="lbl {l.tone ? `tone-${l.tone}` : ''}" style="top:{i * LANE_H + 8}px">{l.label}</span>
    {/each}

    {#if lanes.some((l) => l.id === "cal")}
      {#if s.sources.calendar.state === "unavailable"}
        <span class="empty down" style="top:{mid('cal', 20)}px">{freshness(s.sources.calendar, "calendar", s.tz).line}</span>
      {/if}
      {#each events as e (e.key)}
        <div
          class="pill cal {e.tone}"
          style="top:{mid('cal', 32)}px;left:{e.x}px;width:{e.w}px;--c:{e.colour}"
          title={e.tone === "missed" ? `${e.title} · nothing tracked` : e.title}
        >
          <span>{e.title}</span>
        </div>
      {/each}
    {/if}

    {#each entries as e (e.key)}
      <div
        class="pill trk"
        class:run={e.running}
        class:held={e.held}
        style="top:{mid('trk', 32)}px;left:{e.x}px;width:{e.w}px;--c:{e.colour}"
        title="{e.title}{e.project ? ` · ${e.project}` : ''}{e.held ? ' · held out of totals' : ''}"
      >
        {#if e.showTitle}<span class="tt">{e.title}</span><span class="dd">&nbsp;· {e.dur}</span>{:else if e.showDur}<span class="dd">{e.dur}</span>{/if}
      </div>
    {/each}
    {#if nothing}
      <span class="empty" style="top:{mid('trk', 20)}px">Nothing tracked this shift yet</span>
    {/if}

    {#each gaps as g (g.key)}
      <div class="gap" class:longest={g.longest} style="top:{mid('gap', 22)}px;left:{g.x}px;width:{g.w}px" title={g.overlap ?? undefined}>
        {g.label}
      </div>
    {/each}

    {#if lanes.some((l) => l.id === "scr")}
      {#each screen as b (b.key)}
        <span class="scr" style="top:{mid('scr', 10)}px;left:{b.x}px;width:{b.w}px;background:{b.colour}" title="{b.app} · {hm(b.seconds)}"></span>
      {/each}
    {/if}

    {#if nowX !== null}<span class="now" style="left:{nowX - 1}px"></span>{/if}
  </div>

  <div class="hours">
    {#each ticks as t (t.key)}
      <span class:mn={t.midnight} class:first={t.x < 24} class:last={t.x > width - 24} style="left:{t.x}px">{t.text}</span>
    {/each}
    {#if nowX !== null}<span class="nowtag" style="left:{nowX}px">{clock(now, s.tz)}</span>{/if}
  </div>
</div>

<style>
  .tl {
    position: relative;
  }
  .band {
    position: relative;
    border-radius: 16px;
    background: var(--band);
    border: 1px solid var(--line);
    overflow: hidden;
  }
  .lane {
    position: absolute;
    left: 0;
    right: 0;
    height: 1px;
    background: var(--grid);
  }
  .lbl {
    position: absolute;
    right: 12px;
    z-index: 1;
    font-size: 10.5px;
    font-weight: 700;
    letter-spacing: 0.2em;
    text-transform: uppercase;
    color: var(--ink3);
  }
  .lbl.tone-stale {
    color: var(--ochre);
  }
  .lbl.tone-down,
  .empty.down {
    color: var(--rose);
  }
  .pill {
    position: absolute;
    height: 32px;
    border-radius: 8px;
    padding: 0 9px;
    font-size: 12.5px;
    font-weight: 600;
    display: flex;
    align-items: center;
    white-space: nowrap;
    overflow: hidden;
    color: var(--on-swatch);
    background: var(--c);
  }
  .pill span {
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .pill .tt {
    min-width: 0;
  }
  .pill .dd {
    flex: none;
  }
  .pill.trk {
    padding: 0 8px;
  }
  .pill.run {
    background: repeating-linear-gradient(135deg, var(--c) 0 8px, color-mix(in srgb, var(--c) 82%, #000) 8px 16px);
  }
  .pill.held {
    background: none;
    border: 1.5px dashed var(--ochre);
    color: var(--ochre);
  }
  .pill.cal {
    z-index: 1; /* over a lane label it runs into */
    background: var(--band);
    border: 1.5px solid var(--line);
    color: var(--ink2);
  }
  .pill.cal.plan,
  .pill.cal.now {
    border-color: var(--c);
    color: var(--c);
  }
  .pill.cal.plan {
    border-style: dashed;
  }
  .pill.cal.missed {
    border-color: var(--gap-line);
  }
  .gap {
    position: absolute;
    height: 22px;
    border-radius: 6px;
    background: repeating-linear-gradient(135deg, var(--gap-fill) 0 6px, transparent 6px 12px);
    border: 1px solid var(--gap-line);
    font-size: 11.5px;
    font-weight: 700;
    color: var(--gap-ink);
    display: flex;
    align-items: center;
    padding-left: 6px;
    white-space: nowrap;
    overflow: hidden;
  }
  .gap.longest {
    background: repeating-linear-gradient(135deg, var(--gap-fill-strong) 0 6px, transparent 6px 12px);
    border-color: var(--rose);
  }
  .scr {
    position: absolute;
    height: 10px;
    border-radius: 3px;
  }
  .now {
    position: absolute;
    top: 0;
    bottom: 0;
    width: 2px;
    background: var(--now);
    z-index: 2;
  }
  .empty {
    position: absolute;
    left: 16px;
    font-size: 13px;
    color: var(--ink2);
    line-height: 20px;
  }
  .hours {
    position: relative;
    height: 26px;
    font-size: 12px;
    color: var(--ink2);
    font-variant-numeric: tabular-nums;
  }
  .hours span {
    position: absolute;
    top: 7px;
    transform: translateX(-50%);
    white-space: nowrap;
  }
  .hours span.first {
    transform: none;
  }
  .hours span.last {
    transform: translateX(-100%);
  }
  .hours span.mn {
    color: var(--ink);
  }
  .hours .nowtag {
    top: 4px;
    background: var(--peach);
    color: var(--on-peach);
    font-size: 12px;
    font-weight: 800;
    border-radius: 6px;
    padding: 2px 7px;
  }
</style>
