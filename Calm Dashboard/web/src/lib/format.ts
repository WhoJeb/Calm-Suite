// Shared formatting for every theme (spec §10). Themes never format on their
// own: durations, money, clock times in the snapshot's zone, "in 42 min".
// Everything here is pure and deterministic (no locale guessing: en-GB-style
// day/month order and 24-hour clocks, as the mockups use).

import type { ISODate, Instant, Seconds } from "./snapshot";

const pad = (n: number) => String(n).padStart(2, "0");

/** Whole minutes in a duration (floored, so a timer reads 0:50 until a full 0:51). */
function wholeMinutes(seconds: Seconds): number {
  return Math.floor(Math.abs(seconds) / 60);
}

/** "7:10", "37:40", "0:00"; negative durations get a minus sign. */
export function hm(seconds: Seconds): string {
  const m = wholeMinutes(seconds);
  const sign = seconds < 0 && m > 0 ? "-" : "";
  return `${sign}${Math.floor(m / 60)}:${pad(m % 60)}`;
}

/** "0:50:07": the running timer with seconds. */
export function hms(seconds: Seconds): string {
  const s = Math.max(0, Math.floor(seconds));
  return `${Math.floor(s / 3600)}:${pad(Math.floor(s / 60) % 60)}:${pad(s % 60)}`;
}

/** "3h12", "1h00", or "42 min" under an hour. */
export function hmCompact(seconds: Seconds): string {
  const m = wholeMinutes(seconds);
  if (m < 60) return `${m} min`;
  return `${Math.floor(m / 60)}h${pad(m % 60)}`;
}

/** "48m", or "1h12" from an hour up: short spans inside a sentence. */
export function minutesShort(seconds: Seconds): string {
  const m = wholeMinutes(seconds);
  return m < 60 ? `${m}m` : `${Math.floor(m / 60)}h${pad(m % 60)}`;
}

/** "in 42 min", "in 1h05", "now" (at or past the start). */
export function inTime(seconds: Seconds): string {
  if (seconds <= 0) return "now";
  // Counting down, so round up: 41 min 59 s still reads "in 42 min".
  return `in ${hmCompact(Math.ceil(seconds / 60) * 60)}`;
}

/** "T−42m", "T−1h05", "T−0m" at or past the start: a countdown, rounded up like inTime. */
export function tMinus(seconds: Seconds): string {
  if (seconds <= 0) return "T−0m";
  return `T−${minutesShort(Math.ceil(seconds / 60) * 60)}`;
}

/** "A$383", "A$1,917", "$12", "€40": whole units, the currency's usual symbol. */
export function money(cents: number, currency: string): string {
  try {
    return new Intl.NumberFormat("en-US", {
      style: "currency",
      currency,
      currencyDisplay: "symbol",
      maximumFractionDigits: 0,
      minimumFractionDigits: 0,
    }).format(Math.round(cents / 100));
  } catch {
    return `${currency} ${Math.round(cents / 100).toLocaleString("en-US")}`;
  }
}

/** "A$", "$", "€": the currency's usual symbol, as money() writes it. */
export function currencySymbol(currency: string): string {
  try {
    const part = new Intl.NumberFormat("en-US", { style: "currency", currency, currencyDisplay: "symbol" })
      .formatToParts(0)
      .find((p) => p.type === "currency");
    return part?.value ?? currency;
  } catch {
    return currency;
  }
}

/** "383", "1,917": whole currency units without a symbol, for a column headed by the currency. */
export function amount(cents: number): string {
  return Math.round(cents / 100).toLocaleString("en-US");
}

/**
 * The hourly rate behind billable earnings, when it is a whole number of
 * currency units ("A$100"); null when there is nothing billable or the mix of
 * rates doesn't come out even.
 */
export function hourlyRate(earningsCents: number, billableSeconds: Seconds, currency: string): string | null {
  if (billableSeconds <= 0 || earningsCents <= 0) return null;
  const perHour = earningsCents / (billableSeconds / 3600) / 100;
  const whole = Math.round(perHour);
  if (Math.abs(perHour - whole) > 0.02) return null;
  return money(whole * 100, currency);
}

// ---- time zones -------------------------------------------------------------

interface LocalParts {
  year: number;
  month: number;
  day: number;
  hour: number;
  minute: number;
  weekday: number; // 1 = Monday … 7 = Sunday
}

const partsCache = new Map<string, Intl.DateTimeFormat>();

function formatterFor(tz: string): Intl.DateTimeFormat {
  let f = partsCache.get(tz);
  if (!f) {
    f = new Intl.DateTimeFormat("en-US", {
      timeZone: tz,
      hourCycle: "h23",
      year: "numeric",
      month: "numeric",
      day: "numeric",
      hour: "numeric",
      minute: "numeric",
      weekday: "short",
    });
    partsCache.set(tz, f);
  }
  return f;
}

const WEEKDAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
const WEEKDAYS_LONG = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
const MONTHS_LONG = [
  "January", "February", "March", "April", "May", "June",
  "July", "August", "September", "October", "November", "December",
];
const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/** Wall-clock parts of an instant in a zone. */
export function localParts(at: Instant | number, tz: string): LocalParts {
  const d = typeof at === "number" ? new Date(at) : new Date(at);
  const p = Object.fromEntries(formatterFor(tz).formatToParts(d).map((x) => [x.type, x.value]));
  return {
    year: +p.year,
    month: +p.month,
    day: +p.day,
    hour: +p.hour % 24,
    minute: +p.minute,
    weekday: WEEKDAYS.indexOf(p.weekday) + 1,
  };
}

