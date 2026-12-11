# Day view

Status: resolved

## What

A single-day version of the Week view hour grid, with the day's all-day events on top and wider event blocks that show location and a line of notes.

## Context

Should reuse the Week view's hour grid component (ticket 01) with one column.

## Acceptance criteria

- [ ] "Day" in the header switcher works; ‹ Today › move by a day.
- [ ] Current-time line in accent on today.
- [ ] Click empty slot creates an event at that time.

## Comments

## Answer

Day view = `TimeGrid` with one column (`detailed` mode): wider blocks that also show location and the first line of notes, all-day row on top, current-time line on today, click-to-create at the clicked time, same drag/resize as Week. Key D, header "D"; J/K/←/→ move by a day. Verified in the browser with mock data.
