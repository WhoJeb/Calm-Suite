<!-- Lantern (default theme): the night shift as the organising axis. Three
     bands under a top strip: the hero (running timer + next on the calendar),
     the shift timeline, and four quiet columns. Look: mockups/lantern.html. -->
<script lang="ts">
  import Freshness from "../../components/Freshness.svelte";
  import RunningClock from "../../components/RunningClock.svelte";
  import ThemeSwitcher from "../../components/ThemeSwitcher.svelte";
  import { feed } from "../../feed.svelte";
  import {
    capitalise,
    clock,
    countWord,
    dayOf,
    hm,
    hmCompact,
    hourlyRate,
    inTime,
    localDate,
    money,
    percent,
    shortName,
    weekdayLong,
    weekdayShort,
  } from "../../format";
  import type { Snapshot } from "../../snapshot";
  import { freshness, syncLine } from "../../status";
  import { live, ms } from "../../time";
  import { gapFacts, goalSegments, nightRows, streakRows, tonightRows } from "./facts";
  import Timeline from "./Timeline.svelte";

  let { snapshot: s }: { snapshot: Snapshot } = $props();

  const now = $derived(feed.now);
  const l = $derived(live(s, now));
  const tz = $derived(s.tz);

  // hero
  const timer = $derived(s.timer);
  const lastEntry = $derived([...s.entries].filter((e) => !e.running && e.end).sort((a, b) => ms(b.end!) - ms(a.end!))[0]);
  const calFresh = $derived(freshness(s.sources.calendar, "calendar", tz));
  const next = $derived(s.calendar.next);
  const tomorrow = $derived(s.calendar.tomorrow.filter((e) => !e.all_day).slice(0, 2));
  const tomorrowText = $derived(
    tomorrow.length
      ? `${weekdayShort(localDate(tomorrow[0].start, tz))} ${tomorrow.map((e) => `${clock(e.start, tz)} ${e.title}`).join(", ")}`
      : "",
  );

  // timeline header
  const axisFrom = $derived(s.shift.active_start ?? s.shift.start);

  // calendar / screen lanes that are drawn but not live: said once, in the header
  const laneFresh = $derived(
    (["calendar", "screen"] as const)
      .filter((k) => (k === "calendar" || s.screen) && (s.sources[k].state === "stale" || s.sources[k].state === "unavailable"))
      .map((k) => ({ name: k, text: freshness(s.sources[k], k, tz).text })),
  );

  // columns
  const rows = $derived(tonightRows(s, l));
  const segments = $derived(goalSegments(rows, s.totals.today.goal));
  const rate = $derived(hourlyRate(s.totals.today.earnings_cents, s.totals.today.billable, s.currency));
  const nights = $derived(nightRows(s, l));
  const weekProjects = $derived(
    s.projects
      .map((p) => ({ name: shortName(p.project.name), seconds: l.projectWeek(p.project.id) }))
      .filter((p) => p.seconds > 0)
      .sort((a, b) => b.seconds - a.seconds),
  );
  const facts = $derived(gapFacts(s));
  const streaks = $derived(streakRows(s));
  const notesFresh = $derived(freshness(s.sources.notes, "notes", tz));
  const timeFresh = $derived(freshness(s.sources.time, "time", tz));
  const linkList = $derived(
    (
      [
        ["Time", s.links.time],
        ["Calendar", s.links.calendar],
        ["Notes", s.links.notes],
      ] as const
    ).filter(([, url]) => !!url),
  );
</script>

