# Calm Notes — build spec (the shared contract)

Status: ready-for-agent

Design reasoning: `.scratch/calm-notes/design-read.md`. Order of work: `.scratch/calm-notes/build-plan.md`.
Look: **Meridian**, the suite look of Calm Calendar (mockups in `.scratch/suite-meridian/mockups/01-03-notes-*.html|png`;
the mockup HTML is the visual reference — match it). It replaced the earlier Switchboard look (§13).

This file is the contract between the server, the editor package, the Mac app and the Android app.
**If code and this file disagree, this file wins.** If this file is ambiguous, pick the simplest reading,
write it down in this file under "Decisions made while building", and keep going.

The user is learning Python, TypeScript, Rust and Kotlin through this build: write clear module-level
comments explaining *why*, as the Calm Calendar and Calm Time code does. Plain names, no cleverness.

## Ground rules for every builder

- Never touch Tower (no SSH, no deploy scripts), never touch the user's phone (no `adb install`).
  Those happen later, with the user.
- Never modify `Calm Calendar/` or `Calm Time/`. In `calm-server/`, only add the `notes/` module, the
  Alembic setup, wiring in `main.py`, and tests. Calendar and Time tests must still pass.
- No git commits, no pushes. Leave changes in the working tree.
- No outbound network calls from the server. No telemetry anywhere.
- Shared test vectors in `Calm Notes/shared/test-vectors/` are run by every implementation that covers them.

## 1. Folders

```
calm-server/src/calm_server/notes/   models, sync engine, merge, positions, richtext, markdown,
                                     query (filters/sorts/formulas), search, REST routes, MCP tools
calm-server/alembic/ + alembic.ini   migrations (baseline = existing tables)
Calm Notes/shared/test-vectors/      positions.json, merge.json, query.json, formula.json, markdown.json
Calm Notes/editor/                   TypeScript package "@calm/notes-editor" (Tiptap/ProseMirror), framework-free
Calm Notes/mac/                      Tauri 2 + SvelteKit (Svelte 5) + TypeScript, Rust core; mirrors Calm Time/mac
Calm Notes/android/                  Compose + Room + WorkManager; WebView hosting the editor bundle
```

## 2. Entities (identical names in Postgres, SQLite, sync JSON, Rust, TS, Kotlin)

Every row: `id` (client UUID, lowercase), `version` (int, server bumps), `created_at`, `updated_at`,
`deleted_at` (UTC ISO `…Z`, server-set; `deleted_at` = tombstone). Server rows also have `change_seq`.

