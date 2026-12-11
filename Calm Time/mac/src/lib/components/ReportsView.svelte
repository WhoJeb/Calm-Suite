<!--
  Reports: pick a range, see the totals line, a bar per day, a breakdown
  table and the weekly timesheet; export CSV.

  The bars are ink only. Projects are told apart by PATTERN (solid, hatched,
  dotted …, by how much time each project has in the range), so the chart
  reads in pure grayscale and on e-ink. Entries without a project are an
  outline.

  Rounding (Settings → rounding) is applied per entry by Rust before summing.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { addDays, dayHeading, hmm, money, moneyShort, monthEndOf, monthStartOf, shortDate, shortWeekday, weekStartOf } from "$lib/format";
  import { breakdown, dayBars, rankProjects, timesheet, toCsv, totals, type GroupBy } from "$lib/report";
  import { errorText } from "$lib/errorText";
  import type { EntryView } from "$lib/types";

  type Preset = "this-week" | "last-week" | "this-month" | "last-month" | "custom";
  let preset = $state<Preset>("this-week");
  let from = $state(app.weekStart);
  let to = $state(addDays(app.weekStart, 6));
  let groupBy = $state<GroupBy>("project");
  let entries = $state<EntryView[]>([]);
  let note = $state("");
  let open = $state<Set<string>>(new Set());

  function choose(p: Preset) {
    preset = p;
    const ws = app.weekStart;
    if (p === "this-week") [from, to] = [ws, addDays(ws, 6)];
    else if (p === "last-week") [from, to] = [addDays(ws, -7), addDays(ws, -1)];
    else if (p === "this-month") [from, to] = [monthStartOf(app.today), monthEndOf(app.today)];
    else if (p === "last-month") {
      const prev = addDays(monthStartOf(app.today), -1);
      [from, to] = [monthStartOf(prev), prev];
    }
  }

  let latest = 0;
  async function load() {
    const seq = ++latest;
    if (!from || !to || from > to) return;
    try {
      const list = await api.listEntries(from, to);
      if (seq === latest) entries = list;
    } catch (e) {
      app.fail("Couldn't load the report.", e, load);
    }
  }
  // Reload when the range changes, or when entries change anywhere (app.entries is replaced on every reload).
  $effect(() => {
    void from;
    void to;
    void app.entries;
    load();
  });

  const t = $derived(totals(entries));
  const rank = $derived(rankProjects(entries));
  const bars = $derived(dayBars(entries, from, to, rank));
  const maxBar = $derived(Math.max(3600, ...bars.map((b) => b.total)));
  const rows = $derived(breakdown(entries, groupBy, app.lookup));
  const sheetWeek = $derived(weekStartOf(from, app.settings?.week_start ?? 1));
  const sheet = $derived(timesheet(entries, sheetWeek, app.lookup));
  const fixedFees = $derived(
    app.projects.filter((p) => p.fee_type === "fixed" && p.fixed_fee_cents && entries.some((e) => e.project_id === p.id)),
  );

  /** The pattern id for a project's rank: 0 solid, 1 hatch, 2 dots, 3 lines, 4 cross, then repeat. */
  const patternFor = (projectId: string) => (projectId === "" ? "none" : `p${rank.indexOf(projectId) % 5}`);

  // Chart geometry (SVG user units; the SVG scales to the width).
  const H = 160;
  const W = 720;
  const slot = $derived(W / Math.max(1, bars.length));
  const barW = $derived(Math.min(36, slot * 0.6));

  async function exportCsv() {
    try {
      const path = await api.saveCsv(`calm-time-${from}-to-${to}.csv`, toCsv(entries, app.lookup));
      note = `Saved to ${path}`;
    } catch (e) {
      note = `Couldn't export: ${errorText(e)}`;
    }
  }

  function toggle(key: string) {
    const next = new Set(open);
    if (next.has(key)) next.delete(key);
    else next.add(key);
    open = next;
  }
</script>

