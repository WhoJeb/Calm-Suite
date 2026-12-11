// The quick-entry grammar: one line of text → what to track.
//
//   Fix sync bug @calm /sync #dev $          a timer for project "Calm Time",
//                                            task "Sync", tag #dev, billable
//   Standup @work 45m yesterday              a 45-minute manual entry, yesterday
//   Review 9:00-10:30                        a manual entry from 09:00 to 10:30
//
// Pieces (in any order, mixed with the description):
//   @project   fuzzy match against existing projects (never creates one)
//   /task      a task, within the chosen project if there is one
//   #tag       an existing tag
//   $          billable
//   1h30 · 1h · 45m · 1.5h · 1h30m        a duration (makes a manual entry)
//   9:00-10:30 · 9-10:30 · 14:00-15        a time range (makes a manual entry)
//   today · yesterday                      which day (only together with a time)
//
// Whatever doesn't match a piece is the description. Names that match
// nothing are reported in `problems` (and kept out of the description).
//
// Pure function, no Svelte/Tauri: tested in quickEntry.test.ts.

export interface Named {
  id: string;
  name: string;
}
export interface QuickProject extends Named {
  active?: boolean;
}
export interface QuickTask extends Named {
  project_id: string;
  done?: boolean;
}

export interface QuickContext {
  projects: QuickProject[];
  tasks: QuickTask[];
  tags: Named[];
}

export interface QuickEntry {
  description: string;
  project_id: string | null;
  task_id: string | null;
  tag_ids: string[];
  /** true when `$` was typed; null = use the project's default. */
  billable: boolean | null;
  /** A duration typed (`45m`, `1h30`), in minutes. */
  duration_minutes: number | null;
  /** A range typed (`9:00-10:30`), as "HH:MM". */
  start: string | null;
  end: string | null;
  /** 0 = today, -1 = yesterday; null = not said. */
  day_offset: 0 | -1 | null;
  /** Human sentences for names that matched nothing. */
  problems: string[];
}

/** True when the text describes a finished (manual) entry rather than a timer. */
export function isManual(q: QuickEntry): boolean {
  return q.duration_minutes !== null || q.start !== null;
}

const norm = (s: string) => s.toLowerCase().replace(/[-_]+/g, " ").trim();

/**
 * Best match for `query` among `items` by name, or null. In order of
 * preference: exact, starts with, a word starts with, contains, and finally
 * the letters in order ("clmtm" → "Calm Time"). Ties go to the shorter name.
 */
export function fuzzyFind<T extends Named>(query: string, items: T[]): T | null {
  const q = norm(query);
  if (!q) return null;
  const score = (name: string): number => {
    const n = norm(name);
    if (n === q) return 0;
    if (n.startsWith(q)) return 1;
    if (n.split(/\s+/).some((w) => w.startsWith(q))) return 2;
    if (n.includes(q)) return 3;
    if (n.replace(/\s+/g, "").startsWith(q.replace(/\s+/g, ""))) return 1;
    let i = 0;
    for (const ch of n) if (ch === q[i]) i++;
    return i === q.length ? 4 : 99;
  };
  let best: T | null = null;
  let bestScore = 99;
  for (const item of items) {
    const s = score(item.name);
    if (s < bestScore || (s === bestScore && best && item.name.length < best.name.length)) {
      best = item;
      bestScore = s;
    }
  }
  return bestScore < 99 ? best : null;
}

const DURATION = [
  /^(\d+)h(\d{1,2})m?$/i, // 1h30, 1h30m
  /^(\d+)h$/i, // 2h
  /^(\d+)m(?:in)?$/i, // 45m, 45min
  /^(\d+(?:\.\d+)?)h$/i, // 1.5h
];

function parseDuration(tok: string): number | null {
  let m = DURATION[0].exec(tok);
  if (m) return Number(m[1]) * 60 + Number(m[2]);
  m = DURATION[1].exec(tok);
  if (m) return Number(m[1]) * 60;
  m = DURATION[2].exec(tok);
  if (m) return Number(m[1]);
  m = DURATION[3].exec(tok);
  if (m) return Math.round(parseFloat(m[1]) * 60);
  return null;
}

