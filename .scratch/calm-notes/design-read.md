# Calm Notes — design read (before any code)

Status: proposal, 2026-12-11. Nothing here is decided until you say so. UI concepts are in `ui-concepts.md`.

## 0. Starting point: what the suite already gives us

- **calm-server** (FastAPI, Postgres 17 on Tower, `https://unraid-server.tailfc0f2a.ts.net:8787`) already has one device list, one pairing code, bearer tokens, a sync engine with *field-level* conflict detection, tombstones, a history table, SSE nudges, and an `/mcp` endpoint Ada already uses for Calm Time.
- **Mac apps** are Tauri 2 + Svelte with a Rust core (local SQLite, outbox, sync round). **Android** is Compose + Room + WorkManager.
- Shared design tokens (`design/tokens.json`) with Paper / Daylight / Instrument themes.

Recommendation: Calm Notes is a **new module in the same server** (`calm_server/notes/`, routes under `/v1/notes/…`, its tools added to the existing `/mcp`), reusing devices, pairing and the sync shape. No new server, no new container.

## 1. Data model

Plain idea: **everything is a row with a stable id**, and the things that change independently are separate rows, so they can be merged independently.

| Thing | What it stores | Why it's its own row |
| --- | --- | --- |
| **Page** | title, icon, cover, `database_id` (set if this page is a database row), property values, template flag | A page's title and its row properties change independently of its text. |
| **Placement** | page id, parent page id (or root), position | This is how **multi-homing** works: a page has one or more placements. The sidebar tree is built from placements. "Remove from here" deletes a placement; "Delete page" deletes the page. One placement is the *home* (used for breadcrumbs when you arrive via search). |
| **Block** | page id, parent block id (for nesting), position, type, rich text, type-specific settings (language, checked, image asset…) | The unit of editing and of conflict resolution. |
| **Database** | the page that *is* the database, plus its property list | — |
| **Property** | name, type, settings (select options with their own ids, formula text, relation target, rollup spec) | Renaming a property or a select option never touches the rows (rows store option *ids*). |
| **View** | database id, name, type (table/board/calendar/timeline/list), filters, sorts, grouping, visible properties, widths | Saved configuration. A **linked view** is a block that points at a database and carries its own view settings. |
| **Asset** | content hash, mime type, size | Images/files uploaded once to Tower, referenced by blocks and covers. Content-addressed, so re-uploading after a flaky connection is harmless. |

Details worth knowing:

