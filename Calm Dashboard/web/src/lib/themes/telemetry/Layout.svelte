<!-- Telemetry: the shift as an instrument panel. A grid of hairline panels, each
     stamped with its source and freshness: Now, the Shift timeline with its
     readings, the day's entries + gaps, projects and estimates, the week by hour,
     gaps and flags, screen time, goals and streaks, calendar, notes, and a status
     bar. Sources that aren't connected leave the grid and say so once, in the
     status bar. Look: mockups/telemetry.html. -->
<script lang="ts">
  import RunningClock from "../../components/RunningClock.svelte";
  import ThemeSwitcher from "../../components/ThemeSwitcher.svelte";
  import { feed } from "../../feed.svelte";
  import {
    amount,
    change,
    clock,
    clockRange,
    clockSeconds,
    currencySymbol,
    dateLabel,
    dayOf,
    eventShortTitle,
    hm,
    hourlyRate,
    localDate,
    percent,
    percent1,
    shortName,
    tMinus,
    weekdayShort,
  } from "../../format";
  import {
    commitmentState,
    estimateLines,
    goalMarks,
    hourGrid,
    ledger,
    projectLines,
    streakCells,
    weekDays,
    type LedgerGap,
  } from "../../shift";
  import type { Snapshot, SourceName } from "../../snapshot";
  import { freshness, sourceName, sourceStamp, syncLine } from "../../status";
  import { hourTicks, live, ms, shiftAxis, xOf } from "../../time";
  import PanelHead from "./PanelHead.svelte";

  let { snapshot: s }: { snapshot: Snapshot } = $props();

  const now = $derived(feed.now);
  const l = $derived(live(s, now));
  const tz = $derived(s.tz);
  const src = (k: SourceName): [SourceName, Snapshot["sources"][SourceName]] => [k, s.sources[k]];

  const on = (k: SourceName) => s.sources[k].state !== "not_connected";
  const calOn = $derived(on("calendar"));
  const screenOn = $derived(on("screen") && !!s.screen);
  const notesOn = $derived(on("notes"));
  const calFresh = $derived(freshness(s.sources.calendar, "calendar", tz));
  const notesFresh = $derived(freshness(s.sources.notes, "notes", tz));
  const timeFresh = $derived(freshness(s.sources.time, "time", tz));
  const calHasData = $derived(calFresh.tone === "live" || calFresh.tone === "stale");
  /** The shift timeline's calendar lane: only with something (live or cached) to draw. */
  const calLane = $derived(calOn && calHasData);

  const timer = $derived(s.timer);
  const next = $derived(s.calendar.next);
  const rate = $derived(hourlyRate(s.totals.today.earnings_cents, s.totals.today.billable, s.currency));
  const longest = $derived(s.gaps.find((g) => g.longest) ?? null);

  // ---- log, projects, estimates --------------------------------------------
  const log = $derived(ledger(s, now, { events: false }));
  const names = $derived(new Map(s.commitments.map((c) => [c.id, c.name])));
  function gapNote(g: LedgerGap): string {
    const miss = g.missed[0];
    if (miss) {
      const name = miss.commitment_id ? names.get(miss.commitment_id) : null;
      return `${eventShortTitle(miss.title, name)} ${clock(miss.start, tz)} not tracked`;
    }
    if (!g.overlap) return "";
    return g.overlap.kind === "screen" ? `${g.overlap.label} ${hm(g.overlap.seconds)} inside` : `incl. ${g.overlap.label}`;
  }
  const projects = $derived(projectLines(s, l));
  const estimates = $derived(estimateLines(s));

  // ---- the week by hour -----------------------------------------------------
  const grid = $derived(hourGrid(s, l));
  const days = $derived(weekDays(s, l));
  let hmW = $state(440);
  let hmH = $state(190);
  const HM = $derived({ x0: 30, right: 40, top: 14, rowH: Math.max(15, Math.min(30, Math.floor((hmH - 14 - 18) / 7))) });
  const cw = $derived(Math.max(8, (hmW - HM.x0 - HM.right) / 24));
  const held = $derived(s.flags.filter((f) => f.held_out));

  // ---- gaps, goals, commitments ---------------------------------------------------
  const gapsByLength = $derived([...s.gaps].sort((a, b) => b.seconds - a.seconds));
  const gapMax = $derived(Math.max(1, ...s.gaps.map((g) => g.seconds)));
  const marks = $derived(goalMarks(s, l));
  const planned = $derived(s.commitments.filter((c) => c.planned != null && c.planned > 0));
  const events = $derived(new Map(s.calendar.today.map((e) => [e.id, e])));

  // ---- the shift timeline ------------------------------------------------------------
  let shW = $state(860);
  let shH = $state(146);
  const axis = $derived(shiftAxis(s));
  const x = (at: number) => xOf(at, axis, shW);
  const lanes = $derived.by(() => {
    const ids = [...(calLane ? ["cal"] : []), "time", "gap", ...(screenOn ? ["screen"] : [])] as const;
    // the time lane takes whatever room the others leave (axis labels need 18)
    const fixed = (calLane ? 16 + 8 : 0) + 14 + 8 + (screenOn ? 10 + 8 : 0) + 4 + 2 + 18 + 8;
    const H: Record<string, number> = { cal: 16, time: Math.max(24, Math.min(64, shH - fixed - 2)), gap: 14, screen: 10 };
    const y: Record<string, number> = {};
    let at = 4;
    for (const id of ids) {
      y[id] = at;
      at += H[id] + 8;
    }
    return { y, H, axisY: at + 2 };
  });
  // Calendar boxes; past missed slots and upcoming ones get a label after the box,
  // cut to the room before the next box (or the lane caption).
  const calBoxes = $derived.by(() => {
    const list = s.calendar.today
      .filter((e) => !e.all_day && ms(e.end) > axis.from && ms(e.start) < axis.to)
      .map((e) => ({ e, ex: x(ms(e.start)), ew: Math.max(4, x(ms(e.end)) - x(ms(e.start))), fut: e.status !== "past" }));
    return list.map((b, i) => {
      const room = (i + 1 < list.length ? list[i + 1].ex : shW - 34) - (b.ex + b.ew + 4) - 4;
      let text = b.e.missed ? `${eventShortTitle(b.e.title, b.e.commitment_id ? names.get(b.e.commitment_id) : null)} 0m` : b.fut ? b.e.title : "";
      const fits = Math.floor(room / 5.8);
      if (text.length > fits) text = fits >= 4 ? `${text.slice(0, fits - 1).trimEnd()}…` : "";
      return { ...b, text };
    });
  });
  const ticks = $derived(hourTicks(axis, tz));
  const tickEvery = $derived(shW / Math.max(1, ticks.length) < 44 ? 2 : 1);
  const nowIn = $derived(now >= axis.from && now <= axis.to);
  const topScreenApp = $derived(s.screen ? ([...s.screen.apps].sort((a, b) => b.today - a.today)[0]?.name ?? null) : null);

  // ---- the bottom row: panels for connected sources only ------------------------------
  const bottom = $derived.by(() => {
    const ids = ["gaps", ...(screenOn ? ["screen"] : []), "goals", ...(calOn ? ["cal"] : []), ...(notesOn ? ["notes"] : [])];
    const base: Record<string, number> = { gaps: 3, screen: 3, goals: 2, cal: 2, notes: 2 };
    const span: Record<string, number> = Object.fromEntries(ids.map((id) => [id, base[id]]));
    let left = 12 - ids.reduce((n, id) => n + span[id], 0);
    const grow = ["gaps", "goals", "cal", "notes", "screen"].filter((id) => ids.includes(id));
    for (let i = 0; left > 0; i++, left--) span[grow[i % grow.length]]++;
    return span;
  });

  const linkList = $derived(
    (
      [
        ["Time", s.links.time],
        ["Calendar", s.links.calendar],
        ["Notes", s.links.notes],
      ] as const
    ).filter(([, url]) => !!url),
  );
  const sync = $derived(syncLine(s, feed.unreachable));
  const statusSources = $derived((Object.keys(s.sources) as SourceName[]).map((k) => ({ k, f: freshness(s.sources[k], k, tz), st: sourceStamp(s.sources[k], k, tz) })));
