// The repeat picker's presets, and how they map to RFC 5545 rule text.
//
// We never parse or shift rules in TypeScript: Rust owns recurrence. We just
// build the few rule strings the simple picker offers FOR ONE DATE (the date
// shown in the editor) and recognise them again by exact match. Anything else
// is shown as "Custom" and kept unchanged. When a series moves, Rust
// (src-tauri/src/series_edit.rs) shifts or re-anchors the rule.

import { daysInMonth, parts, weekday } from "./dates";
import type { ISODate } from "./types";

const DAY_CODES = ["SU", "MO", "TU", "WE", "TH", "FR", "SA"];
const ORDINALS = ["1st", "2nd", "3rd", "4th", "5th"];

export interface RepeatOption {
  key: string;
  label: string;
  rule: string | null;
}

/** The choices offered for an event starting on `start`. */
export function repeatOptions(start: ISODate, existing: string | null): RepeatOption[] {
  const { year, month, day } = parts(start);
  const wd = weekday(start);
  const dayName = new Intl.DateTimeFormat(undefined, { weekday: "long", timeZone: "UTC" }).format(
    new Date(Date.UTC(2023, 0, 1 + wd)),
  );
  const nth = Math.ceil(day / 7);
  const opts: RepeatOption[] = [
    { key: "none", label: "Does not repeat", rule: null },
    { key: "daily", label: "Every day", rule: "FREQ=DAILY" },
    { key: "weekly", label: `Every week on ${dayName}`, rule: "FREQ=WEEKLY" },
    { key: "monthly", label: `Every month on day ${day}`, rule: "FREQ=MONTHLY" },
  ];
  if (nth <= 4) {
    opts.push({ key: "nth", label: `Every month on the ${ORDINALS[nth - 1]} ${dayName}`, rule: `FREQ=MONTHLY;BYDAY=${nth}${DAY_CODES[wd]}` });
  }
  if (day + 7 > daysInMonth(year, month)) {
    opts.push({ key: "last", label: `Every month on the last ${dayName}`, rule: `FREQ=MONTHLY;BYDAY=-1${DAY_CODES[wd]}` });
  }
  opts.push({ key: "yearly", label: "Every year", rule: "FREQ=YEARLY" });
  if (existing && !opts.some((o) => o.rule === existing)) {
    opts.push({ key: "custom", label: `Custom (${existing})`, rule: existing });
  }
  return opts;
}

/** Which option matches an existing rule ("none" if it doesn't repeat). */
export function optionKeyFor(start: ISODate, rule: string | null): string {
  if (!rule) return "none";
  return repeatOptions(start, rule).find((o) => o.rule === rule)?.key ?? "custom";
}

/** The rule of the chosen option for `start` (null = does not repeat). */
export function ruleForKey(start: ISODate, key: string, existing: string | null): string | null {
  const opts = repeatOptions(start, existing);
  const chosen = opts.find((o) => o.key === key);
  if (chosen) return chosen.rule;
  // "last Friday" may not exist for this date: offer the nth weekday / day of month instead.
  return (opts.find((o) => o.key === "nth") ?? opts.find((o) => o.key === "monthly"))!.rule;
}