| table | fields |
| --- | --- |
| `pages` | `title` (text), `icon` (emoji string or null), `cover` (asset sha256 or null), `cover_position` (0–100 int, default 50), `database_id` (page id of the database this page is a row of, or null), `is_database` (bool: this page *is* a database), `is_template` (bool), `template_of` (database page id when it's a per-database template, else null), `journal_date` (`YYYY-MM-DD` or null; only for rows of the Journal database), `props` (see §4; travels as `prop:<property_id>` fields), `full_width` (bool), `source` (`mac`/`android`/`ada`/`api`/`import`), `ada_unreviewed` (bool: set when Ada wrote it; cleared when a person edits) |
| `placements` | `page_id`, `parent_page_id` (null = root of the tree), `position` (§3), `is_home` (bool; exactly one live home per page — server enforces) |
| `blocks` | `page_id`, `parent_block_id` (null = top level of the page), `position` (§3), `type` (§5), `text` (rich text, §6), `attrs` (JSON object, per type, §5), `ada_unreviewed` (bool), `conflict_of` (block id this is a conflict copy of, or null) |
| `properties` | `database_id` (page id), `name`, `type` (§4), `config` (JSON, §4), `position` |
| `views` | `database_id`, `name`, `type` (`table`/`board`/`list`/`calendar`/`timeline`), `config` (JSON, §7), `position` |
| `favourites` | `page_id`, `position` |
| `assets` | `sha256` (also the id's natural key; id is a UUID), `mime`, `bytes` (int), `filename`, `width`, `height` (ints or null) |

Not synced (per device): expanded/collapsed tree nodes, window state, selected view per database.

Database rows are pages with `database_id` set. A database is a page with `is_database = true`; it may also
have blocks (description). The Journal database is a normal database created on first use, with a `Date`
date property; daily note = its row whose `journal_date` is that day.

A **linked view** is a block of type `linked_view` whose `attrs` hold `database_id` and a full view `config`.

## 3. Positions (fractional keys)

Ordered siblings carry a `position` string. Use the algorithm of the npm package `fractional-indexing`
(`generateKeyBetween(a, b)`, base-62 digits `0-9A-Za-z`, integer part prefixed by a length char). Ports:
Python — implement the same algorithm in `notes/positions.py`; Rust/Kotlin likewise (it's ~150 lines).
Sort siblings by `(position, id)` — the `id` tie-break makes two devices that inserted at the same spot
agree on the order. `positions.json` vectors: `{a, b, expected}` cases and sort cases.

## 4. Properties and values

`props` on a page is an object `{ "<property_id>": value }`. On the wire it is flattened: each property is the
field `prop:<property_id>`, so per-field conflict detection applies per property. Value per type:

| type | value | `config` |
| --- | --- | --- |
| `title` | (none — the page `title` is the title column; one per database, created with it) | `{}` |
| `text` | rich text (§6) | `{}` |
| `number` | number or null | `{"format": "plain"\|"integer"\|"percent"\|"aud"\|"usd"}` |
| `select` | option id or null | `{"options": [{"id","name","colour","glyph"}]}` |
| `multi_select` | list of option ids | same as select |
| `status` | option id or null | `{"options": [...], "groups": {"todo":[ids],"doing":[ids],"done":[ids]}}` |
| `date` | `{"start": "YYYY-MM-DD" or "YYYY-MM-DDTHH:MM", "end": same or null, "tz": IANA or null}` or null | `{}` |
| `checkbox` | bool | `{}` |
| `url` / `email` / `phone` | string or null | `{}` |
| `relation` | list of page ids (rows of the target database) | `{"database_id": target, "reverse_name": "Tasks" or null}` — stored on this side only; the reverse column is computed |
| `rollup` | (computed) | `{"relation_property_id", "target_property_id", "function": "count"\|"count_values"\|"sum"\|"average"\|"min"\|"max"\|"earliest"\|"latest"\|"percent_checked"\|"show_original"}` |
| `formula` | (computed) | `{"expression": "…"}` (§8) |
| `created_time` / `last_edited_time` | (computed from row metadata) | `{}` |

Glyphs are `● ■ ▲ ◆ ○ □`; colours are the suite's tint names (see `design/tokens.json` `tint`).
Renaming a select option never touches rows. Deleting an option leaves dangling ids, shown as empty.

## 5. Block types and `attrs`

`paragraph`, `heading_1`, `heading_2`, `heading_3`, `bulleted_list_item`, `numbered_list_item`,
`to_do` (`{"checked": bool}`), `toggle` (children are nested blocks), `quote`, `callout` (`{"icon": emoji}`),
`divider`, `code` (`{"language": "typescript"…}`, text is plain — no marks), `mermaid` (text = source),
`image` (`{"asset": sha256, "caption": rich text, "width": 0–100 percent or null}`),
`file` (`{"asset": sha256}`), `bookmark` (`{"url","title","description","image_url","site"}` — fetched by
the *client* that pastes it), `page_link` (`{"page_id"}` — a child-page or link-to-page line),
`linked_view` (`{"database_id","config"}`), `table_of_contents`.
Any block may have children (nested by `parent_block_id`); the UI only offers nesting under list items,
to-dos and toggles.

## 6. Rich text

A list of runs: `[{"t": "Hello ", "m": {}}, {"t": "world", "m": {"b": true, "link": "https://…"}}]`.
Marks `m`: `b` bold, `i` italic, `s` strike, `u` underline, `c` inline code, `link` (url), `color`
(tint name), `bg` (tint name, highlight). A **mention** is a run `{"mention": {"page_id": "…"}}` (no `t`).
Normalised form: adjacent runs with equal marks are merged; no empty `t`. Every implementation normalises
before comparing or storing. Plain text of a block = concatenation of `t` (mentions contribute the page title
for search, `""` for merging).

## 7. View config

```json
{
  "filter": {"and": [ {"property": "<id>", "op": "is", "value": …},
                      {"or": [ … ]} ]},
  "sorts": [{"property": "<id>"|"title"|"created_time"|"last_edited_time", "direction": "asc"|"desc"}],
  "group_by": "<property id>" | null,
  "visible": ["<property id>", …],
  "widths": {"<property id>": 180},
  "board_property": "<id>" | null,
  "date_property": "<id>" | null,
  "end_property": "<id>" | null,
  "timeline_scale": "day"|"week"|"month"
}
```

Filter ops by type: text/url/email/phone/title: `is`, `is_not`, `contains`, `does_not_contain`,
`starts_with`, `ends_with`, `is_empty`, `is_not_empty`. number/formula-number: `=`, `!=`, `>`, `>=`, `<`, `<=`,
`is_empty`, `is_not_empty`. select/status: `is`, `is_not`, `is_empty`, `is_not_empty`, plus status `in_group`.
multi_select/relation: `contains`, `does_not_contain`, `is_empty`, `is_not_empty`. date:
`is`, `before`, `after`, `on_or_before`, `on_or_after`, `is_empty`, `is_not_empty`, and relative values
`{"relative": "today"|"tomorrow"|"yesterday"|"this_week"|"next_week"|"past_7_days"|"next_7_days"|"this_month"}`.
checkbox: `is`. Weeks start Monday. "Today" uses the device's zone (server: `CALM_TIMEZONE`).
Empty values sort last in both directions. `query.json` vectors: a small database + many (filter, sorts) →
expected ordered row ids.

## 8. Formulas

Expression language (small, deterministic): numbers, strings (`"…"`), `true`/`false`, `prop("Name")`,
operators `+ - * / %`, comparison `== != > >= < <=`, `and or not`, `if(c, a, b)`, `concat(…)`, `length(s)`,
`round(n, places)`, `floor`, `ceil`, `abs`, `min(…)`, `max(…)`, `now()`, `today()`, `dateAdd(d, n, unit)`,
`dateBetween(a, b, unit)` (unit: `days`/`weeks`/`months`/`years`/`hours`), `formatDate(d, "YYYY-MM-DD")`,
`empty(x)`. `+` on strings concatenates. Errors evaluate to `null` and render as `—`.
Result type is inferred per row (number, string, bool, date). `formula.json` vectors: expression + props →
result. Implementations: Python (server), TypeScript (editor package exports it; Mac and Android views use it).

## 9. Sync wire protocol (`/v1/notes/sync/…`, bearer tokens from the shared device list)

Same shape as Calm Time's (`calm_server/time/sync_routes.py`):

`POST /v1/notes/sync/push` `{"mutations": [{"mutation_id", "table", "row_id", "op": "upsert"|"delete",
"base_version", "fields": {…changed fields only…}}]}` → `{"results": [{"mutation_id", "status", "row",
"error", "extra_rows": [{"table","row"}]}]}`, one per mutation, in order, each applied in its own transaction.

Statuses: `applied`; `merged` (some field had changed since `base_version`; see rules); `duplicate`
(mutation id seen within 30 days; return current row); `restored` (edit beats delete, see below);
`ignored_deleted` (upsert on a tombstoned `properties`/`views`/`favourites` row: delete wins there);
`rejected` (invalid; `error` says why; client drops it).

`GET /v1/notes/sync/pull?since=<int>&limit=500` → `{"changes": [{"table","row"}], "cursor": int, "has_more"}`.
`GET /v1/notes/sync/stream` — SSE `event: changed` nudges, `: ping` every 25 s (reuse the existing pub/sub).

`PUT /v1/notes/assets/{sha256}` (raw body, `Content-Type`; server verifies the hash; idempotent) and
`GET /v1/notes/assets/{sha256}`. Assets on disk under `CALM_ASSETS_DIR` (default `data/assets`), sharded
by the first two hex chars. Clients upload the file before pushing the block/page that references it.

### Conflict rules (server) — the heart of Calm Notes

1. **Field-level detection** as in Calendar: per row, the version at which each field last changed, and the
   device that changed it (a device never conflicts with itself).
2. **`blocks.text` conflicting** → three-way merge (rule 6). Every other conflicting field: incoming wins
   (last arrival), loser recorded in `notes_history`, status `merged`.
3. **Edit beats delete** for `pages`, `placements`, `blocks`: an upsert on a tombstone clears `deleted_at`,
   applies the fields, status `restored`. Restoring a block also restores its tombstoned ancestors
   (`parent_block_id` chain) and its page; restoring a page with no live placement restores its most recently
   deleted placement (or creates a root placement). Restored extra rows go in `extra_rows`.
4. **Deletes cascade on the server for notes** (unlike Calendar): deleting a page tombstones its blocks,
   placements and favourites; deleting a block tombstones its descendants; deleting a database page also
   tombstones its rows, properties and views. Cascaded rows are pulled like any change.
5. **Tree cycles**: a placement upsert whose `parent_page_id` would make the page its own ancestor keeps the
   old `parent_page_id` (other fields apply), status `merged`, `error: "cycle"`.
6. **Text merge**: tokenise rich text into a sequence of tokens — one per character `(char, marks)`, one per
   mention. Base = the block's `text` at `base_version` (from `notes_history`, which keeps every block version
   for 30 days). Run diff3 over (base, current server, incoming). If no overlapping change regions → merged
   text (status `merged`). If regions overlap → keep **incoming** as the block's text, and create a new block
   right after it (same parent, position between it and its next sibling, `type` same, `text` = the server's
   previous text, `conflict_of` = the block id) returned in `extra_rows`. If the base version is unknown,
   treat as overlapping. Text is never discarded. `merge.json` vectors cover: disjoint edits, same-spot
   inserts, overlapping edits, formatting-only vs text edits, mention tokens.
7. **Home placement**: if an upsert would leave a page with zero or two live `is_home` placements, the server
   fixes it (oldest live placement becomes home) and returns the corrected rows in `extra_rows`.

### Client sync round (Mac and Android)

Outbox: one entry per changed row holding the merged changed-field patch and the `base_version` of the first
unsent change (later edits to the same row coalesce into it). Push after 1.5 s idle, on blur, on launch/resume,
and every 15 min (Android WorkManager). Pull until `has_more` is false; store the cursor after applying.
Apply rule: a row with no pending outbox entry is replaced by the server row; a row with a pending entry takes
the server row and re-applies the pending fields on top. **The block that currently has the caret is never
replaced under the user:** its incoming server text is applied after the user's own pending push returns.

## 10. REST API for Ada (`/v1/notes/…`, bearer auth)

All writes go through the same mutation path as sync (source `ada`/`api`, `ada_unreviewed = true` for Ada's
device), accept `Idempotency-Key`, and return ids. Names resolve case-insensitively; ambiguity → 409
`{"error": {"kind": "ambiguous", …}, "candidates": [...]}` like Calm Time.

- `GET /search?q=&database=&under=&updated_after=&limit=20` → `[{page_id, title, path, snippet, database}]`
- `GET /pages/{id}?format=markdown|blocks` → page + properties (by name) + content
- `POST /pages` `{title, parent (id or title path), icon?, markdown?, template?}`
- `PATCH /pages/{id}` `{title?, icon?, parent?}` · `POST /pages/{id}/append` `{markdown, after_block_id?}`
- `DELETE /pages/{id}` → to Trash (tombstone; restorable for 30 days)
- `GET /pages/{id}/backlinks`
- `GET /databases` · `GET /databases/{id}` (schema: properties with names, types, options)
- `POST /databases/{id}/query` `{filter?, sorts?, limit?, cursor?}` with property **names** allowed in place of ids
- `POST /databases/{id}/rows` `{properties: {"Status": "Doing", "Due": "2026-12-14"}, markdown?}` ·
  `PATCH /rows/{id}` `{properties}`
- `GET /daily/{YYYY-MM-DD|today}` (creates the Journal database and the day's row if missing)
- `GET /trash` · `POST /trash/{page_id}/restore`

Markdown dialect: CommonMark + GFM task lists and tables-as-text, `> [!NOTE]` callouts, `<details>` toggles,
```` ```mermaid ```` blocks, `[[Page title]]` / `@[Page title](calm:page/<id>)` mentions. `markdown.json` vectors
round-trip blocks ⇄ markdown.

## 11. MCP tools (added to the existing `/mcp` server)

`notes_search`, `notes_read_page`, `notes_create_page`, `notes_append_to_page`, `notes_update_page`,
`notes_trash_page`, `notes_backlinks`, `notes_list_databases`, `notes_describe_database`,
`notes_query_database`, `notes_add_row`, `notes_update_row`, `notes_daily_note`. Each wraps the REST
behaviour above, takes names or ids, returns compact JSON with ids and Markdown content, and has a
one-paragraph description written for an AI caller.

## 12. The editor package (`Calm Notes/editor`, "@calm/notes-editor")

Framework-free TypeScript on Tiptap/ProseMirror; built to an ES module (Mac imports it) and to a single
IIFE bundle `dist/editor-webview.js` + CSS (Android's WebView loads it from assets). Host interface:

```ts
createEditor(el: HTMLElement, opts: {
  page: PageRow, blocks: BlockRow[], theme: "light"|"dark",
  host: {
    onMutations(m: RowPatch[]): void,          // block/page changes as row patches (table,row_id,op,fields)
    uploadFile(f: File): Promise<{sha256, width?, height?}>,
    assetUrl(sha256: string): string,
    searchPages(q: string): Promise<{id,title,icon}[]>,  // for @-mentions and page links
    openPage(id: string): void,
    fetchBookmark(url: string): Promise<BookmarkAttrs|null>,
    renderLinkedView?(el: HTMLElement, attrs): () => void, // host renders database views in a block
  }
}): { applyRemote(rows: Row[]): void, setTheme(t): void, focusBlock(id): void, destroy(): void }
```

For Android the same calls travel as JSON messages over `window.CalmBridge.post(json)` /
`window.calmEditor.receive(json)`. Each ProseMirror top-level/nested block node carries `id`; the package
diffs the document into row patches (new ids for new blocks, fractional positions, `parent_block_id` from
nesting). Features: everything in §5, the **type gutter** (¶ H1 H2 H3 • 1. ☐ ▸ ” ! — ``` ◇ ▣ ⌗),
slash menu (grouped, filterable, keyboard), block drag handle, ⌘⇧↑/↓ move, Tab/⇧Tab nest, markdown input
rules, inline toolbar on selection, `@` mentions, paste of Markdown/HTML, code highlighting (Shiki or
highlight.js, themed), Mermaid preview under the source (rendered lazily), image upload/paste/drop,
bookmark on pasted bare URL, conflict-copy styling, Ada `a` badge in the gutter. Also exports the formula
engine and filter/sort evaluator (`query.ts`) used by views on both platforms. Unit tests with vitest
(including the shared vectors) and a demo page (`npm run dev`) with mock host.

## 13. Look (Meridian)

One look for the whole suite: theme `meridian` in `design/tokens.json` (`npm run tokens` in `mac/`), light
and dark following the system; there is no theme picker. Navy / warm off-white, one peach accent
(`#FFB99F`, strong `#B4532F` in light), teal for "synced / now", the calendar's swatches (rose, blue,
green, violet, terracotta, ochre, teal, periwinkle, olive, orange, leaf, grey) for colours. Inter only
(variable, bundled; code blocks use the system monospace). Notes-only values (surface-2, overdue rose,
status neutral) live in the app CSS, not in the tokens.

- Type: letter-spaced uppercase **eyebrows** (section labels, breadcrumbs) over a 900-weight page title
  (42px Mac, 32px phone, -0.03em). Headings 800/700, body 16px.
- Pills and chips: a status is a filled pill in its colour with dark text (doing = peach, done = green,
  to do = neutral); other properties are outlined chips ("Due Tue 22 Dec", a select with its swatch).
  Option colour names map to swatches (red→rose, orange→terracotta, yellow→ochre, purple→violet,
  brown→orange). Pages and databases have no colour of their own: a stable swatch is derived from the
  id; a database row takes the colour of its first coloured select, else its database's.
- Selection is a peach tint (`segment-active`), never inverted ink; focus rings are peach.
- Mac layout: a title band (traffic lights · back/forward · "Calm Notes" · sync dot "Synced with Tower");
  sidebar (≈264px) with the "Search or command ⌘K" box, FAVOURITES / PAGES / DATABASES with coloured
  squares; a page shows its breadcrumb eyebrow, star / export / panel buttons, the editor, a database
  row's properties as pills under the title (editor host hook `renderTitleAccessory`), and the right
  panel (⌘I): On this page, Linked from, edited/created/words, Ada note, icon/cover/template. A database
  shows "DATABASE · N ROWS", its title, the saved views as a pill segmented control, the filter and
  sorts as chips, Group / properties chips and a peach "+ New"; tables have letter-spaced heads, a
  colour bar on the Name cell, group headers as eyebrow + count. Errors and notices are toasts; key
  hints sit in the ⌘K footer (there is no command strip any more).
- Android: Compose in the same look (bottom navigation, peach rounded-square FAB, bottom sheets with a
  grab handle, keyboard bar `Aa ☐ • B I @ / ⋯ ↵` driving the WebView through the `toggleMark` /
  `insertText` bridge commands). A row's property chips sit above the title there (the title is the
  WebView's first line).

## Decisions made while building

(append here: date, who, decision, why)

- **2026-12-11, Phase 0 agent — text merge regions (§9 rule 6).** Two *different* insertions at the
  same base position from both sides are **overlapping** → conflict copy (identical insertions are taken
  once). More generally, two changes merge only if at least one base token that *both* sides kept lies
  between them; changes that touch (adjacent) are one region → conflict copy. Classic diff3; we prefer an
  extra copy to a wrong merge. The diff alignment is pinned (common prefix, common suffix, then an LCS
  table walked forward, preferring to skip a base token on ties) so repeated characters align the same
  way everywhere. Tokens are Unicode **code points** (not UTF-16 units); a mention token is its
  `mention` object plus marks. If server text == incoming text there is no copy, even with an unknown
  base. Full algorithm: header of `shared/test-vectors/merge.json`.
- **2026-12-11, Phase 0 agent — rich-text normalisation (§6).** Mark keys whose value is `false`, `null`
  or `""` are dropped; a missing `m` equals `{}`; mention runs never merge with neighbours.
- **2026-12-11, Phase 0 agent — positions follow `fractional-indexing` 4.0.0 (§3).** The vectors match that
  version's own test file. In 4.x, `generateKeyBetween(a, b)` with `a > b` swaps them (3.x threw); equal keys
  and malformed keys are errors. Ports implement the 4.x behaviour.
- **2026-12-11, Phase 0 agent — positions compare by code point (§3).** `"Z" < "a"`, `"9" < "A"`. Postgres
  must sort `position` (and the `id` tie-break) with `COLLATE "C"`, never a locale collation.
- **2026-12-11, Phase 0 agent — view queries (§7).** Text ops are case-insensitive; `is_not`,
  `does_not_contain` and `!=` match empty values; a select/status id missing from the options (deleted
  option) counts as empty; date ops compare the day of `start` only; relative ranges: `past_7_days` =
  today-6…today, `next_7_days` = today…today+6, `this_week`/`next_week` Monday–Sunday; a condition with no
  value yet, or on an unknown property, is ignored; empty `and`/`or` match everything; select/status sort
  by option order; sorting by multi_select/relation/rollup is ignored; final tie-break (and the order with
  no sorts) is `created_at` ascending then `id` ascending. Full rules: header of `query.json`.
- **2026-12-11, Phase 0 agent — formulas (§8).** `%` keeps the sign of the left operand (JS); `round` halves
  away from zero (exact formula in `formula.json`); `+` with a string operand converts the other side to
  text (whole numbers without `.0`, empty → `""`); `==`/`!=` never error (different types are unequal,
  empty == empty); `and`/`or`/`if` short-circuit; `dateBetween` truncates toward zero, months count calendar
  months adjusted by day/time; `dateAdd` months/years clamp to the month's last day; `formatDate` tokens
  `YYYY MMM ddd MM DD HH mm`. Property → formula value: select/status → option name, multi_select → names
  joined with ", ", relation → titles joined with ", ", date → its start. Full rules: header of `formula.json`.
- **2026-12-11, Phase 0 agent — Markdown dialect (§10).** Canonical export is pinned byte for byte in
  `markdown.json`. Choices: `@[Title](calm:page/<id>)` is an inline mention, a lone `[Title](calm:page/<id>)`
  line is a `page_link` block; a lone autolink/bare URL line is a `bookmark`; `[name](calm:asset/<sha>)` is a
  `file`; `linked_view` and `table_of_contents` are HTML comments (`<!-- calm:linked_view {json} -->`);
  "tables-as-text" = a GFM table becomes a `code` block with `language: "table"`, written back unfenced;
  colour/highlight are dropped on export; `[[Title]]` that matches zero or several pages stays literal text.
- **2026-12-11, Phase 0 agent — server table names.** Calm Time already owns a table named `favourites` in
  the same database, so all of the server's Notes tables are prefixed `notes_` (`notes_pages`,
  `notes_blocks`, `notes_favourites`, …, like `notes_history`), which also rules out future clashes. The names in sync JSON (`"table": "favourites"`),
  the REST API and the clients' own databases stay exactly as in §2.
