// The ⌘K bar's natural-language parser. Pure and on-device: text in, a
// description of what would be created (or which command would run) out.
// QuickAdd.svelte shows that description as a live preview and saves exactly it.
//
// What it understands (case-insensitive, words in any order):
//
//   Dates      today, tonight (19:00 unless a time is given), tomorrow / tmrw,
//              day after tomorrow, mon … sunday (the next one, today included),
//              this fri (same), next fri (the Friday of NEXT week), next week
//              (its first day), next month (its 1st), in 3 days / 2 weeks / 1 month,
//              23 Dec, 23rd of December, Dec 23, December 23rd 2027,
//              23/12, 23/12/2027 (day first), 2027-12-23.
//              A day-month without a year that has already passed means next year.
//   Ranges     23 Dec - 2 Jan, 23-26 Dec, Dec 23 to Jan 2, fri - sun  → all-day,
//              both ends included.
//   Times      1pm, 1:30 pm, 9:30, 18:00, noon, midnight, at 9 (bare hours 1–6
//              mean afternoon: "at 3" = 15:00), 9-11am, 2-4pm, 14:00-15:30,
//              from 9 to 5, 1pm to 2:30pm. An end before the start means the
//              next day (22:00-01:00).
//   Durations  for 45m, for 45 min, for 1h, for 1h30, for 1.5 hours, for an
//              hour, for half an hour, 90 min, for 3 days (all-day span).
//              Default length of a timed event: 1 hour.
//   Repeats    daily, every day, every 3 days, weekdays, every weekday,
//              every weekend, weekly, every week, every other week, fortnightly,
//              every 2 weeks, every tuesday, every mon, wed and fri,
//              every other tuesday, monthly, every month, every 2nd tuesday /
//              every last friday (of the month), yearly / annually / every year;
//              optional "until <date>" or "10 times". The first occurrence is
//              moved to the first date the rule matches.
//   Location   @ followed by text, up to the end (or the next #tag).
//   Calendar   #name picks the calendar whose name matches (exactly, else by
//              prefix); if no calendar matches, a label; otherwise it is
//              reported as unknown and ignored.
//   Commands   (the whole input) today · month / week / day / agenda [view] ·
//              go to <date> (also "goto", "jump to"; "go to march 2027").
//
// Whatever is not recognised becomes the title. Input with nothing date-like
// is still an event draft, but `dated: false`: the bar then opens the full
// editor with the title filled in instead of guessing a time.

import { addDays, daysInMonth, isoDate, parts, pad, weekday } from "./dates";
import type { ISODate } from "./types";

import type { ViewName } from "./windowState";
export type { ViewName };

export interface QuickAddContext {
  /** Today in the viewer's zone. */
  today: ISODate;
  /** Current time "HH:MM" (used for a duration without a start time). */
  now: string;
  /** 0 = Sunday, 1 = Monday. */
  weekStartsOn: number;
  calendars: { id: string; name: string }[];
  labels: { id: string; name: string }[];
}

export interface QuickDraft {
  title: string;
  /** false: nothing date-like was found; the full editor should open instead. */
  dated: boolean;
  allDay: boolean;
  /** "YYYY-MM-DD" (all-day) or "YYYY-MM-DDTHH:MM:00". */
  start: string;
  /** Exclusive for all-day events, like the stored form. */
  end: string;
  rrule: string | null;
  /** Human text for the repeat, e.g. "Every weekday". */
  repeatText: string | null;
  location: string;
  /** Matched calendar, or null for "the default calendar". */
  calendarId: string | null;
  labelIds: string[];
  /** #tags that matched nothing. */
  unknownTags: string[];
}

export type QuickAddResult =
  | { kind: "empty" }
  | { kind: "event"; draft: QuickDraft }
  | { kind: "goto"; date: ISODate }
  | { kind: "view"; view: ViewName }
  | { kind: "today" }
  | { kind: "invalid"; message: string };

// ---------------------------------------------------------------------------
// Vocabulary
// ---------------------------------------------------------------------------

