# Drag to move and resize events

Status: resolved

## What

Drag an event to another day (Month) or time (Week/Day) to move it; drag its bottom edge in Week/Day to change the end time.

## Context

- For repeating events, dropping must ask "This event / All events", the same as the editor (`update_occurrence` vs `update_event` with the series shifted by the same amount).
- Moves should snap to 15 minutes.

## Acceptance criteria

- [ ] Month: drag between days keeps the time of day.
- [ ] Week/Day: drag and resize with 15-minute snapping.
- [ ] Keyboard alternative exists (e.g. select event, then shortcut to nudge).
- [ ] Undo with ⌘Z for the last move.

## Comments

## Answer

- Week/Day (`TimeGrid.svelte`): drag the body to move (across days in Week), drag the bottom edge to resize; 15-minute snapping of the dragged edge (`dragShift` in `timeGrid.ts`; a purely sideways move keeps the time), live preview (the event is re-laid out at its new place with a dashed outline), Esc cancels, the auto-scroll near grid edges.
- Month (`MonthGrid.svelte`): drag a line or banner onto another day (dashed drop frame); time of day is kept.
- Keyboard alternative: on a focused event in Week/Day, Alt+↑/↓ (15 min), Alt+←/→ (a day), Alt+Shift+↑/↓ (end).
- On drop the page draws the change at once; a repeating event first asks This event / This and following / All events (inline bar, Esc cancels and restores). Saved with `edit_occurrence` sending only the changed start/end in the event's own zone (all-day stays date-only).
- ⌘Z undoes the last move/resize with the same scope (for "all"/"following" the recurrence id is shifted with the series; "following" is undone by moving the split-off series back).
- Verified in the browser with the mock: move across days, resize, recurring "All events" + ⌘Z, Month drag with "This event", Esc cancel, Alt+↓. Not verified against the Rust backend (no Tauri run).