- **2026-12-11, Phase 0 agent — Alembic.** Migrations live in `calm-server/alembic/` (copied into the Docker
  image). `0001` = the Calendar + Time tables exactly as `create_all` made them; it creates only missing
  tables, so a pre-migration database (Tower) is adopted at 0001 without changes (same as `alembic stamp`).
  The server runs `upgrade head` on every start. Notes' models must be added to `alembic/env.py`'s
  `target_metadata` and to `tests/test_migrations.py`, and its tables come in migration `0002`+.
- **2026-12-11, Phase 0 agent — Switchboard body size.** The 15px body size is not in `design/tokens.json`
  (shared `font.size.body` is 17px and is emitted into Calendar's and Time's CSS); the Notes app sets its
  own body size.
- **2026-12-11, Phase 1 server agent — sync edge cases.** A delete of a row the server has never seen is
  `applied` with `row: null` (no tombstone is invented); a delete of an already-deleted row is `applied` and
  changes nothing. "Restore" (an edit or a live placement reaching a deleted page) brings back the whole
  group that was deleted with it, recognised by the identical `deleted_at` stamp: a page's blocks,
  placements and favourites; a database's rows, properties and views. Editing a block or row inside a
  deleted database revives that database too. Deleting a page does not tombstone its child pages'
  placements: they are hidden with the parent and come back when it is restored. A restored page that is
  not a database row gets its latest deleted placement back, or a new top-level home placement.