const WD = "(?:mon(?:day)?|tue(?:s(?:day)?)?|wed(?:nesday)?|thu(?:r(?:s(?:day)?)?)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?)";
const MON = "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)";
const DAYNUM = "\\d{1,2}(?:st|nd|rd|th)?";
const YEAR = "\\d{4}";

/** One date expression. Longest alternatives first. */
const ONE_DATE = [
  "day\\s+after\\s+tomorrow",
  "today|tonight|tomorrow|tmrw|tmr",
  `(?:next|this)\\s+${WD}`,
  "next\\s+(?:week|month)",
  `in\\s+\\d+\\s+(?:days?|weeks?|months?)`,
  `${DAYNUM}\\s+(?:of\\s+)?${MON}(?:,?\\s+${YEAR})?`,
  `${MON}\\s+${DAYNUM}(?:,?\\s+${YEAR})?`,
  "\\d{4}-\\d{2}-\\d{2}",
  "\\d{1,2}/\\d{1,2}(?:/(?:\\d{4}|\\d{2}))?",
  WD,
].join("|");

const RANGE_SEP = "\\s*(?:-|–|—|\\bto\\b|\\buntil\\b|\\btill\\b|\\bthrough\\b|\\bthru\\b)\\s*";

const DAY_CODES = ["SU", "MO", "TU", "WE", "TH", "FR", "SA"];
const DAY_NAMES = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"];
const ORDINAL_WORDS = ["", "1st", "2nd", "3rd", "4th", "5th"];

function weekdayIndex(word: string): number {
  const w = word.slice(0, 2);
  return { su: 0, mo: 1, tu: 2, we: 3, th: 4, fr: 5, sa: 6 }[w] ?? -1;
}

function monthIndex(word: string): number {
  return ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"].indexOf(word.slice(0, 3)) + 1;
}

// ---------------------------------------------------------------------------
// A string we consume piece by piece. Consumed characters are masked with
// \u0001 so later patterns can neither see them nor match across them.
// ---------------------------------------------------------------------------

class Input {
  readonly src: string;
  private readonly low: string;
  private readonly used: boolean[];
  constructor(src: string) {
    this.src = src;
    // Lower-case per character so indexes stay aligned with `src`.
    this.low = Array.from(src, (c) => {
      const l = c.toLowerCase();
      return l.length === c.length ? l : c;
    }).join("");
    this.used = Array(this.low.length).fill(false);
  }
  private view(): string {
    let s = "";
    for (let i = 0; i < this.low.length; i++) s += this.used[i] ? "\u0001" : this.low[i];
    return s;
  }
  /** The first match of `re` that `accept` agrees to; consumes it. */
  take(re: RegExp, accept: (m: RegExpExecArray) => boolean = () => true): RegExpExecArray | null {
    const g = new RegExp(re.source, re.flags.includes("g") ? re.flags : re.flags + "g");
    const text = this.view();
    let m: RegExpExecArray | null;
    while ((m = g.exec(text))) {
      if (m[0].length === 0) {
        g.lastIndex++;
        continue;
      }
      if (accept(m)) {
        for (let i = m.index; i < m.index + m[0].length; i++) this.used[i] = true;
        return m;
      }
      g.lastIndex = m.index + 1;
    }
    return null;
  }
  /** What is left, in the original case, with consumed parts turned into spaces. */
  rest(): string {
    let s = "";
    for (let i = 0; i < this.src.length; i++) s += this.used[i] ? " " : this.src[i];
    return s;
  }
}

// ---------------------------------------------------------------------------
// Dates
// ---------------------------------------------------------------------------

function nextWeekday(from: ISODate, wd: number): ISODate {
  return addDays(from, (wd - weekday(from) + 7) % 7);
}

function startOfWeek(date: ISODate, weekStartsOn: number): ISODate {
  return addDays(date, -((weekday(date) - weekStartsOn + 7) % 7));
}

function addMonths(date: ISODate, n: number): ISODate {
  const { year, month, day } = parts(date);
  const total = year * 12 + (month - 1) + n;
  const y = Math.floor(total / 12);
  const m = (total % 12) + 1;
  return isoDate(y, m, Math.min(day, daysInMonth(y, m)));
}

