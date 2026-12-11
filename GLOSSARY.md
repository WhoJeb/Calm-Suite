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