- **2026-12-11, Phase 1 server agent — home placements and cycles.** After any placement change the server
  makes sure each live page has exactly one live `is_home` placement: none → the oldest live one becomes
  home; two or more → the one the incoming mutation just made home wins, otherwise the oldest. A new
  placement that would create a cycle is put at the top level instead (result `merged`, error `cycle`); a
  move of an existing placement that would create a cycle keeps the old parent.
- **2026-12-11, Phase 1 server agent — Ada's writes.** The device whose name is `ada` (and every `notes_*` MCP
  tool call) writes with `source = "ada"`, and the server sets `ada_unreviewed = true` on the pages and
  blocks it creates or edits; clients clear it when a person edits the block. Other API tokens write with
  `source = "api"` and no badge. A REST/MCP call is one transaction: if any part fails (e.g. an unknown
  option on the third value), nothing is saved. `Idempotency-Key` is remembered per device and endpoint
  for 30 days, in the same transaction as the write; failed requests are not remembered.
- **2026-12-11, Phase 1 server agent — REST/MCP names.** Pages, databases, properties, options and views are
  matched by id or by exact, case-insensitive name (no prefix guessing: Notes titles are often prefixes of
  each other); a page may also be named by title path `Parent/Child`. Zero matches → `not_found` (404) with
  the closest names; several → `ambiguous` (409). `candidates` are given inside `error` (like Calm Time) and
  also at the top level of the body (as §10 shows). Unknown select/status options are an error, never
  created. A database is created by `POST /v1/notes/pages` with a `properties` list (the title column
  "Name" is added, plus a "Table" view); `notes_create_page` takes the same list. Status options default to
  Not started / In progress / Done (first = todo, last = done, the rest doing). Query `cursor` is an offset.
  The daily note lives in the database titled "Journal" (made on first use, with a "Date" property); the
  row's title is like "Fri 11 Dec 2026" and its `journal_date` is the ISO day.