- **Rich text is structured, not Markdown or HTML.** A block's text is a list of runs: `{text, marks}` where marks are bold, italic, strike, code, link, colour, highlight — plus **page mentions** as their own run type. Structured text makes backlinks, search and merging reliable; Markdown is an *export/import format* (and what Ada reads and writes), not the storage format.
- **Row property values sync one property at a time.** On the wire each property is its own field (`prop:<property id>`), so the server's existing per-field conflict detection means "phone sets Status, Mac sets Due date" never conflicts.
- **Relations are stored on one side only**; the reverse side ("Tasks ← Project") is computed. Storing both sides invites the two copies to drift apart under offline edits.
- **Formulas and rollups are computed, never stored.** They're recalculated wherever they're shown. That means the formula engine exists in the client(s) and the server (for Ada and server-side queries) — we pin it down with **shared test vectors**, exactly like Calendar's recurrence vectors. Keep the formula language small at first: arithmetic, comparison, `if`, text join, date add/diff, `now()`, property references.
- **Positions use "fractional keys"**: a short string that sorts between its neighbours (between `a` and `b` you get `aV`). Inserting or moving a block changes only that block's key, never its siblings'.
- **Daily notes** are rows in an ordinary "Journal" database with a date property — not a special case.
- **Templates** are pages flagged as templates (global, or per database like Notion's "New task" template). "New from template" deep-copies the blocks with fresh ids.

## 2. Sync and the conflict model (the big one)

### The options

| Granularity | Two devices edit the same page offline… | Verdict |
| --- | --- | --- |
| Whole document / per page, last-write-wins | One device's whole session of edits vanishes | Unacceptable — you said so too |
| Full CRDT (Yjs/Automerge) | Everything merges, character by character | Correct but heavy: binary document format on server, hard to query from Postgres/Ada, harder to learn and debug, and every client needs the same CRDT library |
| **Per block, with a text merge inside a block** | Edits to different blocks merge for free; the rare same-block clash is merged as text, and if that fails, both versions are kept | **Recommended** |

### The recommended model, in plain words

1. **Blocks are independent rows.** Each has a version, and the server remembers which version last changed each *field* (text, type, parent, position, settings) — the engine you already have.
2. **Different blocks edited on two devices → no conflict at all.** That's ~99% of real offline overlap for one person.
3. **New blocks never conflict** — each device makes its own ids. **Two devices adding a block at the same spot** both end up with the same-ish position key; ties are broken by block id, so both blocks survive, side by side, in the same order on every device. (You might then tidy the order by hand; nothing is lost.)
4. **Moves are one field change** (parent + position together). If both devices move the same block, the later arrival wins — you'll see it in one of the two places you put it, never duplicated or lost.
5. **The same block's text edited on both devices** → the server does a **three-way merge** (like git): it knows the common ancestor version (from its history table), the phone's version and the Mac's version. If the edits touch different parts of the paragraph, both apply. If they overlap, the incoming text wins *and* the other text is inserted right below as a **conflict copy** block, quietly marked, so you can pick one. **Text is never silently discarded.**
6. **Delete vs edit.** Calendar uses "delete wins". For notes I recommend the reverse for blocks: **an edit to a block another device deleted brings it back** (and its parent chain if needed). Reason: an unwanted resurrection costs you one more delete; a wrong deletion costs you writing you can't get back.
7. **Page tree cycles.** If the phone moves A under B while the Mac moves B under A, the server refuses the move that would make a loop and puts that page back at its previous parent. The tree can never become a loop.
8. **Database rows**: per-property last-write-wins (values are small; three-way merge isn't worth it). View settings: last-write-wins per view.

### How it behaves while you type

- Typing doesn't create one mutation per keystroke. The outbox keeps **one pending entry per block** (the latest text plus the version it was based on), and pushes after a short pause (~1–2 s) or when you leave the block.
- When a change arrives from another device for a block you're **currently typing in**, the client doesn't yank text under your cursor: your local version stays on screen, gets pushed, and the server's merged result comes back. The merge logic lives **only on the server** (one implementation, one set of tests); clients just apply what the server returns.
- On Android, unsent edits are in the local database the moment you type them (not just in memory), so killing the app on a train loses nothing; WorkManager pushes when signal returns.

### Safety nets

- Every losing value already goes to the server's **history** table; with notes we also keep periodic page snapshots. No browsing UI at first, but restoring is possible.
- A **Trash** (30 days, like Calendar's) for pages and blocks.

## 3. Framework choices

### Server
FastAPI module in calm-server, Postgres. Postgres full-text search (`tsvector`) for search across pages and row values. **Add Alembic migrations before the Notes tables land** — the server README notes there are none yet, and Notes will change schema more than any other app.

### Mac
**Tauri 2 + Svelte, Rust core**, same as Calendar and Time: local SQLite (with FTS5 for offline search), outbox, sync round. Consistent with the suite and everything you've learned so far.

### The block editor (rendering strategy)
The biggest single piece of work. Two ways to build a Notion-style editor:

- **Hand-rolled: each block is its own little editable box** (what Notion itself does). Full control, but selecting across blocks, copy/paste of several blocks, undo across blocks and IME/keyboard quirks are notoriously hard to get right yourself.
- **One editor engine (ProseMirror, via Tiptap) where each block is a node carrying its stable id**, and we translate between "editor document" and "block rows" on save (diff the document → block mutations; incoming rows → patch the document). Cross-block selection, paste, undo, IME, input rules (`# ` → heading, `- ` → list) come for free; drag handles and slash menus are well-trodden extensions. Tiptap's core is framework-agnostic, so it works in Svelte.

**Recommend ProseMirror/Tiptap with block ids.** Code blocks use a highlighter (Shiki or highlight.js); Mermaid renders client-side in a preview under its source.

### Android — the decision where your input matters most
You specified native Kotlin/Compose. I want to argue the trade-off honestly, because a Notion-class editor is not like a calendar:

| Option | What it means | Good | Bad |
| --- | --- | --- | --- |
| **A. Fully native Compose** | Editor, database views, everything written again in Kotlin | Most native feel, consistent with Calm Calendar Android, you learn more Compose | **You build the editor twice.** Compose has no mature rich-text block editor; Mermaid needs a WebView anyway; formulas/filters need a third implementation (Kotlin) |
| **B. Hybrid (recommended)** | Native Compose shell — page tree, search, list/board views, quick capture, share-target, widgets, offline storage, WorkManager sync — with the **page editor (and calendar/timeline views) as the shared web component** inside a WebView | One editor, identical behaviour on both devices; Android still feels native where you spend navigation time | A Kotlin↔JavaScript bridge to design; WebView keyboard handling needs care; two languages on Android |
| **C. Everything shared (Tauri 2 mobile, or the web app wrapped)** | The Mac app's UI runs on Android too | One codebase, least work | Least Android-native; Tauri's mobile side is younger; background sync still needs Kotlin |

A side benefit of B and C: because the editor is a web component, Tower could also serve a **browser version** of Calm Notes for any computer on your tailnet, nearly free.

## 4. Feature calls you asked for

- **Tags: skip a separate system.** A multi-select property in a database does it better, and page mentions + backlinks cover "loosely related". Two ways to tag things leads to neither being trusted. If you later want quick tags on ordinary pages, we add "properties on any page" rather than a parallel tag system.
- **Daily notes: worth it, and cheap** — a Journal database + `⌘D` / a phone shortcut to "today", created from a template. It's also where phone quick-capture lands, and later where Calm Calendar's day and Calm Time's day can show up.
- **Backlinks: in the MVP.** The server keeps a link index updated whenever a block with a mention/link changes; clients can compute it locally offline.
- **Notion import: feasible, with known losses.**
  - *Notion's Markdown & CSV export:* pages, nesting, images and databases come across; property **types** must be guessed from CSV text, relations arrive as page titles (re-linkable by matching titles), formulas/rollups arrive as frozen values, **views don't export at all**. A good "medium-fidelity" importer.
  - *Notion API (with an integration token):* real property types, select options and colours, relations as ids, block types exactly — high fidelity, except views (mostly not available) and formulas need translating.
  - Worth it only if you have a lot in Notion — see questions.
- **CSV import into a database / CSV & Markdown export of pages:** straightforward; MVP or just after.

### Skipped features I'd flag
- **Version history UI** — keep skipped, *but* "show conflict copies" + Trash are in. A simple per-page "restore an earlier snapshot" later is cheap because the data is kept.
- **Android "Share to Calm Notes"** (not in your list) — send a link/text/photo from any app into today's note or a database. High value for a personal knowledge base.
- **Read-only export of a page to HTML/PDF** — your Calm Time sharing answer was "export, no live links"; same here.
- **Database dates in Calm Calendar** (later) — e.g. a task's due date showing on your calendar. A suite feature, not an MVP one.

## 5. API shape for Ada (and the MCP tools)

Principles: every endpoint usable without UI context; ids stable and always returned; **Markdown in and out for page content** (it's what an AI reads and writes best); properties and select options accepted **by name or id**, with a `candidates` error when a name is ambiguous (same as Calm Time); client-chosen ids or an `Idempotency-Key` so a retried request never doubles; and every Ada write goes through the same mutation path as the apps, so it syncs to your devices and is recorded as coming from the `ada` device.

Sketch (REST, all under `/v1/notes`):

| Endpoint | Does |
| --- | --- |
| `GET /search?q=&in=&updated_after=&limit=` | full-text search over pages and rows, with snippets |
| `GET /pages/{id}?format=markdown\|blocks` | read a page |
| `POST /pages` | create (title, parent, icon, Markdown content or template) |
| `PATCH /pages/{id}` / `POST /pages/{id}/append` | rename / move / append Markdown after a block or at the end |
| `GET /pages/{id}/backlinks` | who links here |
| `GET /databases`, `GET /databases/{id}` | list; schema with property names, types and options |
| `POST /databases/{id}/query` | filters (AND/OR), sorts, limit, cursor; formulas computed in results |
| `POST /databases/{id}/rows`, `PATCH /rows/{id}` | add a row / update properties (by name), optional Markdown body |
| `GET /daily/{date}` | today's (or any day's) journal page, created if missing |
| `/sync/push`, `/sync/pull` | the apps' sync (same shape as Calendar's) |

MCP tools (served from the existing `/mcp`, ~12 tools): `notes_search`, `notes_read_page`, `notes_create_page`, `notes_append_to_page`, `notes_update_page`, `notes_backlinks`, `notes_list_databases`, `notes_describe_database`, `notes_query_database`, `notes_add_row`, `notes_update_row`, `notes_daily_note`. Each returns compact JSON with ids, and Markdown for content.

## 6. Questions where your answer changes the plan

1. **Android approach:** A (fully native), **B (hybrid, recommended)**, or C (fully shared)?
2. **Edit beats delete for blocks** — OK? (Calendar keeps "delete wins".)
3. **Notion:** roughly how much is in Notion today, and do you want it imported? (Decides whether a Notion-API importer is worth building, and when.)
4. **Size:** rough number of pages, and your biggest database (hundreds of rows? tens of thousands?). I'm assuming each device keeps a full local copy, with images on the phone downloaded on demand.
5. **Ada's permissions:** may Ada delete (to Trash) and move pages, or only create, append and update? Should Ada's edits be visibly marked in the app?
6. **Default theme:** a new Notes-specific look like Daylight/Instrument, with Paper selectable — or does a concept make you want something else?
