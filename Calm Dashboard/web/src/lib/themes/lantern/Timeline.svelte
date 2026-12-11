<!-- Lantern's shift timeline: the shift on one axis (active start → shift end),
     midnight marked and the after-midnight field darker, lanes for Calendar,
     Tracked, Untracked and Screen. Calendar and Screen lanes hide when their
     source isn't connected (or screen is null). -->
<script lang="ts">
  import { clock, eventShortTitle, hm, localDate, weekdayShort } from "../../format";
  import type { Snapshot } from "../../snapshot";
  import { freshness } from "../../status";
  import { isHeldOut } from "../../shift";
  import { hourTicks, midnightIn, ms, shiftAxis, xOf } from "../../time";

  let { snapshot: s, now }: { snapshot: Snapshot; now: number } = $props();

  let width = $state(1312);

  const axis = $derived(shiftAxis(s));
  const x = (at: number) => xOf(at, axis, width);
  const nowX = $derived(x(now));
  const ticks = $derived(hourTicks(axis, s.tz));
  const midnight = $derived(midnightIn(axis, s.tz));

  const showCal = $derived(s.sources.calendar.state !== "not_connected");
  const showScreen = $derived(!!s.screen && s.sources.screen.state !== "not_connected");

  // Lanes stack top to bottom; hidden lanes take no room.
  const BASE = { cal: 38, trk: 44, gap: 34, ph: 28 } as const;
  const SPACE = 14;
  type LaneId = keyof typeof BASE;
  // With a lane hidden, the tracked lane takes part of its room (the page stays balanced).
  const LANE = $derived({ ...BASE, trk: BASE.trk + (showCal ? 0 : 22) + (showScreen ? 0 : 16) });
  const lanes = $derived.by(() => {
    const ids: LaneId[] = [...(showCal ? ["cal" as const] : []), "trk", "gap", ...(showScreen ? ["ph" as const] : [])];
    const y: Partial<Record<LaneId, number>> = {};
    let at = 8;
    for (const id of ids) {
      y[id] = at;
      at += LANE[id] + SPACE;
    }
    return { y: y as Record<LaneId, number>, axisY: at - SPACE + 10 };
  });
  const height = $derived(lanes.axisY + 26);
  const ty = $derived(lanes.y.trk);
  const gy = $derived(lanes.y.gap);

  const commitments = $derived(new Map(s.commitments.map((c) => [c.id, c.name])));

  const events = $derived(
    s.calendar.today
      .filter((e) => !e.all_day && ms(e.end) > axis.from && ms(e.start) < axis.to)
      .map((e) => {
        const name = e.commitment_id ? commitments.get(e.commitment_id) : null;
        const title = eventShortTitle(e.title, e.status === "past" ? name : null);
        return {
          id: e.id,
          x: x(ms(e.start)),
          w: Math.max(4, x(ms(e.end)) - x(ms(e.start))),
          label: e.missed ? `${title} · 0m tracked` : title,
          tone: e.missed ? "miss" : e.status === "next" || e.status === "now" ? "next" : "past",
          dashed: e.status === "next" || e.status === "later",
        };
      }),
  );

  const approxText = (t: string, px = 6.7) => t.length * px;
  function fit(text: string, room: number): string {
    if (approxText(text) <= room) return text;
    const n = Math.floor(room / 6.7) - 1;
    return n > 3 ? `${text.slice(0, n).trimEnd()}…` : "";
  }

  const blocks = $derived(
    s.entries
      .filter((e) => !isHeldOut(s, e))
      .map((e) => {
        const end = e.running ? now : e.end ? ms(e.end) : now;
        const x0 = x(ms(e.start));
        const w = Math.max(2, x(end) - x0);
        const seconds = e.running ? Math.max(0, Math.floor((now - ms(e.start)) / 1000)) : e.seconds;
        return {
          id: e.id,
          x: x0,
          w,
          colour: e.project?.colour ?? "var(--ink3)",
          running: e.running,
          title: w > 90 ? fit(e.description, w - 12) : "",
          dur: w > 34 ? `${hm(seconds)}${e.billable && w > 56 ? " $" : ""}` : "",
        };
      }),
  );

  const gaps = $derived(
    s.gaps.map((g) => {
      const x0 = x(ms(g.start));
      const w = Math.max(1, x(ms(g.end)) - x0);
      return { x: x0, w, longest: g.longest, label: w > 30 ? `${hm(g.seconds)}${g.longest && w > 110 ? " longest" : ""}` : "" };
    }),
  );

  // Screen buckets, labelled "YouTube 0:48" at their start when the label has room.
  const screenBars = $derived.by(() => {
    if (!s.screen) return [];
    let freeFrom = -Infinity;
    return s.screen.buckets.map((b) => {
      const x0 = x(ms(b.start));
      const w = Math.max(2, x(ms(b.start) + b.seconds * 1000) - x0);
      const text = `${b.app} ${hm(b.seconds)}`;
      const show = x0 >= freeFrom && x0 + approxText(text, 7) < width - 110;
      if (show) freeFrom = x0 + approxText(text, 7) + 16;
      return { x: x0, w, red: /youtube/i.test(b.app), label: show ? text : "" };
    });
  });

  const tickLabels = $derived(
    ticks
      .filter((t) => t.midnight || t.hour % 2 === 0)
      .map((t) => ({
        x: x(t.at),
        midnight: t.midnight,
        text: t.midnight ? `00:00 ${weekdayShort(localDate(t.at, s.tz))}` : `${String(t.hour).padStart(2, "0")}:00`,
      }))
      .filter((t) => Math.abs(t.x - nowX) > (t.midnight ? 64 : 46) && t.x > 18 && t.x < width - 18),
  );

  const calFresh = $derived(freshness(s.sources.calendar, "calendar", s.tz));
  const scrFresh = $derived(freshness(s.sources.screen, "screen", s.tz));
  const nowInAxis = $derived(now >= axis.from && now <= axis.to);
