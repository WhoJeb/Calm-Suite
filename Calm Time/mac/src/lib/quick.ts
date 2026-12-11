// What happens when you press Enter in the quick-entry field (Timer screen
// or ⌘K): parse the line (quickEntry.ts), then either start a timer or, if
// a time was typed ("45m", "9:00-10:30"), save a finished manual entry.
//
// Where a manual entry with only a duration goes:
//   today       → it ends now
//   yesterday   → right after that day's last entry, or at 09:00 if the day is empty

import * as api from "./api";
import { app } from "./app.svelte";
import { addDays, isoFromLocal } from "./format";
import { isManual, parseQuickEntry, type QuickEntry } from "./quickEntry";

export function parseLine(text: string): QuickEntry {
  return parseQuickEntry(text, {
    projects: app.projects,
    tasks: app.tasks,
    tags: app.tags,
  });
}

/** Start or log from a quick-entry line. Returns a sentence saying what happened. */
export async function submitLine(text: string): Promise<string> {
  const q = parseLine(text);
  if (q.problems.length) throw new Error(q.problems.join(" "));
  const base = { description: q.description, project_id: q.project_id, task_id: q.task_id, tag_ids: q.tag_ids, billable: q.billable };
  if (!isManual(q)) {
    await api.startTimer(base);
    await app.afterEntryChange();
    return "Timer started.";
  }
  const day = addDays(app.today, q.day_offset ?? 0);
  let start: string;
  let stop: string;
  if (q.start && q.end) {
    start = isoFromLocal(day, q.start);
    stop = isoFromLocal(q.end <= q.start ? addDays(day, 1) : day, q.end);
  } else {
    const ms = (q.duration_minutes ?? 0) * 60_000;
    if (day === app.today) {
      stop = new Date(Math.floor(Date.now() / 60_000) * 60_000).toISOString();
      start = new Date(Date.parse(stop) - ms).toISOString();
    } else {
      const that = await api.listEntries(day, day);
      const lastStop = that.map((e) => e.stop_at).filter((s): s is string => !!s).sort().pop();
      start = lastStop ?? isoFromLocal(day, "09:00");
      stop = new Date(Date.parse(start) + ms).toISOString();
    }
  }
  await api.createEntry({ ...base, start_at: start, stop_at: stop });
  await app.afterEntryChange();
  return "Entry saved.";
}
