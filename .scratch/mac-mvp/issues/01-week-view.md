# Week view

Status: resolved

## What

Add the Week view to the Mac app: 7 day columns (week starts per `WEEK_STARTS_ON` in `src/lib/settings.ts`), an all-day row of ruled banners at the top, and a scrolling hour grid below with timed events placed by start/end. Enable "Week" in the header view switcher.

## Context

- Occurrences already come from Rust via `get_occurrences(from, to, timezone)`; no back-end change should be needed.
- The current-time line uses the accent colour (one of only two accent uses; the other is today's date ring).
- Paper skin rules: no shadows/gradients/cards; hairlines; selection inverted.

## Acceptance criteria

- [ ] Header switcher toggles Month ↔ Week; ‹ Today › move by a week in Week view.
- [ ] Overlapping timed events sit side by side without hiding each other.
- [ ] Current-time line in accent, only on today's column.
- [ ] Click empty slot → new event at that time; click event → editor.
- [ ] Legible in grayscale and in Warm Night.

## Comments

## Answer

Built `src/lib/components/TimeGrid.svelte` (shared with Day) on top of the pure `src/lib/timeGrid.ts` (layout + drag maths, tested in `timeGrid.test.ts`) and `daySpans.ts`.

- Header "M W D A" switcher (current underlined), keys M/W/D/A, ‹ Today › and J/K/←/→ move by a week; last view and date persist (`windowState.ts`).
- 7 columns from the week-start setting (`weekStartsOn()` + `onWeekStartChange`, follows changes live), day heads (Literata numbers, accent ring on today; click opens Day view).
- All-day row: ruled banners lane-packed (`layoutBanners`); timed events of 24 h+ also go there (same rule as Month).
- Hour grid: hairline hours, dotted half-hours, scrolled to ~90 min before now (today) or 07:00. Overlaps sit side by side (cluster column packing, widening into free columns, 20-min minimum drawn height). Overnight events are clipped per day ("22:30 →" / "← 01:30").
- Current-time line in accent (line + dot) on today's column only, updated on each minute.
- Click empty slot → editor prefilled at that time (snapped down to 15 min, 1 h long); click all-day row → all-day event; click event → editor.
- Events: glyph + title + time, thin ink rule on the left, no fill; selected = inverted.
- Verified in the browser with mock data in Paper and Warm Night.
