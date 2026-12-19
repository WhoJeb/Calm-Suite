<!-- Meridian below 760 px: four screens behind a bottom nav (Tonight, Shift,
     Week, Streaks), picked by the URL hash so the back button works.
     Look: mockups/08-dashboard-phone. -->
<script lang="ts">
  import { onMount } from "svelte";
  import RunningClock from "../../components/RunningClock.svelte";
  import { feed } from "../../feed.svelte";
  import { gapFacts } from "../../facts";
  import { clock, dateLabel, dateSpan, hm, inTime, money, percent, weekdayLong } from "../../format";
  import { commitmentState, estimateLines, goalMarks, projectLines } from "../../shift";
  import type { Snapshot } from "../../snapshot";
  import { freshness, syncLine } from "../../status";
  import { live, ms } from "../../time";
  import { nightRows } from "../lantern/facts";
  import DayView from "./DayView.svelte";
  import { freshNote, swatchFor, syncParts, syncTime } from "./look";
  import Menu from "./Menu.svelte";

  let { snapshot: s }: { snapshot: Snapshot } = $props();

  type Tab = "tonight" | "shift" | "week" | "streaks";
  const TABS: Tab[] = ["tonight", "shift", "week", "streaks"];
  let tab = $state<Tab>("tonight");
  const fromHash = () => {
    const h = location.hash.slice(1) as Tab;
    tab = TABS.includes(h) ? h : "tonight";
  };
  onMount(fromHash);
  function go(t: Tab) {
    if (t === tab) return;
    history.pushState(null, "", t === "tonight" ? location.pathname + location.search : `#${t}`);
    tab = t;
    if (t !== "shift") scrollTo({ top: 0 });
  }

  const now = $derived(feed.now);
  const l = $derived(live(s, now));
  const tz = $derived(s.tz);
  const sync = $derived(syncParts(s, feed.unreachable));
  const timeNote = $derived(freshNote(s.sources.time, tz));
  const axisFrom = $derived(s.shift.active_start ?? s.shift.start);

  // Tonight
  const timer = $derived(s.timer);
  const runFlag = $derived(timer ? s.flags.find((f) => f.running && f.entry_id === timer.entry_id) : undefined);
  const lastEntry = $derived([...s.entries].filter((e) => !e.running && e.end).sort((a, b) => ms(b.end!) - ms(a.end!))[0]);
  const calFresh = $derived(freshness(s.sources.calendar, "calendar", tz));
  const next = $derived(s.calendar.next);
  const nextColour = $derived.by(() => {
    if (!next) return "";
    const c = next.commitment_id ? s.commitments.find((x) => x.id === next.commitment_id) : undefined;
    return swatchFor(c?.project?.colour ?? next.calendar.colour);
  });
  const facts = $derived(gapFacts(s, { max: 4 }));
  const factTone = (kind: string, red: boolean) => (kind === "flag" ? "tone-stale" : red ? "tone-down" : "");

  // Week
  const nights = $derived(nightRows(s, l));
  const projects = $derived(projectLines(s, l));
  const estimates = $derived(estimateLines(s));

  // Streaks
  const marks = $derived(goalMarks(s, l));
  const notesFresh = $derived(freshness(s.sources.notes, "notes", tz));
  const notesNote = $derived(freshNote(s.sources.notes, tz));

  const HEAD: Record<Tab, () => { eyebrow: string; title: string }> = {
    tonight: () => ({ eyebrow: `${weekdayLong(s.shift.day)}'s shift`, title: "Tonight" }),
    shift: () => ({ eyebrow: `${clock(axisFrom, tz)} → ${clock(s.shift.end, tz)}`, title: "Shift" }),
    week: () => ({ eyebrow: dateSpan(s.totals.week.start, s.totals.week.end), title: "Week" }),
    streaks: () => ({ eyebrow: "Commitments", title: "Streaks" }),
  };
  const head = $derived(HEAD[tab]());
</script>

<svelte:window onpopstate={fromHash} />