- **2026-12-11, Phase 1 server agent — search.** Postgres uses `to_tsvector('simple', …) @@ to_tsquery`
  with every word as a prefix (`garden:*`), computed per query without a GIN index (fine at single-user
  scale; add one if it gets slow); SQLite uses `LIKE` per word. Every word must match the title, the
  block text or the row's property values (text/url/email/phone/number/option names). Title hits first,
  then most recently edited. A row's searchable property text is refreshed when the row is written, so
  renaming an option shows up in search only after the row is next edited. Trash lists pages deleted in
  the last 30 days, except rows deleted together with their database (they come back with it).
- **2026-12-11, editor agent — engine and model.** The editor uses ProseMirror directly (Tiptap's own
  layer adds nothing we use). The document is flat: `title` then one node per block, each carrying its
  `id`, `depth` and the row's `attrs` verbatim; a block's parent is the nearest earlier block one level
  shallower. Node names equal the §5 block types. Some state is local and never synced: a toggle's
  open/closed state (closed when a page loads, open when a toggle is just made), a Mermaid block's
  "show source" switch, and a page link's cached title.
- **2026-12-11, editor agent — host interface.** This is §12 as written, plus three extras:
  - optional `host.resolvePage(id)`, so mentions and page links can show a live title;
  - `handle.flush()`;
  - `handle.view`, the ProseMirror view, for tests and debugging.

  Patches are debounced: 300 ms after typing stops, but no more than 2 s apart. They also go out on blur,
  on destroy, and before `applyRemote`. A remote row for the block holding the caret waits until the caret
  leaves that block. If the block was edited after the row arrived, the waiting row is dropped; the local
  edit wins, and the server's conflict rules settle it.