function validDate(y: number, m: number, d: number): ISODate | null {
  if (m < 1 || m > 12 || d < 1 || d > daysInMonth(y, m)) return null;
  return isoDate(y, m, d);
}

/** Day + month without a year: this year, or next year if that has passed. */
function dayMonth(d: number, m: number, year: number | null, ctx: QuickAddContext, future: boolean): ISODate | null {
  if (year !== null) return validDate(year, m, d);
  const y = parts(ctx.today).year;
  const here = validDate(y, m, d);
  if (here && (!future || here >= ctx.today)) return here;
  return validDate(y + 1, m, d) ?? here;
}

/** Resolves one date expression (already matched by ONE_DATE). */
export function resolveDate(text: string, ctx: QuickAddContext, future = true): ISODate | null {
  const s = text.trim().toLowerCase().replace(/\s+/g, " ");
  let m: RegExpMatchArray | null;
  if (s === "today" || s === "tonight") return ctx.today;
  if (s === "tomorrow" || s === "tmrw" || s === "tmr") return addDays(ctx.today, 1);
  if (/^day after tomorrow$/.test(s)) return addDays(ctx.today, 2);
  if (s === "next week") return addDays(startOfWeek(ctx.today, ctx.weekStartsOn), 7);
  if (s === "next month") {
    const { year, month } = parts(addMonths(ctx.today, 1));
    return isoDate(year, month, 1);
  }
  if ((m = s.match(new RegExp(`^(next|this) (${WD})$`)))) {
    const wd = weekdayIndex(m[2]);
    if (m[1] === "this") return nextWeekday(ctx.today, wd);
    return nextWeekday(addDays(startOfWeek(ctx.today, ctx.weekStartsOn), 7), wd);
  }
  if ((m = s.match(new RegExp(`^${WD}$`)))) return nextWeekday(ctx.today, weekdayIndex(s));
  if ((m = s.match(/^in (\d+) (day|week|month)s?$/))) {
    const n = Number(m[1]);
    if (m[2] === "day") return addDays(ctx.today, n);
    if (m[2] === "week") return addDays(ctx.today, 7 * n);
    return addMonths(ctx.today, n);
  }
  if ((m = s.match(new RegExp(`^(\\d{1,2})(?:st|nd|rd|th)? (?:of )?(${MON})(?:,? (${YEAR}))?$`)))) {
    return dayMonth(Number(m[1]), monthIndex(m[2]), m[3] ? Number(m[3]) : null, ctx, future);
  }
  if ((m = s.match(new RegExp(`^(${MON}) (\\d{1,2})(?:st|nd|rd|th)?(?:,? (${YEAR}))?$`)))) {
    return dayMonth(Number(m[2]), monthIndex(m[1]), m[3] ? Number(m[3]) : null, ctx, future);
  }
  if ((m = s.match(/^(\d{4})-(\d{2})-(\d{2})$/))) return validDate(Number(m[1]), Number(m[2]), Number(m[3]));
  if ((m = s.match(/^(\d{1,2})\/(\d{1,2})(?:\/(\d{2}|\d{4}))?$/))) {
    const y = m[3] ? (m[3].length === 2 ? 2000 + Number(m[3]) : Number(m[3])) : null;
    return dayMonth(Number(m[1]), Number(m[2]), y, ctx, future);
  }
  return null;
}

// ---------------------------------------------------------------------------
// Times
// ---------------------------------------------------------------------------

interface ClockTime {
  minutes: number;
  /** Written with am/pm (or noon/midnight): no guessing needed. */
  meridiem: "am" | "pm" | "fixed" | null;
  /** Written with a colon, e.g. 9:30 or 18:00. */
  colon: boolean;
  hour: number;
  minute: number;
}

const T_EXPLICIT = "(?:\\d{1,2}(?::\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.)|\\d{1,2}:\\d{2}|noon|midday|midnight)";
const T_ANY = "(?:\\d{1,2}(?::\\d{2})?(?:\\s*(?:am|pm|a\\.m\\.|p\\.m\\.))?|noon|midday|midnight)";

