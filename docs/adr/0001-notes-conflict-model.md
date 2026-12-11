# ADR 0001: Calm Notes conflict model

Status: accepted, 2026-12-11
Context: Calm Notes (spec `Calm Notes/spec.md` §9 "Conflict rules"; reasoning in `.scratch/calm-notes/design-read.md` §2)

## Context

Calm Notes is used offline on a Mac and a phone, and Ada writes to it through the server. Sooner or later two of them change the same page before they have seen each other's change. We need a rule for what the server keeps, and it has to:

- **never silently lose writing.** Losing a paragraph is the one failure a notes app can't be forgiven for.
- fit the suite as it is: one Python server (FastAPI, Postgres on Tower, SQLite on the Mac), clients with a local database, an outbox and a pull cursor, and field-level conflict detection already in use by Calm Calendar and Calm Time.
- keep content queryable from Postgres and readable by Ada (search, backlinks, database queries, Markdown).
- be small enough for one person to learn, test and debug.

## Options considered

| Option | Two devices edit the same page offline | Why not / why |
| --- | --- | --- |
| Whole page, last write wins | One device's entire session of edits disappears | Rejected: loses writing. |
| Full CRDT (Yjs, Automerge) for every page | Everything merges character by character | Rejected for now: content becomes a binary document the server can't query, every client needs the same CRDT library, and it is much harder to learn and debug. Correct, but heavy for a one-person suite. |
| Per-block rows, last write wins per field | Different blocks merge; the same block loses one side's text | Rejected: same-paragraph clashes are rare but still lose writing. |
| **Per-block rows, field-level detection, a three-way text merge inside a block, and a conflict copy when the merge can't decide** | Different blocks merge for free; same-block edits merge as text; true clashes keep both texts | **Chosen.** |

## Decision

The server applies these rules (spec §9, numbered as there):

1. **Field-level detection.** Pages, placements, blocks, properties, views, favourites and assets are separate rows. The server remembers, per field, the version at which it last changed and the device that changed it. A mutation conflicts only on fields another device changed after its `base_version` (a device never conflicts with itself). Row properties travel as one field each (`prop:<property id>`), so "phone sets Status, Mac sets Due" never conflicts.
2. **Every conflicting field except block text: incoming wins** (last arrival), and the losing value is kept in `notes_history`. Values like a select, a date or a view's filter are small; merging them isn't worth it.
3. **Edit beats delete** for pages, placements and blocks. An edit to a row another device deleted brings it back (status `restored`), with its tombstoned parent blocks, its page, and a placement if the page has none. An unwanted resurrection costs one more delete; a wrong deletion costs writing you can't get back. (Calendar keeps "delete wins": a deleted meeting coming back is worse than a lost edit to it.) Properties, views and favourites keep delete wins (`ignored_deleted`): they hold no writing.
4. **The server cascades deletes** for Notes (unlike Calendar, where clients send each cascade): deleting a page tombstones its blocks, placements and favourites; a block its descendants; a database page its rows, properties and views. One device's delete must not depend on the other devices knowing every child.
5. **No cycles in the page tree.** A placement move that would make a page its own ancestor keeps its old parent (other fields still apply), status `merged`, `error: "cycle"`. If phone moves A under B while the Mac moves B under A, the second one to arrive stays where it was.
6. **Three-way text merge for `blocks.text`.** The block's text at `base_version` comes from `notes_history` (kept 30 days). Rich text is split into tokens (one per character with its marks, one per mention) and diff3 runs over base, server and incoming. Changes separated by text both sides kept merge. Overlapping or touching changes, including two different insertions at the same spot, can't be ordered safely, so the incoming text wins *and* the server's previous text is saved as a **conflict copy**: a new block right after it, marked with `conflict_of`. Unknown base = treat as overlapping. The exact algorithm is pinned by `Calm Notes/shared/test-vectors/merge.json`.
7. **Exactly one home placement.** A page always has one live `is_home` placement (used for its breadcrumb). If a change leaves zero or two, the server makes the oldest live placement home and returns the fixed rows.

Merging happens **only on the server**: one implementation, one set of tests. Clients send their text and apply what comes back; the block under the caret is never replaced while the user types (its server text is applied after the user's own push returns).

New blocks never conflict (each device makes its own ids). Two blocks inserted at the same spot may get the same position key; sorting by `(position, id)` puts them in the same order on every device. Moving a block is one change to `parent_block_id` + `position`; if two devices move it, the later arrival wins and the block is in one place, never two.

## Consequences

- Text is never discarded: it is merged, or kept in a conflict copy, or in `notes_history`.
- A real clash shows up as two adjacent blocks the user tidies by hand. Rare for one person, and visible rather than silent.
- Character-level diff3 is cautious: edits that touch (no character both sides kept between them) become a conflict copy even when a human could merge them. We prefer an extra copy to a wrong merge.
- The server needs a block-text history (`notes_history`, 30 days) and a diff3 over tokens; the clients stay simple.
- Content stays as plain rows and JSON, so Postgres search, backlinks, database queries and Ada's Markdown API work directly.
- If concurrent editing of the same paragraph ever becomes common (say, sharing with another person), per-block CRDT text could replace rule 6 without changing the row model.