<div class="phone" class:fill={tab === "shift"}>
  <header class="ph">
    <div>
      <div class="eyebrow sm">{head.eyebrow}</div>
      <h1>{head.title}</h1>
    </div>
    <span class="sync num" title={syncLine(s, feed.unreachable)}>
      <span class="dot tone-{sync.tone}"></span><span class:tone-down={sync.tone === "down"}>{syncTime(s, feed.unreachable)}</span>
    </span>
    <Menu />
  </header>

  {#if tab === "tonight"}
    <section class="runc">
      {#if s.sources.time.state === "unavailable"}
        <div class="eyebrow sm tone-down">Time · no data</div>
        <div class="tt">{freshness(s.sources.time, "time", tz).line}</div>
      {:else if timer}
        <div class="eyebrow sm peach lab"><span class="dot pd"></span><span>Running since {clock(timer.start, tz)}</span></div>
        <div class="rr">
          <div class="big num"><RunningClock start={timer.start} /></div>
          <div class="rw">
            <div class="tt">{timer.description || "No description"}</div>
            <div class="mute sub">
              {timer.project?.name ?? "No project"} · {timer.billable ? "billable" : "not billable"}{#if runFlag}<span class="tone-stale"> · long timer</span>{/if}
            </div>
          </div>
        </div>
      {:else}
        <div class="eyebrow sm lab"><span class="dot off"></span><span>Nothing running</span></div>
        <div class="rr">
          <div class="big num idle">{hm(l.todayTracked)}</div>
          <div class="rw">
            <div class="tt">{lastEntry ? "Tracked tonight" : "Nothing tracked yet"}</div>
            {#if lastEntry}<div class="mute sub">Last stopped <span class="num">{clock(lastEntry.end!, tz)}</span></div>{/if}
          </div>
        </div>
      {/if}
    </section>

    <section class="stats">
      <div class="stat"><div class="eyebrow sm">Tracked</div><div class="v num">{hm(l.todayTracked)}</div></div>
      <div class="stat"><div class="eyebrow sm">Untracked</div><div class="v num tone-down">{hm(s.totals.today.untracked)}</div></div>
      {#if s.totals.today.earnings_cents > 0}
        <div class="stat"><div class="eyebrow sm">Billable</div><div class="v num">{money(s.totals.today.earnings_cents, s.currency)}</div></div>
      {:else}
        <div class="stat"><div class="eyebrow sm">Goal left</div><div class="v num">{l.goalLeft > 0 ? hm(l.goalLeft) : "met"}</div></div>
      {/if}
    </section>

    <section class="pad">
      <div class="eyebrow sm sec">Next</div>
      {#if calFresh.tone === "off" || calFresh.tone === "unavailable"}
        <div class="quiet" class:tone-down={calFresh.tone === "unavailable"}>{calFresh.line}</div>
      {:else if next}
        <div class="row">
          <span class="bar" style="background:{nextColour}"></span>
          <div>
            <div class="rt">{next.title}</div>
            <div class="rs"><span class="num">{clock(next.start, tz)}</span> · {inTime((ms(next.start) - now) / 1000)}{#if calFresh.tone === "stale"}<span class="tone-stale"> · {calFresh.text}</span>{/if}</div>
          </div>
        </div>
      {:else}
        <div class="quiet">Nothing else on the calendar this shift</div>
      {/if}

      <div class="eyebrow sm sec">Gaps {#if timeNote}<span class="note tone-{timeNote.tone}">{timeNote.text}</span>{/if}</div>
      {#each facts as f, i (i)}
        <div class="gp">
          <b class="num {factTone(f.kind, f.red)}">{f.key}</b><span>{#each f.parts as p, j (j)}{typeof p === "string" ? p : p.b}{/each}</span>
        </div>
      {:else}
        <div class="quiet">No gaps this shift</div>
      {/each}
    </section>
  {:else if tab === "shift"}
    {#if s.sources.time.state === "unavailable"}
      <div class="pad quiet tone-down">{freshness(s.sources.time, "time", tz).line}</div>
    {:else}
      <DayView snapshot={s} {now} />
    {/if}
  {:else if tab === "week"}
    <section class="pad">
      <div class="card">
        <div class="h"><span class="eyebrow sm">Nights</span><span class="mute cap">goal {hm(s.goals.daily.goal || s.totals.today.goal)} a night</span></div>
        {#each nights.rows as n (n.day)}
          <div class="nb">
            <span class="d" class:today={n.today}>{n.label}</span>
            <span class="tr"><i class:today={n.today} style="width:{Math.min(100, n.fraction * 100).toFixed(2)}%"></i><span class="g" style="left:{(nights.tick * 100).toFixed(2)}%"></span></span>
            <span class="v num">{hm(n.seconds)}</span>
          </div>
        {/each}
        <div class="total">
          <span class="num">{hm(l.weekTracked)}</span><span class="mute">of {hm(s.totals.week.goal)} · {l.weekLeft > 0 ? `${hm(l.weekLeft)} left` : "met"}{s.totals.week.earnings_cents > 0 ? ` · ${money(s.totals.week.earnings_cents, s.currency)}` : ""}</span>
        </div>
      </div>

      <div class="eyebrow sm sec">By project {#if timeNote}<span class="note tone-{timeNote.tone}">{timeNote.text}</span>{/if}</div>
      {#each projects as p (p.project.id)}
        <div class="pr">
          <span class="sw" style="background:{swatchFor(p.project.colour)}"></span><span class="nm">{p.project.name}</span>
          <span class="v num">{hm(p.week)}</span>
        </div>
      {:else}
        <div class="quiet">Nothing tracked this week</div>
      {/each}

      {#if estimates.length}
        <div class="eyebrow sm sec">Estimates</div>
        {#each estimates as e (e.label)}
          <div class="est">
            <div class="pr">
              <span class="sw" style="background:{swatchFor(e.project?.colour)}"></span><span class="nm">{e.short}</span>
              <span class="v num" class:tone-down={e.over > 0}>{hm(e.actual)} <span class="of mute">/ {hm(e.estimate)} · {percent(e.ratio)}</span></span>
            </div>
            <div class="track"><i style="width:{Math.min(100, e.ratio * 100).toFixed(1)}%;background:{e.over > 0 ? 'var(--rose)' : swatchFor(e.project?.colour)}"></i></div>
          </div>
        {/each}
      {/if}
    </section>
  {:else}
    <section class="pad">
      {#each s.commitments as c (c.id)}
        {@const st = commitmentState(c, s.shift.day)}
        <div class="sr">
          <span class="sw" style="background:{swatchFor(c.project?.colour)}"></span>
          <div class="sn">
            <div class="rt">{c.name}</div>
            <div class="rs">
              {#if st.kind === "off"}last tracked {dateLabel(st.since)}{:else if st.kind === "going"}{hm(c.tracked)} this {c.period === "week" ? "week" : "shift"}{:else}never tracked{/if}
            </div>
          </div>
          <span class="v" class:tone-down={st.kind === "off"} class:mute={st.kind === "never"}>
            {st.kind === "going" ? `${st.days} ${st.days === 1 ? "day" : "days"}` : st.kind === "off" ? `${st.days} ${st.days === 1 ? "day" : "days"} off` : "not started"}
          </span>
        </div>
      {:else}
        <div class="quiet">No commitments yet. Add them in Settings.</div>
      {/each}

      <div class="sr">
        <span class="sw" style="background:var(--peach)"></span>
        <div class="sn">
          <div class="rt">Daily goal</div>
          <div class="marks">
            {#each marks as m (m.day)}<span class="mk {m.mark}" title={dateLabel(m.day)}>{m.letter}</span>{/each}
          </div>
        </div>
        <span class="v">{s.goals.streak.current} · best {s.goals.streak.best}</span>
      </div>

      <div class="eyebrow sm sec">Notes {#if notesNote}<span class="note tone-{notesNote.tone}">{notesNote.text}</span>{/if}</div>
      {#if notesFresh.tone === "off" || (notesFresh.tone === "unavailable" && !s.notes.items.length)}
        <div class="quiet">{notesFresh.line}</div>
      {:else}
        {#each s.notes.items as n (n.id)}
          <div class="pr" class:mute={n.kind === "recent"}>
            <svg class="doc" viewBox="0 0 16 16" aria-hidden="true"><path d="M4 1.5h5.5L13 5v9.5H4z" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" /></svg>
            {#if n.url}<a class="nm" href={n.url}>{n.title}</a>{:else}<span class="nm">{n.title}</span>{/if}
          </div>
        {:else}
          <div class="quiet">No pinned or recent pages</div>
        {/each}
      {/if}
    </section>
  {/if}

  <nav class="nav">
    {#each TABS as t (t)}
      <button class:on={tab === t} aria-current={tab === t ? "page" : undefined} onclick={() => go(t)}>
        {#if t === "tonight"}
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3a9 9 0 1 0 9 9 7 7 0 0 1-9-9z" fill={tab === t ? "currentColor" : "none"} stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" /></svg>
        {:else if t === "shift"}
          <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width={tab === t ? 2.4 : 1.8} stroke-linecap="round"><path d="M12 3v18M7 7h10M7 12h7M7 17h9" /></svg>
        {:else if t === "week"}
          <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width={tab === t ? 2.4 : 1.8} stroke-linecap="round"><path d="M5 20V11M10 20V5M15 20v-7M20 20V8" /></svg>
        {:else}
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.3l-5.2 2.8 1-5.8L3.5 9.2l5.9-.9z" fill={tab === t ? "currentColor" : "none"} stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" /></svg>
        {/if}
        {t[0].toUpperCase() + t.slice(1)}
      </button>
    {/each}
  </nav>
</div>

<style>
  .phone {
    padding-bottom: calc(100px + env(safe-area-inset-bottom));
    min-height: 100vh;
  }
  /* the Shift screen scrolls inside itself, under a fixed header */
  .phone.fill {
    height: 100vh;
    height: 100dvh;
    display: flex;
    flex-direction: column;
    padding-bottom: calc(84px + env(safe-area-inset-bottom));
  }
  .ph {
    padding: 26px 20px 10px;
    display: flex;
    align-items: flex-end;
    gap: 6px;
  }
  .ph > div:first-child {
    flex: 1;
    min-width: 0;
  }
  h1 {
    margin: 0;
    font-size: 34px;
    font-weight: 900;
    letter-spacing: -0.03em;
    line-height: 1.05;
  }
  .sync {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 13px;
    color: var(--ink2);
    height: 44px;
  }
  .ph :global(.ib) {
    width: 40px;
    height: 40px;
  }
  .pad {
    padding: 0 20px;
  }
  .runc {
    margin: 4px 20px 0;
    background: var(--surface);
    border-radius: 22px;
    padding: 18px 20px;
  }
  .lab {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .peach {
    color: var(--peach-text);
  }
  .dot.pd {
    background: var(--peach-text);
  }
  .dot.off {
    background: none;
    box-shadow: inset 0 0 0 1.5px var(--ink3);
  }
  .rr {
    display: flex;
    align-items: flex-end;
    gap: 14px;
    margin-top: 8px;
  }
  .big {
    font-size: 64px;
    font-weight: 900;
    letter-spacing: -0.045em;
    line-height: 1;
    color: var(--peach-text);
    flex: none;
  }
  .big.idle {
    color: var(--ink);
  }
  .rw {
    padding-bottom: 6px;
    min-width: 0;
  }
  .tt {
    font-size: 17px;
    font-weight: 800;
    line-height: 1.2;
    overflow: hidden;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
  }
  .sub {
    font-size: 13px;
    margin-top: 2px;
  }
  .stats {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 8px;
    margin: 12px 20px 0;
  }
  .stat {
    background: var(--surface);
    border-radius: 14px;
    padding: 10px 12px;
    min-width: 0;
  }
  .stat .eyebrow {
    letter-spacing: 0.16em;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .stat .v {
    font-size: 20px;
    font-weight: 800;
    margin-top: 3px;
  }
  .sec {
    margin: 20px 0 4px;
    display: flex;
    align-items: baseline;
    gap: 10px;
  }
  .note {
    font-size: 12px;
    font-weight: 600;
    letter-spacing: 0;
    text-transform: none;
  }
  .row {
    display: flex;
    gap: 12px;
    padding: 10px 0;
  }
  .bar {
    width: 4px;
    border-radius: 2px;
    flex: none;
    align-self: stretch;
  }
  .rt {
    font-size: 15px;
    font-weight: 600;
  }
  .rs {
    font-size: 13px;
    color: var(--ink2);
    margin-top: 1px;
  }
  .gp {
    display: flex;
    gap: 12px;
    padding: 10px 0;
    border-bottom: 1px solid var(--grid);
    font-size: 14px;
    line-height: 1.45;
  }
  .gp:last-child {
    border-bottom: 0;
  }
  .gp b {
    width: 44px;
    flex: none;
  }

  .card {
    background: var(--surface);
    border-radius: 18px;
    padding: 16px 18px;
    margin-top: 4px;
  }
  .h {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin-bottom: 10px;
  }
  .cap {
    font-size: 12.5px;
  }
  .nb {
    display: flex;
    align-items: center;
    gap: 10px;
    font-size: 14px;
    padding: 5px 0;
  }
  .nb .d {
    width: 32px;
    color: var(--ink2);
  }
  .nb .d.today {
    color: var(--peach-text);
    font-weight: 700;
  }
  .nb .tr {
    flex: 1;
    height: 10px;
    border-radius: 5px;
    background: var(--line);
    position: relative;
  }
  .nb .tr i {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    border-radius: 5px;
    background: var(--ink3);
  }
  .nb .tr i.today {
    background: var(--peach);
  }
  .nb .g {
    position: absolute;
    top: -3px;
    bottom: -3px;
    width: 2px;
    background: var(--ink);
  }
  .nb .v {
    width: 40px;
    text-align: right;
    font-weight: 600;
  }
  .total {
    display: flex;
    align-items: baseline;
    gap: 8px;
    margin-top: 12px;
    flex-wrap: wrap;
  }
  .total .num {
    font-size: 30px;
    font-weight: 900;
    letter-spacing: -0.03em;
  }
  .total .mute {
    font-size: 13px;
  }
  .pr {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 8px 0;
    font-size: 15px;
    min-width: 0;
  }
  .sw {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    flex: none;
  }
  .nm {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    min-width: 0;
    text-decoration: none;
  }
  .pr .v {
    margin-left: auto;
    font-weight: 700;
    white-space: nowrap;
  }
  .pr.mute .nm {
    color: var(--ink2);
  }
  .est {
    padding-bottom: 4px;
  }
  .of {
    font-weight: 500;
  }
  .track {
    height: 6px;
    border-radius: 3px;
    background: var(--line);
    overflow: hidden;
  }
  .track i {
    display: block;
    height: 100%;
    border-radius: 3px;
  }
  .sr {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px 0;
    border-bottom: 1px solid var(--grid);
  }
  .sn {
    flex: 1;
    min-width: 0;
  }
  .sr .v {
    font-size: 15px;
    font-weight: 700;
    white-space: nowrap;
  }
  .marks {
    display: flex;
    gap: 5px;
    margin-top: 6px;
  }
  .mk {
    width: 20px;
    height: 20px;
    border-radius: 6px;
    display: grid;
    place-items: center;
    font-size: 10.5px;
    font-weight: 700;
    color: var(--ink2);
    border: 1.5px solid var(--line);
  }
  .mk.met {
    background: var(--peach);
    border-color: var(--peach);
    color: var(--on-peach);
  }
  .mk.open {
    border-color: var(--peach-text);
    color: var(--peach-text);
  }
  .mk.missed {
    border-color: var(--gap-line);
    color: var(--rose);
  }
  .mk.future {
    opacity: 0.5;
  }
  .doc {
    width: 14px;
    height: 14px;
    flex: none;
    color: var(--ink2);
  }

  .nav {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    z-index: 10;
    height: calc(84px + env(safe-area-inset-bottom));
    border-top: 1px solid var(--line);
    background: var(--bg);
    display: flex;
    padding-top: 10px;
  }
  .nav button {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 5px;
    font: 600 12.5px var(--font-body);
    color: var(--ink2);
    background: none;
    border: 0;
    padding: 0;
    cursor: pointer;
  }
  .nav button.on {
    color: var(--peach-text);
  }
  .nav svg {
    width: 24px;
    height: 24px;
  }
</style>
