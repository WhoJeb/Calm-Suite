// Small shared helpers for how things look: calendar colours, readable ink on
// them, the Meridian swatches, short date words.

import { addDays, formatTime, parts } from "$lib/dates";
import type { Calendar, ISODate } from "$lib/types";

/** The twelve Meridian swatches (design/tokens.json → meridian.palette). */
export const SWATCHES: readonly { name: string; hex: string }[] = [
  { name: "Rose", hex: "#D9607F" },
  { name: "Blue", hex: "#3D8BD8" },
  { name: "Green", hex: "#27916D" },
  { name: "Violet", hex: "#B36AD6" },
  { name: "Terracotta", hex: "#CF6A50" },
  { name: "Ochre", hex: "#B87A22" },
  { name: "Teal", hex: "#2A9199" },
  { name: "Periwinkle", hex: "#7B7FE0" },
  { name: "Olive", hex: "#7E8A2E" },
  { name: "Orange", hex: "#C77443" },
  { name: "Leaf", hex: "#5E9E48" },
  { name: "Grey", hex: "#7C8591" },
];

function rgb(hex: string): [number, number, number] | null {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex.trim());
  if (!m) return null;
  const n = parseInt(m[1], 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

/** Relative luminance (WCAG), 0..1. */
export function luminance(hex: string): number {
  const c = rgb(hex);
  if (!c) return 0.5;
  const [r, g, b] = c.map((v) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** Dark ink on light-enough colours (all Meridian swatches), white on very dark ones. */
export function inkOn(hex: string): string {
  return luminance(hex) < 0.12 ? "#FFFFFF" : "#10161F";
}

export function calendarColour(calById: Map<string, Calendar>, id: string): string {
  return calById.get(id)?.colour ?? "#7C8591";
}

/** "09:30–10:15" or "All day". */
export function timeRange(start: string, end: string, allDay: boolean): string {
  if (allDay) {
    const last = addDays(end.slice(0, 10), -1);
    return last > start.slice(0, 10) ? `All day · until ${shortDate(last)}` : "All day";
  }
  if (start.slice(0, 10) !== end.slice(0, 10)) return `${formatTime(start)} → ${shortDate(end.slice(0, 10))} ${formatTime(end)}`;
  return `${formatTime(start)}–${formatTime(end)}`;
}

/** "Sat 19 Dec". */
export function shortDate(date: ISODate, withYear = false): string {
  const { year, month, day } = parts(date);
  return new Intl.DateTimeFormat(undefined, {
    weekday: "short",
    day: "numeric",
    month: "short",
    ...(withYear ? { year: "numeric" } : {}),
    timeZone: "UTC",
  }).format(new Date(Date.UTC(year, month - 1, day)));
}

/** "Today", "Tomorrow", "Yesterday" or "Sat 19 Dec". */
export function relativeDay(date: ISODate, today: ISODate): string {
  if (date === today) return "Today";
  if (date === addDays(today, 1)) return "Tomorrow";
  if (date === addDays(today, -1)) return "Yesterday";
  return shortDate(date, parts(date).year !== parts(today).year);
}

/** ISO 8601 week number of a date. */
export function isoWeek(date: ISODate): number {
  const { year, month, day } = parts(date);
  const d = new Date(Date.UTC(year, month - 1, day));
  const wd = d.getUTCDay() || 7;
  d.setUTCDate(d.getUTCDate() + 4 - wd);
  const y0 = new Date(Date.UTC(d.getUTCFullYear(), 0, 1));
  return Math.ceil(((d.getTime() - y0.getTime()) / 86_400_000 + 1) / 7);
}

/** Minutes as words: 15 → "15 minutes", 60 → "1 hour", 1440 → "1 day". */
export function minutesWords(m: number): string {
  if (m === 0) return "0 minutes";
  if (m % 10080 === 0) return m === 10080 ? "1 week" : `${m / 10080} weeks`;
  if (m % 1440 === 0) return m === 1440 ? "1 day" : `${m / 1440} days`;
  if (m % 60 === 0) return m === 60 ? "1 hour" : `${m / 60} hours`;
  return m === 1 ? "1 minute" : `${m} minutes`;
}

/** Reminder words: 0 → "At the start", 10 → "10 minutes before". */
export function reminderWords(m: number): string {
  return m === 0 ? "At the start" : `${minutesWords(m)} before`;
}

export const REMINDER_CHOICES = [0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080];

/** Wall-clock time of `utcMs` in `zone`, "HH:MM". */
export function clockIn(zone: string, utcMs: number): string {
  try {
    return new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", hour12: false, timeZone: zone }).format(
      new Date(utcMs),
    );
  } catch {
    return "";
  }
}

/** Short city name of a zone: "Europe/London" → "London". */
export function zoneCity(zone: string): string {
  return zone.split("/").pop()!.replaceAll("_", " ");
}

/**
 * Minutes to add to a wall-clock time in `from` to get the same instant in
 * `to`, at the instant `utcMs` (DST-aware at that instant).
 */
export function zoneOffsetMinutes(from: string, to: string, utcMs: number): number {
  const off = (zone: string) => {
    try {
      const p = new Intl.DateTimeFormat("en-US", {
        timeZone: zone, hourCycle: "h23", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit",
      }).formatToParts(new Date(utcMs));
      const g = (t: string) => Number(p.find((x) => x.type === t)?.value);
      return (Date.UTC(g("year"), g("month") - 1, g("day"), g("hour"), g("minute")) - Math.floor(utcMs / 60_000) * 60_000) / 60_000;
    } catch {
      return 0;
    }
  };
  return off(to) - off(from);
}
