// Test helper: builds an Occurrence with sensible defaults.
import type { Occurrence } from "../types";

let n = 0;
export function occ(title: string, start: string, end: string, extra: Partial<Occurrence> = {}): Occurrence {
  const all_day = start.length === 10;
  return {
    event_id: `e${++n}`,
    calendar_id: "c",
    recurrence_id: null,
    title,
    description: "",
    location: "",
    all_day,
    start,
    end,
    event_start: start,
    event_end: end,
    timezone: all_day ? null : "Europe/London",
    is_recurring: false,
    overridden: false,
    label_ids: [],
    ...extra,
  };
}
