<!-- Meridian at 760 px and up: the top strip (eyebrow + "Tonight", link chips,
     freshness, the menu), the hero (running card + next on the calendar), the
     shift timeline and four cards. One page, no scroll at 1440×900. -->
<script lang="ts">
  import RunningClock from "../../components/RunningClock.svelte";
  import { feed } from "../../feed.svelte";
  import { gapFacts } from "../../facts";
  import { clock, countWord, hm, hmCompact, inTime, localDate, money, weekdayLong, weekdayShort } from "../../format";
  import type { Snapshot } from "../../snapshot";
  import { freshness } from "../../status";
  import { live, ms } from "../../time";
  import { goalSegments, nightRows, streakRows, tonightRows } from "../lantern/facts";
  import { freshNote, swatchFor, syncParts } from "./look";
  import Menu from "./Menu.svelte";
  import Timeline from "./Timeline.svelte";

  let { snapshot: s }: { snapshot: Snapshot } = $props();

  const now = $derived(feed.now);
  const l = $derived(live(s, now));
  const tz = $derived(s.tz);

  // top strip
  const axisFrom = $derived(s.shift.active_start ?? s.shift.start);
  const sync = $derived(syncParts(s, feed.unreachable));
  const links = $derived(
    (
      [
        ["Time", s.links.time],
        ["Calendar", s.links.calendar],
        ["Notes", s.links.notes],
      ] as const
    ).filter(([, url]) => !!url),
  );

  // hero
  const timer = $derived(s.timer);
  const runFlag = $derived(timer ? s.flags.find((f) => f.running && f.entry_id === timer.entry_id) : undefined);
  const lastEntry = $derived([...s.entries].filter((e) => !e.running && e.end).sort((a, b) => ms(b.end!) - ms(a.end!))[0]);
  const timeNote = $derived(freshNote(s.sources.time, tz));
  const calFresh = $derived(freshness(s.sources.calendar, "calendar", tz));
  const calNote = $derived(freshNote(s.sources.calendar, tz));
  const next = $derived(s.calendar.next);
  const nextColour = $derived.by(() => {
    if (!next) return "";
    const c = next.commitment_id ? s.commitments.find((x) => x.id === next.commitment_id) : undefined;
    return swatchFor(c?.project?.colour ?? next.calendar.colour);
  });
  const tomorrow = $derived(s.calendar.tomorrow.filter((e) => !e.all_day).slice(0, 2));

  // cards
  const rows = $derived(tonightRows(s, l).slice(0, 5));
  const segments = $derived(goalSegments(rows, s.totals.today.goal));
  const nights = $derived(nightRows(s, l));
  const facts = $derived(gapFacts(s, { max: 4 }));
  const streaks = $derived(streakRows(s));
  const notesFresh = $derived(freshness(s.sources.notes, "notes", tz));
  const notesNote = $derived(freshNote(s.sources.notes, tz));
  const notes = $derived(s.notes.items.slice(0, Math.max(1, 5 - streaks.length)));

  /** Hide the facts that would run past the card's bottom (whole rows, never half of one). */
  function fitRows(node: HTMLElement, _deps: unknown) {
    const run = () => {
      const rows = [...node.querySelectorAll<HTMLElement>(".gp")];
      rows.forEach((r) => (r.style.display = ""));
      const limit = node.getBoundingClientRect().bottom - 12;
      let over = false;
      for (const r of rows) {
        over ||= r.getBoundingClientRect().bottom > limit;
        if (over) r.style.display = "none";
      }
      const shown = rows.filter((r) => r.style.display !== "none");
      rows.forEach((r) => r.classList.toggle("end", r === shown[shown.length - 1]));
    };
    const ro = new ResizeObserver(run);
    ro.observe(node);
    run();
    return { update: () => queueMicrotask(run), destroy: () => ro.disconnect() };
  }

  const factTone = (kind: string, red: boolean) => (kind === "flag" ? "tone-stale" : red ? "tone-down" : "");
</script>

