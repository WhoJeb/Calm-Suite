// The repeat choices of the editor and the "Custom repeat" dialog, as RFC 5545
// rule text. Rust owns recurrence (expansion, series edits, shifting rules
// when a series moves); this file only builds the small family of rules the
// editor offers and reads them back. A rule with anything else in it is not
// understood here (`parseRule` gives null) and is kept as it is.

import { daysInMonth, parts, weekday } from "./dates";
import type { ISODate } from "./types";

export type Freq = "DAILY" | "WEEKLY" | "MONTHLY" | "YEARLY";
/** Monthly by day of month (the 19th), by nth weekday (3rd Saturday) or by last weekday. */
export type MonthMode = "day" | "nth" | "last";
export type RepeatEnd = { kind: "never" } | { kind: "until"; date: ISODate } | { kind: "count"; count: number };

export interface RepeatSpec {
  freq: Freq;
  interval: number;
  /** Weekly only: day codes, Monday first ("MO", "TH"). Empty = the start's weekday. */
  byDay: string[];
  monthMode: MonthMode;
  end: RepeatEnd;
}

export const DAY_CODES = ["SU", "MO", "TU", "WE", "TH", "FR", "SA"] as const;
/** Monday-first order for display. */
export const WEEK_ORDER = ["MO", "TU", "WE", "TH", "FR", "SA", "SU"] as const;
const ORDINALS = ["1st", "2nd", "3rd", "4th", "5th"];

const dayName = (code: string, style: "long" | "short" = "short") =>
  new Intl.DateTimeFormat(undefined, { weekday: style, timeZone: "UTC" }).format(
    new Date(Date.UTC(2023, 0, 1 + DAY_CODES.indexOf(code as (typeof DAY_CODES)[number]))),
  );

/** A plain spec for an event starting on `start`. */
export function defaultSpec(start: ISODate, freq: Freq = "WEEKLY"): RepeatSpec {
  return { freq, interval: 1, byDay: [DAY_CODES[weekday(start)]], monthMode: "day", end: { kind: "never" } };
}

const nthOf = (start: ISODate) => Math.ceil(parts(start).day / 7);
const isLastWeek = (start: ISODate) => {
  const { year, month, day } = parts(start);
  return day + 7 > daysInMonth(year, month);
};

/** Rule text for a spec, for an event starting on `start`. */
export function buildRule(spec: RepeatSpec, start: ISODate): string {
  const out = [`FREQ=${spec.freq}`];
  if (spec.interval > 1) out.push(`INTERVAL=${spec.interval}`);
  const code = DAY_CODES[weekday(start)];
  if (spec.freq === "WEEKLY") {
    const days = WEEK_ORDER.filter((d) => spec.byDay.includes(d));
    // Only the start's own weekday: leave BYDAY out, as RFC 5545 does.
    if (days.length > 1 || (days.length === 1 && days[0] !== code)) out.push(`BYDAY=${days.join(",")}`);
  }
  if (spec.freq === "MONTHLY") {
    if (spec.monthMode === "nth" && nthOf(start) <= 4) out.push(`BYDAY=${nthOf(start)}${code}`);
    else if (spec.monthMode === "last" || (spec.monthMode === "nth" && nthOf(start) > 4)) out.push(`BYDAY=-1${code}`);
  }
  if (spec.end.kind === "until") out.push(`UNTIL=${spec.end.date.replaceAll("-", "")}`);
  if (spec.end.kind === "count") out.push(`COUNT=${Math.max(1, Math.floor(spec.end.count))}`);
  return out.join(";");
}

/** Read a rule back into a spec; null if it uses anything the dialog can't show. */
export function parseRule(rule: string | null, start: ISODate): RepeatSpec | null {
  if (!rule) return null;
  const map = new Map<string, string>();
  for (const part of rule.replace(/^RRULE:/i, "").split(";")) {
    if (!part) continue;
    const [k, v] = part.split("=");
    if (!k || v === undefined) return null;
    map.set(k.toUpperCase(), v.toUpperCase());
  }
  const freq = map.get("FREQ") as Freq | undefined;
  if (!freq || !["DAILY", "WEEKLY", "MONTHLY", "YEARLY"].includes(freq)) return null;
  const spec = defaultSpec(start, freq);
  for (const [k, v] of map) {
    switch (k) {
      case "FREQ":
        break;
      case "INTERVAL":
        if (!/^\d+$/.test(v) || Number(v) < 1) return null;
        spec.interval = Number(v);
        break;
      case "WKST":
        break;
      case "COUNT":
        if (!/^\d+$/.test(v) || Number(v) < 1) return null;
        spec.end = { kind: "count", count: Number(v) };
        break;
      case "UNTIL": {
        const m = /^(\d{4})(\d{2})(\d{2})(T\d{6}Z?)?$/.exec(v);
        if (!m) return null;
        spec.end = { kind: "until", date: `${m[1]}-${m[2]}-${m[3]}` };
        break;
      }
      case "BYDAY": {
        if (freq === "WEEKLY") {
          const days = v.split(",");
          if (!days.every((d) => (DAY_CODES as readonly string[]).includes(d))) return null;
          spec.byDay = days;
        } else if (freq === "MONTHLY") {
          const m = /^(-1|[1-4])(SU|MO|TU|WE|TH|FR|SA)$/.exec(v);
          if (!m || m[2] !== DAY_CODES[weekday(start)]) return null;
          if (m[1] === "-1") {
            if (!isLastWeek(start)) return null;
            spec.monthMode = "last";
          } else {
            if (Number(m[1]) !== nthOf(start)) return null;
            spec.monthMode = "nth";
          }
        } else return null;
        break;
      }
      case "BYMONTHDAY":
        if (freq !== "MONTHLY" || Number(v) !== parts(start).day) return null;
        break;
      case "BYMONTH":
        if (freq !== "YEARLY" || Number(v) !== parts(start).month) return null;
        break;
      default:
        return null;
    }
  }
  return spec;
}

