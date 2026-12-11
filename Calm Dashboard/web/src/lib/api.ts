// The dashboard's own settings API (spec §9), same origin. Errors come back as
// {"error": {"kind", "message"}}; ApiError carries the server's message so the
// settings page can show it as is.

export interface Settings {
  rollover_hour: number;
  gap_min_minutes: number;
  tz_override: string | null;
  sources_enabled: { time: boolean; calendar: boolean; notes: boolean; screen: boolean };
  links: { time?: string | null; calendar?: string | null; notes?: string | null };
  notes_link_scheme: string | null;
}

export interface CommitmentRow {
  id: string;
  name: string;
  project_id: string;
  period: "day" | "week";
  target_minutes: number;
  plan_prefix: string | null;
  sort: number;
  active: boolean;
}

export type CommitmentInput = Omit<CommitmentRow, "id" | "sort" | "active"> & { sort?: number; active?: boolean };

export interface ProjectOption {
  id: string;
  name: string;
  colour?: string;
  glyph?: string;
}

export class ApiError extends Error {
  constructor(
    readonly kind: string,
    message: string,
    readonly status: number,
  ) {
    super(message);
  }
}

/** Turns a failed response into an ApiError with the server's own message when it sent one. */
export async function errorFrom(res: Response): Promise<ApiError> {
  try {
    const body = await res.json();
    const e = body?.error;
    if (e && typeof e.message === "string") return new ApiError(String(e.kind ?? "error"), e.message, res.status);
    // FastAPI's own validation shape, in case a route lets one through.
    if (Array.isArray(body?.detail)) {
      const msg = body.detail.map((d: { msg?: string }) => d.msg).filter(Boolean).join("; ");
      return new ApiError("validation", msg || `HTTP ${res.status}`, res.status);
    }
  } catch {
    /* not JSON */
  }
  return new ApiError("http", `HTTP ${res.status}`, res.status);
}

type Fetch = typeof fetch;

async function call<T>(f: Fetch, method: string, url: string, body?: unknown): Promise<T> {
  let res: Response;
  try {
    res = await f(url, {
      method,
      headers: body === undefined ? { Accept: "application/json" } : { Accept: "application/json", "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError("network", "Couldn't reach the dashboard", 0);
  }
  if (!res.ok) throw await errorFrom(res);
  if (res.status === 204) return undefined as T;
  return (await res.json()) as T;
}

/** Lists may come bare or wrapped ({"commitments": [...]}, {"projects": [...]}). */
function list<T>(body: unknown, key: string): T[] {
  if (Array.isArray(body)) return body as T[];
  const v = (body as Record<string, unknown> | null)?.[key];
  return Array.isArray(v) ? (v as T[]) : [];
}

export function api(f: Fetch = (...a) => fetch(...a)) {
  return {
    getSettings: () => call<Settings>(f, "GET", "/api/settings"),
    putSettings: (patch: Partial<Settings>) => call<Settings>(f, "PUT", "/api/settings", patch),
    listCommitments: async () => list<CommitmentRow>(await call<unknown>(f, "GET", "/api/commitments"), "commitments"),
    createCommitment: (c: CommitmentInput) => call<CommitmentRow>(f, "POST", "/api/commitments", c),
    updateCommitment: (id: string, c: Partial<CommitmentInput>) =>
      call<CommitmentRow>(f, "PUT", `/api/commitments/${encodeURIComponent(id)}`, c),
    deleteCommitment: (id: string) => call<unknown>(f, "DELETE", `/api/commitments/${encodeURIComponent(id)}`),
    listProjects: async () => list<ProjectOption>(await call<unknown>(f, "GET", "/api/projects"), "projects"),
  };
}
