# Glossary

Domain words used across Project Calm (Calm Calendar first). Code, tests, issues and docs use these names.

## Calendar

**Calendar** — A named, coloured collection of events with a glyph (● ■ ▲ ◆ ○ □) that identifies it even in grayscale. Can be hidden from view.
_Avoid_: account, feed.

**Label** — A global tag any event in any calendar can carry.
_Avoid_: category, tag (in code).

**Event** — What the user creates: a one-off event or a series. Stored as one row in `events`.
_Avoid_: appointment, item, entry.

**Series** — An event with a repeat rule (RFC 5545 `RRULE`). Its start is the first occurrence.
_Avoid_: recurring event (in code), master.

**Occurrence** — One concrete appearance of an event in time. A one-off event has exactly one; a series has one per date its rule generates.
_Avoid_: instance (except `recurrence::Instance`), appearance.

**Recurrence id** — Names one occurrence of a series by its *nominal* original start (the wall-clock value the rule generated, even if a DST gap shifted the shown time), in the series' start format.
_Avoid_: occurrence date, original start (alone).

**Override** — A stored change to one occurrence ("this event"), keyed by its recurrence id. Holds only the changed fields; everything else is inherited from the series. An override whose recurrence id the rule no longer generates is an *orphan* and is removed (or ignored), unless *detached*.
_Avoid_: exception (for overrides), detached instance.

**Exdate** — A recurrence id the series skips (a deleted occurrence).
_Avoid_: exception (for exdates), skip date.

**Scope** — Which occurrences an edit or delete applies to: **this** (one occurrence: an override or exdate), **following** (this and later ones: the series is split here), **all** (the whole series).
_Avoid_: mode, range.

**Event time** — How a time is stored: a timed event uses local *wall-clock* time plus an IANA zone (`2027-03-22T09:00:00`, `Europe/London`); an all-day event uses dates only with an *exclusive* end. Durations are wall-clock.
_Avoid_: timestamp, local time (alone).

## Sync

**Mutation** — One change to one row (insert, update with a patch of changed fields, or delete) based on a known row version. Applied only by `mutation.rs`.
_Avoid_: operation, write, command.

**Outbox** — Table of local mutations waiting to be sent to the server, one row per changed row, holding the changed-field patch and base version.
_Avoid_: queue, journal.

**Origin** — Where a mutation came from: **local** (user, goes to the outbox), **remote** (server, no outbox), **seed** (sample data, no outbox, row marked `seeded`).
_Avoid_: source.

**Tombstone** — A row marked deleted (`deleted_at` set) instead of erased, so the deletion can sync. Deleting cascades: a calendar tombstones its events, an event its overrides.
_Avoid_: soft delete (in prose), trash (the 30-day UI view of tombstones).

## Notes

**Page** — The unit of Calm Notes: a title, an icon, a cover and a list of blocks. A database and each of its rows are pages too.
_Avoid_: document, note (for one page), doc.

**Block** — One piece of a page's content (paragraph, heading, to-do, toggle, image…), stored as its own row with a type, rich text and settings. Blocks nest under list items, to-dos and toggles. The unit of editing and of conflict resolution.
_Avoid_: node (except ProseMirror's), element, line.

**Placement** — Where a page appears in the sidebar tree: a parent page (or the root) and a position. A page can have several placements (multi-homing); "Remove from here" deletes a placement, "Delete page" deletes the page.
_Avoid_: parent (for the row), link, shortcut, alias.

**Home placement** — The one placement per page marked `is_home`, used for the page's breadcrumb when you arrive from search or a link. The server keeps exactly one.
_Avoid_: primary parent, canonical location.

**Database** — A page with `is_database` set, holding a list of properties, saved views and rows.
_Avoid_: table (for the user-facing thing), collection.

**Row** — A page that belongs to a database (`database_id` set). It has property values, and can have blocks like any page.
_Avoid_: record, entry, item.

**Property** — A named, typed column of a database (text, number, select, status, date, relation, formula…). Rows store values by property id, so renaming never touches rows.
_Avoid_: field (that's a sync field), column (in code), attribute.

**View** — A saved way to look at a database: table, board, list, calendar or timeline, with its own filter, sorts, grouping and visible properties.
_Avoid_: layout, perspective, query.

**Linked view** — A block of type `linked_view` that shows a database inside another page, with its own view settings.
_Avoid_: embed, inline database, linked database.

**Conflict copy** — A block the server adds right after a block when two devices' edits to its text overlap: the block keeps the incoming text, the copy holds the other text and points back with `conflict_of`. Never deleted automatically. See ADR 0001.
_Avoid_: duplicate, conflict block, fork.

**Template** — A page flagged `is_template` whose blocks (and properties) are deep-copied, with fresh ids, into a new page. Global, or for one database (`template_of`).
_Avoid_: blueprint, preset.

**Journal** — An ordinary database, created on first use, with one row per day (`journal_date`). That row is the day's **daily note**.
_Avoid_: diary, daily page (in code).

**Position** — A fractional key string (`a0`, `a0V`, …) that orders siblings: blocks under one parent, placements under one page, properties, views, favourites. Moving or inserting changes only that row's position. Ties sort by id.
_Avoid_: index, order, sort_order (in Notes).

## Dashboard

**Rollover hour** — The local hour a day ends for the dashboard (`R`, default 6). Work at 02:00 belongs to the day before.
_Avoid_: day start, cutoff, midnight (for the boundary).

**Shift** — A shift day D: from D at R:00 to D+1 at R:00, local time. The **current shift** is the one containing *now*. Entries and events crossing a boundary are clipped to the shift.
_Avoid_: day (alone), session, workday.

**Active window** — From the earliest start of a tracked entry or timed calendar event in the shift to `min(now, shift end)`. No entries or events means no active window, and so no gaps.
_Avoid_: working hours, awake time.

**Gap** — A maximal stretch inside the active window covered by no entry (a running entry covers up to now), at least `gap_min_minutes` long (default 15). The sum of gaps is the shift's *untracked* time.
_Avoid_: idle time, break, hole.

**Flag** — A fact the user should see that isn't a gap. Phase 1 has one kind, `long_timer`: a stopped entry longer than `long_timer_hours`, *held out* of totals, goals and streaks until acknowledged (it still covers its time).
_Avoid_: warning, alert, error.

**Commitment** — Something the user means to do regularly, e.g. "Reading, 30 min a day": an *actual* side (a Calm Time project) and, from Phase 2, a *plan* side (calendar events whose title starts with a prefix).
_Avoid_: habit, goal (that's the daily/weekly tracked-hours target), routine.

**Source** — One upstream the dashboard reads: `time`, `calendar`, `notes`, `screen`. Not Calendar sync's *origin*, nor a Calm Time entry's `source` field.
_Avoid_: panel (a panel draws a source), feed, integration.

**Freshness** — A source's state: `live`, `stale` (showing the cached answer from `as_of`), `unavailable` (failed, nothing cached) or `not_connected` (endpoint missing or switched off).
_Avoid_: status, health, sync state.

**Shift snapshot** — The one JSON object the backend computes for the current shift (`GET /api/snapshot`) and every theme draws. All derived facts live here; themes only format. See ADR 0002.
_Avoid_: dashboard data, state, view model.