function hhmm(h: string, m: string | undefined): string | null {
  const hn = Number(h);
  const mn = Number(m ?? 0);
  if (hn > 23 || mn > 59) return null;
  return `${String(hn).padStart(2, "0")}:${String(mn).padStart(2, "0")}`;
}

function parseRange(tok: string): [string, string] | null {
  const m = /^(\d{1,2})(?::(\d{2}))?[-–](\d{1,2})(?::(\d{2}))?$/.exec(tok);
  if (!m) return null;
  const a = hhmm(m[1], m[2]);
  const b = hhmm(m[3], m[4]);
  return a && b ? [a, b] : null;
}

export function parseQuickEntry(text: string, ctx: QuickContext): QuickEntry {
  const out: QuickEntry = {
    description: "",
    project_id: null,
    task_id: null,
    tag_ids: [],
    billable: null,
    duration_minutes: null,
    start: null,
    end: null,
    day_offset: null,
    problems: [],
  };
  const words: string[] = [];
  const dayWords: { index: number; offset: 0 | -1 }[] = [];
  let taskQuery: string | null = null;

  for (const tok of text.split(/\s+/).filter(Boolean)) {
    const lower = tok.toLowerCase();
    if (tok === "$") {
      out.billable = true;
    } else if (tok.length > 1 && tok.startsWith("@")) {
      const activeFirst = [...ctx.projects].sort((a, b) => Number(b.active !== false) - Number(a.active !== false));
      const p = fuzzyFind(tok.slice(1), activeFirst.filter((p) => p.active !== false)) ?? fuzzyFind(tok.slice(1), activeFirst);
      if (p) out.project_id = p.id;
      else out.problems.push(`No project matches “${tok.slice(1)}”.`);
    } else if (tok.length > 1 && tok.startsWith("/") && !/^\/\d/.test(tok)) {
      taskQuery = tok.slice(1);
    } else if (tok.length > 1 && tok.startsWith("#")) {
      const t = fuzzyFind(tok.slice(1), ctx.tags);
      if (t) {
        if (!out.tag_ids.includes(t.id)) out.tag_ids.push(t.id);
      } else out.problems.push(`No tag matches “#${tok.slice(1)}”.`);
    } else if (out.duration_minutes === null && out.start === null && parseDuration(tok) !== null) {
      out.duration_minutes = parseDuration(tok);
    } else if (out.start === null && out.duration_minutes === null && parseRange(tok)) {
      [out.start, out.end] = parseRange(tok)!;
    } else if (lower === "today" || lower === "yesterday") {
      dayWords.push({ index: words.length, offset: lower === "today" ? 0 : -1 });
      words.push(tok);
    } else {
      words.push(tok);
    }
  }

  // A task: within the chosen project if any, otherwise any (and it sets the project).
  if (taskQuery !== null) {
    const open = (list: QuickTask[]) => fuzzyFind(taskQuery!, list.filter((t) => !t.done)) ?? fuzzyFind(taskQuery!, list);
    const pool = out.project_id ? ctx.tasks.filter((t) => t.project_id === out.project_id) : ctx.tasks;
    const t = open(pool);
    if (t) {
      out.task_id = t.id;
      out.project_id = t.project_id;
    } else out.problems.push(`No task matches “/${taskQuery}”.`);
  }

  // "today"/"yesterday" only mean a day next to a time; otherwise they're words.
  if (isManual(out) && dayWords.length > 0) {
    const last = dayWords[dayWords.length - 1];
    out.day_offset = last.offset;
    const drop = new Set(dayWords.map((d) => d.index));
    out.description = words.filter((_, i) => !drop.has(i)).join(" ");
  } else {
    out.description = words.join(" ");
  }
  return out;
}