<div class="page">
  <header class="top">
    <div>
      <div class="eyebrow">{weekdayLong(s.shift.day)}'s shift · <span class="num">{clock(axisFrom, tz)} → {clock(s.shift.end, tz)}</span></div>
      <h1>Tonight</h1>
    </div>
    <div class="links">
      {#each links as [label, url] (label)}
        <a class="chip" href={url}>{label} <span aria-hidden="true">↗</span></a>
      {/each}
      <span class="sync">
        <span class="dot tone-{sync.tone}"></span><span>{sync.lead}{#each sync.rest as r, i (i)}{" · "}<span class="tone-{r.tone}">{r.text}</span>{/each}</span>
      </span>
      <Menu />
    </div>
  </header>

  <section class="hero">
    <div class="card run">
      {#if s.sources.time.state === "unavailable"}
        <div class="big idle num">–:––</div>
        <div class="what">
          <div class="eyebrow sm tone-down">Time · no data</div>
          <div class="t">{freshness(s.sources.time, "time", tz).line}</div>
        </div>
      {:else if timer}
        <div class="big num"><RunningClock start={timer.start} /></div>
        <div class="what">
          <div class="eyebrow sm peach"><span class="dot pd"></span><span>Running since {clock(timer.start, tz)}</span>
            {#if timeNote}<span class="tone-{timeNote.tone} note">· {timeNote.text}</span>{/if}</div>
          <div class="t">{timer.description || "No description"}</div>
          <div class="chips">
            {#if timer.project}<span class="chip"><span class="sw" style="background:{swatchFor(timer.project.colour)}"></span>{timer.project.name}</span>{/if}
            <span class="chip mute">{timer.billable ? "Billable" : "Not billable"}</span>
            <span class="chip mute">Tonight {hm(l.todayTracked)} of {hm(s.totals.today.goal)}</span>
            {#if runFlag}<span class="chip tone-stale">Long timer · flagged</span>{/if}
          </div>
        </div>
      {:else}
        <div class="big idle num">{hm(l.todayTracked)}</div>
        <div class="what">
          <div class="eyebrow sm"><span class="dot off"></span><span>Nothing running</span>
            {#if timeNote}<span class="tone-{timeNote.tone} note">· {timeNote.text}</span>{/if}</div>
          <div class="t">{lastEntry ? "Tracked tonight" : "Nothing tracked this shift"}</div>
          <div class="chips">
            {#if lastEntry}
              <span class="chip">
                {#if lastEntry.project}<span class="sw" style="background:{swatchFor(lastEntry.project.colour)}"></span>{/if}<span
                  >Last: {lastEntry.description || lastEntry.project?.name || "entry"} · stopped {clock(lastEntry.end!, tz)}</span
                >
              </span>
            {/if}
            <span class="chip mute">Goal {hm(s.totals.today.goal)} · {l.goalLeft > 0 ? `${hm(l.goalLeft)} left` : "met"}</span>
          </div>
        </div>
      {/if}
    </div>

    <div class="card next">
      <div class="eyebrow sm head">Next on the calendar
        {#if calNote && calFresh.tone === "stale"}<span class="tone-{calNote.tone} note">{calNote.text}</span>{/if}</div>
      {#if calFresh.tone === "off" || calFresh.tone === "unavailable"}
        <div class="quiet gapt" class:tone-down={calFresh.tone === "unavailable"}>{calFresh.line}</div>
      {:else if next}
        <div class="when"><span class="num">{clock(next.start, tz)}</span><span class="mute">{inTime((ms(next.start) - now) / 1000)}</span></div>
      {:else}
        <div class="quiet gapt">Nothing else on the calendar this shift</div>
      {/if}
      <div class="row">
        {#if next && calFresh.tone !== "off" && calFresh.tone !== "unavailable"}
          <span class="bar" style="background:{nextColour}"></span>
          <div>
            <div class="rt">{next.title}</div>
            <div class="rs">Shift ends <span class="num">{clock(s.shift.end, tz)}</span> · {hmCompact(Math.ceil(l.shiftLeft / 60) * 60)} to go</div>
          </div>
        {:else}
          <div>
            {#if tomorrow.length}
              <div class="rt sm">
                {weekdayShort(localDate(tomorrow[0].start, tz))}
                {#each tomorrow as e, i (e.id)}{i ? " · " : ""}<span class="num">{clock(e.start, tz)}</span> {e.title}{/each}
              </div>
            {/if}
            <div class="rs">Shift ends <span class="num">{clock(s.shift.end, tz)}</span> · {hmCompact(Math.ceil(l.shiftLeft / 60) * 60)} to go</div>
          </div>
        {/if}
      </div>
    </div>
  </section>

  <section class="tlw">
    {#if s.sources.time.state === "unavailable"}
      <div class="quiet band-msg">{freshness(s.sources.time, "time", tz).line}</div>
    {:else}
      <Timeline snapshot={s} {now} />
    {/if}
  </section>

  <section class="cols">
    <div class="card box">
      <div class="h">
        <span class="eyebrow sm">Tonight</span>
        {#if timeNote}<span class="tone-{timeNote.tone} note">{timeNote.text}</span>{:else}<span class="mute cap">by project</span>{/if}
      </div>
      {#each rows as r (r.project.id)}
        <div class="pr">
          <span class="sw" style="background:{swatchFor(r.project.colour)}"></span><span class="nm">{r.project.name}</span><span
            class="v num"
            class:mute={r.dim}>{hm(r.seconds)}</span
          >
        </div>
      {:else}
        <div class="quiet">Nothing tracked this shift</div>
      {/each}
      <div class="track">
        {#each segments as seg, i (i)}<i style="width:{(seg.fraction * 100).toFixed(2)}%;background:{swatchFor(seg.colour)}"></i>{/each}
      </div>
      <div class="foot">
        <span class="mute">Goal {hm(s.totals.today.goal)} · {l.goalLeft > 0 ? `${hm(l.goalLeft)} left` : `met, +${hm(l.todayTracked - s.totals.today.goal)}`}</span>
        {#if s.totals.today.earnings_cents > 0}<b class="num">{money(s.totals.today.earnings_cents, s.currency)}</b>{/if}
      </div>
    </div>

    <div class="card box">
      <div class="h">
        <span class="eyebrow sm">{countWord(nights.rows.length)} nights</span>
        {#if timeNote}<span class="tone-{timeNote.tone} note">{timeNote.text}</span>{:else}<span class="mute cap">goal {hm(s.totals.week.goal)}</span>{/if}
      </div>
      {#each nights.rows as n (n.day)}
        <div class="nb">
          <span class="d" class:today={n.today}>{n.label}</span>
          <span class="tr"><i class:today={n.today} style="width:{Math.min(100, n.fraction * 100).toFixed(2)}%"></i><span
              class="g"
              style="left:{(nights.tick * 100).toFixed(2)}%"></span
            ></span>
          <span class="v num">{hm(n.seconds)}</span>
        </div>
      {/each}
      <div class="total">
        <span class="num">{hm(l.weekTracked)}</span><span class="mute"
          >{l.weekLeft > 0 ? `${hm(l.weekLeft)} left` : "goal met"}{s.totals.week.earnings_cents > 0
            ? ` · ${money(s.totals.week.earnings_cents, s.currency)}`
            : ""}</span
        >
      </div>
    </div>

    <div class="card box" use:fitRows={facts}>
      <div class="h">
        <span class="eyebrow sm">Gaps</span>
        {#if timeNote}<span class="tone-{timeNote.tone} note">{timeNote.text}</span>{:else}<span class="mute cap">what the night did</span>{/if}
      </div>
      {#each facts as f, i (i)}
        <div class="gp">
          <b class="num {factTone(f.kind, f.red)}">{f.key}</b>
          <span>{#each f.parts as p, j (j)}{typeof p === "string" ? p : p.b}{/each}</span>
        </div>
      {:else}
        <div class="quiet">No gaps this shift</div>
      {/each}
    </div>

    <div class="card box">
      <div class="h">
        <span class="eyebrow sm">Streaks</span>
        {#if timeNote}<span class="tone-{timeNote.tone} note">{timeNote.text}</span>{/if}
      </div>
      {#each streaks as r (r.label)}
        <div class="pr" title={r.sub ?? undefined}>
          <span class="nm">{r.label}</span><span class="v" class:tone-down={r.tone === "red"} class:mute={r.tone === "dim"}>{r.value}</span>
        </div>
      {/each}
      <div class="hair"></div>
      <div class="h n">
        <span class="eyebrow sm">Notes</span>
        {#if notesNote}<span class="tone-{notesNote.tone} note">{notesNote.text}</span>{/if}
      </div>
      {#if notesFresh.tone === "off" || (notesFresh.tone === "unavailable" && !s.notes.items.length)}
        <div class="quiet">{notesFresh.line}</div>
      {:else if notes.length}
        {#each notes as n (n.id)}
          <div class="pr note-row" class:mute={n.kind === "recent"}>
            <svg class="doc" viewBox="0 0 16 16" aria-hidden="true"
              ><path d="M4 1.5h5.5L13 5v9.5H4z" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" /></svg
            >
            {#if n.url}<a class="nm" href={n.url}>{n.title}</a>{:else}<span class="nm">{n.title}</span>{/if}
          </div>
        {/each}
      {:else}
        <div class="quiet">No pinned or recent pages</div>
      {/if}
    </div>
  </section>
</div>

<style>
  .page {
    min-height: 100vh;
    display: flex;
    flex-direction: column;
    padding-bottom: 28px;
  }
  /* one page without scrolling where there's room (spec §10); smaller windows scroll */
  @media (min-width: 1280px) and (min-height: 760px) {
    .page {
      height: 100vh;
    }
  }
  .top {
    display: flex;
    align-items: flex-end;
    gap: 18px;
    padding: 26px 36px 18px;
  }
  h1 {
    margin: 0;
    font-size: 48px;
    font-weight: 900;
    letter-spacing: -0.03em;
    line-height: 1.05;
  }
  .links {
    display: flex;
    gap: 8px;
    margin-left: auto;
    align-items: center;
  }
  .chip {
    display: inline-flex;
    align-items: center;
    gap: 7px;
    height: 30px;
    padding: 0 12px;
    border-radius: 999px;
    border: 1px solid var(--line);
    font-size: 13.5px;
    font-weight: 500;
    color: var(--ink);
    white-space: nowrap;
    text-decoration: none;
    max-width: 100%;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  a.chip:hover {
    background: var(--surface);
  }
  .chip.mute {
    color: var(--ink2);
  }
  .chip.tone-stale {
    border-color: var(--ochre);
    color: var(--ochre);
  }
  .sw {
    width: 9px;
    height: 9px;
    border-radius: 3px;
    flex: none;
  }
  .sync {
    display: flex;
    align-items: center;
    gap: 7px;
    font-size: 13px;
    color: var(--ink2);
    margin: 0 8px 0 10px;
    white-space: nowrap;
  }

  .hero {
    display: grid;
    grid-template-columns: 1.55fr 1fr;
    gap: 14px;
    padding: 0 36px;
  }
  .card {
    background: var(--surface);
    border-radius: 22px;
  }
  .run {
    padding: 22px 26px;
    display: flex;
    gap: 28px;
    align-items: center;
    min-width: 0;
  }
  .big {
    font-size: 104px;
    font-weight: 900;
    letter-spacing: -0.05em;
    line-height: 0.9;
    color: var(--peach-text);
    flex: none;
  }
  .big.idle {
    color: var(--ink);
  }
  .what {
    min-width: 0;
    flex: 1;
  }
  .peach {
    color: var(--peach-text);
  }
  .what .eyebrow {
    display: flex;
    align-items: center;
    gap: 8px;
    white-space: nowrap;
  }
  .dot.pd {
    background: var(--peach-text);
  }
  .dot.off {
    background: none;
    box-shadow: inset 0 0 0 1.5px var(--ink3);
  }
  .note {
    font-size: 12px;
    font-weight: 600;
    letter-spacing: 0;
    text-transform: none;
  }
  .t {
    font-size: 28px;
    font-weight: 800;
    letter-spacing: -0.02em;
    line-height: 1.15;
    margin-top: 8px;
    /* Wrap onto a second line in a narrow window; only cut a title that needs a third. */
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    overflow: hidden;
    overflow-wrap: anywhere;
  }
  .chips {
    display: flex;
    gap: 8px;
    margin-top: 12px;
    flex-wrap: wrap;
    max-height: 30px;
    overflow: hidden;
  }
  .next {
    padding: 22px 24px;
    min-width: 0;
  }
  .next .head {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
  }
  .when {
    display: flex;
    align-items: baseline;
    gap: 10px;
    margin-top: 10px;
  }
  .when .num {
    font-size: 44px;
    font-weight: 900;
    letter-spacing: -0.03em;
  }
  .when .mute {
    font-size: 17px;
  }
  .gapt {
    margin: 14px 0 6px;
    font-size: 15px;
  }
  .row {
    display: flex;
    gap: 12px;
    padding: 10px 0 4px;
  }
  .bar {
    width: 4px;
    border-radius: 2px;
    flex: none;
    align-self: stretch;
  }
  .rt {
    font-size: 17px;
    font-weight: 600;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .rt.sm {
    font-size: 14px;
    font-weight: 500;
    color: var(--ink2);
  }
  .rs {
    font-size: 13px;
    color: var(--ink2);
    margin-top: 1px;
  }
  .row > div {
    min-width: 0;
  }

  .tlw {
    margin: 18px 36px 0;
  }
  .band-msg {
    padding: 22px;
    border-radius: 16px;
    background: var(--band);
    border: 1px solid var(--line);
    color: var(--rose);
  }

  .cols {
    flex: 1;
    min-height: 220px;
    display: grid;
    grid-template-columns: repeat(4, 1fr);
    gap: 14px;
    padding: 22px 36px 0;
  }
  .box {
    border-radius: 18px;
    padding: 16px 18px;
    overflow: hidden;
    min-width: 0;
  }
  .h {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    gap: 10px;
    margin-bottom: 10px;
  }
  .h.n {
    margin-bottom: 4px;
  }
  .cap {
    font-size: 12.5px;
  }
  .pr {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 5px 0;
    font-size: 14px;
    min-width: 0;
  }
  .pr .sw {
    width: 10px;
    height: 10px;
  }
  .nm {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    text-decoration: none;
    min-width: 0;
  }
  a.nm:hover {
    text-decoration: underline;
  }
  .pr .v {
    margin-left: auto;
    font-weight: 700;
    white-space: nowrap;
  }
  .track {
    height: 8px;
    border-radius: 4px;
    background: var(--line);
    overflow: hidden;
    display: flex;
    margin: 12px 0 8px;
  }
  .track i {
    display: block;
    height: 100%;
  }
  .foot {
    display: flex;
    justify-content: space-between;
    font-size: 13px;
    gap: 8px;
  }
  .nb {
    display: flex;
    align-items: center;
    gap: 10px;
    font-size: 13px;
    padding: 4px 0;
  }
  .nb .d {
    width: 30px;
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
    width: 38px;
    text-align: right;
    font-weight: 600;
  }
  .total {
    display: flex;
    align-items: baseline;
    gap: 8px;
    margin-top: 12px;
  }
  .total .num {
    font-size: 30px;
    font-weight: 900;
    letter-spacing: -0.03em;
  }
  .total .mute {
    font-size: 13px;
  }
  .gp {
    display: flex;
    gap: 12px;
    padding: 7px 0;
    border-bottom: 1px solid var(--line);
    font-size: 13px;
    line-height: 1.45;
  }
  .gp:last-child,
  .gp:global(.end) {
    border-bottom: 0;
  }
  .gp b {
    width: 42px;
    flex: none;
  }
  .hair {
    height: 1px;
    background: var(--line);
    margin: 10px 0;
  }
  .doc {
    width: 13px;
    height: 13px;
    flex: none;
    color: var(--ink2);
  }
  .note-row.mute .nm {
    color: var(--ink2);
  }
</style>