/** "02:48": the wall clock of an instant in the snapshot's zone. */
export function clock(at: Instant | number, tz: string): string {
  const p = localParts(at, tz);
  return `${pad(p.hour)}:${pad(p.minute)}`;
}

/** "02:48:07": the wall clock with seconds (zone offsets are whole minutes). */
export function clockSeconds(at: Instant | number, tz: string): string {
  const t = typeof at === "number" ? at : Date.parse(at);
  return `${clock(t, tz)}:${pad(Math.floor(t / 1000) % 60)}`;
}

/** "23:55–01:58". */
export function clockRange(a: Instant | number, b: Instant | number, tz: string): string {
  return `${clock(a, tz)}–${clock(b, tz)}`;
}

/** The local date (YYYY-MM-DD) of an instant in a zone. */
export function localDate(at: Instant | number, tz: string): ISODate {
  const p = localParts(at, tz);
  return `${p.year}-${pad(p.month)}-${pad(p.day)}`;
}

function dateParts(date: ISODate): { y: number; m: number; d: number; weekday: number } {
  const [y, m, d] = date.split("-").map(Number);
  const wd = new Date(Date.UTC(y, m - 1, d)).getUTCDay(); // 0 = Sunday
  return { y, m, d, weekday: wd === 0 ? 7 : wd };
}

/** "Tue 9 Dec" for a date. */
export function dateLabel(date: ISODate): string {
  const p = dateParts(date);
  return `${WEEKDAYS[p.weekday - 1]} ${p.d} ${MONTHS[p.m - 1]}`;
}

/** "Sat 13 Dec" for an instant, in the zone. */
export function dayOf(at: Instant | number, tz: string): string {
  return dateLabel(localDate(at, tz));
}

/** "Friday 11 December" for a date: a report's heading. */
export function dateLong(date: ISODate): string {
  const p = dateParts(date);
  return `${WEEKDAYS_LONG[p.weekday - 1]} ${p.d} ${MONTHS_LONG[p.m - 1]}`;
}

/** "Mon 7 – Sun 13" for a span inside one month, "Mon 28 Dec – Sun 3 Jan" across two. */
export function dateSpan(a: ISODate, b: ISODate): string {
  const pa = dateParts(a);
  const pb = dateParts(b);
  if (pa.m === pb.m && pa.y === pb.y) return `${WEEKDAYS[pa.weekday - 1]} ${pa.d} – ${WEEKDAYS[pb.weekday - 1]} ${pb.d}`;
  return `${dateLabel(a)} – ${dateLabel(b)}`;
}

/** "Mon" for a date. */
export function weekdayShort(date: ISODate): string {
  return WEEKDAYS[dateParts(date).weekday - 1];
}

/** "Friday" for a date. */
export function weekdayLong(date: ISODate): string {
  return WEEKDAYS_LONG[dateParts(date).weekday - 1];
}

/** Whole days from `a` to `b` (b − a), by calendar date. */
export function daysBetween(a: ISODate, b: ISODate): number {
  const pa = dateParts(a);
  const pb = dateParts(b);
  return Math.round((Date.UTC(pb.y, pb.m - 1, pb.d) - Date.UTC(pa.y, pa.m - 1, pa.d)) / 86_400_000);
}

// ---- numbers and words ------------------------------------------------------

/** "94.2%": one decimal, for a meter's readout. */
export function percent1(ratio: number): string {
  return `${(Math.round(ratio * 1000) / 10).toFixed(1)}%`;
}

/** "89%", "158%". */
export function percent(ratio: number): string {
  return `${Math.round(ratio * 100)}%`;
}

/** "+32%", "-12%", "±0%": the change from `before` to `now`; null when there's no before. */
export function change(now: number, before: number): string | null {
  if (before <= 0) return null;
  const pct = Math.round(((now - before) / before) * 100);
  if (pct === 0) return "±0%";
  return pct > 0 ? `+${pct}%` : `${pct}%`;
}

const NUMBER_WORDS = ["No", "One", "Two", "Three", "Four", "Five", "Six", "Seven"];

/** "Five" for 5 (heading words); digits past seven. */
export function countWord(n: number): string {
  return NUMBER_WORDS[n] ?? String(n);
}

/** "1 day", "23 days". */
export function plural(n: number, one: string, many = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}

/** "Fjord" from "Fjord Labs": the short name used in tight lists. */
export function shortName(name: string): string {
  return name.trim().split(/\s+/)[0] ?? name;
}

/** First letter up: backend error strings are lower-case sentence fragments. */
export function capitalise(s: string): string {
  return s ? s[0].toUpperCase() + s.slice(1) : s;
}

/**
 * A calendar title without its commitment prefix: "Reading — Pachinko" → "Pachinko"
 * when the event belongs to the "Reading" commitment. Titles that are only the
 * prefix stay as they are.
 */
export function eventShortTitle(title: string, prefix: string | null | undefined): string {
  if (!prefix) return title;
  const re = new RegExp(`^${prefix.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}\\s*[—–:\\-·]\\s*`, "i");
  const rest = title.replace(re, "");
  return rest && rest !== title ? rest : title;
}
