// Turning numbers and times into the text people see. Pure functions, no
// Svelte, no Tauri — unit-tested in format.test.ts.
//
// Times on screen are in the Mac's own time zone (what the clock on the wall
// says). Which DAY an entry belongs to comes from Rust (`entry.day`, rule R5),
// which uses the zone the entry was tracked in.

/** `h:mm` from seconds, minutes only (rounded down): 6120 → "1:42". */
export function hmm(seconds: number): string {
  const m = Math.floor(Math.max(0, seconds) / 60);
  return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}`;
}

/** Hours for goals and estimates: 2400 min → "40h", 450 → "7.5h". */
export function hours(minutes: number): string {
  const h = minutes / 60;
  return `${Number.isInteger(h) ? h : h.toFixed(1)}h`;
}

const group = (n: number) => String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ",");

/** Money with cents: 240800 → "A$2,408.00". */
export function money(cents: number): string {
  const sign = cents < 0 ? "-" : "";
  const abs = Math.abs(Math.round(cents));
  return `${sign}A$${group(Math.floor(abs / 100))}.${String(abs % 100).padStart(2, "0")}`;
}

/** Money in whole dollars (rounded half up): 7149 → "A$71", 240850 → "A$2,409". */
export function moneyShort(cents: number): string {
  const sign = cents < 0 ? "-" : "";
  return `${sign}A$${group(Math.floor((Math.abs(cents) + 50) / 100))}`;
}

/** A cents value as dollars for an input field: 10000 → "100", 12550 → "125.50". */
export function centsToDollars(cents: number | null): string {
  if (cents === null) return "";
  return cents % 100 === 0 ? String(cents / 100) : (cents / 100).toFixed(2);
}

/** "125.5" → 12550; "" → null; nonsense → undefined (invalid). */
export function dollarsToCents(text: string): number | null | undefined {
  const t = text.trim().replace(/^A?\$/, "").replace(/,/g, "");
  if (t === "") return null;
  if (!/^\d+(\.\d{1,2})?$/.test(t)) return undefined;
  return Math.round(parseFloat(t) * 100);
}

// ---- dates (YYYY-MM-DD strings, local calendar) ----

const pad = (n: number) => String(n).padStart(2, "0");

/** A Date's local calendar day as YYYY-MM-DD. */
export function localDate(d: Date): string {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

export function today(): string {
  return localDate(new Date());
}

/** Noon on that day, so adding days never trips over a DST change. */
function noon(date: string): Date {
  const [y, m, d] = date.split("-").map(Number);
  return new Date(y, m - 1, d, 12);
}

export function addDays(date: string, n: number): string {
  const d = noon(date);
  d.setDate(d.getDate() + n);
  return localDate(d);
}

/** 1 = Monday … 7 = Sunday. */
export function isoWeekday(date: string): number {
  return ((noon(date).getDay() + 6) % 7) + 1;
}

/** First day of the week containing `date` (weekStart 1 = Monday). */
export function weekStartOf(date: string, weekStart = 1): string {
  const back = (isoWeekday(date) + 7 - (weekStart || 7)) % 7;
  return addDays(date, -back);
}

export function monthStartOf(date: string): string {
  return `${date.slice(0, 8)}01`;
}

export function monthEndOf(date: string): string {
  const d = noon(monthStartOf(date));
  d.setMonth(d.getMonth() + 1);
  d.setDate(0);
  return localDate(d);
}

/** Every day from `from` to `to`, inclusive. */
export function daysBetween(from: string, to: string): string[] {
  const out: string[] = [];
  for (let d = from; d <= to && out.length < 400; d = addDays(d, 1)) out.push(d);
  return out;
}

const WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];

/** "Friday 11 December" (adds the year when it isn't this year's). */
export function dayHeading(date: string, todayDate = today()): string {
  const [y, m, d] = date.split("-").map(Number);
  const base = `${WEEKDAYS[isoWeekday(date) - 1]} ${d} ${MONTHS[m - 1]}`;
  return y === Number(todayDate.slice(0, 4)) ? base : `${base} ${y}`;
}

/** "Mon" … "Sun" for a date. */
export function shortWeekday(date: string): string {
  return WEEKDAYS[isoWeekday(date) - 1].slice(0, 3);
}

/** "11 Dec" */
export function shortDate(date: string): string {
  const [, m, d] = date.split("-").map(Number);
  return `${d} ${MONTHS[m - 1].slice(0, 3)}`;
}

// ---- times ----

/** Local wall-clock "HH:MM" of an ISO instant. */
export function clock(iso: string): string {
  const d = new Date(iso);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** Local calendar day of an ISO instant. */
export function dayOf(iso: string): string {
  return localDate(new Date(iso));
}

/** "09:00–09:55", or "09:58 –" while running. */
export function timeRange(start: string, stop: string | null): string {
  return stop ? `${clock(start)}–${clock(stop)}` : `${clock(start)} –`;
}

/** Local date + "HH:MM" → ISO UTC instant with Z (seconds precision). */
export function isoFromLocal(date: string, hhmm: string): string {
  const [y, m, d] = date.split("-").map(Number);
  const [h, min] = hhmm.split(":").map(Number);
  return new Date(y, m - 1, d, h, min, 0).toISOString().replace(/\.\d{3}Z$/, "Z");
}

/** "9", "9:5", "09:30", "930" → "09:30"; null if it isn't a time. */
export function normaliseClock(text: string): string | null {
  const t = text.trim();
  let m = /^(\d{1,2})(?::(\d{1,2}))?$/.exec(t);
  if (!m) m = /^(\d{1,2})(\d{2})$/.exec(t);
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2] ?? 0);
  if (h > 23 || min > 59) return null;
  return `${pad(h)}:${pad(min)}`;
}
