<!-- Logbook (daylight theme): the shift as a written report. A ledger that merges
     entries, calendar events and gaps in time order, the shift to scale under it,
     and a margin column with the week, projects and estimates, the gaps' facts,
     streaks and notes. Look: mockups/logbook.html (the Paper palette). -->
<script lang="ts">
  import Freshness from "../../components/Freshness.svelte";
  import RunningClock from "../../components/RunningClock.svelte";
  import ThemeSwitcher from "../../components/ThemeSwitcher.svelte";
  import { gapFacts } from "../../facts";
  import { feed } from "../../feed.svelte";
  import {
    amount,
    clock,
    clockRange,
    dateLabel,
    dateLong,
    dateSpan,
    dayOf,
    hm,
    hmCompact,
    inTime,
    localDate,
    minutesShort,
    money,
    percent,
    plural,
  } from "../../format";
  import { commitmentState, ledger, projectLines, weekDays } from "../../shift";
  import type { Snapshot } from "../../snapshot";
  import { freshness, syncLine } from "../../status";
  import { placeForZone } from "../../sun";
  import { hourTicks, live, midnightIn, ms, shiftAxis, xOf } from "../../time";

  let { snapshot: s }: { snapshot: Snapshot } = $props();

  const now = $derived(feed.now);
  const l = $derived(live(s, now));
  const tz = $derived(s.tz);
  const place = $derived(placeForZone(s.tz, new Date(now)).name);

  const timeFresh = $derived(freshness(s.sources.time, "time", tz));
  const calFresh = $derived(freshness(s.sources.calendar, "calendar", tz));
  const notesFresh = $derived(freshness(s.sources.notes, "notes", tz));
  const calShown = $derived(calFresh.tone === "live" || calFresh.tone === "stale");

  const timer = $derived(s.timer);
  const lastEntry = $derived([...s.entries].filter((e) => !e.running && e.end).sort((a, b) => ms(b.end!) - ms(a.end!))[0]);
  const next = $derived(s.calendar.next);
  const tomorrow = $derived(s.calendar.tomorrow.filter((e) => !e.all_day).slice(0, 3));

  const rows = $derived(ledger(s, now, { events: calShown }));
  const hasEvents = $derived(rows.some((r) => r.kind === "event"));
  const days = $derived(weekDays(s, l));
  const projects = $derived(projectLines(s, l));
  const facts = $derived(gapFacts(s, { gaps: false, max: 4 }));
  const metThisWeek = $derived(days.filter((d) => d.met).map((d) => d.label));
  const linkList = $derived(
    (
      [
        ["Time", s.links.time],
        ["Calendar", s.links.calendar],
        ["Notes", s.links.notes],
      ] as const
    ).filter(([, url]) => !!url),
  );

  // ---- the shift, to scale -------------------------------------------------
  let railW = $state(736);
  const axis = $derived(shiftAxis(s));
  const x = (at: number) => xOf(at, axis, railW);
  const ticks = $derived(
    hourTicks(axis, tz)
      .filter((t) => t.midnight || t.hour % 2 === 0)
      .map((t) => ({ x: x(t.at), midnight: t.midnight, text: t.midnight ? `${dayOf(t.at, tz).split(" ")[0]} 00:00` : `${String(t.hour).padStart(2, "0")}:00` }))
      .filter((t) => t.x > 14 && t.x < railW - 14),
  );
  const midnight = $derived(midnightIn(axis, tz));
  const blocks = $derived(
    rows
      .filter((r) => r.kind === "entry" && !r.flagged)
      .map((r) => {
        const e = r as Extract<typeof r, { kind: "entry" }>;
        const a = x(e.start);
        return { key: e.key, left: a, width: Math.max(2, x(e.end ?? now) - a), running: e.running };
      }),
  );
  const brackets = $derived(
    rows
      .filter((r) => r.kind === "event")
      .map((r) => {
        const e = r as Extract<typeof r, { kind: "event" }>;
        const a = x(e.start);
        return { key: e.key, left: a, width: Math.max(4, x(e.end) - a), future: e.status === "next" || e.status === "later" || e.status === "now" };
      }),
  );
  const gapLabels = $derived(
    s.gaps
      .map((g) => ({ key: g.start, mid: (x(ms(g.start)) + x(ms(g.end))) / 2, w: x(ms(g.end)) - x(ms(g.start)), text: hm(g.seconds) }))
      .filter((g) => g.w > 34),
  );
  const nowX = $derived(now >= axis.from && now <= axis.to ? x(now) : null);