function readTime(text: string): ClockTime | null {
  const s = text.trim().toLowerCase();
  if (s === "noon" || s === "midday") return { minutes: 720, meridiem: "fixed", colon: false, hour: 12, minute: 0 };
  if (s === "midnight") return { minutes: 0, meridiem: "fixed", colon: false, hour: 0, minute: 0 };
  const m = s.match(/^(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?$/);
  if (!m) return null;
  const hour = Number(m[1]);
  const minute = m[2] ? Number(m[2]) : 0;
  if (minute > 59) return null;
  const mer = m[3] ? (m[3].startsWith("a") ? "am" : "pm") : null;
  if (mer) {
    if (hour < 1 || hour > 12) return null;
    const h = (hour % 12) + (mer === "pm" ? 12 : 0);
    return { minutes: h * 60 + minute, meridiem: mer, colon: !!m[2], hour, minute };
  }
  if (hour > 23) return null;
  return { minutes: hour * 60 + minute, meridiem: null, colon: !!m[2], hour, minute };
}

/** A lone bare hour (no colon, no am/pm): 1–6 mean afternoon ("at 3" = 15:00). */
function guessBare(t: ClockTime): number {
  if (t.meridiem || t.colon) return t.minutes;
  return t.hour >= 1 && t.hour <= 6 ? t.minutes + 12 * 60 : t.minutes;
}

function withMeridiem(t: ClockTime, mer: "am" | "pm"): number | null {
  if (t.hour < 1 || t.hour > 12) return null;
  return ((t.hour % 12) + (mer === "pm" ? 12 : 0)) * 60 + t.minute;
}

/** Start and end of a time range; the end may be ≤ the start (then it means the next day). */
function resolveRange(a: ClockTime, b: ClockTime): { start: number; end: number } {
  let end = b.meridiem || b.colon ? b.minutes : guessBare(b);
  let start: number;
  if (a.meridiem || (a.colon && a.hour >= 10) || (a.colon && String(a.hour).length === 2)) {
    start = a.minutes;
  } else if (b.meridiem === "am" || b.meridiem === "pm") {
    // "2-4pm": the start borrows the end's am/pm unless that puts it after the end ("11-1pm").
    const same = withMeridiem(a, b.meridiem);
    const other = withMeridiem(a, b.meridiem === "am" ? "pm" : "am");
    start = same !== null && same <= end ? same : (other ?? a.minutes);
  } else if (a.colon) {
    start = a.minutes;
  } else {
    start = guessBare(a);
  }
  // "from 9 to 5": an end that is earlier only because of a missing pm.
  if (!b.meridiem && !b.colon && end <= start && end + 720 > start && b.hour <= 12) end += 720;
  return { start, end };
}

// ---------------------------------------------------------------------------
// Repeats
// ---------------------------------------------------------------------------

interface Repeat {
  rule: string;
  text: string;
  /** Does a date fit the rule's pattern (used to pick the first occurrence)? */
  fits: (d: ISODate) => boolean;
}

function nthWeekdayOf(date: ISODate): { nth: number; last: boolean } {
  const { year, month, day } = parts(date);
  return { nth: Math.ceil(day / 7), last: day + 7 > daysInMonth(year, month) };
}

const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? "" : "s"}`;

function joinNames(list: string[]): string {
  return list.length <= 1 ? list.join("") : `${list.slice(0, -1).join(", ")} and ${list[list.length - 1]}`;
}

const REPEAT_RE = new RegExp(
  `\\b(?:(?:every|each)\\s+(?:(other)\\s+|(\\d+)\\s+|([1-5])(?:st|nd|rd|th)\\s+|(last)\\s+)?` +
    `(weekdays?|weekends?|days?|weeks?|months?|years?|${WD}(?:\\s*(?:,|and|&|\\+)\\s*${WD})*)` +
    `(?:\\s+of\\s+(?:the|every)\\s+month)?|(daily|weekly|fortnightly|monthly|yearly|annually|weekdays))\\b`,
);

function readRepeat(m: RegExpExecArray): Repeat | null {
  const [, other, count, ordinal, last, unitRaw, single] = m;
  const any = () => true;
  const weekdays = { rule: "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", text: "Every weekday", fits: (d: ISODate) => weekday(d) >= 1 && weekday(d) <= 5 };
  if (single) {
    switch (single) {
      case "daily": return { rule: "FREQ=DAILY", text: "Every day", fits: any };
      case "weekly": return { rule: "FREQ=WEEKLY", text: "Every week", fits: any };
      case "fortnightly": return { rule: "FREQ=WEEKLY;INTERVAL=2", text: "Every 2 weeks", fits: any };
      case "monthly": return { rule: "FREQ=MONTHLY", text: "Every month", fits: any };
      case "weekdays": return weekdays;
      default: return { rule: "FREQ=YEARLY", text: "Every year", fits: any };
    }
  }
  const unit = unitRaw.replace(/\s+/g, " ");
  const interval = other ? 2 : count ? Number(count) : 1;
  if (interval < 1) return null;
  const every = (n: number, word: string) => (n === 1 ? `Every ${word}` : `Every ${plural(n, word)}`);
  const withInterval = (freq: string) => (interval > 1 ? `FREQ=${freq};INTERVAL=${interval}` : `FREQ=${freq}`);

  if (/^weekdays?$/.test(unit)) return ordinal || last || interval > 1 ? null : weekdays;
  if (/^weekends?$/.test(unit)) {
    if (ordinal || last || interval > 1) return null;
    return { rule: "FREQ=WEEKLY;BYDAY=SA,SU", text: "Every weekend", fits: (d) => weekday(d) === 0 || weekday(d) === 6 };
  }
  if (/^days?$/.test(unit)) return ordinal || last ? null : { rule: withInterval("DAILY"), text: every(interval, "day"), fits: any };
  if (/^weeks?$/.test(unit)) return ordinal || last ? null : { rule: withInterval("WEEKLY"), text: every(interval, "week"), fits: any };
  if (/^months?$/.test(unit)) return ordinal || last ? null : { rule: withInterval("MONTHLY"), text: every(interval, "month"), fits: any };
  if (/^years?$/.test(unit)) return ordinal || last ? null : { rule: withInterval("YEARLY"), text: every(interval, "year"), fits: any };

  // Weekday list.
  const days = [...new Set(unit.split(/\s*(?:,|and|&|\+)\s*/).map(weekdayIndex))].filter((d) => d >= 0);
  if (days.length === 0) return null;
  if (ordinal || last) {
    if (days.length !== 1) return null;
    const wd = days[0];
    const n = last ? -1 : Number(ordinal);
    return {
      rule: `FREQ=MONTHLY;BYDAY=${n}${DAY_CODES[wd]}`,
      text: `Every month on the ${last ? "last" : ORDINAL_WORDS[n]} ${DAY_NAMES[wd]}`,
      fits: (d) => weekday(d) === wd && (last ? nthWeekdayOf(d).last : nthWeekdayOf(d).nth === n),
    };
  }
  const names = joinNames(days.slice().sort((a, b) => ((a + 6) % 7) - ((b + 6) % 7)).map((d) => DAY_NAMES[d]));
  const prefix = interval > 1 ? `Every ${interval === 2 ? "other" : `${interval}th`} ` : "Every ";
  if (days.length === 1) {
    // Same rule text the repeat picker writes for "every week on <day>".
    return { rule: withInterval("WEEKLY"), text: `${prefix}${names}`, fits: (d) => weekday(d) === days[0] };
  }
  const byday = days.slice().sort((a, b) => ((a + 6) % 7) - ((b + 6) % 7)).map((d) => DAY_CODES[d]).join(",");
  return { rule: `${withInterval("WEEKLY")};BYDAY=${byday}`, text: `${prefix}${names}`, fits: (d) => days.includes(weekday(d)) };
}

// ---------------------------------------------------------------------------
// Durations
// ---------------------------------------------------------------------------

function readDuration(input: Input): { minutes: number } | { days: number } | null {
  let m = input.take(/\bfor\s+half\s+an\s+hour\b/);
  if (m) return { minutes: 30 };
  m = input.take(/\bfor\s+(?:an?|one)\s+hour\b/);
  if (m) return { minutes: 60 };
  m = input.take(/\bfor\s+(\d+)\s*(?:days?|d)\b/);
  if (m) return Number(m[1]) > 0 ? { days: Number(m[1]) } : null;
  m = input.take(/\b(?:for\s+)?(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|h)(?:(\d{2})\b|\s*(?:and\s+)?(\d+)\s*(?:minutes?|mins?|m)\b|\b)/);
  if (m) return { minutes: Math.round(Number(m[1]) * 60) + Number(m[2] ?? m[3] ?? 0) };
  m = input.take(/\b(?:for\s+)?(\d+)\s*(?:minutes?|mins?|m)\b/);
  if (m) return { minutes: Number(m[1]) };
  return null;
}

// ---------------------------------------------------------------------------
// Calendars and labels
// ---------------------------------------------------------------------------

function matchName<T extends { id: string; name: string }>(list: T[], tag: string): T | undefined {
  const norm = (s: string) => s.toLowerCase().replace(/[\s_-]+/g, "");
  const t = norm(tag);
  return list.find((x) => norm(x.name) === t) ?? list.find((x) => norm(x.name).startsWith(t));
}

// ---------------------------------------------------------------------------
// Commands
// ---------------------------------------------------------------------------

function readCommand(text: string, ctx: QuickAddContext): QuickAddResult | null {
  const s = text.trim().toLowerCase().replace(/\s+/g, " ");
  if (s === "today" || s === "now" || s === "go to today") return { kind: "today" };
  let m = s.match(/^(month|week|day|agenda)(?: view)?$/);
  if (m) return { kind: "view", view: m[1] as ViewName };
  m = s.match(/^(?:go ?to|jump to|show) (.+)$/);
  if (!m) return null;
  const what = m[1];
  const date = new RegExp(`^(?:${ONE_DATE})$`).test(what) ? resolveDate(what, ctx, false) : null;
  if (date) return { kind: "goto", date };
  let mm = what.match(new RegExp(`^(${MON})(?:,? (${YEAR}))?$`));
  if (mm) return { kind: "goto", date: isoDate(mm[2] ? Number(mm[2]) : parts(ctx.today).year, monthIndex(mm[1]), 1) };
  mm = what.match(/^(\d{4})-(\d{2})$/);
  if (mm && Number(mm[2]) >= 1 && Number(mm[2]) <= 12) return { kind: "goto", date: isoDate(Number(mm[1]), Number(mm[2]), 1) };
  return { kind: "invalid", message: `Can't read a date in “${m[1]}”` };
}

