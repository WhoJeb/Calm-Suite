// Copied from Calm Calendar/mac/src/lib/sun.ts (spec §10: the Auto theme uses the
// same sun maths as Calm Calendar's Daylight theme). Keep the two in step.

// Sunrise and sunset, and the Daylight theme's sky.
//
// The sky in the time grid follows the real light where the viewer is. We don't
// ask for location access: the place comes from the Mac's time zone (a small
// table of zone → city), so when you travel and the Mac changes zone, the light
// moves with you. Unknown zones fall back to the equator at the zone's offset.
//
// Sun maths: NOAA's "general solar position" approximation, good to a minute
// or two, which is plenty for painting a background.

import type { ISODate } from "./snapshot";

export interface Place {
  name: string;
  lat: number;
  lon: number;
}

/** Representative cities for common IANA time zones. */
const ZONES: Record<string, [string, number, number]> = {
  "Australia/Sydney": ["Sydney", -33.87, 151.21],
  "Australia/Melbourne": ["Melbourne", -37.81, 144.96],
  "Australia/Brisbane": ["Brisbane", -27.47, 153.03],
  "Australia/Adelaide": ["Adelaide", -34.93, 138.6],
  "Australia/Perth": ["Perth", -31.95, 115.86],
  "Australia/Hobart": ["Hobart", -42.88, 147.33],
  "Australia/Darwin": ["Darwin", -12.46, 130.84],
  "Australia/Canberra": ["Canberra", -35.28, 149.13],
  "Pacific/Auckland": ["Auckland", -36.85, 174.76],
  "Pacific/Fiji": ["Suva", -18.14, 178.44],
  "Pacific/Honolulu": ["Honolulu", 21.31, -157.86],
  "Asia/Tokyo": ["Tokyo", 35.68, 139.69],
  "Asia/Seoul": ["Seoul", 37.57, 126.98],
  "Asia/Shanghai": ["Shanghai", 31.23, 121.47],
  "Asia/Hong_Kong": ["Hong Kong", 22.32, 114.17],
  "Asia/Taipei": ["Taipei", 25.03, 121.57],
  "Asia/Singapore": ["Singapore", 1.35, 103.82],
  "Asia/Kuala_Lumpur": ["Kuala Lumpur", 3.14, 101.69],
  "Asia/Jakarta": ["Jakarta", -6.21, 106.85],
  "Asia/Makassar": ["Denpasar", -8.65, 115.22],
  "Asia/Manila": ["Manila", 14.6, 120.98],
  "Asia/Bangkok": ["Bangkok", 13.76, 100.5],
  "Asia/Ho_Chi_Minh": ["Ho Chi Minh City", 10.82, 106.63],
  "Asia/Kolkata": ["Delhi", 28.61, 77.21],
  "Asia/Calcutta": ["Delhi", 28.61, 77.21],
  "Asia/Dubai": ["Dubai", 25.2, 55.27],
  "Asia/Jerusalem": ["Jerusalem", 31.77, 35.21],
  "Europe/Istanbul": ["Istanbul", 41.01, 28.98],
  "Europe/London": ["London", 51.51, -0.13],
  "Europe/Dublin": ["Dublin", 53.35, -6.26],
  "Europe/Lisbon": ["Lisbon", 38.72, -9.14],
  "Europe/Madrid": ["Madrid", 40.42, -3.7],
  "Europe/Paris": ["Paris", 48.86, 2.35],
  "Europe/Amsterdam": ["Amsterdam", 52.37, 4.9],
  "Europe/Brussels": ["Brussels", 50.85, 4.35],
  "Europe/Berlin": ["Berlin", 52.52, 13.4],
  "Europe/Zurich": ["Zurich", 47.38, 8.54],
  "Europe/Rome": ["Rome", 41.9, 12.5],
  "Europe/Vienna": ["Vienna", 48.21, 16.37],
  "Europe/Prague": ["Prague", 50.08, 14.44],
  "Europe/Copenhagen": ["Copenhagen", 55.68, 12.57],
  "Europe/Stockholm": ["Stockholm", 59.33, 18.07],
  "Europe/Oslo": ["Oslo", 59.91, 10.75],
  "Europe/Helsinki": ["Helsinki", 60.17, 24.94],
  "Europe/Athens": ["Athens", 37.98, 23.73],
  "Atlantic/Reykjavik": ["Reykjavík", 64.15, -21.94],
  "Africa/Johannesburg": ["Johannesburg", -26.2, 28.05],
  "Africa/Cairo": ["Cairo", 30.04, 31.24],
  "Africa/Nairobi": ["Nairobi", -1.29, 36.82],
  "America/New_York": ["New York", 40.71, -74.01],
  "America/Toronto": ["Toronto", 43.65, -79.38],
  "America/Chicago": ["Chicago", 41.88, -87.63],
  "America/Denver": ["Denver", 39.74, -104.99],
  "America/Phoenix": ["Phoenix", 33.45, -112.07],
  "America/Los_Angeles": ["Los Angeles", 34.05, -118.24],
  "America/Vancouver": ["Vancouver", 49.28, -123.12],
  "America/Anchorage": ["Anchorage", 61.22, -149.9],
  "America/Mexico_City": ["Mexico City", 19.43, -99.13],
  "America/Bogota": ["Bogotá", 4.71, -74.07],
  "America/Lima": ["Lima", -12.05, -77.04],
  "America/Santiago": ["Santiago", -33.45, -70.67],
  "America/Sao_Paulo": ["São Paulo", -23.55, -46.63],
  "America/Argentina/Buenos_Aires": ["Buenos Aires", -34.6, -58.38],
};

