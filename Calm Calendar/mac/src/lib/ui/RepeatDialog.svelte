<!--
  Custom repeat: every N days/weeks/months/years, which weekdays (weekly), which
  day of the month (monthly), and when it ends (never, on a date, after N times).
  Builds the rule with $lib/rrule; Rust checks it when the event is saved.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import { addMonthsClamped, daysInMonth, parts, weekday } from "$lib/dates";
  import { DAY_CODES, WEEK_ORDER, buildRule, defaultSpec, describeSpec, parseRule, type Freq, type RepeatSpec } from "$lib/rrule";
  import type { ISODate } from "$lib/types";
  import Dialog from "./Dialog.svelte";

  interface Props {
    start: ISODate;
    rule: string | null;
    onDone: (rule: string) => void;
    onCancel: () => void;
  }
  let { start, rule, onDone, onCancel }: Props = $props();

  // The dialog edits a copy: it starts from the rule it was opened with.
  const s0 = untrack(() => start);
  const initial: RepeatSpec = untrack(() => parseRule(rule, s0)) ?? defaultSpec(s0);
  let freq = $state<Freq>(initial.freq);
  let interval = $state(initial.interval);
  let byDay = $state<string[]>(initial.byDay.length ? [...initial.byDay] : [DAY_CODES[weekday(s0)]]);
  let monthMode = $state(initial.monthMode);
  let endKind = $state(initial.end.kind);
  let untilDate = $state(initial.end.kind === "until" ? initial.end.date : addMonthsClamped(s0, 3));
  let count = $state(initial.end.kind === "count" ? initial.end.count : 10);

  let spec = $derived<RepeatSpec>({
    freq,
    interval: Math.max(1, Math.floor(interval) || 1),
    byDay,
    monthMode,
    end: endKind === "until" ? { kind: "until", date: untilDate } : endKind === "count" ? { kind: "count", count: Math.max(1, Math.floor(count) || 1) } : { kind: "never" },
  });
  let summary = $derived(describeSpec(spec, start));
  let invalid = $derived(endKind === "until" && untilDate < start ? "The end date is before the event starts." : "");

  const UNITS: [Freq, string, string][] = [
    ["DAILY", "day", "days"],
    ["WEEKLY", "week", "weeks"],
    ["MONTHLY", "month", "months"],
    ["YEARLY", "year", "years"],
  ];
  const dayShort = (code: string) =>
    new Intl.DateTimeFormat(undefined, { weekday: "short", timeZone: "UTC" }).format(new Date(Date.UTC(2023, 0, 1 + DAY_CODES.indexOf(code as never))));
  let wdLong = $derived(new Intl.DateTimeFormat(undefined, { weekday: "long", timeZone: "UTC" }).format(
    new Date(Date.UTC(2023, 0, 1 + weekday(start))),
  ));
  let nth = $derived(Math.ceil(parts(start).day / 7));
  const ORD = ["1st", "2nd", "3rd", "4th", "5th"];

  function toggleDay(code: string) {
    if (byDay.includes(code)) {
      if (byDay.length > 1) byDay = byDay.filter((d) => d !== code);
    } else byDay = [...byDay, code];
  }

  function done() {
    if (invalid) return;
    onDone(buildRule(spec, start));
  }
</script>