// ---------------------------------------------------------------------------
// The parser
// ---------------------------------------------------------------------------

const hm = (minutes: number) => `${pad(Math.floor(minutes / 60) % 24)}:${pad(minutes % 60)}`;

export function parseQuickAdd(text: string, ctx: QuickAddContext): QuickAddResult {
  if (!text.trim()) return { kind: "empty" };
  const command = readCommand(text, ctx);
  if (command) return command;

  const input = new Input(text);

  // 1. #tags → calendar / labels.
  let calendarId: string | null = null;
  const labelIds: string[] = [];
  const unknownTags: string[] = [];
  for (let m: RegExpExecArray | null; (m = input.take(/(?:^|\s)#([\p{L}\p{N}_-]+)/u)); ) {
    const tag = m[1];
    const cal: { id: string } | undefined = calendarId === null ? matchName(ctx.calendars, tag) : undefined;
    if (cal) {
      calendarId = cal.id;
      continue;
    }
    const label = matchName(ctx.labels, tag);
    if (label) {
      if (!labelIds.includes(label.id)) labelIds.push(label.id);
    } else {
      unknownTags.push(tag);
    }
  }

  // 2. Repeat (before dates: "every monday" contains a weekday), with until / N times.
  let repeat: Repeat | null = null;
  let repeatEnd: { until: ISODate } | { count: number } | null = null;
  const rm = input.take(REPEAT_RE, (m) => readRepeat(m) !== null);
  if (rm) {
    repeat = readRepeat(rm);
    const um = input.take(new RegExp(`\\buntil\\s+(${ONE_DATE})\\b`));
    const until = um ? resolveDate(um[1], ctx) : null;
    if (until) repeatEnd = { until };
    else {
      const cm = input.take(/\b(?:for\s+)?(\d+)\s*(?:times|x)\b/);
      if (cm && Number(cm[1]) > 0) repeatEnd = { count: Number(cm[1]) };
    }
  }

  // 3. Dates: a range first, then a single date.
  // (An object, not plain lets: TypeScript doesn't track assignments made inside the callbacks.)
  const found: { date: ISODate | null; lastDate: ISODate | null; tonight: boolean; startMin: number | null; endMin: number | null } =
    { date: null, lastDate: null, tonight: false, startMin: null, endMin: null };
  const fixYear = (a: ISODate, b: ISODate) => (b < a ? addMonths(b, 12) : b);
  let dm = input.take(
    new RegExp(`\\b(?:from\\s+)?(\\d{1,2})(?:st|nd|rd|th)?${RANGE_SEP}(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?(${MON})(?:,?\\s+(${YEAR}))?\\b`),
    (m) => {
      const y = m[4] ? Number(m[4]) : null;
      const b = dayMonth(Number(m[2]), monthIndex(m[3]), y, ctx, true);
      const a = b ? validDate(parts(b).year, parts(b).month, Number(m[1])) : null;
      if (!a || !b || a > b) return false;
      found.date = a;
      found.lastDate = b;
      return true;
    },
  );
  if (!dm) {
    dm = input.take(
      new RegExp(`\\b(${MON})\\s+(\\d{1,2})(?:st|nd|rd|th)?${RANGE_SEP}(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(${YEAR}))?\\b`),
      (m) => {
        const y = m[4] ? Number(m[4]) : null;
        const a = dayMonth(Number(m[2]), monthIndex(m[1]), y, ctx, true);
        const b = a ? validDate(parts(a).year, parts(a).month, Number(m[3])) : null;
        if (!a || !b || a > b) return false;
        found.date = a;
        found.lastDate = b;
        return true;
      },
    );
  }
  if (!dm) {
    dm = input.take(new RegExp(`\\b(?:from\\s+)?(${ONE_DATE})${RANGE_SEP}(${ONE_DATE})\\b`), (m) => {
      const a = resolveDate(m[1], ctx);
      const b0 = a ? resolveDate(m[2], { ...ctx, today: a }) : null;
      if (!a || !b0) return false;
      found.date = a;
      found.lastDate = fixYear(a, b0);
      return true;
    });
  }
  if (!dm) {
    dm = input.take(new RegExp(`\\b(?:on\\s+|from\\s+|starting\\s+)?(${ONE_DATE})\\b`), (m) => {
      const d = resolveDate(m[1], ctx);
      if (!d) return false;
      found.date = d;
      found.tonight = /tonight/.test(m[1]);
      return true;
    });
  }

  // 4. Duration (before times, so "for 2 hours" isn't read as a time).
  const duration = readDuration(input);

  // 5. Time: a range, else a single explicit time, else "at <bare hour>".
  input.take(
    new RegExp(`\\b(from\\s+|at\\s+|between\\s+)?(${T_ANY})\\s*(?:-|–|—|\\bto\\b|\\buntil\\b|\\btill\\b|\\band\\b)\\s*(${T_ANY})(?![\\d:])`),
    (m) => {
      const a = readTime(m[2]);
      const b = readTime(m[3]);
      if (!a || !b) return false;
      const sure = !!m[1] || a.meridiem || b.meridiem || a.colon || b.colon;
      if (!sure) return false;
      // "between" needs "and"; "and" needs "between".
      const sep = m[0].slice(m[1]?.length ?? 0).match(/\band\b/);
      if (!!sep !== /between/.test(m[1] ?? "")) return false;
      ({ start: found.startMin, end: found.endMin } = resolveRange(a, b));
      return true;
    },
  );
  if (found.startMin === null) {
    input.take(new RegExp(`\\b(?:at\\s+)?(${T_EXPLICIT})(?![\\d:])`), (m) => {
      const t = readTime(m[1]);
      if (!t) return false;
      found.startMin = t.colon || t.meridiem ? t.minutes : guessBare(t);
      return true;
    });
  }
  if (found.startMin === null) {
    input.take(/\bat\s+(\d{1,2})\b(?![:\d])/, (m) => {
      const t = readTime(m[1]);
      if (!t) return false;
      found.startMin = guessBare(t);
      return true;
    });
  }
  if (found.startMin === null && found.tonight) found.startMin = 19 * 60;

  // 6. Title and location.
  const rest = input.rest();
  const atMatch = /(?:^|\s)@/.exec(rest); // "@home", not "bob@example.com"
  const at = atMatch ? atMatch.index + atMatch[0].length - 1 : -1;
  const clean = (s: string) => {
    let t = s.replace(/\s+/g, " ").trim();
    for (;;) {
      // Stray punctuation and connectors left behind by what was taken out ("Lunch on" → "Lunch").
      const next = t
        .replace(/^[\s,;:–—-]+|[\s,;:–—-]+$/g, "")
        .replace(/\s+(?:on|at|from|for|by|in|starting)$/i, "");
      if (next === t) return next;
      t = next;
    }
  };
  const title = clean(at >= 0 ? rest.slice(0, at) : rest);
  const location = at >= 0 ? rest.slice(at + 1).replace(/\s+/g, " ").trim().replace(/[,;]+$/, "") : "";

  // 7. Put it together.
  const { date, lastDate, endMin } = found;
  let startMin = found.startMin;
  const dated = date !== null || startMin !== null || repeat !== null || duration !== null;
  let day: ISODate = date ?? ctx.today;
  if (startMin === null && duration && "minutes" in duration && !date && !repeat) {
    // "Read for 30m": starts now, rounded up to the next quarter hour.
    const [h, mi] = ctx.now.split(":").map(Number);
    const next = Math.ceil((h * 60 + mi) / 15) * 15;
    if (next >= 24 * 60) day = addDays(day, 1);
    startMin = next % (24 * 60);
  }
  if (repeat) {
    // The first occurrence is the first date on or after `day` that fits the rule.
    for (let i = 0; i < 400 && !repeat.fits(day); i++) day = addDays(day, 1);
  }

  let allDay: boolean;
  let start: string;
  let end: string;
  if (startMin === null) {
    allDay = true;
    start = day;
    const last = lastDate ?? (duration && "days" in duration ? addDays(day, duration.days - 1) : day);
    end = addDays(last < day ? day : last, 1);
  } else {
    allDay = false;
    start = `${day}T${hm(startMin)}:00`;
    const endDay = lastDate ?? day;
    let endAt: number;
    let endDate: ISODate = endDay;
    if (endMin !== null) {
      endAt = endMin;
      if (endDay === day && endMin <= startMin) endDate = addDays(day, 1);
    } else {
      const len = duration ? ("minutes" in duration ? duration.minutes : duration.days * 24 * 60) : 60;
      const total = startMin + Math.max(len, 1);
      endDate = addDays(endDay, Math.floor(total / (24 * 60)));
      endAt = total % (24 * 60);
    }
    end = `${endDate}T${hm(endAt)}:00`;
  }

  let rrule = repeat?.rule ?? null;
  let repeatText = repeat?.text ?? null;
  if (rrule && repeatEnd) {
    if ("count" in repeatEnd) {
      rrule += `;COUNT=${repeatEnd.count}`;
      repeatText += `, ${plural(repeatEnd.count, "time")}`;
    } else {
      const u = repeatEnd.until.replaceAll("-", "");
      rrule += allDay ? `;UNTIL=${u}` : `;UNTIL=${u}T235959`;
      repeatText += `, until ${repeatEnd.until}`;
    }
  }

  return {
    kind: "event",
    draft: { title, dated, allDay, start, end, rrule, repeatText, location, calendarId, labelIds, unknownTags },
  };
}
