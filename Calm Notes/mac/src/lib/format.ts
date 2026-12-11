// Small date/time and text helpers for the UI (pure; unit-tested).
//
// Dates in rows are UTC ISO strings ("…Z"); people see local time. "Today"
// is the Mac's local date (spec §7: relative filters use the device's zone).

/** "YYYY-MM-DD" for a Date in local time. */
export function isoDate(d: Date): string {
  const p = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

export function today(now = new Date()): string {
  return isoDate(now);
}

const DAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/** "Fri 11 Dec" for a local date string. */
export function dayLabel(iso: string): string {
  const d = new Date(`${iso}T12:00:00`);
  return `${DAYS[d.getDay()]} ${d.getDate()} ${MONTHS[d.getMonth()]}`;
}

/** "2026-12-14 Mon" (a date property in the inspector). */
export function dateWithDay(iso: string): string {
  const d = new Date(`${iso.slice(0, 10)}T12:00:00`);
  return Number.isNaN(d.getTime()) ? iso : `${iso} ${DAYS[d.getDay()]}`;
}

/** "HH:MM" local. */
export function clock(isoUtc: string): string {
  const d = new Date(isoUtc);
  if (Number.isNaN(d.getTime())) return "";
  return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}

/** "today 13:58", "yesterday 09:12", or "2026-12-03 09:12". */
export function stamp(isoUtc: string, now = new Date()): string {
  const d = new Date(isoUtc);
  if (Number.isNaN(d.getTime())) return "";
  const day = isoDate(d);
  if (day === isoDate(now)) return `today ${clock(isoUtc)}`;
  const y = new Date(now);
  y.setDate(y.getDate() - 1);
  if (day === isoDate(y)) return `yesterday ${clock(isoUtc)}`;
  return `${day} ${clock(isoUtc)}`;
}

/** "just now", "2m ago", "3h ago", "4d ago". */
export function ago(isoUtc: string, now = new Date()): string {
  const s = Math.max(0, (now.getTime() - new Date(isoUtc).getTime()) / 1000);
  if (Number.isNaN(s)) return "";
  if (s < 45) return "just now";
  if (s < 3600) return `${Math.round(s / 60)}m ago`;
  if (s < 86400) return `${Math.round(s / 3600)}h ago`;
  return `${Math.round(s / 86400)}d ago`;
}

/** Words in a piece of plain text. */
export function wordCount(text: string): number {
  return text.split(/\s+/).filter((w) => /\w/.test(w)).length;
}

/** The ⌘K snippet comes with «matches»; split it into plain/marked parts. */
export function snippetParts(snippet: string): { text: string; hit: boolean }[] {
  const out: { text: string; hit: boolean }[] = [];
  const re = /«([^»]*)»/g;
  let last = 0;
  for (let m = re.exec(snippet); m; m = re.exec(snippet)) {
    if (m.index > last) out.push({ text: snippet.slice(last, m.index), hit: false });
    out.push({ text: m[1], hit: true });
    last = m.index + m[0].length;
  }
  if (last < snippet.length) out.push({ text: snippet.slice(last), hit: false });
  return out;
}

/** The status line's words for a sync status. */
export function syncLabel(s: { state: string; last_synced_at: string | null; pending_count: number } | null): string {
  if (!s) return "";
  switch (s.state) {
    case "unpaired": return s.pending_count ? `local only · ${s.pending_count} waiting` : "local only";
    case "syncing": return "syncing…";
    case "offline": return s.pending_count ? `offline · ${s.pending_count} waiting` : "offline";
    case "error": return "sync problem";
    default: return s.last_synced_at ? `synced ${clock(s.last_synced_at)}` : "synced";
  }
}
