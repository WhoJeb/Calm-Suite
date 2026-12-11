# Search

Status: resolved

## What

Make the header search icon work: search titles, locations, notes and attendee names across all events, showing results as an agenda-style list; selecting a result jumps to that date and opens the event.

## Context

- Add a Rust command (e.g. `search_events(query)`); consider SQLite FTS5 (bundled SQLite supports it) via a migration.
- Repeating events: show the next occurrence from today.

## Acceptance criteria

- [ ] `/` or ⌘F focuses search.
- [ ] Results update as you type (debounced).
- [ ] Hidden calendars are excluded (or clearly marked).

## Comments

## Answer

Built `src/lib/components/SearchPanel.svelte` on `api.searchEvents(query, 50)` (Rust command added by the sync/settings work; mock supported). `/` or ⌘F (or the header icon) opens it; results update as you type (150 ms debounce, newest request wins); ↑/↓ choose, Return (or click) jumps the view to the result's date and opens it in the editor; Esc closes. Rows: date · time · glyph · title, location below; results from hidden calendars (if returned) are marked "hidden calendar". Verified in the browser with mock data.
