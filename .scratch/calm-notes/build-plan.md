# Calm Notes — build plan

Status: needs-triage (plan for review, no code yet)

Direction chosen 2026-12-11: **Switchboard** (`ui-concepts.md`, mockups in `mockups/`), with its light mode on the suite's sand instead of Instrument aluminium, and its dark mode as rendered. Data model, sync and API reasoning are in `design-read.md`; this file turns them into an order of work.

## Defaults I've assumed (change any of them before the phase that needs it)

| Open question | Default in this plan | Needed by |
| --- | --- | --- |
| Android approach | **Hybrid**: native Compose shell + the shared web editor in a WebView. The editor is built as its own package from day one, so this choice stays open until Phase 4 at almost no cost. | Phase 4 |
| Delete vs edit for blocks | **Edit brings a deleted block back** (pages and database rows too); Calendar keeps "delete wins" | Phase 1 |
| Notion import | Phase 3, only if you say you have enough in Notion to be worth it | Phase 3 |
| Size | Up to ~1,000 pages, ~50,000 blocks, databases up to ~5,000 rows. Every device keeps a full copy; the phone downloads images when first opened. | Phase 1 |
| Ada's permissions | Create, append, update, move; **delete only to Trash**; everything Ada writes is marked with the `a` badge until you edit it | Phase 1 |
| Theme | A new **Switchboard** theme in `design/tokens.json`: sand day, black-anodised night, Geist + Geist Mono, signal orange only for "live" (the block being edited, a sync in flight). Paper stays selectable. | Phase 0 |

## Folder layout

```
Project Calm/
├── calm-server/src/calm_server/notes/   tables, sync engine, merge, query engine, Markdown, REST, MCP tools
├── Calm Notes/
│   ├── shared/test-vectors/             cases the server (pytest) and every client run: formulas, filters,
│   │                                    position keys, text merge, Markdown round-trip
│   ├── editor/                          the block editor as its own TypeScript package (Tiptap/ProseMirror)
│   ├── mac/                             Tauri 2 + SvelteKit, Rust core (SQLite + FTS5, outbox, sync)
│   └── android/                         Compose shell + WebView hosting editor/ (Phase 4)
└── docs/adr/                            the first ADRs: notes conflict model, Android approach
```

## The shape of each phase

Every phase ends with something you can use, and says what you'll learn along the way.

---

### Phase 0 — Foundations (small)

1. **Database migrations (Alembic) for calm-server.** Today tables are made on startup with no migrations; Notes will change its schema many times, so this comes first. Existing Calendar/Time tables become the baseline migration — nothing on Tower changes.
2. **ADR 0001: the notes conflict model** (per-block rows, server-side three-way text merge, conflict copies, edit beats delete, cycle guard). Also start `docs/adr/` for the suite.
3. **Shared test vectors** written *before* the code: fractional position keys, text merge cases (including "both add at the same spot", "overlapping edits → conflict copy"), filter/sort cases, a small formula set, Markdown ⇄ blocks round-trips.
4. **Switchboard theme tokens** in `design/tokens.json`.
5. **GLOSSARY.md** gets a Notes section: page, block, placement, database, property, view, linked view, conflict copy, template, journal.

You learn: how migrations work and why a schema needs a history; writing tests before code.

---

### Phase 1 — Server and Ada's tools (medium-large)

The server is built first so the hard part (sync and merging) is tested on its own, and so Ada can use Calm Notes before any app exists.

**1a. Tables and sync**
- Entities: `page`, `placement`, `block`, `property`, `view`, `asset`, plus a server-only `page_link` index (for backlinks) and `page_snapshot` (for later history).
- Notes sync at `/v1/notes/sync/push`, `/pull`, `/stream` — same shape as Calendar's (mutation ids, base versions, cursor, SSE nudges), its own engine (like Calm Time) because blocks need the text merge and cycle guard.
- Row property values travel as one field per property, so the existing field-level conflict detection applies.
- Block text: three-way merge using the version history; conflict copy on overlap.
- Edit beats delete; moving a page somewhere that makes a loop is refused.
- Assets: `PUT /v1/notes/assets/{sha256}` (idempotent, content-addressed), `GET` to download. Stored in `/mnt/user/appdata/calm/assets`, included in the nightly backup.