<div class="lantern">
  <header class="top">
    <span class="mark">Calm <i>· Lantern</i></span>
    {#each linkList as [label, url] (label)}
      <a href={url}>{label}<span>↗</span></a>
    {/each}
    <div class="r">
      <span>{dayOf(now, tz)} · <span class="mono ink">{clock(now, tz)}</span></span>
      <span class:warn={feed.unreachable || s.sources.time.state !== "live"}>{syncLine(s, feed.unreachable)}</span>
      <ThemeSwitcher />
      <a href="/settings" class="set">Settings</a>
    </div>
  </header>

  <section class="hero">
    {#if timer}
      <div class="timer"><RunningClock start={timer.start} /></div>
      <div class="run">
        <div class="lab acc">● Running since <span class="mono">{clock(timer.start, tz)}</span></div>
        <div class="t">{timer.description || "No description"}</div>
        <div class="s">
          {#if timer.project}<span class="pip" style="background:{timer.project.colour}"></span><b>{timer.project.name}</b>{" · "}{/if}{timer.billable
            ? "billable"
            : "not billable"} · tonight <b class="mono">{hm(l.todayTracked)}</b> of {hm(s.totals.today.goal)}
        </div>
      </div>
    {:else}
      <div class="timer idle">{hm(l.todayTracked)}</div>
      <div class="run">
        <div class="lab">Nothing running</div>
        <div class="t">Tonight {hm(l.todayTracked)} of {hm(s.totals.today.goal)}</div>
        <div class="s">
          {#if lastEntry}last <b>{lastEntry.description || lastEntry.project?.name || "entry"}</b>, stopped <b class="mono">{clock(lastEntry.end!, tz)}</b>{:else}No entries this shift{/if}
        </div>
      </div>
    {/if}
    <div class="nx">
      <div class="lab">Next on the calendar {#if calFresh.tone === "stale" || calFresh.tone === "unavailable"}<Freshness source={s.sources.calendar} name="calendar" {tz} />{/if}</div>
      {#if calFresh.tone === "off" || calFresh.tone === "unavailable"}
        <div class="quiet">{calFresh.line}</div>
      {:else if next}
        <div class="when">{clock(next.start, tz)}<span>{inTime((ms(next.start) - now) / 1000)}</span></div>
        <div class="w">{next.title}</div>
      {:else}
        <div class="quiet">Nothing else on the calendar this shift</div>
      {/if}
      <div class="w2">
        Shift ends <span class="mono">{clock(s.shift.end, tz)}</span> · {hmCompact(Math.ceil(l.shiftLeft / 60) * 60)} to go{#if tomorrowText}{` · ${tomorrowText}`}{/if}
      </div>
    </div>
  </section>

  <section class="tl">
    <div class="tlh">
      <span class="lab">{weekdayLong(s.shift.day)}'s shift · <span class="mono">{clock(axisFrom, tz)} → {clock(s.shift.end, tz)}</span>
        <Freshness source={s.sources.time} name="time" {tz} />
        {#each laneFresh as f (f.name)}<span class="lanefresh">{f.name} {f.text}</span>{/each}</span>
      <span class="x">tracked <b class="mono">{hm(l.todayTracked)}</b> · untracked <b class="mono">{hm(s.totals.today.untracked)}</b>{#if s.totals.today.billable > 0}{" · billable "}<b class="mono">{hm(s.totals.today.billable)} · {money(s.totals.today.earnings_cents, s.currency)}</b>{/if}</span>
    </div>
    {#if s.sources.time.state === "unavailable"}
      <div class="quiet pad">{timeFresh.line}</div>
    {:else}
      <Timeline snapshot={s} {now} />
    {/if}
  </section>

  <section class="cols">
    <div class="col">
      <h3 class="lab">
        <span>Tonight <Freshness source={s.sources.time} name="time" {tz} /></span><span class="x">by project</span>
      </h3>
      {#each rows as r (r.project.id)}
        <div class="pr">
          <i style="background:{r.project.colour}"></i>{r.project.name}<span class="n" class:d={r.dim}>{hm(r.seconds)}</span>
        </div>
      {:else}
        <div class="quiet">Nothing tracked this shift</div>
      {/each}
      <div class="goalbar">
        {#each segments as seg, i (i)}<i style="width:{(seg.fraction * 100).toFixed(2)}%;background:{seg.colour}"></i>{/each}
      </div>
      <div class="sub">
        Goal {hm(s.totals.today.goal)} ·
        {#if l.goalLeft > 0}<b>{hm(l.goalLeft)}</b> left{:else}met, <b>+{hm(l.todayTracked - s.totals.today.goal)}</b>{/if}
      </div>
      {#if s.totals.today.earnings_cents > 0}
        <div class="big earn">
          {money(s.totals.today.earnings_cents, s.currency)}<span>billable · {hm(s.totals.today.billable)}{rate ? ` × ${rate}` : ""}</span>
        </div>
      {/if}
    </div>

    <div class="col">
      <h3 class="lab">
        <span>{countWord(nights.rows.length)} nights</span><span class="x">goal {hm(s.totals.week.goal)} · tick = {hmCompact(s.totals.today.goal).replace(/h00$/, "h")}</span>
      </h3>
      <div class="nights" style="--tick:{(nights.tick * 100).toFixed(2)}%">
        {#each nights.rows as n (n.day)}
          <span class:acc={n.today}>{n.label}</span>
          <div class="b" class:cur={n.today}><i style="width:{Math.min(100, n.fraction * 100).toFixed(2)}%"></i></div>
          <span class="v">{hm(n.seconds)}</span>
        {/each}
      </div>
      <div class="big">
        {hm(l.weekTracked)}<span>of {hm(s.totals.week.goal)} · {l.weekLeft > 0 ? `${hm(l.weekLeft)} left` : "met"}{s.totals.week.earnings_cents > 0
            ? ` · ${money(s.totals.week.earnings_cents, s.currency)}`
            : ""}</span>
      </div>
      <div class="est">
        {#each weekProjects as p, i (p.name)}{i ? " · " : ""}{p.name} <b>{hm(p.seconds)}</b>{/each}
      </div>
      {#if s.estimates.length}
        <div class="ests">
          {#each s.estimates as e (e.label)}
            <span class="el" title={e.label}>{e.label}</span>
            <span class="ea"><b class:ov={e.ratio > 1}>{hm(e.actual)}</b> of {hm(e.estimate)} est ·
              <span class:ov={e.ratio > 1}>{percent(e.ratio)}</span></span>
          {/each}
        </div>
      {/if}
    </div>

    <div class="col">
      <h3 class="lab"><span>Gaps <Freshness source={s.sources.time} name="time" {tz} /></span><span class="x">what the night did</span></h3>
      {#each facts as f, i (i)}
        <div class="fact">
          <span class="k" class:r={f.red}>{f.key}</span>
          <span>{#each f.parts as p, j (j)}{#if typeof p === "string"}{p}{:else}<b>{p.b}</b>{/if}{/each}</span>
        </div>
      {:else}
        <div class="quiet">No gaps this shift</div>
      {/each}
    </div>

    <div class="col">
      <h3 class="lab"><span>Streaks <Freshness source={s.sources.time} name="time" {tz} /></span></h3>
      <div class="st">
        {#each streaks as r (r.label)}
          <span>{r.label}</span><span class="n {r.tone}">{r.value}</span>
          {#if r.sub}<span class="s">{r.sub}</span>{/if}
        {/each}
      </div>

      {#if notesFresh.tone === "off"}
        <div class="quiet">{notesFresh.line}</div>
      {:else}
        <div class="notes">
          <h3 class="lab"><span>Notes</span><Freshness source={s.sources.notes} name="notes" {tz} /></h3>
          {#if notesFresh.tone === "stale"}
            <div class="stale">{notesFresh.line.replace(/ · showing .*$/, "")} · showing <b>{clock(s.sources.notes.as_of ?? s.generated_at, tz)}</b>. Retrying.</div>
          {:else if notesFresh.tone === "unavailable"}
            <div class="quiet">{notesFresh.line}</div>
          {/if}
          {#if s.notes.items.length}
            <ul>
              {#each s.notes.items as n (n.id)}
                <li class:old={n.kind === "recent"}>{#if n.url}<a href={n.url}>{n.title}</a>{:else}{n.title}{/if}</li>
              {/each}
            </ul>
          {:else if notesFresh.tone === "live"}
            <div class="quiet">No pinned or recent pages</div>
          {/if}
        </div>
      {/if}
    </div>
  </section>
</div>

<style>
  .lantern {
    height: 100vh;
    min-height: 780px;
    display: flex;
    flex-direction: column;
    background: var(--bg);
    color: var(--ink);
    font: 400 14px/20px var(--font-body);
    -webkit-font-smoothing: antialiased;
    overflow: hidden;
  }
  .mono,
  .n,
  .v {
    font-family: var(--font-mono);
    font-variant-numeric: tabular-nums;
  }
  .ink {
    color: var(--ink);
  }
  a {
    color: inherit;
    text-decoration: none;
  }
  a:hover {
    color: var(--ink);
  }
  .quiet {
    font-size: 13px;
    line-height: 18px;
    color: var(--ink3);
  }
  .quiet.pad {
    padding: 40px 0;
  }

  /* top strip */
  .top {
    flex: none;
    height: 34px;
    display: flex;
    align-items: center;
    padding: 0 64px;
    gap: 26px;
    font-size: 12.5px;
    color: var(--ink2);
    border-bottom: 1px solid var(--hair2);
  }
  .top .mark {
    font: 600 14px var(--font-display);
    color: var(--ink);
    letter-spacing: 0.02em;
  }
  .top .mark i {
    font-style: normal;
    font-weight: 400;
    color: var(--ink2);
  }
  .top a span {
    color: var(--ink3);
    margin-left: 3px;
  }
  .top .r {
    margin-left: auto;
    display: flex;
    align-items: center;
    gap: 20px;
  }
  .top .warn {
    color: var(--accent);
  }
  .top .set {
    color: var(--ink3);
  }

  /* hero */
  .hero {
    flex: none;
    display: grid;
    grid-template-columns: auto 1fr 400px;
    align-items: end;
    padding: 10px 64px 0;
    column-gap: 40px;
    height: 214px;
  }
  .timer {
    font: 300 196px/160px var(--font-display);
    color: var(--accent);
    letter-spacing: -0.045em;
    font-variant-numeric: tabular-nums;
    margin-left: -10px;
    white-space: nowrap;
  }
  .timer.idle {
    color: var(--ink3);
  }
  .lab {
    font: 700 10.5px/14px var(--font-body);
    letter-spacing: 0.16em;
    text-transform: uppercase;
    color: var(--ink2);
  }
  .lab .mono {
    font-weight: 500;
  }
  .acc {
    color: var(--accent);
  }
  .run {
    min-width: 0;
  }
  .run .t {
    font: 500 30px/36px var(--font-display);
    color: var(--ink);
    letter-spacing: -0.01em;
    margin: 8px 0 6px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .run .s {
    color: var(--ink2);
    font-size: 15px;
  }
  .run .s b {
    font-weight: 400;
    color: var(--ink);
  }
  .pip {
    display: inline-block;
    width: 8px;
    height: 8px;
    border-radius: 2px;
    margin-right: 8px;
    vertical-align: 1px;
  }
  .nx {
    border-left: 1px solid var(--hair);
    padding-left: 28px;
    padding-bottom: 6px;
    align-self: stretch;
    display: flex;
    flex-direction: column;
    justify-content: flex-end;
  }
  .nx .lab {
    display: flex;
    gap: 10px;
    align-items: baseline;
  }
  .nx .when {
    font: 400 44px/48px var(--font-display);
    color: var(--ink);
    letter-spacing: -0.02em;
    margin-top: 6px;
    font-variant-numeric: tabular-nums;
  }
  .nx .when span {
    font-size: 20px;
    color: var(--ink2);
    letter-spacing: 0;
    margin-left: 10px;
  }
  .nx .w {
    font-size: 17px;
    margin-top: 6px;
  }
  .nx .quiet {
    margin-top: 10px;
    font-size: 15px;
    line-height: 20px;
  }
  .nx .w2 {
    font-size: 13px;
    color: var(--ink2);
    margin-top: 10px;
  }

  /* timeline */
  .tl {
    flex: none;
    margin: 28px 64px 0;
    position: relative;
  }
  .tlh {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin-bottom: 8px;
  }
  .tlh .lab {
    display: inline-flex;
    gap: 10px;
    align-items: baseline;
  }
  .lanefresh {
    font: 400 12px var(--font-body);
    letter-spacing: 0;
    text-transform: none;
    color: var(--accent);
  }
  .tlh .x {
    font-size: 12.5px;
    color: var(--ink2);
  }
  .tlh .x b {
    color: var(--ink);
    font-weight: 400;
  }

  /* columns */
  .cols {
    flex: 1;
    min-height: 0;
    display: grid;
    grid-template-columns: 1.05fr 1.15fr 1.25fr 1fr;
    margin: 6px 64px 0;
    border-top: 1px solid var(--hair);
  }
  .col {
    container-type: inline-size;
    padding: 14px 26px 0 26px;
    border-left: 1px solid var(--hair);
    min-width: 0;
    overflow: hidden;
  }
  .col:first-child {
    border-left: 0;
    padding-left: 0;
  }
  .col:last-child {
    padding-right: 0;
  }
  .col h3 {
    margin: 0 0 10px;
    display: flex;
    justify-content: space-between;
    align-items: baseline;
  }
  .col h3 > span:first-child {
    display: inline-flex;
    align-items: baseline;
    gap: 9px;
  }
  .col h3 .x {
    font: 400 12px var(--font-body);
    letter-spacing: 0;
    text-transform: none;
    color: var(--ink2);
  }
  .pr {
    display: grid;
    grid-template-columns: 10px 1fr auto;
    column-gap: 8px;
    align-items: center;
    height: 25px;
    font-size: 13.5px;
  }
  .pr i {
    width: 8px;
    height: 8px;
    border-radius: 2px;
    display: block;
  }
  .pr .n {
    font-size: 13.5px;
    color: var(--ink);
  }
  .pr .n.d {
    color: var(--ink2);
  }
  .goalbar {
    height: 6px;
    background: var(--hair);
    border-radius: 3px;
    margin: 14px 0 6px;
    overflow: hidden;
    display: flex;
  }
  .goalbar i {
    display: block;
    height: 100%;
  }
  .sub {
    font-size: 12.5px;
    color: var(--ink2);
  }
  .sub b {
    font: 400 13px var(--font-mono);
    color: var(--ink);
  }
  .big {
    font: 400 24px/28px var(--font-display);
    color: var(--ink);
    font-variant-numeric: tabular-nums;
  }
  .big span {
    font: 400 13px var(--font-body);
    color: var(--ink2);
    margin-left: 6px;
  }
  .earn {
    margin-top: 16px;
  }
  .nights {
    display: grid;
    grid-template-columns: 30px 1fr 42px;
    column-gap: 8px;
    row-gap: 5px;
    align-items: center;
    font-size: 12.5px;
    color: var(--ink2);
    margin: 10px 0 12px;
  }
  .nights .b {
    height: 9px;
    background: var(--hair2);
    position: relative;
  }
  .nights .b i {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    background: var(--ink3);
  }
  .nights .b.cur i {
    background: var(--accent-dim);
  }
  .nights .b::after {
    content: "";
    position: absolute;
    left: var(--tick);
    top: -3px;
    bottom: -3px;
    width: 1px;
    background: var(--ink2);
  }
  .nights .v {
    font-size: 12.5px;
    color: var(--ink);
    text-align: right;
  }
  .est {
    font-size: 12.5px;
    color: var(--ink2);
    line-height: 19px;
    margin-top: 10px;
  }
  .est b {
    font: 400 12.5px var(--font-mono);
    color: var(--ink);
  }
  .ests {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    column-gap: 10px;
    row-gap: 0;
    margin-top: 10px;
    padding-top: 8px;
    border-top: 1px solid var(--hair2);
    font-size: 12.5px;
    line-height: 19px;
    color: var(--ink2);
  }
  .ests .el {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .ests .ea {
    white-space: nowrap;
    text-align: right;
  }
  /* a label too long for one line takes its own line, numbers under it */
  @container (max-width: 330px) {
    .ests {
      grid-template-columns: 1fr;
    }
    .ests .ea {
      text-align: left;
      margin-bottom: 3px;
    }
  }
  .ests b {
    font: 400 12.5px var(--font-mono);
    color: var(--ink);
  }
  .ests .ov,
  .ests b.ov {
    color: var(--red);
  }
  .fact {
    display: grid;
    grid-template-columns: 62px 1fr;
    column-gap: 12px;
    padding: 6px 0;
    border-bottom: 1px solid var(--hair2);
    font-size: 13px;
    line-height: 18px;
    color: var(--ink2);
  }
  .fact:last-child {
    border-bottom: 0;
  }
  .fact .k {
    font: 400 15px/18px var(--font-mono);
    color: var(--ink);
    text-align: right;
  }
  .fact .k.r {
    color: var(--red);
  }
  .fact b {
    font-weight: 400;
    color: var(--ink);
  }
  .st {
    display: grid;
    grid-template-columns: 1fr auto;
    row-gap: 2px;
    font-size: 13px;
    margin-bottom: 14px;
  }
  .st .n {
    font-size: 13px;
    color: var(--ink);
    text-align: right;
  }
  .st .n.red {
    color: var(--red);
  }
  .st .n.dim {
    color: var(--ink3);
  }
  .st .s {
    color: var(--ink2);
    font-size: 12px;
    grid-column: 1/-1;
    margin: -2px 0 6px;
  }
  .notes h3 {
    margin-bottom: 8px;
  }
  .stale {
    border: 1px dashed var(--ink3);
    border-radius: 3px;
    padding: 6px 9px;
    font-size: 12px;
    color: var(--ink2);
    margin-bottom: 8px;
    line-height: 17px;
  }
  .stale b {
    font: 400 12px var(--font-mono);
    color: var(--accent);
  }
  .notes ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  .notes li {
    font-size: 13px;
    line-height: 22px;
    color: var(--ink2);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .notes li.old {
    color: var(--ink3);
  }
  .notes li::before {
    content: "↗";
    color: var(--ink3);
    margin-right: 7px;
    font-size: 11px;
  }

  /* shorter windows (1280×800): a smaller hero so the columns still fit */
  @media (max-height: 860px) {
    .hero {
      height: 150px;
      padding-top: 6px;
    }
    .timer {
      font-size: 136px;
      line-height: 112px;
    }
    .run .t {
      font-size: 26px;
      line-height: 32px;
      margin: 6px 0 4px;
    }
    .nx .when {
      font-size: 36px;
      line-height: 40px;
    }
    .tl {
      margin-top: 14px;
    }
    .col {
      padding-top: 10px;
    }
    .fact {
      padding: 4px 0;
    }
    .nx .w2 {
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }
    .nights {
      row-gap: 3px;
      margin: 6px 0 8px;
    }
    .est,
    .ests {
      margin-top: 6px;
    }
    .ests {
      padding-top: 5px;
    }
  }
  /* narrower windows: less side margin, so the columns keep their line lengths */
  @media (max-width: 1360px) {
    .top,
    .hero {
      padding-left: 40px;
      padding-right: 40px;
    }
    .tl,
    .cols {
      margin-left: 40px;
      margin-right: 40px;
    }
    .col {
      padding-left: 20px;
      padding-right: 20px;
    }
    .hero {
      grid-template-columns: auto 1fr 360px;
    }
  }
</style>