<div class="reports panel">
  <header>
    <h1>Reports</h1>
    <div class="range small">
      {#each [["this-week", "This week"], ["last-week", "Last week"], ["this-month", "This month"], ["last-month", "Last month"], ["custom", "Custom"]] as [id, name] (id)}
        <button class="action" class:chosen={preset === id} onclick={() => choose(id as Preset)}>{name}</button>
      {/each}
      {#if preset === "custom"}
        <input type="date" bind:value={from} aria-label="From" />
        <span>–</span>
        <input type="date" bind:value={to} aria-label="To" />
      {/if}
    </div>
  </header>

  <p class="totals">
    <span class="num">{hmm(t.seconds)}</span> total · <span class="num">{hmm(t.billable_seconds)}</span> billable ·
    <span class="num">{moneyShort(t.earnings_cents)}</span>
    {#if app.settings?.rounding_minutes}<span class="caption">{" "}(rounded to {app.settings.rounding_minutes} min)</span>{/if}
    <span class="caption">{" "}· {shortDate(from)} – {shortDate(to)}</span>
  </p>
  {#if fixedFees.length}
    <p class="caption">Fixed-fee projects aren't in the money total: {fixedFees.map((p) => `${p.name} ${money(p.fixed_fee_cents ?? 0)}`).join(", ")}.</p>
  {/if}

  <svg class="chart" viewBox="0 0 {W} {H + 34}" role="img" aria-label="Hours per day">
    <defs>
      <pattern id="p0" width="4" height="4" patternUnits="userSpaceOnUse"><rect width="4" height="4" style="fill: var(--color-ink)" /></pattern>
      <pattern id="p1" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        <rect width="2" height="6" style="fill: var(--color-ink)" />
      </pattern>
      <pattern id="p2" width="5" height="5" patternUnits="userSpaceOnUse"><circle cx="2.5" cy="2.5" r="1.2" style="fill: var(--color-ink)" /></pattern>
      <pattern id="p3" width="6" height="5" patternUnits="userSpaceOnUse"><rect width="6" height="1.6" style="fill: var(--color-ink)" /></pattern>
      <pattern id="p4" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        <rect width="1.4" height="6" style="fill: var(--color-ink)" /><rect width="6" height="1.4" style="fill: var(--color-ink)" />
      </pattern>
    </defs>
    <line x1="0" x2={W} y1={H} y2={H} class="axis" />
    {#each bars as b, i (b.day)}
      {@const x = i * slot + (slot - barW) / 2}
      {#each b.segments as seg, k (seg.project_id)}
        {@const below = b.segments.slice(0, k).reduce((s, x) => s + x.seconds, 0)}
        {@const h = (seg.seconds / maxBar) * (H - 16)}
        <rect
          {x}
          y={H - ((below + seg.seconds) / maxBar) * (H - 16)}
          width={barW}
          height={Math.max(0.5, h)}
          class="seg"
          fill={seg.project_id === "" ? "none" : `url(#${patternFor(seg.project_id)})`}
        ><title>{dayHeading(b.day, app.today)}: {app.project(seg.project_id)?.name ?? "No project"} {hmm(seg.seconds)}</title></rect>
      {/each}
      {#if b.total}<text x={x + barW / 2} y={H - (b.total / maxBar) * (H - 16) - 4} class="val">{hmm(b.total)}</text>{/if}
      {#if bars.length <= 14 || i % 2 === 0}
        <text x={x + barW / 2} y={H + 14} class="day" class:today={b.day === app.today}>{bars.length <= 14 ? shortWeekday(b.day) : b.day.slice(8)}</text>
        {#if bars.length <= 14}<text x={x + barW / 2} y={H + 28} class="day sub">{b.day.slice(8).replace(/^0/, "")}</text>{/if}
      {/if}
    {/each}
  </svg>
  {#if rank.length}
    <ul class="legend caption">
      {#each rank as pid (pid)}
        <li>
          <svg width="14" height="14" aria-hidden="true"><rect x="0.5" y="0.5" width="13" height="13" class="seg" fill={pid === "" ? "none" : `url(#${patternFor(pid)})`} /></svg>
          {#if app.project(pid)}{app.project(pid)?.glyph} {app.project(pid)?.name}{:else}No project{/if}
        </li>
      {/each}
    </ul>
  {/if}

  <section>
    <header class="sub">
      <h2>Breakdown</h2>
      <label class="small">by
        <select bind:value={groupBy}>
          <option value="project">project → task</option>
          <option value="tag">tag</option>
          <option value="client">client</option>
        </select>
      </label>
    </header>
    <table>
      <tbody>
        {#each rows as r (r.key)}
          <tr class="main">
            <td>
              {#if r.children.length}<button class="action" onclick={() => toggle(r.key)} aria-expanded={open.has(r.key)}>{open.has(r.key) ? "▾" : "▸"}</button>{/if}
              {#if r.glyph}<span class="glyph" style:--c={app.project(r.key)?.colour}>{r.glyph}</span>{/if}
              {r.label}
            </td>
            <td class="num r">{hmm(r.seconds)}</td>
            <td class="num r secondary">{t.seconds ? Math.round((r.seconds / t.seconds) * 100) : 0}%</td>
            <td class="num r">{r.earnings_cents ? money(r.earnings_cents) : ""}</td>
          </tr>
          {#if open.has(r.key)}
            {#each r.children as c (c.key)}
              <tr class="child small">
                <td>{c.label}</td>
                <td class="num r">{hmm(c.seconds)}</td>
                <td></td>
                <td class="num r">{c.earnings_cents ? money(c.earnings_cents) : ""}</td>
              </tr>
            {/each}
          {/if}
        {:else}
          <tr><td class="caption">Nothing tracked in this range.</td></tr>
        {/each}
      </tbody>
    </table>
  </section>

  <section>
    <header class="sub"><h2>Timesheet · week of {shortDate(sheetWeek)}</h2></header>
    <table class="sheet small">
      <thead>
        <tr>
          <th></th>
          {#each sheet.days as d (d)}<th class="r" class:today={d === app.today}>{shortWeekday(d)} {d.slice(8).replace(/^0/, "")}</th>{/each}
          <th class="r">Total</th>
        </tr>
      </thead>
      <tbody>
        {#each sheet.rows as r (r.key)}
          <tr>
            <td>{r.glyph ? `${r.glyph} ${r.label}` : r.label}</td>
            {#each r.days as s, i (i)}<td class="num r" class:secondary={!s}>{s ? hmm(s) : "–"}</td>{/each}
            <td class="num r">{hmm(r.total)}</td>
          </tr>
        {:else}
          <tr><td class="caption" colspan="9">Nothing tracked that week.</td></tr>
        {/each}
      </tbody>
      <tfoot>
        <tr>
          <td>Total</td>
          {#each sheet.dayTotals as s, i (i)}<td class="num r">{hmm(s)}</td>{/each}
          <td class="num r">{hmm(sheet.total)}</td>
        </tr>
      </tfoot>
    </table>
  </section>

  <p class="export">
    <button class="button" onclick={exportCsv}>Export CSV</button>
    {#if note}<span class="caption">{note}</span>{/if}
  </p>
</div>

<style>
  .reports {
    max-width: 960px;
    margin: var(--space-4);
    padding: var(--space-5) var(--space-6) var(--space-6);
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    gap: var(--space-4);
    flex-wrap: wrap;
  }
  h1 {
    font-size: var(--font-size-title);
  }
  .range {
    display: flex;
    gap: var(--space-3);
    align-items: baseline;
  }
  .range input {
    width: 9.5em;
  }
  .chosen {
    font-weight: var(--font-weight-bold);
    border-bottom-color: var(--color-ink);
  }
  .totals {
    font-size: var(--font-size-date);
    margin: var(--space-4) 0 var(--space-2);
  }
  .chart {
    width: 100%;
    height: auto;
    margin-top: var(--space-3);
    display: block;
  }
  .axis {
    stroke: var(--color-hairline);
    stroke-width: 1;
  }
  .seg {
    stroke: var(--color-ink);
    stroke-width: 0.8;
  }
  .val,
  .day {
    font-size: 11px;
    text-anchor: middle;
    fill: var(--color-ink-secondary);
    font-family: var(--font-family-numeric);
    font-variant-numeric: tabular-nums;
  }
  .val {
    fill: var(--color-ink);
  }
  .day.today {
    fill: var(--color-accent);
  }
  .legend {
    list-style: none;
    padding: 0;
    margin: var(--space-2) 0 0;
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-4);
  }
  .legend li {
    display: flex;
    align-items: center;
    gap: var(--space-1);
  }
  section {
    margin-top: var(--space-6);
  }
  .sub {
    border-bottom: var(--size-hairline) solid var(--color-ink);
    padding-bottom: var(--space-1);
  }
  h2 {
    font-size: var(--font-size-section);
  }
  .sub select {
    width: auto;
  }
  table {
    width: 100%;
    border-collapse: collapse;
  }
  td,
  th {
    padding: 5px var(--space-2);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    text-align: left;
    font-weight: var(--font-weight-regular);
  }
  th {
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
  }
  th.today {
    color: var(--color-accent);
  }
  .r {
    text-align: right;
  }
  .child td:first-child {
    padding-left: 3em;
  }
  tfoot td {
    border-top: var(--size-hairline) solid var(--color-ink);
    border-bottom: none;
  }
  .sheet td:first-child {
    max-width: 16em;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .export {
    margin-top: var(--space-5);
    display: flex;
    gap: var(--space-4);
    align-items: baseline;
  }
</style>