- **2026-12-11, editor agent — blocks.**
  - **Linked views:** a `linked_view` block's `config` also stores the view `type` ("table" by default),
    so the host knows which renderer to use.
  - **Files:** a `file` block shows "File" plus a short hash, because its attrs hold only the asset.
  - **Tints:** the palette is grey, brown, orange, yellow, green, blue, purple and red; tokens.json has
    none of its own.
  - **Gutter glyphs:** the gutter uses ☐/☑ for to-dos, as the spec has them, not the mockup's [ ]/[x].
    The other new glyphs are ▤ file, ↗ bookmark, → page link and ≡ table of contents.
  - **Pasting:** Markdown is imported with the same rules the `markdown.json` vectors test. A bare URL
    pasted on an empty line becomes a bookmark.
- **2026-12-11, editor agent — keys.** The editor binds ⌘B, ⌘U, ⌘E (code), ⌘⇧X (strike), ⌘⇧↑/↓ (move)
  and Tab/⇧Tab. It leaves ⌘I and ⌘K to the app, because the mockup uses them for the inspector and the
  palette. The mockup also shows ⌘B as "Backlinks"; in the editor it means bold, and the app should pick
  another key for backlinks. j/k move between blocks only once a block is selected with Esc.
- **2026-12-11, editor agent — Android WebView bundle.** `dist/editor-webview.js` (IIFE) and
  `editor-webview.css` (the fonts are inlined, so no other files are needed). Mermaid is shipped
  separately as `dist/editor-mermaid.js` and loaded with a script tag only when a Mermaid block first
  renders. The bridge is JSON strings:
  - Kotlin → JS, through `window.calmEditor.receive(json)`: `init` (`page`, `blocks`, `theme`,
    `assetUrlTemplate`, e.g. `…/{sha256}`), `applyRemote`, `setTheme`, `focusBlock`, `flush`, `response`.
  - JS → Kotlin, through `window.CalmBridge.post(json)`: `ready`, `mutations`, `openPage`, and `request`
    for `uploadFile`, `searchPages` and `fetchBookmark`, each matched to its answer by `requestId`.

  Linked views appear as a placeholder card in the WebView (no host renderer).
- **2026-12-11, Mac agent — local store and outbox.** The Mac keeps a page's property values as one JSON
  `props` column (on the wire they are flattened to `prop:<id>`). The outbox holds one entry per row:
  later edits merge into it, keep its first `base_version`, and get a fresh `mutation_id`; an answer to an
  older mutation id doesn't remove the entry (the newer edit is still waiting). A row never acknowledged by
  the server (`version` 0) is always sent whole. A local page delete tombstones only the page row and
  sends one delete; the server's cascade comes back in `extra_rows`. A local restore (Trash) brings back
  the same-stamp group locally at once, like the server does, without extra outbox entries. Pairing with a
  *different* server than before re-queues every live row as new.
- **2026-12-11, Mac agent — sync triggers.** Push 1.5 s after the last local change, when the window loses
  focus, at start, every 5 minutes, and when the SSE stream says the cursor moved. A 401 unpairs the Mac
  (notes stay).