/** Minutes the zone is ahead of UTC at the given instant. */
export function zoneOffsetMinutes(timeZone: string, at: Date): number {
  const f = new Intl.DateTimeFormat("en-US", {
    timeZone, hourCycle: "h23", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit",
  });
  const p = Object.fromEntries(f.formatToParts(at).map((x) => [x.type, x.value]));
  const asUtc = Date.UTC(+p.year, +p.month - 1, +p.day, +p.hour, +p.minute);
  return Math.round((asUtc - Math.floor(at.getTime() / 60_000) * 60_000) / 60_000);
}

/** Where the light is computed for: a city for the time zone, else the equator at the zone's longitude. */
export function placeForZone(timeZone: string, at = new Date()): Place {
  const z = ZONES[timeZone];
  if (z) return { name: z[0], lat: z[1], lon: z[2] };
  const offset = zoneOffsetMinutes(timeZone, at);
  const city = timeZone.split("/").pop()?.replace(/_/g, " ") ?? timeZone;
  return { name: city, lat: 0, lon: offset / 4 };
}

/**
 * The sun on a local date, in minutes after local midnight (may fall outside
 * 0–1440 near the date line). `kind` is "polar-day" or "polar-night" when the
 * sun doesn't rise or set that day; then `rise`/`set` are null.
 */
export type SunDay =
  | { kind: "normal"; rise: number; set: number }
  | { kind: "polar-day" | "polar-night"; rise: null; set: null };

const rad = Math.PI / 180;

export function sunTimes(date: ISODate, place: Place, timeZone: string): SunDay {
  const [y, m, d] = date.split("-").map(Number);
  const noonUtc = new Date(Date.UTC(y, m - 1, d, 12));
  const dayOfYear = Math.round((Date.UTC(y, m - 1, d) - Date.UTC(y, 0, 1)) / 86_400_000) + 1;
  const g = ((2 * Math.PI) / 365) * (dayOfYear - 1);
  const eqTime = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g) - 0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g));
  const decl = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) - 0.006758 * Math.cos(2 * g) + 0.000907 * Math.sin(2 * g)
    - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g);
  const lat = place.lat * rad;
  const cosHa = Math.cos(90.833 * rad) / (Math.cos(lat) * Math.cos(decl)) - Math.tan(lat) * Math.tan(decl);
  if (cosHa > 1) return { kind: "polar-night", rise: null, set: null };
  if (cosHa < -1) return { kind: "polar-day", rise: null, set: null };
  const ha = Math.acos(cosHa) / rad;
  const offset = zoneOffsetMinutes(timeZone, noonUtc);
  return {
    kind: "normal",
    rise: Math.round(720 - 4 * (place.lon + ha) - eqTime + offset),
    set: Math.round(720 - 4 * (place.lon - ha) - eqTime + offset),
  };
}

/** Where each colour of the sky sits, in minutes after midnight, in order. */
export function skyStops(sun: SunDay): [string, number][] {
  if (sun.kind !== "normal") {
    const c = sun.kind === "polar-day" ? "day" : "night";
    return [[c, 0], [c, 1440]];
  }
  const { rise, set } = sun;
  return [
    ["night", rise - 45],
    ["dawn", rise],
    ["day", rise + 60],
    ["day", set - 90],
    ["golden", set - 30],
    ["dusk", set + 15],
    ["night", set + 50],
  ];
}

/**
 * A CSS background painting one day's sky top (00:00) to bottom (24:00), using
 * the theme's --sky-* colours. Themes without a sky set them to transparent.
 */
export function skyGradient(sun: SunDay): string {
  const stops = skyStops(sun).map(([c, min]) => `var(--sky-${c}) ${((min / 1440) * 100).toFixed(2)}%`);
  return `linear-gradient(180deg, ${stops.join(", ")})`;
}

/** "5:39" style clock text for minutes after midnight. */
export function clockText(minutes: number): string {
  const m = ((Math.round(minutes) % 1440) + 1440) % 1440;
  return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}`;
}
