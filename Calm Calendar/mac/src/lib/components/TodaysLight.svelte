<!--
  Daylight theme, sidebar: today's light where you are. The place comes from
  the time zone ($lib/sun.ts), so it follows you when you travel. A small arc
  shows the sun's path from sunrise to sunset with the sun where it is now;
  after dark the arc is empty and the line says when the sun comes back.
-->
<script lang="ts">
  import { clockText, placeForZone, sunTimes } from "$lib/sun";
  import type { ISODate } from "$lib/types";

  interface Props {
    today: ISODate;
    timeZone: string;
    /** Minutes since midnight. */
    now: number;
  }
  let { today, timeZone, now }: Props = $props();

  let place = $derived(placeForZone(timeZone));
  let sun = $derived(sunTimes(today, place, timeZone));
  let zoneName = $derived(
    new Intl.DateTimeFormat(undefined, { timeZone, timeZoneName: "short" }).formatToParts(new Date()).find((p) => p.type === "timeZoneName")?.value ?? "",
  );

  // The arc: a quadratic curve from (8,58) over (100,-18) to (192,58).
  const P0 = [8, 58], P1 = [100, -18], P2 = [192, 58];
  const lerp = (a: number[], b: number[], t: number) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
  let progress = $derived(sun.kind === "normal" ? (now - sun.rise) / (sun.set - sun.rise) : sun.kind === "polar-day" ? 0.5 : -1);
  let up = $derived(progress >= 0 && progress <= 1);
  let travelled = $derived.by(() => {
    if (!up) return null;
    const q1 = lerp(P0, P1, progress);
    const at = lerp(q1, lerp(P1, P2, progress), progress);
    return { d: `M${P0} Q${q1} ${at}`, x: at[0], y: at[1] };
  });

  function length(minutes: number): string {
    const h = Math.floor(minutes / 60), m = Math.round(minutes % 60);
    return m ? `${h} h ${m} m` : `${h} h`;
  }
</script>

<section class="light" aria-label="Today's light">
  <div class="place">{place.name}{zoneName ? ` · ${zoneName}` : ""}</div>
  <svg viewBox="0 0 200 64" aria-hidden="true">
    <path d="M{P0} Q{P1} {P2}" class="path" />
    {#if travelled}
      <path d={travelled.d} class="done" />
      <circle cx={travelled.x} cy={travelled.y} r="6" class="sun" />
    {/if}
    <line x1="0" y1="58" x2="200" y2="58" class="horizon" />
  </svg>
  {#if sun.kind === "normal"}
    <div class="times">
      <span>↑ {clockText(sun.rise)}</span>
      <span class="len" title="Hours of daylight">{length(sun.set - sun.rise)}</span>
      <span>↓ {clockText(sun.set)}</span>
    </div>
  {:else}
    <div class="times"><span class="len">{sun.kind === "polar-day" ? "The sun doesn't set today" : "The sun doesn't rise today"}</span></div>
  {/if}
</section>

<style>
  .light {
    border-radius: var(--shape-radius-large);
    padding: var(--space-3) var(--space-3) var(--space-2);
    background: linear-gradient(180deg, var(--sky-dawn) 0%, var(--sky-day) 45%, var(--sky-dusk) 100%);
    border: var(--size-hairline) solid var(--color-grid-line);
    font-size: var(--font-size-caption);
  }
  .place,
  .len {
    color: var(--color-ink-secondary);
  }
  svg {
    display: block;
    width: 100%;
    height: 54px;
    margin: var(--space-1) 0;
    overflow: visible;
  }
  .path {
    fill: none;
    stroke: var(--color-ink-secondary);
    stroke-opacity: 0.4;
    stroke-width: 1.5;
    stroke-dasharray: 3 4;
  }
  .done {
    fill: none;
    stroke: var(--color-accent);
    stroke-width: 2;
  }
  .sun {
    fill: var(--color-today-fill);
  }
  .horizon {
    stroke: var(--color-ink-secondary);
    stroke-opacity: 0.35;
  }
  .times {
    display: flex;
    justify-content: space-between;
    gap: var(--space-2);
    font-variant-numeric: tabular-nums;
  }
</style>