- **2026-12-11, Mac agent — UI choices.** No sample data in a new install. Templates are not in the tree:
  they are listed in ⌘K ("New from template: …") and in a database's "New ▾" menu. ⌘D uses the Journal's
  first template if there is one. Backlinks are ⌘⇧B (⌘B is bold). The page's meta line ("in ■ Calm Notes ·
  ⌗ Tasks · created … · n words") sits above the title, because the title is the editor's first line. A
  database row shows in the tree only if it also has a placement. An empty linked-view config shows the
  database's first saved view. The selected view per database is remembered per Mac (localStorage).
  (Calendar/timeline views: see the Phase 3 entry below.) Bookmark preview images are not loaded
  (the app's CSP only allows its own files); the card shows title, description and site. Paper reaches
  into the editor by pointing the editor's `--calm-*` variables at the theme's colours.
- **2026-12-11, Mac agent — search index.** FTS5 indexes a page's title and its blocks' plain text
  (mentions as the mentioned page's title at index time). Renaming a page doesn't reindex pages that
  mention it until they are next edited (Settings → "Rebuild search index" does all). Phase 3: property
  values are indexed too — text, select/multi-select option names, numbers, a date's start and end, and
  the titles of related rows (as of index time).
- **2026-12-12, Phase 3 Mac agent — calendar and timeline (#30).** Both live in the editor package as
  framework-free components (`createCalendarView`, `createTimelineView`; the webview bundle exposes them as
  `window.calmViews`), so Android reuses them. Weeks start on Monday; day maths is done in UTC so DST never
  moves a day. Calendar: month and week; the mode and month shown are per window, not saved. It uses the date
  property's own range (`end_property` is ignored); a row on several days shows on each day, dashed; a cell
  shows 4 then "+N more"; double-click a day = new row dated that day. Timeline: the end comes from
  `end_property` if set, else the date's own end; when `end_property` is set, a drag makes the start date a
  single day and writes the end there. A bar is never shorter than one day. Drags keep a date's time of day
  and time zone. Clicking an empty track gives an undated row a one-day date. Scale (`timeline_scale`) is
  saved on the view: day = 7 weeks, week = 26 weeks, month = 13 months around the anchor. Bars too short for
  their title show it after the bar. Signal orange only marks today (calendar number, timeline line).
- **2026-12-12, Phase 3 Mac agent — linked views.** `renderLinkedView(el, attrs, update)` gains a third
  argument; a linked view's "⚙ view" edits its own type, filter, sort and date property, saved into the
  block's `attrs.config` (a normal block edit that syncs). Picking a type on a view with an empty config
  starts from the database's first view.
- **2026-12-12, Phase 3 Mac agent — formulas, relations, rollups (#31).** A property dialog makes and edits
  them; a property's type can't be changed after it's made, and names must be unique within a database
  (formulas find properties by name). A formula that doesn't parse or errors on a previewed row can't be
  saved. A relation's reverse column is shown on the other database as a synthetic, read-only property with
  id `rev:<relation id>` (never stored or synced). A rollup may read through that reverse side: its
  `relation_property_id` is then `rev:<relation id>`. A rollup of a rollup isn't followed (reads empty).
  `percent_checked` shows as a percentage. The Mac loads the other databases a
  view needs when it opens (no cache).
- **2026-12-12, Phase 3 Mac agent — filter as text.** Focus the sentence and press "/" to type it: `where
  <property> <op> <value> and|or …` with brackets for groups, then `sort <property> asc|desc|↑|↓, …`.
  Property names are matched longest-first (case-insensitive); ops are the sentence's own words plus
  `= != ≠ > >= ≥ < <= ≤`; values with "and"/"or" in them go in quotes; dates are YYYY-MM-DD or the relative
  words (today, next week …); mixing and/or in one group without brackets is refused with a message. The
  sentence wraps between conditions only (a "(" stays with its first condition, "+ )" with the last).
- **2026-12-12, Phase 3 Mac agent — conflict copies (#32).** The copy shows "≠" in the gutter and a quiet
  "conflict copy ▾" with: keep this = the copy's text goes into the original block (keeping the original's
  id, place and children) and the copy is deleted; keep that = the copy is deleted; keep both = the copy's
  `conflict_of` is cleared. Hovering a choice marks the original (struck through = will be replaced).
- **2026-12-12, Phase 3 Mac agent — import and export (#33).** All on the Mac, no server. CSV import: comma,
  semicolon or tab (guessed from the first line); RFC 4180 quoting; a BOM is dropped; blank lines skipped.
  The column called Name/Title (else the first) becomes the row title; for a new database the title
  property takes that column's header. Types are guessed (number, checkbox, date, url, email, select,
  multi-select, else text) and can be changed per column in the preview; columns whose names match existing
  properties fill those. Slashed dates are read day-first (d/m/yyyy); "14 Dec 2026" and "December 14, 2026"
  (Notion's form, with optional time and "→ end") work too. Imported rows get `source: "import"`. CSV export
  is UTF-8 with a BOM and CRLF, the view's visible columns in order, values as shown (option names, related
  titles, rollups). Page export: Markdown = the page and its subpages (by placements; a page shown twice is
  written once) as `Title.md` with subpages in a `Title/` folder, the canonical block Markdown, a row's
  properties as "Name: value" lines under the title, links between exported pages made relative, assets
  copied to `assets/`, databases also as `Title.csv`. HTML = one standalone file with images inlined. PDF =
  the same HTML printed through the macOS print panel (its "Save as PDF"). Files go to ~/Downloads (a
  taken name gets " 2") and Finder reveals them; no save dialog (that needs the dialog plugin).
- **2026-12-11, Phase 3 server agent — page snapshots (#35).** Snapshots live in the server-only table `notes_page_snapshots` (Alembic `0003`). Each one holds the page row and its live blocks exactly as devices pull them, plus `title`, `block_count` and `reason` (`idle` / `before_restore`); never synced. Taken inside `sync.apply_mutation` (sync push, REST and MCP alike) just before an upsert to a page's `pages` row or any of its blocks, or a delete of a live page or block, when the page has been quiet 10 minutes (page row `updated_at`, its blocks' `updated_at` incl. deleted, and its newest snapshot all ≥10 min old — the newest snapshot limits it to one per quiet spell). A block moved to another page counts for both pages; brand-new pages (no live blocks, empty title) and trashed pages get none; a database delete's cascade doesn't snapshot rows. Kept 90 days; pruned whenever a snapshot is written and at the start of every sync push. API: `GET /v1/notes/pages/{page}/snapshots` (id incl. trashed, or title; newest first), `GET /v1/notes/snapshots/{id}?format=markdown|blocks`, `POST /v1/notes/snapshots/{id}/restore` (honours Idempotency-Key); `calm-admin notes-snapshots <page id or exact title>`, `calm-admin notes-restore <snapshot id>`. No browsing UI or MCP tool. A restore first saves the current state (`before_restore`, returned as `undo_snapshot_id`), then writes the page back as ordinary mutations: title, icon, cover, cover_position, full_width set back; property values set back and values set since cleared; every saved block upserted parents first (deleted ones revived); live blocks not in the snapshot deleted; a trashed page comes back. It does not touch placements, favourites, the page's kind fields, `source`, or a database's rows/properties/views. A restore with Ada's token marks blocks `ada_unreviewed`.
- **2026-12-12, Phase 4 Android agent — evaluator, outbox and sync on the phone (#36, #38).** The query and
  formula evaluator, position keys and board/calendar/timeline item rules are ported to Kotlin
  (`android/.../core/`) and run the shared vectors on the JVM, instead of asking the WebView to evaluate (a
  database screen then needs no WebView, and filters work before any page has loaded). The writer mirrors the
  Mac's `mutation.rs`: a row new to the server (version 0) always resends its whole row; a delete tombstones
  only the page row; restoring a page brings back the rows deleted in the same stamp. 401 unpairs and keeps the
  notes; pairing with a different server resets the cursor and re-queues every live row (as on the Mac). Sync
  runs at launch, on resume, 1.5 s after the last edit (plus a WorkManager one-time job 10 s later as a safety
  net), every 15 min (WorkManager, network required) and on SSE nudges while the app is visible. Search uses a
  Room FTS4 table (title + block text + property values), title hits first. The default server is Tower's
  Tailscale HTTPS address (`tailscale serve`), so no cleartext exception is needed for it.
- **2026-12-12, Phase 4 Android agent — editor bridge additions (#37).** The native keyboard toolbar needs two
  messages spec §12 didn't have, added to the editor's WebView entry (`editor/src/bridge-commands.ts`):
  Kotlin → editor `{"type":"command","name":"turnInto"|"indent"|"outdent"|"moveUp"|"moveDown"|"undo"|"redo",
  "blockType"?,"data"?}`, and editor → Kotlin `{"type":"selection", blockId, blockType ("title" in the title),
  canIndent, canOutdent, canMoveUp, canMoveDown}`, sent when any of those change. The toolbar is the mockup's
  `¶ H ☐ • ⌗ | ⇥ ⇤ ↑ ↓ ⋯`: ⌗ is the numbered list; H cycles heading 1 → 2 → 3 → text; tapping the active type
  turns the block back into text; ⋯ holds quote, callout, toggle, code, divider, picture, undo, redo. The
  toolbar shows only while the keyboard is up. Pictures (toolbar ⋯ or the page's ⋯) come from the system
  photo picker, are stored in the asset cache and get an `assets` row, then `turnInto image` with
  `{asset, caption: [], width: null}`; the next sync uploads the file before the block. The WebView serves the
  bundle and pictures from `https://appassets.androidplatform.net` (asset URL template
  `…/notes-assets/{sha256}`: the cache, else one download from the server which is then cached); nothing loads
  from the internet, and tapped links open in the browser. Bookmark cards for pasted links are fetched by the
  phone (title, description, image URL and site from Open Graph / `<title>`), never by the server.
- **2026-12-12, Phase 4 Android agent — database screens (#38).** A database opens on its first saved view;
  the tabs switch views (which view is open isn't saved). Table, list and gallery views show as a list of rows
  with their first values as chips (the view's `visible` list if set). A board splits by `board_property`,
  else `group_by`, else the first status, else the first select property (as the Mac); without one it says so.
  One column fills the screen, swipe between columns; long-press a card to move it to another column; "+ New"
  in a column makes a row with that value. Calendar and timeline are the editor package's components in a
  WebView (`assets/editor/views.html`, `compact` on), with the Mac's rules (calendar ignores `end_property`;
  drags keep times and zone; timeline scale saved on the view; tapping a day isn't wired — double-tap = new
  row, as double-click on the Mac). Properties, views and filters are edited on the Mac; the phone edits row
  values (select, status, multi-select, checkbox, date as YYYY-MM-DD, number, text, url, email, phone) and
  shows relations, formulas, rollups and times read-only.
- **2026-12-12, Phase 4 Android agent — capture, share, widget (#39).** Share (text, links, one or more
  pictures) and the "Quick capture" shortcut / widget "+" open the same capture screen: today's note by
  default, or any page found by search (appended at its end), or a database (a new row titled by the link's
  title or the first line). A message that is only a link becomes a bookmark block; other text becomes
  paragraphs split at blank lines; pictures become image blocks. The widget shows today's note's title and
  first lines; it only reads (it never creates the daily note — tapping it does). It refreshes after every
  local edit, after a sync that changed something, and every 30 minutes.
- **v0.1.1 fixes.** (1) Ada's REST/MCP database query refuses a filter op the property type doesn't support,
  an unknown relative date, or a bad `in_group` value with a 400 naming the valid choices (the query engine
  itself still skips unknown conditions, so a half-built filter in the app never hides every row). The MCP tool
  description lists the real ops and relative dates; there is no `is_within`: `is` with a relative value means
  "within". (2) A Status option made on the Mac (in a cell or by CSV import) joins the "todo" group;
  removed options leave their group. (3) The editor binds ⌘⇧I (italic) and ⌘⇧K (open the toolbar's link
  field on selected text), since ⌘I and ⌘K belong to the app; the toolbar tooltips say so.
- **2026-12-19, Meridian rebuild agent — the suite look replaces Switchboard.** §13 now describes
  Meridian; Switchboard/Paper, the theme picker and the stored theme setting (Mac and Android) are gone.
  Older entries above that mention signal orange, Geist, inverted selection, the command strip or the
  inspector describe the earlier look: read them as peach, Inter, the peach tint, the ⌘K footer plus
  toasts, and the page's right panel. The type gutter's glyphs are hidden except on the block being
  edited (the bar is peach); Ada's "a" marks stay. Option glyphs are no longer drawn in views or filters
  (colours carry the meaning); they are still stored. Editor bridge gained `toggleMark` (b/i/u/s/c) and
  `insertText`, and `selection` messages carry `marks`, for the Android keyboard bar.
