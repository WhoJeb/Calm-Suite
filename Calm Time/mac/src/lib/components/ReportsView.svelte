<!--
  Reports (Meridian): a day, week, month or year (‹ › to step, or a custom
  range), then
    - stat tiles: tracked (against the goal), billable, earned, daily average
    - a stacked bar per day (per month for a year) in project colours, with the
      daily goal as a dashed line; a single day shows its ribbon instead
    - a breakdown by project → task, tag or client, and the weekly timesheet
    - on the right: projects with their share, estimates and money; CSV export

  Rounding (Settings → rounding) is applied per entry by Rust before summing.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { addDays, dayHeading, hmm, money, moneyShort, shortDate, shortWeekday, weekStartOf } from "$lib/format";
  import { periodRange, rangeEyebrow, rangeTitle, shiftAnchor, type Period } from "$lib/period";
  import { breakdown, dayBars, monthBars, rankProjects, timesheet, toCsv, totals, type GroupBy } from "$lib/report";
  import { errorText } from "$lib/errorText";
  import type { EntryView } from "$lib/types";
  import Header from "./Header.svelte";
  import Icon from "./Icon.svelte";
  import Ribbon from "./Ribbon.svelte";

  let period = $state<Period | "custom">("week");
  let anchor = $state(app.today);
  let customFrom = $state(addDays(app.today, -13));
  let customTo = $state(app.today);
  let customOpen = $state(false);
  let groupBy = $state<GroupBy>("project");
  let entries = $state<EntryView[]>([]);
  let note = $state("");
  let open = $state<Set<string>>(new Set());

  const weekStart = $derived(app.settings?.week_start ?? 1);
  const range = $derived(period === "custom" ? [customFrom, customTo] : periodRange(period, anchor, weekStart));
  const from = $derived(range[0]);
  const to = $derived(range[1]);

  function choose(p: Period) {
    period = p;
    customOpen = false;
  }
  function step(n: number) {
    if (period !== "custom") anchor = shiftAnchor(period, anchor, n);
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
  const bars = $derived(period === "year" ? monthBars(entries, from.slice(0, 4), rank) : dayBars(entries, from, to, rank));
  const dailyGoal = $derived((app.settings?.daily_goal_minutes ?? 480) * 60);
  const showGoal = $derived(period !== "year" && period !== "day");
  const scale = $derived(Math.max(3600, ...bars.map((b) => b.total), showGoal ? dailyGoal * 1.12 : 0));
  const daysTracked = $derived(new Set(entries.map((e) => e.day)).size);
  const goal = $derived(
    period === "day" ? dailyGoal : period === "week" ? (app.settings?.weekly_goal_minutes ?? 2400) * 60 : null,
  );
  const rows = $derived(breakdown(entries, groupBy, app.lookup));
  const projectRows = $derived(breakdown(entries, "project", app.lookup));
  const sheetWeek = $derived(weekStartOf(period === "week" ? from : to, weekStart));
  const sheet = $derived(timesheet(entries, sheetWeek, app.lookup));
  const fixedFees = $derived(
    app.projects.filter((p) => p.fee_type === "fixed" && p.fixed_fee_cents && entries.some((e) => e.project_id === p.id)),
  );
  const perHour = $derived(t.billable_seconds ? Math.round(t.earnings_cents / (t.billable_seconds / 3600)) : 0);
  const dayEntries = $derived(period === "day" ? entries.filter((e) => e.day === from) : []);
  const dense = $derived(bars.length > 14);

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

  const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
  function barLabel(day: string): string {
    if (period === "year") return MONTHS[Number(day.slice(5, 7)) - 1];
    if (dense) return String(Number(day.slice(8)));
    return day === app.today ? "Today" : shortWeekday(day);
  }
  const isCurrent = (day: string) => (period === "year" ? day.slice(0, 7) === app.today.slice(0, 7) : day === app.today);

  /** The note under a project in the side panel: its estimate, else its client. */
  function projectNote(id: string): { text: string; over: boolean } {
    const p = app.project(id);
    if (!p) return { text: id === "" ? "Entries without a project" : "", over: false };
    if (p.estimate_minutes) {
      const pct = Math.round((p.tracked_seconds / (p.estimate_minutes * 60)) * 100);
      return pct > 100
        ? { text: `${pct}% of estimate`, over: true }
        : { text: `${hmm(p.tracked_seconds)} of ${hmm(p.estimate_minutes * 60)} est`, over: false };
    }
    const client = p.client_id ? app.lookup.clients.get(p.client_id)?.name : undefined;
    if (p.fee_type === "fixed" && p.fixed_fee_cents) return { text: `Fixed fee ${money(p.fixed_fee_cents)}`, over: false };
    return { text: client ?? (p.billable_default ? "Billable" : "Not billable"), over: false };
  }
</script>

<svelte:window onclick={() => (customOpen = false)} />

<Header eyebrow="Reports · {rangeEyebrow(period, from, app.today)}" title={rangeTitle(period, from, to, app.today)}>
  <div class="mid">
    <div class="nav">
      <button class="icon-btn boxed" onclick={() => step(-1)} disabled={period === "custom"} aria-label="Previous" title="Previous"><Icon name="chevronLeft" /></button>
      <button class="icon-btn boxed" onclick={() => step(1)} disabled={period === "custom"} aria-label="Next" title="Next"><Icon name="chevronRight" /></button>
      <div class="custom">
        <button class="icon-btn boxed" class:active={period === "custom"} aria-label="Custom range" title="Custom range" aria-expanded={customOpen}
          onclick={(e) => { e.stopPropagation(); customOpen = !customOpen; }}><Icon name="calendar" /></button>
        {#if customOpen}
          <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
          <div class="pop rangepop" onclick={(e) => e.stopPropagation()}>
            <div class="eyebrow">Custom range</div>
            <label class="field"><span>From</span><input type="date" bind:value={customFrom} /></label>
            <label class="field"><span>To</span><input type="date" bind:value={customTo} /></label>
            <button class="btn primary sm" onclick={() => { period = "custom"; customOpen = false; }} disabled={!customFrom || !customTo || customFrom > customTo}>Show</button>
          </div>
        {/if}
      </div>
    </div>
    <div class="seg" role="group" aria-label="Period">
      {#each [["day", "Day"], ["week", "Week"], ["month", "Month"], ["year", "Year"]] as [id, name] (id)}
        <button class:on={period === id} aria-pressed={period === id} onclick={() => choose(id as Period)}>{name}</button>
      {/each}
    </div>
  </div>
</Header>

<div class="body">
  <div class="left">
    <div class="tiles">
      <div class="tile card">
        <div class="eyebrow">Tracked</div>
        <div class="v num">{hmm(t.seconds)}</div>
        <div class="s">{goal ? `of ${hmm(goal)} goal` : `${daysTracked} ${daysTracked === 1 ? "day" : "days"} tracked`}</div>
      </div>
      <div class="tile card">
        <div class="eyebrow">Billable</div>
        <div class="v num">{hmm(t.billable_seconds)}</div>
        <div class="s">{t.seconds ? Math.round((t.billable_seconds / t.seconds) * 100) : 0}% of tracked</div>
      </div>
      <div class="tile card">
        <div class="eyebrow">Earned</div>
        <div class="v num">{moneyShort(t.earnings_cents)}</div>
        <div class="s">{perHour ? `at ${moneyShort(perHour)}/h` : "nothing billable"}{fixedFees.length ? " · plus fixed fees" : ""}</div>
      </div>
      <div class="tile card">
        <div class="eyebrow">Average</div>
        <div class="v num">{hmm(daysTracked ? t.seconds / daysTracked : 0)}</div>
        <div class="s">a day, over {daysTracked} {daysTracked === 1 ? "day" : "days"}</div>
      </div>
    </div>
    {#if app.settings?.rounding_minutes || fixedFees.length}
      <p class="notes muted small">
        {#if app.settings?.rounding_minutes}Each entry rounded to {app.settings.rounding_minutes} min.{/if}
        {#if fixedFees.length}Fixed-fee projects aren't in Earned: {fixedFees.map((p) => `${p.name} ${money(p.fixed_fee_cents ?? 0)}`).join(", ")}.{/if}
      </p>
    {/if}

    <section class="chart card" aria-label={period === "year" ? "Hours per month" : "Hours per day"}>
      <div class="chead">
        <span class="eyebrow">{period === "year" ? "By month" : period === "day" ? dayHeading(from, app.today) : "By day"}</span>
        <span class="legend">
          {#each rank.slice(0, 6) as pid (pid)}
            <span><i style:background={app.colour(pid)}></i>{app.project(pid)?.name ?? "No project"}</span>
          {/each}
        </span>
      </div>
      {#if period === "day"}
        <div class="dayribbon"><Ribbon day={from} entries={dayEntries} now={app.now} /></div>
        {#if !dayEntries.length}<p class="muted small">Nothing tracked this day.</p>{/if}
      {:else}
        <div class="cols" class:dense style:--gap={dense ? "4px" : bars.length > 8 ? "12px" : "26px"}>
          {#if showGoal}
            <div class="goal" style:bottom="{(dailyGoal / scale) * 100}%"><span>{hmm(dailyGoal)} a day</span></div>
          {/if}
          {#each bars as b (b.day)}
            <div class="col" title="{period === 'year' ? b.day.slice(0, 7) : dayHeading(b.day, app.today)}: {hmm(b.total)}">
              {#each b.segments as seg (seg.project_id)}
                <i style:height="{(seg.seconds / scale) * 100}%" style:background={app.colour(seg.project_id)}
                  title="{app.project(seg.project_id)?.name ?? 'No project'} {hmm(seg.seconds)}"></i>
              {/each}
              {#if !b.total}<i class="nil"></i>{/if}
            </div>
          {/each}
        </div>
        <div class="days" class:dense style:--gap={dense ? "4px" : bars.length > 8 ? "12px" : "26px"}>
          {#each bars as b, i (b.day)}
            <span class:today={isCurrent(b.day)}>
              {#if !dense || i % 2 === 0 || isCurrent(b.day)}{barLabel(b.day)}{/if}
              {#if !dense}<b class="num">{b.total ? hmm(b.total) : "–"}</b>{/if}
            </span>
          {/each}
        </div>
      {/if}
    </section>

    <section class="card block">
      <div class="chead">
        <span class="eyebrow">Breakdown</span>
        <div class="seg sm" role="group" aria-label="Group by">
          {#each [["project", "Project"], ["tag", "Tag"], ["client", "Client"]] as [id, name] (id)}
            <button class:on={groupBy === id} aria-pressed={groupBy === id} onclick={() => (groupBy = id as GroupBy)}>{name}</button>
          {/each}
        </div>
      </div>
      <table>
        <tbody>
          {#each rows as r (r.key)}
            <tr class="main">
              <td><div class="lbl">
                {#if r.children.length}
                  <button class="tog" onclick={() => toggle(r.key)} aria-expanded={open.has(r.key)} aria-label="Show tasks">
                    <Icon name={open.has(r.key) ? "chevronDown" : "chevronRight"} size={15} stroke={2.2} />
                  </button>
                {:else}<span class="tog"></span>{/if}
                {#if groupBy === "project"}<span class="sw" style:--c={app.colour(r.key)}></span>{/if}
                <span class="name">{r.label}</span>
              </div></td>
              <td class="share"><span class="track"><i style:width="{t.seconds ? (r.seconds / t.seconds) * 100 : 0}%" style:background={groupBy === "project" ? app.colour(r.key) : "var(--color-ink-secondary)"}></i></span></td>
              <td class="num r muted">{t.seconds ? Math.round((r.seconds / t.seconds) * 100) : 0}%</td>
              <td class="num r b">{hmm(r.seconds)}</td>
              <td class="num r">{r.earnings_cents ? money(r.earnings_cents) : "—"}</td>
            </tr>
            {#if open.has(r.key)}
              {#each r.children as c (c.key)}
                <tr class="child">
                  <td><div class="lbl"><span class="tog"></span><span class="name muted">{c.label}</span></div></td>
                  <td></td>
                  <td></td>
                  <td class="num r">{hmm(c.seconds)}</td>
                  <td class="num r muted">{c.earnings_cents ? money(c.earnings_cents) : "—"}</td>
                </tr>
              {/each}
            {/if}
          {:else}
            <tr><td class="muted">Nothing tracked in this range.</td></tr>
          {/each}
        </tbody>
      </table>
    </section>

    <section class="card block">
      <div class="chead"><span class="eyebrow">Timesheet · week of {shortDate(sheetWeek)}</span></div>
      <table class="sheet">
        <thead>
          <tr>
            <th></th>
            {#each sheet.days as d (d)}<th class="r" class:today={d === app.today}>{shortWeekday(d)} {Number(d.slice(8))}</th>{/each}
            <th class="r">Total</th>
          </tr>
        </thead>
        <tbody>
          {#each sheet.rows as r (r.key)}
            <tr>
              <td><div class="lbl"><span class="sw" style:--c={app.colour(r.project_id)}></span><span class="name">{r.label}</span></div></td>
              {#each r.days as s, i (i)}<td class="num r" class:muted={!s}>{s ? hmm(s) : "–"}</td>{/each}
              <td class="num r b">{hmm(r.total)}</td>
            </tr>
          {:else}
            <tr><td class="muted" colspan="9">Nothing tracked that week.</td></tr>
          {/each}
        </tbody>
        <tfoot>
          <tr>
            <td>Total</td>
            {#each sheet.dayTotals as s, i (i)}<td class="num r">{hmm(s)}</td>{/each}
            <td class="num r b">{hmm(sheet.total)}</td>
          </tr>
        </tfoot>
      </table>
    </section>
  </div>

  <aside class="panel" aria-label="Projects">
    <div class="eyebrow">Projects</div>
    {#each projectRows as r (r.key)}
      {@const n = projectNote(r.key)}
      <div class="pj">
        <div class="top"><span class="sw" style:--c={app.colour(r.key)}></span><span class="nm">{r.label}</span><span class="v num">{hmm(r.seconds)}</span></div>
        <div class="track"><i style:width="{t.seconds ? (r.seconds / t.seconds) * 100 : 0}%" style:background={app.colour(r.key)}></i></div>
        <div class="s"><span class:over={n.over}>{n.text}</span><span class="num">{r.earnings_cents ? moneyShort(r.earnings_cents) : "—"}</span></div>
      </div>
    {:else}
      <p class="muted small">Nothing tracked in this range.</p>
    {/each}

    <div class="hair"></div>
    <div class="eyebrow">Export</div>
    <div class="share">
      <button class="chip" onclick={exportCsv} title="Save this range's entries as CSV"><Icon name="download" size={16} />CSV</button>
    </div>
    {#if note}<p class="muted small note">{note}</p>{/if}
  </aside>
</div>

<style>
  .mid {
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
  }
  .nav {
    display: flex;
    gap: 6px;
  }
  .icon-btn.boxed {
    width: 42px;
    height: 42px;
    border: 1px solid var(--color-hairline);
    color: var(--color-ink);
  }
  .custom {
    position: relative;
  }
  .rangepop {
    top: 50px;
    left: 0;
    width: 230px;
    padding: 14px;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .body {
    flex: 1;
    min-height: 0;
    display: flex;
  }
  .left {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
    padding: 22px 28px 40px;
  }
  .tiles {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 12px;
  }
  .tile {
    padding: 16px 18px;
    border-radius: 16px;
  }
  .tile .v {
    font-size: 30px;
    font-weight: 900;
    letter-spacing: -0.03em;
    margin-top: 6px;
    white-space: nowrap;
  }
  .tile .s {
    font-size: 13px;
    color: var(--color-ink-secondary);
    margin-top: 2px;
  }
  .notes {
    margin-top: 10px;
  }
  .chart,
  .block {
    margin-top: 14px;
    padding: 18px 20px 14px;
    border-radius: 16px;
  }
  .chead {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 12px;
    min-height: 30px;
  }
  .legend {
    display: flex;
    flex-wrap: wrap;
    justify-content: flex-end;
    gap: 4px 14px;
    font-size: 12.5px;
    color: var(--color-ink-secondary);
  }
  .legend span {
    display: inline-flex;
    align-items: center;
    gap: 5px;
  }
  .legend i {
    width: 9px;
    height: 9px;
    border-radius: 3px;
  }
  .dayribbon {
    margin: 18px 0 6px;
  }
  .cols {
    position: relative;
    height: 270px;
    display: flex;
    align-items: stretch;
    gap: var(--gap);
    padding: 0 12px;
    border-bottom: 1px solid var(--color-hairline);
    margin-top: 40px;
  }
  .col {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column-reverse;
    gap: 3px;
  }
  .col i {
    display: block;
    border-radius: 6px;
    min-height: 2px;
  }
  .dense .col i {
    border-radius: 3px;
  }
  .col i.nil {
    height: 2px;
    background: var(--color-track);
  }
  .goal {
    position: absolute;
    left: 0;
    right: 0;
    border-top: 2px dashed color-mix(in srgb, var(--color-accent-strong) 55%, transparent);
    pointer-events: none;
  }
  .goal span {
    position: absolute;
    right: 0;
    top: -22px;
    font-size: 12px;
    font-weight: 600;
    color: var(--color-accent-strong);
    opacity: 0.85;
  }
  .days {
    display: flex;
    gap: var(--gap);
    padding: 8px 12px 0;
  }
  .days span {
    flex: 1;
    min-width: 0;
    text-align: center;
    font-size: 13px;
    color: var(--color-ink-secondary);
    white-space: nowrap;
  }
  .days.dense span {
    font-size: 11px;
  }
  .days span b {
    display: block;
    color: var(--color-ink);
    font-size: 13.5px;
  }
  .days span.today {
    color: var(--color-accent-strong);
    font-weight: 700;
  }

  table {
    width: 100%;
    border-collapse: collapse;
    margin-top: 8px;
  }
  td,
  th {
    padding: 8px 6px;
    border-bottom: 1px solid var(--color-grid-line);
    text-align: left;
    font-weight: 500;
    font-size: 14px;
    white-space: nowrap;
  }
  tbody tr:last-child td {
    border-bottom: none;
  }
  th {
    color: var(--color-ink-secondary);
    font-size: 12.5px;
    font-weight: 600;
  }
  th.today {
    color: var(--color-accent-strong);
  }
  .r {
    text-align: right;
  }
  .b {
    font-weight: 700;
  }
  .lbl {
    display: flex;
    align-items: center;
    gap: 8px;
    max-width: 22em;
  }
  .lbl .name {
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .tog {
    width: 22px;
    height: 22px;
    flex: none;
    display: grid;
    place-items: center;
    border-radius: 6px;
    color: var(--color-ink-secondary);
  }
  button.tog:hover {
    background: var(--color-segment);
  }
  .share {
    width: 30%;
  }
  td.share .track {
    height: 6px;
  }
  .child td {
    font-size: 13px;
  }
  .child .lbl {
    padding-left: 22px;
  }
  tfoot td {
    border-top: 1px solid var(--color-hairline);
    border-bottom: none;
    font-weight: 600;
  }

  .panel {
    width: 340px;
    flex: none;
    border-left: 1px solid var(--color-hairline);
    padding: 24px 22px;
    overflow-y: auto;
  }
  .panel > .eyebrow {
    margin-bottom: 4px;
  }
  .pj {
    padding: 10px 0;
    border-bottom: 1px solid var(--color-grid-line);
  }
  .pj:has(+ .hair) {
    border-bottom: none;
  }
  .pj .top {
    display: flex;
    align-items: center;
    gap: 10px;
    font-size: 15px;
    font-weight: 600;
  }
  .pj .nm {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .pj .track {
    height: 6px;
    margin: 8px 0 5px;
  }
  .pj .s {
    display: flex;
    justify-content: space-between;
    gap: 10px;
    font-size: 12.5px;
    color: var(--color-ink-secondary);
  }
  .pj .over {
    color: var(--color-danger);
  }
  .panel .hair {
    margin: 14px 0;
  }
  .panel .share {
    display: flex;
    gap: 8px;
    margin-top: 8px;
    width: auto;
  }
  .note {
    margin-top: 10px;
    word-break: break-all;
  }
  @media (max-width: 1180px) {
    .panel {
      width: 290px;
    }
  }
</style>