const listJoin = (items: string[]) =>
  items.length <= 1 ? items.join("") : `${items.slice(0, -1).join(", ")} and ${items[items.length - 1]}`;

function endText(end: RepeatEnd): string {
  if (end.kind === "count") return end.count === 1 ? ", once" : `, ${end.count} times`;
  if (end.kind === "until") {
    const { year, month, day } = parts(end.date);
    const d = new Intl.DateTimeFormat(undefined, { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" }).format(
      new Date(Date.UTC(year, month - 1, day)),
    );
    return `, until ${d}`;
  }
  return "";
}

/** "Every 2 weeks on Mon and Thu, 10 times". */
export function describeSpec(spec: RepeatSpec, start: ISODate): string {
  const n = spec.interval;
  const unit = { DAILY: "day", WEEKLY: "week", MONTHLY: "month", YEARLY: "year" }[spec.freq];
  let s = n === 1 ? `Every ${unit}` : `Every ${n} ${unit}s`;
  const code = DAY_CODES[weekday(start)];
  if (spec.freq === "WEEKLY") {
    const days: string[] = WEEK_ORDER.filter((d) => (spec.byDay.length ? spec.byDay : [code]).includes(d));
    const weekdays = ["MO", "TU", "WE", "TH", "FR"];
    if (n === 1 && days.length === 5 && weekdays.every((d) => days.includes(d))) s = "Every weekday";
    else if (n === 1 && days.length === 7) s = "Every day";
    else s += ` on ${listJoin(days.map((d) => dayName(d)))}`;
  } else if (spec.freq === "MONTHLY") {
    if (spec.monthMode === "nth" && nthOf(start) <= 4) s += ` on the ${ORDINALS[nthOf(start) - 1]} ${dayName(code, "long")}`;
    else if (spec.monthMode === "last" || spec.monthMode === "nth") s += ` on the last ${dayName(code, "long")}`;
    else s += ` on day ${parts(start).day}`;
  } else if (spec.freq === "YEARLY") {
    const { month, day } = parts(start);
    const d = new Intl.DateTimeFormat(undefined, { day: "numeric", month: "long", timeZone: "UTC" }).format(
      new Date(Date.UTC(2023, month - 1, day)),
    );
    s += ` on ${d}`;
  }
  return s + endText(spec.end);
}

/** Words for any rule: understood ones described, others shown as "Custom". */
export function describeRule(rule: string | null, start: ISODate): string {
  if (!rule) return "Does not repeat";
  const spec = parseRule(rule, start);
  return spec ? describeSpec(spec, start) : "Custom rule";
}

export interface RepeatPreset {
  key: string;
  label: string;
  rule: string | null;
}

/** The quick choices offered in the editor's Repeat menu for an event on `start`. */
export function repeatPresets(start: ISODate): RepeatPreset[] {
  const code = DAY_CODES[weekday(start)];
  const s = (freq: Freq, extra: Partial<RepeatSpec> = {}) => ({ ...defaultSpec(start, freq), ...extra });
  const list: RepeatPreset[] = [
    { key: "none", label: "Does not repeat", rule: null },
    { key: "daily", label: "Every day", rule: buildRule(s("DAILY"), start) },
    {
      key: "weekdays",
      label: "Every weekday (Mon to Fri)",
      rule: buildRule(s("WEEKLY", { byDay: ["MO", "TU", "WE", "TH", "FR"] }), start),
    },
    { key: "weekly", label: describeSpec(s("WEEKLY", { byDay: [code] }), start), rule: buildRule(s("WEEKLY"), start) },
    {
      key: "fortnightly",
      label: describeSpec(s("WEEKLY", { interval: 2, byDay: [code] }), start),
      rule: buildRule(s("WEEKLY", { interval: 2 }), start),
    },
    { key: "monthly", label: describeSpec(s("MONTHLY"), start), rule: buildRule(s("MONTHLY"), start) },
  ];
  if (nthOf(start) <= 4) {
    list.push({ key: "nth", label: describeSpec(s("MONTHLY", { monthMode: "nth" }), start), rule: buildRule(s("MONTHLY", { monthMode: "nth" }), start) });
  }
  if (isLastWeek(start)) {
    list.push({ key: "last", label: describeSpec(s("MONTHLY", { monthMode: "last" }), start), rule: buildRule(s("MONTHLY", { monthMode: "last" }), start) });
  }
  list.push({ key: "yearly", label: describeSpec(s("YEARLY"), start), rule: buildRule(s("YEARLY"), start) });
  return list;
}

/**
 * The rule after the start date moved from `from` to `to` (in the editor, before
 * saving): presets follow the new date (weekly on the new weekday, monthly on the
 * new day). Rules this file doesn't understand are returned unchanged.
 */
export function followStart(rule: string | null, from: ISODate, to: ISODate): string | null {
  if (!rule || from === to) return rule;
  const spec = parseRule(rule, from);
  if (!spec) return rule;
  if (spec.freq === "WEEKLY") {
    const oldCode = DAY_CODES[weekday(from)];
    const newCode = DAY_CODES[weekday(to)];
    if (spec.byDay.length <= 1) spec.byDay = [newCode];
    else if (!spec.byDay.includes(newCode)) spec.byDay = spec.byDay.map((d) => (d === oldCode ? newCode : d));
  }
  if (spec.freq === "MONTHLY" && spec.monthMode === "last" && !isLastWeek(to)) spec.monthMode = "nth";
  return buildRule(spec, to);
}
