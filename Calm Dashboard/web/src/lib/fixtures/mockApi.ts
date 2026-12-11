// A fake same-origin API for `/settings?fixture=1` under `npm run dev`, so the
// settings page can be checked without a backend. It validates like spec §9
// and answers errors in the {"error": {"kind", "message"}} shape.

import type { CommitmentRow, Settings } from "../api";

const settings: Settings = {
  rollover_hour: 6,
  gap_min_minutes: 15,
  tz_override: null,
  sources_enabled: { time: true, calendar: true, notes: true, screen: false },
  links: { time: "calm-time://", calendar: "calm-calendar://", notes: "calm-notes://" },
  notes_link_scheme: "calm-notes://page/",
};

let commitments: CommitmentRow[] = [
  { id: "c-norsk", name: "Norwegian", project_id: "p-norsk", period: "day", target_minutes: 15, plan_prefix: null, sort: 0, active: true },
  { id: "c-reading", name: "Reading", project_id: "p-reading", period: "week", target_minutes: 210, plan_prefix: "Reading", sort: 1, active: true },
];

const projects = [
  { id: "p-fjord", name: "Fjord Labs", colour: "#5A6C9A", glyph: "●" },
  { id: "p-calm", name: "Calm Suite", colour: "#B8592F", glyph: "●" },
  { id: "p-norsk", name: "Norwegian", colour: "#4C8063", glyph: "●" },
  { id: "p-reading", name: "Reading", colour: "#7C5C99", glyph: "●" },
  { id: "p-admin", name: "Admin", colour: "#6C6F72", glyph: "●" },
];

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const fail = (message: string, kind = "validation", status = 422) => json({ error: { kind, message } }, status);

function validZone(tz: string): boolean {
  try {
    new Intl.DateTimeFormat("en-US", { timeZone: tz });
    return true;
  } catch {
    return false;
  }
}

function checkCommitment(c: Partial<CommitmentRow>): string | null {
  if (c.name !== undefined && !String(c.name).trim()) return "name must not be empty";
  if (c.period !== undefined && c.period !== "day" && c.period !== "week") return "period must be day or week";
  if (c.target_minutes !== undefined && !(Number.isInteger(c.target_minutes) && c.target_minutes > 0))
    return "target_minutes must be a whole number above 0";
  if (c.project_id !== undefined && !projects.some((p) => p.id === c.project_id)) return "unknown project";
  return null;
}

export const mockFetch: typeof fetch = async (input, init) => {
  await new Promise((r) => setTimeout(r, 120));
  const url = new URL(String(input), "http://x");
  const method = (init?.method ?? "GET").toUpperCase();
  const body = init?.body ? JSON.parse(String(init.body)) : undefined;
  const path = url.pathname;

  if (path === "/api/settings") {
    if (method === "GET") return json(settings);
    const p = body as Partial<Settings>;
    if (p.rollover_hour !== undefined && !(Number.isInteger(p.rollover_hour) && p.rollover_hour >= 0 && p.rollover_hour <= 12))
      return fail("rollover_hour must be between 0 and 12");
    if (p.gap_min_minutes !== undefined && !(Number.isInteger(p.gap_min_minutes) && p.gap_min_minutes >= 5 && p.gap_min_minutes <= 120))
      return fail("gap_min_minutes must be between 5 and 120");
    if (p.tz_override && !validZone(p.tz_override)) return fail(`unknown time zone: ${p.tz_override}`);
    Object.assign(settings, p);
    return json(settings);
  }
  if (path === "/api/projects") return json({ projects });
  if (path === "/api/commitments") {
    if (method === "GET") return json(commitments);
    const err = checkCommitment(body) ?? (body?.name ? null : "name must not be empty");
    if (err) return fail(err);
    const row: CommitmentRow = { id: `c-${Date.now()}`, sort: commitments.length, active: true, plan_prefix: null, ...body };
    commitments.push(row);
    return json(row, 201);
  }
  const m = path.match(/^\/api\/commitments\/(.+)$/);
  if (m) {
    const i = commitments.findIndex((c) => c.id === decodeURIComponent(m[1]));
    if (i < 0) return fail("commitment not found", "not_found", 404);
    if (method === "DELETE") {
      commitments = commitments.filter((_, j) => j !== i);
      return json({ ok: true });
    }
    const err = checkCommitment(body);
    if (err) return fail(err);
    commitments[i] = { ...commitments[i], ...body };
    return json(commitments[i]);
  }
  return fail("not found", "not_found", 404);
};
