# Calm Notes — Mac app

Pages, databases and daily notes in the Meridian look of the Calm suite (sidebar ·
page · right panel; light and dark follow macOS). It works fully on its own; pair it with the home server (`calm-server`)
and it syncs with your other devices and with Ada.

Tauri 2 (Rust) + SvelteKit (Svelte 5) + TypeScript, built like `Calm Time/mac`. The
editor is the shared package in `../editor` (`@calm/notes-editor`); the contract is
`../spec.md`.

## Run it

```sh
cd "Calm Notes/editor" && npm install && npm run build   # once: the shared editor
cd "../mac" && npm install
npm run tauri dev        # the app, with live reload
```

Build the real app:

```sh
npm run tauri build      # → src-tauri/target/release/bundle/macos/Calm Notes.app (+ .dmg)
```

Your notes live in `~/Library/Application Support/app.calm.notes/calm-notes.sqlite3`;
pasted images and files in `assets/` next to it. A new install starts empty.

**Just the UI, in a browser:** `npm run dev` and open http://localhost:1440. Without
Tauri the app talks to an in-memory mock (`src/lib/mock.ts`) filled with the
mockups' sample pages — handy for design work; nothing is saved.

## Pair with the server

1. Start the server (see `calm-server/README.md`). For a quick local one:
   `cd calm-server && CALM_PAIRING_CODE=something uv run python -m calm_server.serve`
   (it listens on http://127.0.0.1:8787).
2. In the app: **Settings → Sync**. Put in the address (`http://127.0.0.1:8787`, or
   `http://tower:8787` over Tailscale) and the pairing code, then **Pair**. This is the
   same `/v1/devices` pairing as Calm Calendar and Calm Time.
3. The title band shows `● synced 14:02`, `syncing…`, `offline · 3 waiting` or
   `local only`. Click it to sync now.

Changes are pushed 1.5 s after you stop editing, when the window loses focus, on
start, and every 5 minutes; the server's live stream (SSE) pulls other devices'
changes within a second. Images are uploaded before the block that shows them.
Unpairing keeps your notes on this Mac.

## Keyboard

| Key | What it does |
| --- | --- |
| ⌘K | search pages and rows (offline), recent pages, commands, templates — the sidebar's "Search or command" box; the keys of the current view are listed in its footer |
| ⌘N | new page |
| ⌘D | today's note (Journal database, made on first use) |
| ⌘I | show/hide the page's right panel (on this page, linked from, Ada note, icon / cover) |
| ⌘⇧B | jump to backlinks (⌘B is bold in the editor) |
| ⌘[ ⌘] | back / forward |
| ⌘1 ⌘2 ⌘3 | favourites / pages / databases in the tree (then ↑↓ or j k) |
| ⌘\ | hide the tree |
| ⌘, | settings |
| In a table | j k rows · h l cells · ⏎ edit cell · space flips a checkbox · ⌘⏎ open row as page · n new row |
| In a page | / blocks · @ mention · ⌘⇧↑↓ move block · Esc select block, then j k |
| Filter sentence | click a word to change it · focus it and press / to type the whole sentence (⏎ apply, Esc cancel) |
| Calendar | drag a row to another day · click opens · double-click a day adds a row there · ‹ › today · month / week |
| Timeline | drag a bar to move · drag its ends to change start / end · click an empty track to date a row · day / week / month |

Tree: drag a page onto another (top quarter = before, middle = inside, bottom = after);
right-click for new subpage, favourite, **Also show in…** (a page in two places), remove
from here, Trash. Databases: tabs are saved views (right-click to rename, change type,
duplicate, delete); each part of a filter chip is clickable; "New ▾"
holds templates. Click a column header (or "6 of 8 properties" → ✎) for its settings:
formulas show a live preview and say what's wrong; relations pick the database they
point at (the other side gets a computed, read-only column); rollups read through a
relation. "⋯" imports a CSV into the database or exports the view as CSV. ⌘K also has
"Import CSV as a new database…" and "Export page as Markdown / HTML / PDF…" (files go to
~/Downloads and Finder shows them; PDF uses the print panel's PDF button). A conflict
copy shows "≠" in the gutter and "conflict copy ▾": keep this / keep that / keep both.
A linked view in a page has "⚙ view" for its own type, filter and sort.

## Links into the app

`calm-notes://page/<id>` opens that page (the Calm Dashboard uses these). It works whether
the app is running or not; an unknown id shows the usual "not found"; any other
`calm-notes://` address is ignored. The scheme is registered when the built app is in
/Applications (or opened once from anywhere); try it with `open calm-notes://page/<id>`.
Parsing is in `src/lib/deeplink.ts`.

## Tests

```sh
npm test                               # vitest: tree, filter sentence, views, palette, keys, format
cd src-tauri && cargo test             # Rust: store, outbox, search, positions, sync vs a fake server
```

End-to-end against a real server (throwaway database, so your notes are safe):

```sh
cd calm-server
CALM_DATABASE_URL=sqlite:////tmp/notes-e2e.sqlite3 CALM_ASSETS_DIR=/tmp/notes-e2e-assets \
  CALM_PAIRING_CODE=e2e CALM_HOST=127.0.0.1 CALM_PORT=8799 uv run python -m calm_server.serve
# other terminal
cd "Calm Notes/mac/src-tauri"
CALM_E2E_URL=http://127.0.0.1:8799 CALM_E2E_PAIRING_CODE=e2e cargo test --test e2e_server -- --nocapture
```

Screenshots of the UI (mock data) are in `docs/`.

## Where things are

| | |
| --- | --- |
| `src-tauri/src/db.rs` | SQLite schema (every spec §2 table, outbox, FTS5 index) |
| `src-tauri/src/mutation.rs` | the one write path: save a row + queue it in the outbox (coalesced per row) |
| `src-tauri/src/store.rs` | what the UI reads and does (pages, databases, trash, templates, Journal) |
| `src-tauri/src/search.rs` | offline search (FTS5) |
| `src-tauri/src/sync/` | pairing, the sync round (assets → push → pull), SSE, the engine |
| `src-tauri/src/bookmark.rs` | fetches a pasted link's title/description (on the Mac, never the server) |
| `src/lib/api.ts` | the only place the UI talks to Rust |
| `src-tauri/src/export.rs` | writes exported files under ~/Downloads (never anywhere else) |
| `src/lib/*.ts` | pure logic with tests (tree, filters, views, relations, csv, export paths, palette, keys, format) |
| `src/lib/exporter.ts` | page → Markdown folder / HTML / PDF |
| `../editor/src/calendar.ts`, `timeline.ts` | the calendar and timeline views (framework-free, shared with Android) |
| `src/lib/components/` | the window's parts |

## Not done yet

- Notion import (#34) and a snapshot browser (the server keeps page snapshots; see calm-admin).
- A property's type can't be changed once made (delete it and add a new one).
- Imported CSV rows share one creation time, so "sort by creation" doesn't keep the file's order.
- Bookmark preview images aren't loaded (the app only loads its own files).