**1b. Reading and querying**
- Markdown ⇄ blocks converter (Ada's in/out format, and later export/import).
- Query engine: filters (AND/OR, nested), multi-level sorts, grouping; formulas and rollups computed in results. Runs the shared vectors.
- Search: Postgres full-text over page titles, block text and row values, with snippets and filters (updated date, database, under-page).
- Backlinks index, updated whenever a block with a mention or page link changes.

**1c. REST API for Ada** (`/v1/notes/…`): search, read page (Markdown or blocks), create page (from Markdown or template), append, update/move, backlinks, list/describe databases, query, add row, update row, daily note. Properties and select options by name or id, `candidates` errors for ambiguous names, `Idempotency-Key` on writes.

**1d. MCP tools** on the existing `/mcp`: `notes_search`, `notes_read_page`, `notes_create_page`, `notes_append_to_page`, `notes_update_page`, `notes_backlinks`, `notes_list_databases`, `notes_describe_database`, `notes_query_database`, `notes_add_row`, `notes_update_row`, `notes_daily_note`, `notes_trash_page`.

**1e. Deploy to Tower** with `deploy/push-to-tower.sh`.

**Done when:** the pytest suite (including a two-device offline scenario and all shared vectors) passes on Postgres, and Ada can make a "Reading list" database, add rows and find them again from a conversation.

You learn: how a merge actually works (the same idea as git), how a query engine turns a filter into SQL, and how MCP tools are described for an AI.

---

### Phase 2 — Mac MVP (large)

Built in thin end-to-end slices, each one usable:

1. **Shell and sync.** Tauri app, local SQLite with FTS5, outbox, sync round, pairing with the existing pairing code, Switchboard layout (tree · editor · inspector · command strip), light/dark following the system.
2. **Page tree.** Nesting, drag-to-reparent, multi-homing ("also show in…"), favourites, breadcrumbs, page icons and covers, Trash.
3. **The editor (the `editor/` package).** Paragraph, headings, bullet/numbered/to-do lists, toggle, quote, callout, divider, code block with language picker and highlighting, image (upload/paste/drag-in); inline bold/italic/strike/code/link/highlight/colour; page mentions; the type gutter (¶ H2 ☐ ⌗); slash menu; block drag; nested blocks; keyboard moves (⌘⇧↑↓). Typing is saved locally right away and pushed after a short pause.
4. **⌘K** search and commands, opening from the command strip; works offline from the local index.
5. **Databases, part 1.** Create a database; property types: text, number, select, multi-select, date, checkbox, URL, email, phone, created/modified time; **table, board and list** views; saved views with filters written as the clickable sentence, multi-level sorts, grouping, visible properties; each row opens as a page; **linked views** inside other pages.
6. **Inspector.** Properties, backlinks, outline, Ada's marks.
7. **Templates and the daily note.** Page templates and per-database templates; a Journal database; ⌘D opens today.

**Done when:** you can use it as your daily notes app on the Mac, offline and online, with the server as backup and Ada reading and writing alongside.

You learn: how a rich-text editor models a document, how Svelte drives a large UI, and how a local database plus outbox makes an app work offline.

---

### Phase 3 — Mac depth (medium-large)

- **Calendar view** and **timeline (Gantt) view**.
- **Formula, relation and rollup** properties (relations stored on one side; the reverse side is computed).
- **Mermaid** diagrams (source with live preview), **link preview cards**, file attachments. The preview is fetched by your Mac when you paste the link, not by Tower, so the server still makes no outbound calls.
- **Conflict copies**: a quiet marker in the gutter and a "keep this / keep that / keep both" choice.
- **Import/export:** CSV into a database, CSV and Markdown export of pages, and HTML/PDF export of a page.
- **Notion import** (if wanted): Markdown+CSV export first; the Notion-API importer only if you have a lot in Notion.
- Page snapshots on the server (no browser yet, but a restore command exists).

---

### Phase 4 — Android (large)

On the hybrid default:
- **Native Compose:** page tree, ⌘K-equivalent search, favourites, database list and board views, quick capture, **Share to Calm Notes** (links, text, photos into today's note or a database), a home-screen widget for the daily note.
- **Shared editor in a WebView** for pages, plus calendar and timeline views; a native toolbar above the keyboard for block type, indent/outdent and move (as in the mockup).
- Room database + outbox; WorkManager sync, as in Calm Calendar. Edits are stored the moment you type them.
- Installed with `adb install --user 0` only.

You learn: how a native app and a web component talk through a bridge, and the trade-offs you'd get from each Android option in practice.

---

### Later (not scheduled)

- Database dates on Calm Calendar; Calm Time's day inside the daily note.
- A browser version served by Tower (nearly free, because the editor is a web package).
- A page history browser.
- Synced blocks, web clipper.

## What I'd do first

Phase 0 and Phase 1a together: migrations, the ADR, the shared vectors, and the sync engine with the merge. Everything else depends on the merge working, so we test it first, on its own, before there's any UI.
