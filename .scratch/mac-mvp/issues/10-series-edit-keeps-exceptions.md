# Keep exceptions in step when a whole series is moved

Status: resolved

## What

When "All events" moves a repeating event to a new time (or day), existing `exdates` and `event_overrides` still point at the OLD occurrence starts, so they stop matching: skipped dates reappear and edited occurrences show twice or not at all.

## Context

Found while building the first Mac slice. `saveAllOccurrences` in `src/lib/components/EventEditor.svelte` shifts the series start; `store::update_event` doesn't touch exceptions. Options: shift exdates/overrides by the same amount in Rust, or drop them after asking the user.

## Acceptance criteria

- [x] Moving a series by +1 h keeps a previously skipped date skipped.
- [x] Moved/edited single occurrences remain attached to the series.
- [x] Covered by a Rust test (and a shared vector if the rule is cross-platform).

## Comments

## Answer

Resolved in Rust: series edits now live in `src-tauri/src/series_edit.rs` (the editor only sends scope + changed fields). When an "All events" edit moves the series, exdates and override recurrence ids move by the same wall-clock amount, BYDAY/BYMONTHDAY/BYMONTH and UNTIL follow a day move, and any override or exdate the resulting rule no longer generates is tombstoned/dropped (no orphans). Explicit override times are kept. "This and following" splits the series and moves later exceptions to the new series.

Covered by the shared vectors in `Calm Calendar/shared/test-vectors/series-edits.json` ("edit all: an hour later keeps skipped dates skipped and edited occurrences attached", "… shifts BYDAY, exdates and overrides", "a rule change removes overrides and exdates …") run by `src-tauri/tests/series_edit_vectors.rs`.
