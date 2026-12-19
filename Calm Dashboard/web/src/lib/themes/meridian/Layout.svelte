<!-- Meridian (default theme): the suite's look, after Calm Calendar v2. Navy
     ground and raised cards by night, warm paper by day (following the system
     preference), Inter with a 900-weight title, peach for what's running, teal
     for now, project colours as Meridian swatches with dark ink.
     At 760 px and up: one page (top strip, hero, shift timeline, four cards;
     mockups/07-dashboard-web). Narrower: the phone layout with a bottom nav
     (mockups/08-dashboard-phone). -->
<script lang="ts">
  import type { Snapshot } from "../../snapshot";
  import { currentTheme } from "../current.svelte";
  import Desktop from "./Desktop.svelte";
  import Phone from "./Phone.svelte";

  let { snapshot }: { snapshot: Snapshot } = $props();

  let width = $state(typeof innerWidth === "number" ? innerWidth : 1440);
  const phone = $derived(width < 760);
</script>

<svelte:window bind:innerWidth={width} />

<div class="meridian" class:light={currentTheme.prefersLight}>
  {#if phone}
    <Phone {snapshot} />
  {:else}
    <Desktop {snapshot} />
  {/if}
</div>

<style>
  .meridian {
    --surface: #172435;
    --surface2: #1d2c40;
    --line: #293a4b;
    --grid: #1a2737;
    --peach: #ffb99f;
    --peach-text: #ffb99f;
    --on-peach: #2a1a14;
    --seg-on: #473d3f;
    --now: #9ddcde;
    --rose: #d9607f;
    --ochre: #b87a22;
    --on-swatch: #10161f;
    --gap-ink: #f0a2b6;
    --gap-fill: rgba(217, 96, 127, 0.32);
    --gap-fill-strong: rgba(217, 96, 127, 0.55);
    --gap-line: rgba(217, 96, 127, 0.5);
    --menu-shadow: 0 18px 50px rgba(0, 0, 0, 0.45);

    min-height: 100vh;
    background: var(--bg);
    color: var(--ink);
    font-family: var(--font-body);
    font-feature-settings: "tnum" 0;
  }
  .meridian.light {
    --surface: #ffffff;
    --surface2: #f1ece4;
    --line: #dcd5ca;
    --grid: #e8e2d8;
    --peach-text: #b4532f;
    --seg-on: #fbe3d9;
    --now: #2a8f95;
    --rose: #c24a69;
    --ochre: #8f5e14;
    --gap-ink: #a3405a;
    --gap-fill: rgba(217, 96, 127, 0.2);
    --gap-fill-strong: rgba(217, 96, 127, 0.38);
    --gap-line: rgba(217, 96, 127, 0.55);
    --menu-shadow: 0 18px 50px rgba(11, 20, 32, 0.12);
  }
  /* shared pieces, used by Desktop and Phone (kept at low specificity so they can override) */
  :global(:where(.meridian) .eyebrow) {
    font-size: 13px;
    font-weight: 700;
    letter-spacing: 0.26em;
    text-transform: uppercase;
    color: var(--ink2);
  }
  :global(:where(.meridian) .eyebrow.sm) {
    font-size: 11.5px;
    letter-spacing: 0.22em;
  }
  :global(:where(.meridian) .num) {
    font-variant-numeric: tabular-nums;
  }
  :global(:where(.meridian) .mute) {
    color: var(--ink2);
  }
  :global(:where(.meridian) .quiet) {
    color: var(--ink2);
    font-size: 13.5px;
    line-height: 1.45;
  }
  :global(:where(.meridian) .dot) {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--now);
    display: inline-block;
    flex: none;
  }
  :global(.meridian .tone-stale) {
    color: var(--ochre);
  }
  :global(.meridian .tone-down) {
    color: var(--rose);
  }
  :global(.meridian .dot.tone-stale) {
    background: var(--ochre);
  }
  :global(.meridian .dot.tone-down) {
    background: var(--rose);
  }
  :global(:where(.meridian) a) {
    color: inherit;
  }
</style>