</script>

<div class="tele">
  <header class="top">
    <b>CALM <i>/ telemetry</i></b>
    {#each linkList as [label, url] (label)}
      <a href={url}>{label} <span>↗</span></a>
    {/each}
    <div class="r">
      <span>day: {dateLabel(s.shift.day).toUpperCase()} · rolls {clock(s.shift.end, tz)}</span>
      <span class="now">{dayOf(now, tz).toUpperCase()} {clockSeconds(now, tz)}</span>
      <ThemeSwitcher />
      <a href="/settings">Settings</a>
    </div>
  </header>

  <div class="grid">
    <!-- NOW -->
    <section class="p" style="grid-column:1/4">
      <PanelHead title="Now" sources={[src("time")]} {tz} />
      <div class="pb nowp">
        {#if s.sources.time.state === "unavailable"}
          <div class="quiet">{timeFresh.line}</div>
        {:else if timer}
          <div class="run"><i></i>RUNNING · SINCE {clock(timer.start, tz)}</div>
          <div class="tm"><RunningClock start={timer.start} /><small>:{String(l.elapsed % 60).padStart(2, "0")}</small></div>
          <div class="desc">{timer.description || "No description"}</div>
          <div class="sub">
            {#if timer.project}<span class="g" style="background:{timer.project.colour}"></span>{timer.project.name}{" · "}{/if}{timer.billable ? "billable" : "non-billable"}
          </div>
        {:else}
          <div class="lbl">Nothing running</div>
          <div class="tm idle">{hm(l.todayTracked)}</div>
          <div class="sub">tracked this shift of {hm(s.totals.today.goal)}</div>
        {/if}
        <div class="nx">
          <span class="lbl">Next</span>
          {#if !calOn || !calHasData}
            <span class="q">{calFresh.line}</span>
          {:else if next}
            <span class="nt"><b class="m">{clock(next.start, tz)}</b> {next.title}</span><span class="m acc">{tMinus((ms(next.start) - now) / 1000)}</span>
          {:else}
            <span class="q">Nothing more this shift</span>
          {/if}
        </div>
      </div>
    </section>

    <!-- SHIFT -->
    <section class="p" style="grid-column:4/13">
      <PanelHead
        title="Shift · {dateLabel(s.shift.day)} · {clock(s.shift.active_start ?? s.shift.start, tz)} → {clock(s.shift.end, tz)}"
        sources={[src("time"), ...(calOn ? [src("calendar")] : []), ...(screenOn ? [src("screen")] : [])]}
        {tz}
      />
      <div class="pb shift">
        <div class="shw" bind:clientWidth={shW} bind:clientHeight={shH}>
          {#if s.sources.time.state === "unavailable"}
            <div class="quiet">{timeFresh.line}</div>
          {:else}
            <svg width={shW} height={lanes.axisY + 18} role="img" aria-label="Shift timeline">
              <defs>
                <pattern id="tl-fut" width="5" height="5" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
                  <line x1="0" y1="0" x2="0" y2="5" style="stroke:var(--hair)" stroke-width="1" />
                </pattern>
              </defs>
              {#each ticks as t (t.at)}
                <line x1={x(t.at)} x2={x(t.at)} y1="0" y2={lanes.axisY} style="stroke:{t.midnight ? 'var(--ink3)' : 'var(--hair2)'}" />
              {/each}
              {#each ticks.filter((t) => t.midnight || t.hour % tickEvery === 0) as t (t.at)}
                {#if Math.abs(x(t.at) - x(now)) > 36 || !nowIn}
                  <text x={x(t.at)} y={lanes.axisY + 14} class="m" font-size="10" text-anchor="middle" style="fill:{t.midnight ? 'var(--ink)' : 'var(--ink3)'}" font-weight={t.midnight ? 600 : 400}>{String(t.hour).padStart(2, "0")}:00</text>
                {/if}
              {/each}
              <line x1="0" x2={shW} y1={lanes.axisY} y2={lanes.axisY} style="stroke:var(--ink3)" />

              {#if calLane}
                {@const y = lanes.y.cal}
                {#each calBoxes as b (b.e.id)}
                  <rect x={b.ex} {y} width={b.ew} height="16" style="fill:{b.e.missed ? 'none' : b.fut ? 'var(--accent-dim)' : 'var(--band)'};stroke:{b.e.missed ? 'var(--red)' : b.fut ? 'var(--accent)' : 'var(--ink2)'}" stroke-dasharray={b.fut ? "2 2" : undefined} />
                  {#if b.text}<text x={b.ex + b.ew + 4} y={y + 12} class="m" font-size="9.5" style="fill:{b.e.missed ? 'var(--red)' : 'var(--accent)'}">{b.text}</text>{/if}
                {/each}
              {/if}

              {#if nowIn}<rect x={x(now)} y={lanes.y.time} width={Math.max(0, shW - x(now))} height={lanes.H.time} fill="url(#tl-fut)" />{/if}
              {#each log as r (r.key)}
                {#if r.kind === "entry" && !r.flagged}
                  <rect x={x(r.start)} y={lanes.y.time} width={Math.max(2, x(r.end ?? now) - x(r.start))} height={lanes.H.time} style="fill:{r.project?.colour ?? 'var(--ink3)'}" />
                {:else if r.kind === "gap"}
                  {@const gx = x(r.start)}
                  {@const gw = Math.max(1, x(r.end) - gx)}
                  <rect x={gx} y={lanes.y.gap} width={gw} height="14" fill="rgba(194,54,27,.12)" style="stroke:var(--red)" stroke-width=".8" />
                  {#if gw > 25}<text x={gx + gw / 2} y={lanes.y.gap + 10.5} class="m" font-size="9.5" font-weight="500" text-anchor="middle" style="fill:var(--red)">{hm(r.seconds)}</text>{/if}
                {/if}
              {/each}

              {#if screenOn && s.screen}
                {#each s.screen.buckets as b (b.start + b.app)}
                  <rect x={x(ms(b.start))} y={lanes.y.screen} width={Math.max(2, x(ms(b.start) + b.seconds * 1000) - x(ms(b.start)))} height="10" opacity=".75" style="fill:{b.app === topScreenApp ? 'var(--red)' : '#8A4FB8'}" />
                {/each}
              {/if}

              {#if calLane}<text x={shW - 2} y={lanes.y.cal + 11} class="cap" text-anchor="end">CAL</text>{/if}
              <text x={shW - 2} y={lanes.y.time + lanes.H.time / 2 + 3} class="cap" text-anchor="end">TIME</text>
              <text x={shW - 2} y={lanes.y.gap + 10} class="cap" text-anchor="end">GAP</text>
              {#if screenOn}<text x={shW - 2} y={lanes.y.screen + 9} class="cap" text-anchor="end">SCREEN</text>{/if}

              {#if nowIn}
                {@const nx = x(now)}
                <line x1={nx} x2={nx} y1="0" y2={lanes.axisY + 2} style="stroke:var(--accent)" stroke-width="1.5" />
                <rect x={nx - 19} y={lanes.axisY + 3} width="38" height="14" style="fill:var(--accent)" />
                <text x={nx} y={lanes.axisY + 13.5} class="m" font-size="10" font-weight="600" text-anchor="middle" style="fill:var(--on-accent)">{clock(now, tz)}</text>
              {/if}
            </svg>
          {/if}
        </div>
        <div class="kv side">
          <span>Tracked</span><span class="n">{hm(l.todayTracked)}</span>
          <span>Untracked ({s.gaps.length} gaps)</span><span class="n al">{hm(s.totals.today.untracked)}</span>
          <span>Longest gap</span><span class="n al">{longest ? hm(longest.seconds) : "—"}</span>
          <span>Billable</span><span class="n">{hm(s.totals.today.billable)}</span>
          <span>Billable {currencySymbol(s.currency)}</span><span class="n">{amount(s.totals.today.earnings_cents)}</span>
          <span>Goal left</span><span class="n">{hm(l.goalLeft)}</span>
          <span>Shift left</span><span class="n">{hm(l.shiftLeft)}</span>
        </div>
      </div>
    </section>

    <!-- LOG -->
    <section class="p" style="grid-column:1/5">
      <PanelHead title="Today · entries + gaps" sources={[src("time")]} {tz} />
      <div class="pb">
        {#if s.sources.time.state === "unavailable"}
          <div class="quiet">{timeFresh.line}</div>
        {:else}
          <table class="log">
            <thead><tr><th>Span</th><th>Project</th><th>Description</th><th class="n">$</th><th class="n">Dur</th></tr></thead>
            <tbody>
              {#each log as r (r.key)}
                {#if r.kind === "entry"}
                  <tr class:runr={r.running}>
                    <td class="m">{r.end === null ? `${clock(r.start, tz)}–now` : clockRange(r.start, r.end, tz)}</td>
                    <td class="pn">{#if r.project}<span class="g" style="background:{r.project.colour}"></span>{r.project.name}{/if}</td>
                    <td class="ds">{r.description}{#if r.flagged}<span class="flagO">HELD</span>{/if}</td>
                    <td class="n">{r.billable && r.earnings_cents > 0 ? amount(r.earnings_cents) : ""}</td>
                    <td class="n">{hm(r.seconds)}</td>
                  </tr>
                {:else if r.kind === "gap"}
                  <tr class="gap">
                    <td class="m">{clockRange(r.start, r.end, tz)}</td>
                    <td>untracked</td>
                    <td class="ds d">{gapNote(r)}</td>
                    <td class="n"></td>
                    <td class="n">{hm(r.seconds)}</td>
                  </tr>
                {/if}
              {:else}
                <tr><td colspan="5" class="none">Nothing tracked this shift</td></tr>
              {/each}
              <tr class="tot">
                <td colspan="3">Tracked of {hm(s.totals.today.goal)} goal · untracked {hm(s.totals.today.untracked)}</td>
                <td class="n">{s.totals.today.earnings_cents > 0 ? amount(s.totals.today.earnings_cents) : ""}</td>
                <td class="n">{hm(l.todayTracked)}</td>
              </tr>
            </tbody>
          </table>
          {#if rate}<div class="foot">rate {rate}/h · gaps under the threshold aren't listed</div>{/if}
        {/if}
      </div>
    </section>

    <!-- PROJECTS -->
    <section class="p" style="grid-column:5/9">
      <PanelHead title="Projects · today / week / estimate" sources={[src("time")]} {tz} />
      <div class="pb">
        <table>
          <thead><tr><th>Project</th><th class="n">Today</th><th class="n">Week</th><th class="n">{currencySymbol(s.currency)} week</th></tr></thead>
          <tbody>
            {#each projects as p (p.project.id)}
              <tr>
                <td class="pn"><span class="g" style="background:{p.project.colour}"></span>{p.project.name}</td>
                <td class="n">{hm(p.today)}</td>
                <td class="n">{hm(p.week)}</td>
                <td class="n">{p.earningsWeekCents > 0 ? amount(p.earningsWeekCents) : "—"}</td>
              </tr>
            {:else}
              <tr><td colspan="4" class="none">Nothing tracked this week</td></tr>
            {/each}
            <tr class="tot">
              <td>All</td><td class="n">{hm(l.todayTracked)}</td><td class="n">{hm(l.weekTracked)}</td>
              <td class="n">{s.totals.week.earnings_cents > 0 ? amount(s.totals.week.earnings_cents) : "—"}</td>
            </tr>
          </tbody>
        </table>
        {#if estimates.length}
          <div class="sec">
            <div class="lbl">Estimate vs actual · to date</div>
            <table>
              <tbody>
                {#each estimates as e (e.label)}
                  <tr>
                    <td class="pn">{#if e.project}<span class="g" style="background:{e.project.colour}"></span>{shortName(e.project.name)}{" · "}{/if}{e.short}</td>
                    <td class="n" class:over={e.ratio > 1}>{hm(e.actual)} / {hm(e.estimate)}</td>
                    <td class="bc"><span class="bul" class:ov={e.ratio > 1}><i style="width:{(e.actualOfScale * 100).toFixed(1)}%"></i><em style="left:{(e.estimateOfScale * 100).toFixed(1)}%"></em></span></td>
                    <td class="n" class:over={e.ratio > 1}>{percent(e.ratio)}</td>
                  </tr>
                {/each}
              </tbody>
            </table>
            <div class="foot">
              {#each estimates as e, i (e.label)}{i ? " · " : ""}{e.short}: {e.over > 0 ? `+${hm(e.over)} over` : `${hm(e.left)} left`}{/each} · bar scale 0–{hm(Math.max(...estimates.map((e) => Math.max(e.actual, e.estimate))))}
            </div>
          </div>
        {/if}
      </div>
    </section>

    <!-- WEEK BY HOUR -->
    <section class="p" style="grid-column:9/13">
      <PanelHead title="Week · tracked by hour" sources={[src("time")]} {tz} />
      <div class="pb wkp">
        <div class="hmw" bind:clientWidth={hmW} bind:clientHeight={hmH}>
          {#if grid}
            <svg width={hmW} height={HM.top + 7 * HM.rowH + 16} role="img" aria-label="Week by hour">
              {#each grid.hours as h, c (c)}
                {#if h % 3 === 0}<text x={HM.x0 + c * cw} y="9" class="m" font-size="9" style="fill:{h === 0 ? 'var(--ink)' : 'var(--ink3)'}">{String(h).padStart(2, "0")}</text>{/if}
              {/each}
              {#each grid.rows as r, i (r.day)}
                {@const y = HM.top + i * HM.rowH}
                <text x="0" y={y + 13} class="m" font-size="10" style="fill:{r.today ? 'var(--ink)' : 'var(--ink2)'}">{r.label}</text>
                {#each r.cells as v, c (c)}
                  <rect x={HM.x0 + c * cw} {y} width={cw - 2} height={HM.rowH - 3} style="fill:{v > 0 ? `rgba(16,18,20,${(0.12 + 0.8 * Math.min(60, v) / 60).toFixed(2)})` : 'var(--band)'}" />
                {/each}
                <text x={hmW} {y} dy="13" class="m" font-size="10" text-anchor="end" style="fill:{r.today ? 'var(--ink)' : 'var(--ink2)'}">{r.future && r.seconds === 0 ? "—" : hm(r.seconds)}</text>
              {/each}
              {#each grid.held as h, k (k)}
                <rect x={HM.x0 + h.from * cw} y={HM.top + h.row * HM.rowH} width={Math.max(2, (h.to - h.from) * cw - 2)} height={HM.rowH - 3} fill="none" style="stroke:var(--red)" stroke-dasharray="2 2" />
              {/each}
              {#if grid.hours.indexOf(0) >= 0}
                {@const mx = HM.x0 + grid.hours.indexOf(0) * cw - 1}
                <line x1={mx} x2={mx} y1={HM.top - 3} y2={HM.top + 7 * HM.rowH} style="stroke:var(--ink)" />
              {/if}
              {#if grid.now}
                {@const nx = HM.x0 + grid.now.at * cw}
                <line x1={nx} x2={nx} y1={HM.top + grid.now.row * HM.rowH - 2} y2={HM.top + (grid.now.row + 1) * HM.rowH - 1} style="stroke:var(--accent)" stroke-width="2" />
              {/if}
              <text x={HM.x0} y={HM.top + 7 * HM.rowH + 12} class="m" font-size="9" style="fill:var(--ink3)">light→dark = 0–60 min/h{grid.held.length ? " · ┆ = held-out timer" : ""} · rows are shift days</text>
            </svg>
          {:else}
            <div class="quiet">Hour-by-hour grid not available yet · by day:</div>
            <div class="bydays">
              {#each days as d (d.day)}
                <span class:cur={d.today}>{d.label}</span>
                <div class="b"><i style="width:{Math.min(100, d.ofGoal * 100).toFixed(1)}%"></i></div>
                <span class="n" class:cur={d.today}>{d.future && d.seconds === 0 ? "—" : hm(d.seconds)}</span>
              {/each}
            </div>
          {/if}
        </div>
        <div class="sec wk">
          <div class="row"><span class="big">{hm(l.weekTracked)}<small>of {hm(s.totals.week.goal)} · {l.weekLeft > 0 ? `${hm(l.weekLeft)} left` : "met"}</small></span><span class="m dim">{percent1(s.totals.week.goal ? l.weekTracked / s.totals.week.goal : 0)}</span></div>
          <div class="meter"><i style="width:{Math.min(100, s.totals.week.goal ? (l.weekTracked / s.totals.week.goal) * 100 : 0).toFixed(1)}%"></i></div>
          <div class="foot">
            after 00:00: {hm(s.totals.week.after_midnight)} work{#each held as f (f.entry_id)}{` · ${weekdayShort(localDate(f.start, tz))} ${clock(f.start, tz)} timer held out`}{/each}
          </div>
        </div>
      </div>
    </section>

    <!-- GAPS · FLAGS -->
    <section class="p" style="grid-column:span {bottom.gaps}">
      <PanelHead title="Gaps · flags" sources={[src("time"), ...(calOn ? [src("calendar")] : [])]} {tz} />
      <div class="pb">
        <table>
          <tbody>
            {#each gapsByLength as g (g.start)}
              <tr>
                <td class="m">{clockRange(g.start, g.end, tz)}</td>
                <td class="bc grow"><span class="bul wide"><i style="width:{((g.seconds / gapMax) * 100).toFixed(1)}%;background:var(--red)"></i></span></td>
                <td class="n" class:al={g.longest}>{hm(g.seconds)}</td>
              </tr>
            {:else}
              <tr><td colspan="3" class="none">No gaps this shift</td></tr>
            {/each}
            {#if s.gaps.length}<tr class="tot"><td colspan="2">Untracked today</td><td class="n">{hm(s.totals.today.untracked)}</td></tr>{/if}
          </tbody>
        </table>
        {#each s.flags as f (f.entry_id)}
          <div class="sec">
            <div class="row"><span><span class="flag">LONG</span> {weekdayShort(localDate(f.start, tz))} {f.project ? `${f.project.name} · ` : ""}{f.description}</span><span class="m al">{hm(f.seconds)}</span></div>
            <div class="sub">
              {#if f.running}Still running.{:else if f.end}{localDate(f.end, tz) !== localDate(f.start, tz) ? "Ran overnight, stopped" : "Stopped"} {clock(f.end, tz)} {weekdayShort(localDate(f.end, tz))}.{/if}
              {f.held_out ? "Held out of totals." : "Flagged."}
            </div>
          </div>
        {/each}
        {#each planned as c (c.id)}
          <div class="sec">
            <div class="row"><span><span class="flagO">PLAN</span> {c.name}, {c.period}</span><span class="m">{hm(c.tracked)} / {hm(c.planned ?? 0)}</span></div>
            <div class="meter"><i style="width:{Math.min(100, (c.tracked / (c.planned || 1)) * 100).toFixed(1)}%;background:{c.project?.colour ?? 'var(--ink)'}"></i></div>
            {#each c.missed_event_ids.map((id) => events.get(id)).filter((e) => !!e) as e (e!.id)}
              <div class="sub">Tonight {clock(e!.start, tz)} {eventShortTitle(e!.title, c.name)}: 0m.</div>
            {/each}
          </div>
        {/each}
      </div>
    </section>

    <!-- SCREEN -->
    {#if screenOn && s.screen}
      {@const apps = [...s.screen.apps].sort((a, b) => b.today - a.today)}
      <section class="p" style="grid-column:span {bottom.screen}">
        <PanelHead title="Screen time" sources={[src("screen")]} {tz} />
        <div class="pb">
          <div class="apps">
            {#each apps.slice(0, 2) as a, i (a.name)}
              <div><div class="lbl">{a.name}{i === 0 ? " today" : ""}</div><div class="big">{hm(a.today)}{#if a.after_midnight > 0}<small>{hm(a.after_midnight)} after 00:00</small>{/if}</div></div>
            {/each}
          </div>
          <div class="sec">
            <table>
              <thead><tr><th>App</th><th class="n">Today</th><th class="n">Week</th><th class="n">Last wk</th><th class="n">Δ</th></tr></thead>
              <tbody>
                {#each apps as a (a.name)}
                  {@const d = change(a.week, a.last_week)}
                  <tr><td>{a.name}</td><td class="n">{hm(a.today)}</td><td class="n">{hm(a.week)}</td><td class="n">{hm(a.last_week)}</td><td class="n" class:over={!!d && d.startsWith("+")}>{d ?? "—"}</td></tr>
                {/each}
              </tbody>
            </table>
          </div>
          <div class="sec kv">
            <span>After 00:00 this week · work</span><span class="n">{hm(s.totals.week.after_midnight)}</span>
            {#each apps.slice(0, 1) as a (a.name)}<span>After 00:00 today · {a.name}</span><span class="n al">{hm(a.after_midnight)}</span>{/each}
          </div>
        </div>
      </section>
    {/if}

    <!-- GOALS · STREAKS -->
    <section class="p" style="grid-column:span {bottom.goals}">
      <PanelHead title="Goals · streaks" sources={[src("time")]} {tz} />
      <div class="pb">
        <div class="lbl">Daily {hm(l.todayTracked)} / {hm(s.totals.today.goal)}</div>
        <div class="meter"><i style="width:{Math.min(100, s.totals.today.goal ? (l.todayTracked / s.totals.today.goal) * 100 : 0).toFixed(1)}%"></i></div>
        <div class="lbl" style="margin-top:6px">Weekly {hm(l.weekTracked)} / {hm(s.totals.week.goal)}</div>
        <div class="meter"><i style="width:{Math.min(100, s.totals.week.goal ? (l.weekTracked / s.totals.week.goal) * 100 : 0).toFixed(1)}%"></i></div>
        <div class="sec">
          <div class="row"><span class="lbl">Daily goal met</span><span class="m">{s.goals.streak.current} · best {s.goals.streak.best}</span></div>
          <div class="wk7">{#each marks as m (m.day)}<span class={m.mark}>{m.letter}</span>{/each}</div>
        </div>
        {#each s.commitments as c (c.id)}
          {@const st = commitmentState(c, s.shift.day)}
          <div class="sec">
            {#if st.kind === "going"}
              <div class="row"><span class="lbl">{c.name}</span><span class="m">{st.days} d</span></div>
              <div class="dots">{#each streakCells(st.days, 30) as d, i (i)}<i class:o={!d} style={d && c.project ? `background:${c.project.colour}` : ""}></i>{/each}</div>
            {:else if st.kind === "off"}
              <div class="row"><span class="lbl">{c.name}</span><span class="m al">0 · {st.days} d off</span></div>
              <div class="sub">Last tracked {dateLabel(st.since)}.</div>
            {:else}
              <div class="row"><span class="lbl">{c.name}</span><span class="m dim">not started</span></div>
            {/if}
          </div>
        {/each}
      </div>
    </section>

    <!-- CALENDAR -->
    {#if calOn}
      <section class="p" style="grid-column:span {bottom.cal}">
        <PanelHead title="Calendar" sources={[src("calendar")]} {tz} />
        <div class="pb">
          {#if !calHasData}
            <div class="quiet">{calFresh.line}</div>
          {:else}
            <table class="cal">
              <tbody>
                {#each s.calendar.today.filter((e) => !e.all_day) as e (e.id)}
                  <tr class={e.status}>
                    <td class="m">{clock(e.start, tz)}</td>
                    <td class="ds">{e.title}</td>
                    <td class="n">{#if e.missed}<span class="al">0m</span>{:else if e.status === "next" || e.status === "now"}<span class="acc">{tMinus((ms(e.start) - now) / 1000)}</span>{/if}</td>
                  </tr>
                {:else}
                  <tr><td colspan="3" class="none">Nothing on the calendar this shift</td></tr>
                {/each}
              </tbody>
            </table>
            {#if s.calendar.tomorrow.length}
              <div class="lbl tmr">{dateLabel(localDate(s.calendar.tomorrow[0].start, tz))}</div>
              <table class="cal">
                <tbody>
                  {#each s.calendar.tomorrow.slice(0, 4) as e (e.id)}
                    <tr><td class="m">{e.all_day ? "all day" : clock(e.start, tz)}</td><td class="ds">{e.title}</td><td></td></tr>
                  {/each}
                </tbody>
              </table>
            {/if}
          {/if}
        </div>
      </section>
    {/if}

    <!-- NOTES -->
    {#if notesOn}
      <section class="p" class:stale={notesFresh.tone === "stale"} style="grid-column:span {bottom.notes}">
        <PanelHead title="Notes" sources={[src("notes")]} {tz} />
        <div class="pb">
          {#if notesFresh.tone === "stale"}
            <div class="banner">{notesFresh.line}</div>
          {:else if notesFresh.tone === "unavailable"}
            <div class="quiet">{notesFresh.line}</div>
          {/if}
          {#if s.notes.items.length}
            <ul class:old={notesFresh.tone !== "live"}>
              {#each s.notes.items as n (n.id)}
                <li>{#if n.url}<a href={n.url}>{n.title}</a>{:else}<span>{n.title}</span>{/if}<span class="k">{n.kind === "pinned" ? "pin" : "new"}</span></li>
              {/each}
            </ul>
          {:else if notesFresh.tone === "live"}
            <div class="quiet">No pinned or recent pages</div>
          {/if}
        </div>
      </section>
    {/if}
  </div>

  <footer class="sb">
    {#each statusSources as x (x.k)}
      <span class={x.f.tone}>{sourceName(x.k).toUpperCase()} {x.f.tone === "live" ? "●" : "○"} {x.f.tone === "live" ? (s.sources[x.k].as_of ? clock(s.sources[x.k].as_of!, tz) : "live") : x.f.tone === "stale" ? `stale since ${clock(s.sources[x.k].as_of ?? s.generated_at, tz)}` : x.f.text}</span>
    {/each}
    {#if !sync.startsWith("synced")}<span class="stale">{sync}</span>{/if}
    <span class="rt">{rate ? `${rate}/h · ` : ""}{s.currency} · {s.tz} · day rolls {clock(s.shift.end, tz)}</span>
  </footer>
</div>

<style>
  .tele {
    height: 100vh;
    min-height: 760px;
    display: flex;
    flex-direction: column;
    background: var(--hair);
    color: var(--ink);
    font: 400 12px/16px var(--font-body);
    -webkit-font-smoothing: antialiased;
    overflow: hidden;
  }
  .m,
  .n {
    font-family: var(--font-mono);
    font-variant-numeric: tabular-nums;
  }
  a {
    color: inherit;
    text-decoration: none;
  }
  .quiet {
    color: var(--ink3);
    font-size: 12.5px;
  }
  .al {
    color: var(--red);
  }
  .acc {
    color: var(--accent);
  }
  .dim {
    color: var(--ink2);
  }

  /* top bar */
  .top {
    flex: none;
    height: 30px;
    background: var(--ink);
    color: #c9cdd0;
    display: flex;
    align-items: center;
    padding: 0 14px;
    gap: 20px;
    font: 500 11.5px var(--font-mono);
    white-space: nowrap;
  }
  .top b {
    color: var(--bg);
    font: 600 12.5px var(--font-display);
    letter-spacing: 0.02em;
  }
  .top b i {
    font-style: normal;
    font-weight: 400;
    color: var(--ink3);
  }
  .top a span {
    color: #6f767c;
  }
  .top .r {
    margin-left: auto;
    display: flex;
    gap: 16px;
    align-items: center;
  }
  .top .now {
    color: var(--bg);
  }
  .top :global(select) {
    color: #c9cdd0;
    border-color: #3a3f44;
    font: 500 11px var(--font-mono);
  }
  .top :global(option) {
    background: var(--bg);
    color: var(--ink);
  }

  /* grid */
  .grid {
    flex: 1;
    min-height: 0;
    display: grid;
    gap: 1px;
    grid-template-columns: repeat(12, minmax(0, 1fr));
    grid-template-rows: 184px 352px minmax(0, 1fr);
    padding-top: 1px;
  }
  .p {
    background: var(--bg);
    display: flex;
    flex-direction: column;
    min-width: 0;
    min-height: 0;
    overflow: hidden;
  }
  .pb {
    padding: 8px 10px;
    flex: 1;
    min-height: 0;
    position: relative;
  }
  .g {
    display: inline-block;
    width: 8px;
    height: 8px;
    border-radius: 2px;
    margin-right: 5px;
  }
  .lbl {
    font: 500 10px var(--font-mono);
    letter-spacing: 0.08em;
    color: var(--ink3);
    text-transform: uppercase;
  }
  .sub {
    color: var(--ink2);
    font-size: 11.5px;
  }
  .foot {
    margin-top: 5px;
    font: 10.5px/14px var(--font-mono);
    color: var(--ink2);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .sec {
    margin-top: 9px;
    padding-top: 7px;
    border-top: 1px solid var(--hair2);
  }
  .row {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    gap: 8px;
    white-space: nowrap;
  }
  .big {
    font: 500 22px/24px var(--font-mono);
    letter-spacing: -0.02em;
  }
  .big small {
    font: 400 11px var(--font-body);
    color: var(--ink2);
    letter-spacing: 0;
    margin-left: 4px;
  }
  .meter {
    height: 8px;
    background: var(--band);
    position: relative;
    margin: 4px 0 2px;
  }
  .meter i {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    background: var(--ink);
  }

  /* now */
  .nowp {
    display: flex;
    flex-direction: column;
  }
  .run {
    display: flex;
    align-items: center;
    gap: 6px;
    color: var(--accent);
    font: 600 10px var(--font-mono);
    letter-spacing: 0.08em;
  }
  .run i {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--accent);
  }
  .tm {
    font: 500 50px/52px var(--font-mono);
    letter-spacing: -0.03em;
    display: flex;
    align-items: baseline;
    gap: 6px;
    font-variant-numeric: tabular-nums;
  }
  .tm.idle {
    color: var(--ink3);
  }
  .tm small {
    font-size: 20px;
    color: var(--ink3);
    letter-spacing: 0;
  }
  .desc {
    font: 500 15px/19px var(--font-display);
    margin-top: 4px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .nx {
    margin-top: auto;
    border-top: 1px solid var(--hair2);
    padding-top: 6px;
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    gap: 8px;
    font-size: 12px;
    white-space: nowrap;
  }
  .nx .nt {
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .nx b {
    font-weight: 500;
  }
  .nx .q {
    color: var(--ink3);
    overflow: hidden;
    text-overflow: ellipsis;
  }

  /* shift */
  .shift {
    display: flex;
    gap: 14px;
    padding-top: 6px;
  }
  .shw {
    flex: 1;
    min-width: 0;
  }
  .shw svg {
    display: block;
    overflow: visible;
  }
  text.m {
    font-family: var(--font-mono);
  }
  text.cap {
    font: 9px var(--font-mono);
    letter-spacing: 0.5px;
    fill: var(--ink3);
  }
  .kv {
    display: grid;
    grid-template-columns: 1fr auto;
    row-gap: 3px;
    column-gap: 12px;
    font-size: 12.5px;
    white-space: nowrap;
  }
  .kv .n {
    text-align: right;
  }
  .kv.side {
    flex: none;
    width: 290px;
    align-content: start;
    padding-left: 12px;
    border-left: 1px solid var(--hair2);
    font-size: 13px;
    row-gap: 5px;
  }

  /* tables */
  table {
    border-collapse: collapse;
    width: 100%;
    table-layout: auto;
  }
  td,
  th {
    padding: 0 4px;
    height: 24px;
    white-space: nowrap;
    border-bottom: 1px solid var(--hair2);
    font-size: 12.5px;
  }
  th {
    font: 500 9.5px var(--font-mono);
    letter-spacing: 0.06em;
    color: var(--ink3);
    text-align: left;
    text-transform: uppercase;
    height: 18px;
  }
  td.n,
  th.n {
    text-align: right;
  }
  td:first-child,
  th:first-child {
    padding-left: 0;
  }
  td:last-child,
  th:last-child {
    padding-right: 0;
  }
  td.ds {
    max-width: 0;
    width: 100%;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  td.pn {
    overflow: hidden;
    text-overflow: ellipsis;
  }
  td.none {
    color: var(--ink3);
  }
  tr.gap td {
    color: var(--red);
    background: repeating-linear-gradient(135deg, transparent 0 4px, rgba(194, 54, 27, 0.07) 4px 5px);
  }
  tr.gap td.d {
    color: var(--ink2);
  }
  tr.runr td {
    color: var(--accent);
    font-weight: 500;
  }
  tr.tot td {
    border-bottom: 0;
    border-top: 1px solid var(--ink);
    font-weight: 500;
  }
  .over,
  td.over {
    color: var(--red);
    font-weight: 500;
  }
  td.bc {
    width: 1%;
  }
  .bul {
    position: relative;
    height: 8px;
    background: var(--band);
    width: 90px;
    display: inline-block;
    vertical-align: middle;
  }
  .bul.wide {
    width: 100%;
    min-width: 90px;
    max-width: 320px;
  }
  td.bc.grow {
    width: 60%;
  }
  .bul i {
    position: absolute;
    left: 0;
    top: 1px;
    bottom: 1px;
    background: var(--ink);
  }
  .bul em {
    position: absolute;
    top: -2px;
    bottom: -2px;
    width: 1.5px;
    background: var(--ink);
  }
  .bul.ov i {
    background: var(--red);
  }

  /* week */
  .wkp {
    display: flex;
    flex-direction: column;
  }
  .hmw {
    flex: 1;
    min-height: 0;
  }
  .hmw svg {
    display: block;
  }
  .bydays {
    display: grid;
    grid-template-columns: 30px 1fr 44px;
    column-gap: 10px;
    row-gap: 8px;
    align-items: center;
    margin-top: 12px;
    font: 10px var(--font-mono);
    color: var(--ink2);
  }
  .bydays .cur {
    color: var(--ink);
  }
  .bydays .n {
    text-align: right;
    font-size: 11px;
  }
  .bydays .b {
    height: 12px;
    background: var(--band);
    position: relative;
  }
  .bydays .b i {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    background: var(--ink);
    max-width: 100%;
  }
  .wk {
    flex: none;
  }

  /* gaps & flags */
  .flag {
    font: 600 9px var(--font-mono);
    color: var(--bg);
    background: var(--red);
    padding: 1px 4px;
    letter-spacing: 0.06em;
  }
  .flagO {
    font: 600 9px var(--font-mono);
    color: var(--red);
    border: 1px solid var(--red);
    padding: 0 3px;
    letter-spacing: 0.06em;
    margin-left: 6px;
  }
  .sec .flagO {
    margin-left: 0;
  }

  /* screen */
  .apps {
    display: flex;
    gap: 18px;
  }

  /* goals */
  .wk7 {
    display: grid;
    grid-template-columns: repeat(7, 1fr);
    gap: 3px;
    margin-top: 3px;
  }
  .wk7 span {
    font: 500 10px/18px var(--font-mono);
    text-align: center;
    border: 1px solid var(--hair);
  }
  .wk7 .met {
    background: var(--ink);
    color: var(--bg);
    border-color: var(--ink);
  }
  .wk7 .open {
    border-style: dashed;
    color: var(--ink2);
  }
  .wk7 .future {
    color: var(--ink3);
    border-color: var(--hair2);
  }
  .dots {
    display: flex;
    gap: 2px;
    margin: 3px 0 0;
  }
  .dots i {
    flex: 1;
    max-width: 7px;
    height: 7px;
    background: var(--ink);
    display: block;
  }
  .dots i.o {
    background: var(--band);
    outline: 1px solid var(--hair2);
  }

  /* calendar */
  .cal td {
    height: 26px;
  }
  .cal tr.past td {
    color: var(--ink3);
  }
  .cal tr.next td,
  .cal tr.now td {
    background: var(--accent-dim);
    font-weight: 500;
  }
  .cal tr.next td.m,
  .cal tr.now td.m {
    color: var(--accent);
  }
  .tmr {
    margin: 10px 0 2px;
  }

  /* notes */
  .banner {
    font: 11px/15px var(--font-mono);
    color: #7a5a20;
    border: 1px solid #e2d2b0;
    background: #fbf6ec;
    padding: 4px 6px;
    margin-bottom: 6px;
  }
  ul {
    list-style: none;
    margin: 0;
    padding: 0;
  }
  ul.old {
    opacity: 0.62;
  }
  li {
    height: 26px;
    border-bottom: 1px solid var(--hair2);
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 8px;
    font-size: 12.5px;
    white-space: nowrap;
  }
  li > :first-child {
    overflow: hidden;
    text-overflow: ellipsis;
  }
  li .k {
    font: 10px var(--font-mono);
    color: var(--ink3);
  }

  /* status bar */
  .sb {
    flex: none;
    height: 22px;
    background: var(--bg);
    display: flex;
    align-items: center;
    gap: 18px;
    padding: 0 10px;
    font: 11px var(--font-mono);
    color: var(--ink2);
    border-top: 1px solid var(--hair);
    white-space: nowrap;
  }
  .sb .stale,
  .sb .unavailable {
    color: var(--red);
  }
  .sb .off {
    color: var(--ink3);
  }
  .sb .rt {
    margin-left: auto;
  }

  @media (max-width: 1360px) {
    .kv.side {
      width: 230px;
    }
  }
  /* shorter windows (1280×800) */
  @media (max-height: 860px) {
    .grid {
      grid-template-rows: 166px 318px minmax(0, 1fr);
    }
    td,
    th {
      height: 21px;
    }
    th {
      height: 16px;
    }
    .cal td,
    li {
      height: 22px;
    }
    .tm {
      font-size: 42px;
      line-height: 44px;
    }
    .sec {
      margin-top: 6px;
      padding-top: 5px;
    }
    .kv.side {
      row-gap: 2px;
    }
  }
</style>