</script>

<div class="logbook">
  <header class="top">
    <span class="mark">Calm <i>· Logbook</i></span>
    {#each linkList as [label, url] (label)}
      <a class="lk" href={url}>{label}<span>↗</span></a>
    {/each}
    <div class="r">
      <span>{dayOf(now, tz)} · <b class="num">{clock(now, tz)}</b> {place}</span>
      <span class:warn={feed.unreachable || s.sources.time.state !== "live"}>{syncLine(s, feed.unreachable)}</span>
      <ThemeSwitcher />
      <a href="/settings" class="set">Settings</a>
    </div>
  </header>

  <div class="page">
    <main class="main">
      <div class="mast">
        <div>
          <div class="kick">Shift report <Freshness source={s.sources.time} name="time" {tz} /></div>
          <h1>{dateLong(s.shift.day)}</h1>
        </div>
        <div class="m">
          Began <b class="num">{s.shift.active_start ? clock(s.shift.active_start, tz) : "—"}</b> · rolls over
          <b class="num">{clock(s.shift.end, tz)}</b><br /><b class="num">{hmCompact(Math.ceil(l.shiftLeft / 60) * 60)}</b> left in the shift
        </div>
      </div>

      {#if s.sources.time.state === "unavailable"}
        <div class="quiet pad">{timeFresh.line}</div>
      {:else}
        <div class="now">
          {#if timer}
            <div class="clock"><RunningClock start={timer.start} /></div>
            <div class="what">
              <div class="t"><span class="dot"></span>{timer.description || "No description"}</div>
              <div class="s">
                {#if timer.project}<span class="g" style="color:{timer.project.colour}">■</span>{timer.project.name} ·{/if}
                running since <span class="num">{clock(timer.start, tz)}</span> · {timer.billable ? "billable" : "not billable"}
              </div>
            </div>
          {:else}
            <div class="clock idle">{hm(l.todayTracked)}</div>
            <div class="what">
              <div class="t">Nothing running</div>
              <div class="s">
                {#if lastEntry}Last: {lastEntry.description || lastEntry.project?.name || "entry"}, stopped <span class="num">{clock(lastEntry.end!, tz)}</span>{:else}No entries this shift{/if}
              </div>
            </div>
          {/if}
        </div>

        <div class="next">
          <span class="kick k">Next</span>
          {#if !calShown}
            <span class="q">{calFresh.line}</span>
          {:else if next}
            <span><b>{next.title}</b> at <span class="num">{clock(next.start, tz)}</span>, {inTime((ms(next.start) - now) / 1000)}.
              {#if calFresh.tone === "stale"}<Freshness source={s.sources.calendar} name="calendar" {tz} />{/if}</span>
          {:else}
            <span class="q">Nothing else on the calendar this shift.</span>
          {/if}
          <span class="r">Daily goal: {l.goalLeft > 0 ? `${minutesShort(l.goalLeft)} left` : "met"}.</span>
        </div>

        <div class="ledwrap">
          <table class="led">
            <thead>
              <tr><th>Time</th><th>{hasEvents ? "Entry · event · gap" : "Entry · gap"}</th><th>Project</th><th class="r">{s.totals.today.earnings_cents > 0 ? "$" : ""}</th><th class="r">Hours</th></tr>
            </thead>
            <tbody>
              {#each rows as r (r.key)}
                {#if r.kind === "event"}
                  <tr class="cal" class:fut={r.status !== "past"}>
                    <td class="tm">{clockRange(r.start, r.end, tz)}</td>
                    <td class="wh">{r.title}{#if r.missed}<span class="miss">planned · 0m tracked</span>{/if}</td>
                    <td class="pj">Calendar</td><td class="bl"></td><td class="r du"></td>
                  </tr>
                {:else if r.kind === "entry"}
                  <tr class="ent" class:run={r.running} style="--c:{r.project?.colour ?? 'var(--ink3)'}">
                    <td class="tm">{r.end === null ? `${clock(r.start, tz)}–now` : clockRange(r.start, r.end, tz)}</td>
                    <td class="wh">{r.description || "No description"}{#if r.flagged}<span class="flag">held out</span>{/if}</td>
                    <td class="pj">{r.project?.name ?? ""}</td>
                    <td class="bl">{r.billable && r.earnings_cents > 0 ? amount(r.earnings_cents) : ""}</td>
                    <td class="r du">{hm(r.seconds)}</td>
                  </tr>
                {:else}
                  <tr class="gap">
                    <td class="tm">{clockRange(r.start, r.end, tz)}</td>
                    <td class="wh">untracked{#if r.overlap}{r.overlap.kind === "screen"
                          ? ` · ${minutesShort(r.overlap.seconds)} ${r.overlap.label} inside it`
                          : ` · ${r.overlap.label} inside it`}{/if}{#if r.longest}<span class="flag">longest</span>{/if}</td>
                    <td class="pj"></td><td class="bl"></td>
                    <td class="r du">{hm(r.seconds)}</td>
                  </tr>
                {/if}
              {:else}
                <tr><td colspan="5" class="none">Nothing tracked this shift.</td></tr>
              {/each}
            </tbody>
          </table>
        </div>

        <div class="tot">
          <span><b>{hm(l.todayTracked)}</b> tracked of {hm(s.totals.today.goal)}</span>
          {#if s.totals.today.billable > 0}<span><b>{hm(s.totals.today.billable)}</b> billable · <b>{money(s.totals.today.earnings_cents, s.currency)}</b></span>{/if}
          <span><b>{hm(s.totals.today.untracked)}</b> untracked in {plural(s.gaps.length, "gap")}</span>
        </div>

        <div class="strip">
          <div class="sl"><span class="kick">The shift, to scale</span><span class="x">■ tracked{hasEvents ? "  ◇ calendar" : ""}  blank = untracked</span></div>
          <div class="rail" bind:clientWidth={railW}>
            {#if midnight !== null}<s style="left:{x(midnight)}px"></s>{/if}
            {#each blocks as b (b.key)}<i class:run={b.running} style="left:{b.left}px;width:{b.width}px"></i>{/each}
            {#each brackets as b (b.key)}<em class:fut={b.future} style="left:{b.left}px;width:{b.width}px"></em>{/each}
            {#each gapLabels as g (g.key)}<u style="left:{g.mid}px">{g.text}</u>{/each}
            {#if nowX !== null}<b style="left:{nowX}px"></b>{/if}
          </div>
          <div class="ax">
            {#each ticks as t (t.x)}<span class:mid={t.midnight} style="left:{t.x}px">{t.text}</span>{/each}
          </div>
        </div>

        {#if calShown && tomorrow.length}
          <div class="tom">
            Tomorrow, {dateLabel(localDate(tomorrow[0].start, tz))}: {#each tomorrow as e, i (e.id)}{i ? " · " : ""}<span class="num">{clock(e.start, tz)}</span> {e.title}{/each}.
          </div>
        {/if}
      {/if}
    </main>

    <aside class="side">
      <section class="sec">
        <div class="sh"><span class="kick">This week · {dateSpan(s.totals.week.start, s.totals.week.end)} <Freshness source={s.sources.time} name="time" {tz} /></span><span class="x">goal {hm(s.totals.week.goal)}</span></div>
        <div class="days">
          {#each days as d (d.day)}
            <div class:open={d.today && !d.met} class:fut={d.future}>
              {d.label}
              <div class="v">{d.future && d.seconds === 0 ? "—" : hm(d.seconds)}</div>
              <div class="bar">{#if d.seconds > 0}<i style="width:{Math.min(100, d.ofGoal * 100).toFixed(1)}%"></i>{/if}</div>
            </div>
          {/each}
        </div>
        <div class="wk">
          <b>{hm(l.weekTracked)}</b> of {hm(s.totals.week.goal)} · {#if l.weekLeft > 0}<b>{hm(l.weekLeft)}</b> left{:else}met{/if}{#if s.totals.week.earnings_cents > 0}{" · billable "}<b>{money(s.totals.week.earnings_cents, s.currency)}</b>{/if}
        </div>
      </section>

      <section class="sec">
        <div class="sh"><span class="kick">By project · today / week <Freshness source={s.sources.time} name="time" {tz} /></span><span class="x">estimate</span></div>
        {#if projects.length}
          <table class="pt">
            <tbody>
              {#each projects as p (p.project.id)}
                <tr>
                  <td class="nm"><span class="g" style="color:{p.project.colour}">■</span>{p.project.name}</td>
                  <td class="n dim">{p.today > 0 ? hm(p.today) : "—"}</td>
                  <td class="n">{hm(p.week)}</td>
                  <td class="e">
                    {#if p.estimate}
                      {p.estimate.short} <b>{hm(p.estimate.actual)}</b> / {hm(p.estimate.estimate)} · <span class:over={p.estimate.ratio > 1}>{percent(p.estimate.ratio)}</span>
                    {:else if p.plan}
                      planned <b>{hm(p.plan.planned)}</b> this {p.plan.period}
                    {/if}
                  </td>
                </tr>
              {/each}
            </tbody>
          </table>
        {:else}
          <div class="quiet">Nothing tracked this week.</div>
        {/if}
      </section>

      <section class="sec facts">
        <div class="sh"><span class="kick">Gaps <Freshness source={s.sources.time} name="time" {tz} /></span><span class="x">facts, no verdicts</span></div>
        {#each facts as f, i (i)}
          <p><span class="k" class:r={f.red}>{f.key}</span><span>{#each f.parts as part, j (j)}{#if typeof part === "string"}{part}{:else}<b>{part.b}</b>{/if}{/each}</span></p>
        {:else}
          <div class="quiet">{s.gaps.length ? "Nothing else to note; the gaps are in the ledger." : "No gaps this shift."}</div>
        {/each}
      </section>

      <section class="sec">
        <div class="sh"><span class="kick">Streaks <Freshness source={s.sources.time} name="time" {tz} /></span><span class="x">days in a row</span></div>
        <div class="str">
          {#each s.commitments as c (c.id)}
            {@const st = commitmentState(c, s.shift.day)}
            {#if st.kind === "going"}
              <span>{c.name}</span><span class="n">{st.days}</span>
            {/if}
          {/each}
          <span>Daily goal met <span class="s">{metThisWeek.length ? `· ${metThisWeek.join(", ")} this week ` : ""}· best {s.goals.streak.best}</span></span><span class="n">{s.goals.streak.current}</span>
          {#each s.commitments as c (c.id)}
            {@const st = commitmentState(c, s.shift.day)}
            {#if st.kind === "off"}
              <span>{c.name} <span class="s">· last tracked {dateLabel(st.since)}</span></span><span class="n dim">0 <small>· {plural(st.days, "day")} since</small></span>
            {:else if st.kind === "never"}
              <span>{c.name}</span><span class="n dim"><small>not started</small></span>
            {/if}
          {/each}
        </div>
      </section>

      <section class="sec notes">
        {#if notesFresh.tone === "off"}
          <div class="quiet">{notesFresh.line}</div>
        {:else}
          <div class="sh"><span class="kick">Notes · pinned &amp; recent</span><Freshness source={s.sources.notes} name="notes" {tz} /></div>
          {#if notesFresh.tone === "stale"}
            <div class="stalebar"><span>{notesFresh.line.replace(/ · showing .*$/, "")} · showing <u class="num">{clock(s.sources.notes.as_of ?? s.generated_at, tz)}</u></span><span>retrying</span></div>
          {:else if notesFresh.tone === "unavailable"}
            <div class="quiet">{notesFresh.line}</div>
          {/if}
          {#if s.notes.items.length}
            <ul class:old={notesFresh.tone !== "live"}>
              {#each s.notes.items as n (n.id)}
                <li>{#if n.url}<a href={n.url}>{n.title}</a>{:else}<span class="nt">{n.title}</span>{/if}<span class="kd">{n.kind}</span></li>
              {/each}
            </ul>
          {:else if notesFresh.tone === "live"}
            <div class="quiet">No pinned or recent pages.</div>
          {/if}
        {/if}
      </section>
    </aside>
  </div>
</div>

<style>
  .logbook {
    height: 100vh;
    min-height: 760px;
    display: flex;
    flex-direction: column;
    background: var(--bg);
    color: var(--ink);
    font: 400 14px/21px var(--font-body);
    -webkit-font-smoothing: antialiased;
    overflow: hidden;
  }
  .num,
  .n,
  .du,
  .tm {
    font-family: var(--font-display);
    font-variant-numeric: tabular-nums lining-nums;
  }
  a {
    color: inherit;
    text-decoration: none;
  }
  .quiet {
    font-size: 13px;
    color: var(--ink3);
  }
  .quiet.pad {
    padding: 28px 0;
    font-size: 15px;
  }
  .kick {
    font: 700 10.5px/14px var(--font-body);
    letter-spacing: 0.14em;
    text-transform: uppercase;
    color: var(--ink2);
    display: inline-flex;
    gap: 9px;
    align-items: baseline;
  }

  /* top strip */
  .top {
    flex: none;
    height: 40px;
    display: flex;
    align-items: center;
    padding: 0 64px;
    border-bottom: 1px solid var(--hair);
    gap: 28px;
    font-size: 13px;
    color: var(--ink2);
  }
  .top .mark {
    font: 500 17px/1 var(--font-display);
    color: var(--ink);
    letter-spacing: 0.01em;
    margin-right: 8px;
    white-space: nowrap;
  }
  .top .mark i {
    font-style: normal;
    color: var(--ink2);
    font-weight: 400;
  }
  .top .lk {
    border-bottom: 1px solid var(--hair);
    padding-bottom: 1px;
  }
  .top .lk span {
    color: var(--ink3);
    font-size: 11px;
    margin-left: 3px;
  }
  .top .r {
    margin-left: auto;
    display: flex;
    gap: 18px;
    align-items: center;
    white-space: nowrap;
  }
  .top .r b {
    color: var(--ink);
    font-weight: 400;
  }
  .top .warn {
    color: var(--accent);
  }
  .top .set {
    color: var(--ink3);
  }

  /* page */
  .page {
    flex: 1;
    min-height: 0;
    display: grid;
    grid-template-columns: minmax(0, 6fr) minmax(0, 4fr);
    padding: 22px 64px 0;
  }
  .main {
    padding-right: 52px;
    border-right: 1px solid var(--hair);
    display: flex;
    flex-direction: column;
    min-height: 0;
    padding-bottom: 14px;
  }
  .side {
    padding-left: 44px;
    min-width: 0;
    overflow: hidden;
  }

  .mast {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    border-bottom: 2px solid var(--ink);
    padding-bottom: 8px;
    flex: none;
  }
  .mast h1 {
    font: 400 34px/40px var(--font-display);
    margin: 2px 0 0;
    letter-spacing: -0.01em;
  }
  .mast .m {
    font-size: 13px;
    color: var(--ink2);
    text-align: right;
    line-height: 19px;
  }
  .mast .m b {
    color: var(--ink);
    font-weight: 400;
  }

  .now {
    flex: none;
    display: grid;
    grid-template-columns: auto 1fr;
    column-gap: 26px;
    align-items: end;
    padding: 16px 0 14px;
    border-bottom: 1px solid var(--hair);
  }
  .now .clock {
    font: 300 64px/56px var(--font-display);
    letter-spacing: -0.02em;
    font-variant-numeric: tabular-nums lining-nums;
  }
  .now .clock.idle {
    color: var(--ink3);
  }
  .now .what {
    padding-bottom: 3px;
    min-width: 0;
  }
  .now .t {
    font: 400 21px/27px var(--font-display);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .now .s {
    color: var(--ink2);
    font-size: 13.5px;
    margin-top: 2px;
  }
  .dot {
    display: inline-block;
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--accent);
    margin-right: 9px;
    vertical-align: 3px;
  }
  .g {
    display: inline-block;
    width: 13px;
    font-size: 9px;
    line-height: 1;
    vertical-align: 1px;
  }

  .next {
    flex: none;
    padding: 9px 0;
    border-bottom: 1px solid var(--hair);
    font-size: 14px;
    display: flex;
    gap: 10px;
    align-items: baseline;
    white-space: nowrap;
  }
  .next .k {
    width: 58px;
    flex: none;
  }
  .next b {
    font-weight: 700;
  }
  .next .q {
    color: var(--ink3);
  }
  .next .r {
    margin-left: auto;
    color: var(--ink2);
    font-size: 13px;
  }

  /* ledger */
  .ledwrap {
    flex: 0 1 auto;
    min-height: 0;
    overflow-y: auto;
    margin-top: 12px;
    scrollbar-width: thin;
  }
  table {
    border-collapse: collapse;
    width: 100%;
  }
  .led th {
    font: 700 10px/14px var(--font-body);
    letter-spacing: 0.12em;
    text-transform: uppercase;
    color: var(--ink2);
    text-align: left;
    padding: 0 0 5px;
    border-bottom: 1px solid var(--ink);
    position: sticky;
    top: 0;
    background: var(--bg);
  }
  .led th.r,
  .led td.r {
    text-align: right;
  }
  .led td {
    padding: 0;
    height: 26px;
    border-bottom: 1px solid var(--hair);
    vertical-align: middle;
    white-space: nowrap;
  }
  .led td.tm {
    width: 112px;
    font-size: 13px;
    color: var(--ink2);
  }
  .led td.wh {
    max-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    padding-right: 12px;
  }
  .led td.pj {
    width: 132px;
    color: var(--ink2);
    font-size: 13px;
  }
  .led td.du {
    width: 62px;
    font-size: 14px;
  }
  .led td.bl {
    width: 52px;
    color: var(--ink2);
    font-size: 12px;
    text-align: right;
  }
  .led td.none {
    color: var(--ink3);
    font-size: 13px;
  }
  .led tr.gap td.wh {
    font: italic 400 13.5px var(--font-display);
    color: var(--ink2);
  }
  .led tr.gap td.du {
    font-style: italic;
  }
  .led tr.cal td.wh {
    color: var(--ink2);
  }
  .led tr.cal td.wh::before {
    content: "◇";
    font-size: 10px;
    margin-right: 8px;
    color: var(--ink2);
  }
  .led tr.ent td.wh::before {
    content: "■";
    font-size: 8px;
    margin-right: 9px;
    vertical-align: 1px;
    color: var(--c);
  }
  .led tr.gap td.wh::before {
    content: "";
    display: inline-block;
    width: 9px;
    margin-right: 9px;
    border-top: 1px dashed var(--ink3);
    vertical-align: 4px;
  }
  .led tr.run td {
    border-bottom: 1px solid var(--ink);
  }
  .led tr.run td.tm {
    color: var(--ink);
  }
  .led tr.run td.du {
    color: var(--accent);
  }
  .led tr.fut td,
  .led tr.fut td.wh {
    color: var(--ink3);
  }
  .flag {
    font: normal 400 11.5px var(--font-display);
    color: var(--ink);
    border: 1px solid var(--ink);
    padding: 0 4px;
    margin-left: 8px;
    line-height: 15px;
    display: inline-block;
    font-style: italic;
  }
  .miss {
    font: 400 11.5px var(--font-body);
    color: var(--accent);
    margin-left: 8px;
  }

  .tot {
    flex: none;
    display: flex;
    gap: 26px;
    padding: 9px 0 0;
    font-size: 13px;
    color: var(--ink2);
    white-space: nowrap;
  }
  .tot b {
    font: 400 15px var(--font-display);
    color: var(--ink);
    font-variant-numeric: tabular-nums lining-nums;
    margin-right: 3px;
  }

  /* the shift, to scale */
  .strip {
    flex: none;
    margin-top: 14px;
  }
  .sl {
    display: flex;
    justify-content: space-between;
    font-size: 11.5px;
    color: var(--ink2);
    margin-bottom: 6px;
    white-space: pre;
  }
  .rail {
    position: relative;
    height: 22px;
    border-bottom: 1px solid var(--ink);
  }
  .rail i {
    position: absolute;
    bottom: 0;
    height: 12px;
    background: var(--ink);
  }
  .rail i.run {
    background: var(--accent);
  }
  .rail em {
    position: absolute;
    bottom: 14px;
    height: 6px;
    border: 1px solid var(--ink2);
    border-bottom: 0;
  }
  .rail em.fut {
    border-style: dashed;
  }
  .rail s {
    position: absolute;
    bottom: 0;
    top: 0;
    width: 0;
    border-left: 1px dotted var(--ink3);
  }
  .rail b {
    position: absolute;
    bottom: -4px;
    top: 0;
    width: 1px;
    background: var(--accent);
  }
  .rail u {
    position: absolute;
    bottom: 2px;
    font: italic 11px var(--font-display);
    color: var(--ink2);
    text-decoration: none;
    transform: translateX(-50%);
  }
  .ax {
    position: relative;
    height: 16px;
    font: 11px var(--font-display);
    color: var(--ink2);
    font-variant-numeric: tabular-nums lining-nums;
  }
  .ax span {
    position: absolute;
    top: 2px;
    transform: translateX(-50%);
    white-space: nowrap;
  }
  .ax span.mid {
    color: var(--ink);
  }
  .tom {
    flex: none;
    margin-top: 10px;
    font-size: 13px;
    color: var(--ink2);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  /* margin column */
  .sec {
    padding: 0 0 12px;
    margin-bottom: 12px;
    border-bottom: 1px solid var(--hair);
  }
  .sec:last-child {
    border-bottom: 0;
  }
  .sh {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin-bottom: 6px;
  }
  .sh .x {
    font-size: 12px;
    color: var(--ink2);
  }
  .days {
    display: grid;
    grid-template-columns: repeat(7, minmax(0, 1fr));
    gap: 0 6px;
    margin-top: 2px;
  }
  .days > div {
    font-size: 11px;
    color: var(--ink2);
  }
  .days .v {
    font: 400 15px var(--font-display);
    color: var(--ink);
    font-variant-numeric: tabular-nums lining-nums;
  }
  .days .bar {
    height: 3px;
    background: var(--hair);
    margin: 4px 0 0;
    position: relative;
  }
  .days .bar i {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    background: var(--ink);
  }
  .days .open .bar i {
    background: repeating-linear-gradient(90deg, var(--ink) 0 3px, transparent 3px 5px);
  }
  .days .fut,
  .days .fut .v {
    color: var(--ink3);
  }
  .wk {
    font-size: 13px;
    color: var(--ink2);
    margin-top: 8px;
  }
  .wk b {
    font: 400 15px var(--font-display);
    color: var(--ink);
  }
  .pt td {
    height: 23px;
    border-bottom: 1px solid var(--hair);
    font-size: 13px;
    white-space: nowrap;
  }
  .pt tr:last-child td {
    border-bottom: 0;
  }
  .pt td.nm {
    max-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .pt td.n {
    font-size: 14px;
    text-align: right;
    width: 52px;
  }
  .pt td.n.dim {
    color: var(--ink2);
  }
  .pt td.e {
    color: var(--ink2);
    font-size: 12px;
    text-align: right;
    width: 1%;
    padding-left: 14px;
  }
  .pt td.e b {
    color: var(--ink);
    font-weight: 400;
  }
  .pt td.e .over {
    color: var(--accent);
  }
  .facts p {
    margin: 0 0 5px;
    font-size: 13px;
    line-height: 18.5px;
    display: grid;
    grid-template-columns: 44px 1fr;
    column-gap: 10px;
  }
  .facts .k {
    font: 400 14px/18.5px var(--font-display);
    font-variant-numeric: tabular-nums lining-nums;
    text-align: right;
  }
  .facts .k.r {
    color: var(--accent);
  }
  .facts b {
    font: 400 14px var(--font-display);
    font-variant-numeric: tabular-nums lining-nums;
  }
  .str {
    display: grid;
    grid-template-columns: 1fr auto;
    row-gap: 3px;
    font-size: 13px;
  }
  .str .n {
    font-size: 14px;
    text-align: right;
  }
  .str .n.dim {
    color: var(--ink2);
  }
  .str small {
    font: 12px var(--font-body);
  }
  .str .s {
    color: var(--ink2);
  }
  .notes ul {
    list-style: none;
    margin: 0;
    padding: 0;
    color: var(--ink2);
  }
  .notes li {
    font-size: 13px;
    line-height: 21px;
    display: flex;
    justify-content: space-between;
    gap: 12px;
  }
  .notes li a,
  .notes li .nt {
    border-bottom: 1px dotted var(--ink3);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .notes li .kd {
    font-size: 11.5px;
    color: var(--ink3);
  }
  .stalebar {
    font-size: 12px;
    color: var(--ink2);
    border-top: 1px dashed var(--ink3);
    border-bottom: 1px dashed var(--ink3);
    padding: 3px 0;
    margin-bottom: 6px;
    display: flex;
    justify-content: space-between;
  }
  .stalebar u {
    text-decoration: none;
    color: var(--ink);
  }

  /* shorter windows (1280×800) */
  @media (max-height: 860px) {
    .page {
      padding-top: 14px;
    }
    .mast h1 {
      font-size: 28px;
      line-height: 34px;
    }
    .now {
      padding: 10px 0 9px;
    }
    .now .clock {
      font-size: 50px;
      line-height: 46px;
    }
    .next {
      padding: 6px 0;
    }
    .ledwrap {
      margin-top: 8px;
    }
    .led td {
      height: 23px;
    }
    .strip {
      margin-top: 8px;
    }
    .tom {
      margin-top: 4px;
    }
    .sec {
      padding-bottom: 8px;
      margin-bottom: 8px;
    }
    .facts p {
      margin-bottom: 3px;
      line-height: 17px;
    }
    .notes li {
      line-height: 19px;
    }
    .pt td {
      height: 21px;
    }
  }
  @media (max-width: 1360px) {
    .top,
    .page {
      padding-left: 40px;
      padding-right: 40px;
    }
    .main {
      padding-right: 32px;
    }
    .side {
      padding-left: 28px;
    }
    .top {
      gap: 20px;
    }
  }
</style>