</script>

<div class="wrap" bind:clientWidth={width}>
  <svg {width} {height} viewBox="0 0 {width} {height}" role="img" aria-label="Shift timeline">
    <defs>
      <pattern id="lt-hatch" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        <line x1="0" y1="0" x2="0" y2="6" style="stroke:var(--red)" stroke-opacity=".45" stroke-width="1.2" />
      </pattern>
      <pattern id="lt-future" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        <line x1="0" y1="0" x2="0" y2="6" style="stroke:var(--ink3)" stroke-opacity=".5" stroke-width="1" />
      </pattern>
    </defs>

    {#if midnight !== null}
      <rect x={x(midnight)} y="0" width={width - x(midnight)} height={lanes.axisY} style="fill:var(--night)" />
    {/if}

    {#each ticks as t (t.at)}
      <line x1={x(t.at)} x2={x(t.at)} y1="0" y2={lanes.axisY} style="stroke:{t.midnight ? 'var(--ink3)' : 'var(--hair2)'}" />
    {/each}
    {#each tickLabels as t (t.x)}
      <text x={t.x} y={lanes.axisY + 18} class="m" style="fill:{t.midnight ? 'var(--ink)' : 'var(--ink2)'}" font-size="11.5" text-anchor="middle">{t.text}</text>
    {/each}
    <line x1="0" x2={width} y1={lanes.axisY} y2={lanes.axisY} style="stroke:var(--ink3)" />

    {#if showCal}
      {@const y = lanes.y.cal}
      {#each events as e (e.id)}
        {@const col = e.tone === "miss" ? "var(--red)" : e.tone === "next" ? "var(--accent)" : "var(--ink2)"}
        <rect x={e.x} {y} width={e.w} height="22" rx="2" fill="none" style="stroke:{col}" stroke-opacity=".8" stroke-dasharray={e.dashed ? "3 3" : undefined} />
        <text x={e.x + 5} y={y + 36} class="a" style="fill:{col}" font-size="11">{e.label}</text>
      {/each}
    {/if}

    {#if nowInAxis}
      <rect x={nowX} y={ty} width={Math.max(0, width - nowX)} height={LANE.trk} fill="url(#lt-future)" opacity=".5" />
    {/if}
    {#each blocks as b (b.id)}
      <rect x={b.x} y={ty} width={b.w} height={LANE.trk} rx="2" style="fill:{b.colour}" fill-opacity={b.running ? 0.95 : 0.62} />
      {#if b.title}<text x={b.x + 6} y={ty + 18} class="a" style="fill:var(--on-accent)" font-size="11.5" font-weight="700">{b.title}</text>{/if}
      {#if b.dur}<text x={b.x + 6} y={ty + LANE.trk - 9} class="m" style="fill:var(--on-accent)" font-size="11.5">{b.dur}</text>{/if}
    {/each}

    {#each gaps as g (g.x)}
      <rect x={g.x} y={gy} width={g.w} height="16" fill="url(#lt-hatch)" />
      <line x1={g.x} x2={g.x + g.w} y1={gy + 16} y2={gy + 16} style="stroke:var(--red)" stroke-opacity=".7" />
      {#if g.label}
        <text x={g.x + g.w / 2} y={gy + 32} class="m" style="fill:{g.longest ? 'var(--red)' : 'var(--ink2)'}" font-size="12" text-anchor="middle">{g.label}</text>
      {/if}
    {/each}

    {#if showScreen}
      {@const py = lanes.y.ph}
      {#each screenBars as b (b.x)}
        <rect x={b.x} y={py} width={b.w} height="10" rx="1" style="fill:{b.red ? 'var(--red)' : '#7C5C99'}" fill-opacity={b.red ? 0.75 : 0.6} />
        {#if b.label}<text x={b.x} y={py + 26} class="m" style="fill:var(--ink2)" font-size="11">{b.label}</text>{/if}
      {/each}
    {/if}

    <!-- lane captions, right-aligned over the future -->
    {#if showCal}
      <text x={width} y={lanes.y.cal + 15} class="cap" style="fill:{calFresh.tone === 'live' ? 'var(--ink3)' : 'var(--accent)'}" text-anchor="end">CALENDAR</text>
    {/if}
    <text x={width} y={lanes.y.trk + LANE.trk / 2 + 4} class="cap" style="fill:var(--ink3)" text-anchor="end">TRACKED</text>
    <text x={width} y={lanes.y.gap + 12} class="cap" style="fill:var(--ink3)" text-anchor="end">UNTRACKED</text>
    {#if showScreen}
      <text x={width} y={lanes.y.ph + 9} class="cap" style="fill:{scrFresh.tone === 'live' ? 'var(--ink3)' : 'var(--accent)'}" text-anchor="end">SCREEN</text>
    {/if}

    {#if nowInAxis}
      <line x1={nowX} x2={nowX} y1="0" y2={lanes.axisY + 4} style="stroke:var(--accent)" stroke-width="1.5" />
      <rect x={nowX - 24} y={lanes.axisY + 5} width="48" height="18" rx="2" style="fill:var(--accent)" />
      <text x={nowX} y={lanes.axisY + 18} class="m" style="fill:var(--on-accent)" font-size="11.5" font-weight="500" text-anchor="middle">{clock(now, s.tz)}</text>
    {/if}
  </svg>
</div>

<style>
  .wrap {
    width: 100%;
  }
  svg {
    display: block;
    overflow: visible;
  }
  text.m {
    font-family: var(--font-mono);
    font-variant-numeric: tabular-nums;
  }
  text.a {
    font-family: var(--font-body);
  }
  text.cap {
    font-family: var(--font-mono);
    font-size: 10px;
    letter-spacing: 1.2px;
  }
</style>