<Dialog label="Custom repeat" width={440} onClose={onCancel}>
  <form class="body" onsubmit={(e) => { e.preventDefault(); done(); }}>
    <h2>Custom repeat</h2>

    <p class="eyebrow">Repeats every</p>
    <div class="every">
      <div class="stepper">
        <button type="button" onclick={() => (interval = Math.max(1, interval - 1))} aria-label="Fewer">−</button>
        <input type="number" min="1" max="999" bind:value={interval} aria-label="Interval" />
        <button type="button" onclick={() => (interval = Math.min(999, interval + 1))} aria-label="More">+</button>
      </div>
      <select bind:value={freq} aria-label="Unit">
        {#each UNITS as [f, one, many] (f)}<option value={f}>{interval === 1 ? one : many}</option>{/each}
      </select>
    </div>

    {#if freq === "WEEKLY"}
      <p class="eyebrow">On</p>
      <div class="days" role="group" aria-label="Weekdays">
        {#each WEEK_ORDER as code (code)}
          <button type="button" class:on={byDay.includes(code)} aria-pressed={byDay.includes(code)} onclick={() => toggleDay(code)}>{dayShort(code)}</button>
        {/each}
      </div>
    {:else if freq === "MONTHLY"}
      <p class="eyebrow">On</p>
      <label class="opt"><input type="radio" bind:group={monthMode} value="day" /> Day {parts(start).day}</label>
      {#if nth <= 4}<label class="opt"><input type="radio" bind:group={monthMode} value="nth" /> The {ORD[nth - 1]} {wdLong}</label>{/if}
      {#if parts(start).day + 7 > daysInMonth(parts(start).year, parts(start).month)}<label class="opt"><input type="radio" bind:group={monthMode} value="last" /> The last {wdLong}</label>{/if}
    {/if}

    <p class="eyebrow">Ends</p>
    <label class="opt"><input type="radio" bind:group={endKind} value="never" /> Never</label>
    <label class="opt">
      <input type="radio" bind:group={endKind} value="until" /> On a date
      <input class="side" type="date" bind:value={untilDate} min={start} onfocus={() => (endKind = "until")} aria-label="Last date" />
    </label>
    <label class="opt">
      <input type="radio" bind:group={endKind} value="count" /> After
      <input class="side num" type="number" min="1" max="999" bind:value={count} onfocus={() => (endKind = "count")} aria-label="Number of times" /> times
    </label>

    <p class="summary">{summary}</p>
    {#if invalid}<p class="warn">{invalid}</p>{/if}

    <div class="buttons">
      <button type="button" class="btn quiet" onclick={onCancel}>Cancel</button>
      <button type="submit" class="btn primary" disabled={!!invalid}>Done</button>
    </div>
  </form>
</Dialog>

<style>
  .body {
    padding: 20px 22px 16px;
  }
  h2 {
    font-size: 18px;
    margin-bottom: 10px;
  }
  .eyebrow {
    margin: 14px 0 8px;
    font-size: 11px;
  }
  .every {
    display: flex;
    gap: 10px;
  }
  .stepper {
    display: flex;
    align-items: center;
    border: 1px solid var(--color-hairline);
    border-radius: 8px;
    background: var(--color-background);
  }
  .stepper button {
    width: 32px;
    height: 34px;
    font-size: 16px;
  }
  .stepper input {
    width: 48px;
    border: 0;
    background: none;
    text-align: center;
    padding: 0;
    box-shadow: none;
  }
  .every select {
    width: 140px;
  }
  .days {
    display: flex;
    gap: 6px;
  }
  .days button {
    flex: 1;
    height: 34px;
    border-radius: 8px;
    border: 1px solid var(--color-hairline);
    font-size: 12px;
    font-weight: 600;
  }
  .days button.on {
    background: var(--color-accent);
    color: var(--ink-on-accent);
    border-color: var(--color-accent);
  }
  .opt {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 38px;
    font-size: 14px;
  }
  .side {
    margin-left: auto;
    width: 160px;
  }
  .side.num {
    width: 70px;
  }
  .summary {
    margin: 14px 0 0;
    padding: 10px 12px;
    border-radius: 10px;
    background: var(--color-background);
    font-size: 13px;
    font-weight: 600;
  }
  .warn {
    color: #e5747a;
    font-size: 13px;
    margin: 8px 0 0;
  }
  .buttons {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 14px;
  }
  input[type="number"]::-webkit-inner-spin-button {
    -webkit-appearance: none;
  }
</style>
