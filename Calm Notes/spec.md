# Calm Notes — build spec (the shared contract)

Status: ready-for-agent

Design reasoning: `.scratch/calm-notes/design-read.md`. Order of work: `.scratch/calm-notes/build-plan.md`.
Look: **Switchboard** (`.scratch/calm-notes/ui-concepts.md`, mockups in `.scratch/calm-notes/mockups/*.html|png`;
the mockup HTML is the visual reference — match it).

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

Not synced (per device): expanded/collapsed tree nodes, window state, selected view per database, theme choice.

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
nesting). Features: everything in §5, the Switchboard **type gutter** (¶ H1 H2 H3 • 1. ☐ ▸ ” ! — ``` ◇ ▣ ⌗),
slash menu (grouped, filterable, keyboard), block drag handle, ⌘⇧↑/↓ move, Tab/⇧Tab nest, markdown input
rules, inline toolbar on selection, `@` mentions, paste of Markdown/HTML, code highlighting (Shiki or
highlight.js, themed), Mermaid preview under the source (rendered lazily), image upload/paste/drop,
bookmark on pasted bare URL, conflict-copy styling, Ada `a` badge in the gutter. Also exports the formula
engine and filter/sort evaluator (`query.ts`) used by views on both platforms. Unit tests with vitest
(including the shared vectors) and a demo page (`npm run dev`) with mock host.

## 13. Look (Switchboard theme)

Add theme `switchboard` to `design/tokens.json` (default for Calm Notes; Paper selectable):
day = background `#EFE9DF`, band `#E5DDD0`, surface `#F7F3EB`, ink `#1A1A1A`, ink-secondary `#5E584D`,
hairline `#D3C9B6`, accent `#FF5A1F` / accent-strong `#C93D08`; night = Instrument's night values.
Fonts Geist Sans (UI + body 15px) and Geist Mono (numbers, dates, gutter, command strip). Signal orange only
for "live": the focused block's gutter bar, the active cell, a sync in flight. Selection is inverted ink.
Layout per mockup: tree (≈250px) · editor (720px max) · inspector (≈290px, ⌘I) · command strip (bottom,
context shortcuts, ⌘K opens upward from it).

## Decisions made while building

(append here: date, who, decision, why)
