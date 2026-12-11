# Calm Time — overnight prototype spec

Status: ready-for-agent

The design and build plan live in two Claude Docs (the user's): "Calm Time — design read and
UI concepts" and "Calm Time — build plan". This file is the part of them the prototype builds,
plus the exact contract the server and the Mac app share. If this file and the docs disagree,
this file wins for the prototype.

Scope for the prototype: build-plan **Phase 1 (server + MCP for Ada)** and **Phase 2 (Mac MVP)**,
core parts only. Not in scope: Android, Mac activity tracking (Phase 3), live share links,
invoices, Tower deployment.

The user is new to Python, TypeScript and Kotlin and is learning through this build: write
clear module-level comments explaining *why*, like the Calm Calendar code does.

Do NOT modify anything under `Calm Calendar/`, `design/`, or `docs/`. Copy from them instead.
Do NOT commit to git. Do NOT install system services (no Postgres/Docker installs).

---

## 1. Folders

```
Project Calm/
├── calm-server/                 Python 3.13+, FastAPI, SQLAlchemy 2, uv-managed
│   ├── pyproject.toml
│   ├── app/main.py              FastAPI app; mounts routers and /mcp
│   ├── app/core/                db engine/session, settings, auth (device tokens), sync engine
│   ├── app/time/                models.py, rules.py, routes.py, reports.py, mcp.py, schemas.py
│   ├── tests/                   pytest; MUST run the shared test vectors
│   └── README.md                how to run, create a token, connect Ada
└── Calm Time/
    ├── shared/test-vectors/timer.json   rule cases the server (pytest) AND Mac Rust tests run
    └── mac/                     Tauri 2 + SvelteKit (Svelte 5) + TypeScript, like Calm Calendar/mac
```

## 2. Data model (field names are identical everywhere: Postgres/SQLite, sync JSON, Rust, TS)

Every row: `id` (UUID string, made by the client), `version` (int, server bumps on every change),
`created_at`, `updated_at` (ISO 8601 UTC with `Z`), `deleted_at` (null or ISO; tombstone).
Server rows also have `change_seq` (int, server-wide counter) and `owner_id` (always "me").

Sync table names and their fields:

| table | fields |
| --- | --- |
| `clients` | name, rate_cents (int or null), archived (bool) |
| `projects` | name, glyph (one of `● ■ ▲ ◆ ○ □`), colour (hex, e.g. `#7A8B6F`), client_id (or null), billable_default (bool), fee_type (`hourly`/`fixed`), rate_cents (or null), fixed_fee_cents (or null), estimate_minutes (or null), active (bool) |
| `tasks` | project_id, name, rate_cents (or null), estimate_minutes (or null), done (bool) |
| `tags` | name, colour (or null) |
| `entries` | start_at (ISO UTC), stop_at (ISO UTC or null = running), timezone (IANA, where it was tracked), description, project_id, task_id, tag_ids (JSON array of ids), billable (bool), rate_cents_snapshot (int or null), source (`mac_timer`/`android_timer`/`manual`/`ada`/`split`/`api`), device_id (or null), stopped_by (null/`user`/`conflict`/`idle`) |
| `favourites` | description, project_id, task_id, tag_ids, billable, sort_order (int) |
| `settings` | single row with id `"settings"`: currency (`"AUD"`), default_rate_cents (10000), week_start (1 = Monday), home_timezone (IANA), idle_minutes (5), rounding_minutes (0 = off), long_timer_hours (3), daily_goal_minutes (480), weekly_goal_minutes (2400) |

Server DB: SQLAlchemy with `DATABASE_URL`; default `sqlite:///./calm.sqlite3` for local dev,
Postgres URL on Tower later. Use portable types only (JSON columns, Text timestamps or
DateTime(timezone=True) — be consistent). Money is always integer cents. Durations are never
stored; they are computed from timestamps.

## 3. Time rules (server `app/time/rules.py`; Mac `src-tauri/src/rules.rs`)

Both implementations must pass `Calm Time/shared/test-vectors/timer.json`.

- **R1 One running timer.** After any entry is saved with `stop_at = null`, while more than one
  live (not deleted) entry is running: build the *chain* = live running entries plus live
  entries with `stopped_by = "conflict"`, sorted by (`start_at`, `id`), cut after the last
  running one. Each entry in the chain except the last gets `stop_at` = the next chain entry's
  `start_at` and `stopped_by = "conflict"`; a conflict stop only ever moves earlier, never
  later. Entries stopped by the user or by idle are never touched. Result: exactly one running
  entry (the latest-started), no time lost, order of arrival irrelevant. (Revised overnight:
  counting only running entries fails the "three running timers out of order" vector.)
- **R2 Stop time comes from the device.** `stop_at` is whatever the client sent. Reject (`invalid`)
  `stop_at < start_at`.
- **R3 Rate.** Effective hourly rate for an entry: task.rate_cents → project.rate_cents (only if
  project fee_type is `hourly`) → client.rate_cents → settings.default_rate_cents. The first
  non-null wins. `rate_cents_snapshot` is set when an entry is stopped (or created already
  stopped) if it is null. Fixed-fee projects: snapshot stays null; earnings for those come from
  the fee, not per entry.
- **R4 Earnings of an entry** = billable ? round(duration_seconds × rate / 3600) : 0 (cents;
  half rounds up). Running entries use `now` for the end.
- **R5 Day of an entry** = the local date of `start_at` in the entry's own `timezone`. Weeks run
  Monday–Sunday.
- **R6 Rounding** (reports only, never stored): when `rounding_minutes` > 0, each entry's
  duration is rounded to the nearest multiple (half up) before summing.
- **R7 Overlaps** are allowed and reported (`overlaps_with: [ids]` in REST/UI), never fixed
  automatically.

## 4. Sync protocol

> **Update 2026-12-11:** merged into the suite server. Calm Time's sync now lives at
> `/v1/time/sync/push` and `/v1/time/sync/pull` (the Calendar keeps `/v1/sync/*`); devices and
> tokens are the Calendar's (pairing code or `uv run calm-admin add-device`); no dev token;
> errors use `"kind"` instead of `"code"`; port 8787. See `calm-server/README.md`.

Auth: `Authorization: Bearer <token>`. Tokens are per device, stored hashed (sha256) in the
shared `devices` table.

`POST /v1/sync/push`
```json
{ "mutations": [
  { "mutation_id": "uuid", "table": "entries", "row_id": "uuid",
    "op": "upsert" | "delete", "base_version": 0,
    "fields": { "...": "changed fields only; ALL fields when the row is new" } } ] }
```
→ `{ "results": [ { "mutation_id": "...", "status": "applied" | "duplicate" | "rejected",
"error": null | "message", "row": { full row incl. version, change_seq } } ] }`

- Mutations apply in order. `mutation_id`s are remembered 30 days: a repeat returns
  `duplicate` and changes nothing (safe retries).
- Upsert of an existing row applies only the given fields (field-level merge). If
  `base_version` ≠ the row's current version, the overwritten field values are stored in an
  `entry_history`/`row_history` table first (the losing side, restorable later).
- Delete sets `deleted_at` (tombstone) and bumps version.
- After the batch, R1 runs; rows it changes get new versions/change_seq too.
- Every change bumps `version` and sets `change_seq` from a server-wide counter.

`GET /v1/sync/pull?since=<cursor>` → `{ "cursor": <int>, "changes": [ { "table": "...", "row": {...} } ] }`
— every row with `change_seq > since`, tombstones included, ordered by change_seq. Limit 1000
per page; include `"more": true` when there are more.

`GET /v1/health` → `{ "ok": true }` (no auth).

## 5. REST endpoints for Ada and scripts (`/v1/time/...`, all need auth)

Entries in REST/MCP responses are "rich": the raw fields plus `project` `{id,name,glyph}` or
null, `task` `{id,name}` or null, `tags` `[{id,name}]`, `duration_seconds`, `duration` ("2:15"),
`earnings_cents`, `earnings` ("A$225.00"), `running` (bool), `day` (YYYY-MM-DD per R5).

| Method + path | Notes |
| --- | --- |
| GET /v1/time/timer | `{ "running": rich entry or null }` |
| POST /v1/time/timer/start | body: description, project (name or id), task, tags (names or ids), billable (default from project), started_at (optional ISO), tz (optional). Creates entry (source `api` or `ada`), runs R1; returns `{ "entry", "stopped": rich entry or null }` |
| POST /v1/time/timer/stop | body: stopped_at (optional). 404-style error if nothing running |
| GET /v1/time/entries | query: date (`today`/`yesterday`/YYYY-MM-DD) or from/to (dates, inclusive), project, task, tag, client, billable, q, tz; returns `{ entries: [...], total_seconds, total, billable_seconds, earnings_cents, earnings }` |
| PUT /v1/time/entries/{id} | create-or-replace (idempotent) |
| PATCH /v1/time/entries/{id} | partial edit; DELETE → tombstone |
| POST /v1/time/entries/{id}/split | body: at (ISO) → two entries |
| POST /v1/time/entries/{id}/continue | starts a new running entry with the same details |
| GET /v1/time/entries/recent | distinct recent (description, project, task, tags, billable), max 10 |
| GET/POST/PATCH/DELETE /v1/time/projects, /tasks, /clients, /tags | projects include `tracked_seconds` and `estimate_minutes` progress |
| GET /v1/time/resolve?project=calm | `{ "matches": [...] }` case-insensitive, prefix/contains |
| GET /v1/time/reports/summary | from, to, group_by (`project`,`task`,`tag`,`client`,`day`; comma list for 2 levels), filters as entries, `format=csv` → CSV |
| GET /v1/time/reports/weekly | week=YYYY-MM-DD (any day in it): hours per day × project grid |
| GET /v1/time/goals | daily/weekly goal progress + current streak (consecutive Mon–Fri days meeting daily goal) |

Relative dates resolve in the `tz` query param when given, else `settings.home_timezone`.
Errors: JSON `{ "error": { "code": "not_found|invalid|ambiguous|unauthorized", "message": "...",
"candidates": [ {id,name} ] } }` with matching HTTP status. Name arguments that match more
than one item → `ambiguous` with candidates; no match → `not_found` with the closest names.
Never auto-create projects or tags from a name.

## 6. MCP server for Ada (`app/time/mcp.py`, mounted at `/mcp`, streamable HTTP)

Use the official `mcp` Python SDK (FastMCP). Same bearer-token auth as REST. Tools call the
same functions as the REST routes (no duplicated rules). Descriptions are written for an agent.
Each tool takes an optional `tz` (Ada passes the Mac's current zone). Entries made via MCP get
`source = "ada"`.

`time_status(date?, tz?)`, `time_start_timer(description, project?, task?, tags?, billable?, started_at?, tz?)`,
`time_stop_timer(stopped_at?)`, `time_log_entry(description, project?, task?, tags?, billable?, date?, start?, end?, duration_minutes?, tz?)`
— with only date + duration, place it right after that day's last entry, or at 09:00 local if
the day is empty, and say where it went — `time_list_entries(date?, from?, to?, project?, tag?, text?, limit?, tz?)`,
`time_update_entry(id, fields)`, `time_delete_entry(id)`, `time_list_projects(include_archived?)`,
`time_list_tags()`, `time_report(from, to, group_by?, project?, tag?, tz?)`, `time_goals(tz?)`.

## 7. Mac app (`Calm Time/mac`)

Start from Calm Calendar's Mac app as the pattern (copy, don't import): `src-tauri` with
rusqlite (bundled) + numbered migrations, one `mutation` writer that also fills an `outbox`,
`commands.rs` for `invoke`, `error.rs` with `{kind,message}`, `src/lib/api.ts` as the only
UI→Rust door with a browser mock fallback, the tokens build script (reads
`../../design/tokens.json` → `src/lib/styles/tokens.css`), global.css, bundled fonts
(@fontsource Literata + Atkinson Hyperlegible). Identifier `app.calm.time`, product name
"Calm Time", dev port 1430 (Calendar uses 1420) and HMR 1431.

### Rust side owns
- Local SQLite (same tables as §2 + `outbox` + `sync_state(cursor)`), the R1–R6 rules
  (`rules.rs`, tested against the shared vectors), all writes through `mutation.rs`.
- **Sync** with the server: settings `server_url` + `token` (stored locally; empty = local-only
  mode, app fully works). Push outbox, then pull, every 30 s, after each local change (2 s
  debounce) and on demand. Apply pulled rows (server wins for synced fields; keep unsent local
  edits in outbox). Show status: "Synced 10:42", "Offline — 3 changes waiting", "Local only".
  Use `reqwest` (rustls) on a background thread / tokio task.
- **Menu-bar (tray) item**: title `● 1:42 Calm Time API` while running (minutes only, updated
  once a minute and on change), `○ Calm Time` when idle. Menu: Stop / Start last, the last 5
  entries (click = continue), Open Calm Time, Quit. Closing the window keeps the app in the
  menu bar.
- **Global hotkey ⌃⌥Space** (tauri-plugin-global-shortcut): if running → stop; else show and
  focus the window with the quick-start field focused.
- **Idle detection** (macOS `CGEventSourceSecondsSinceLastEventType`, via FFI to
  CoreGraphics; no permission needed): when a timer started on this Mac (source `mac_timer`
  or `ada`) is running and input has been idle ≥ settings.idle_minutes, remember the idle
  start; when input resumes, emit an event to the UI which shows a panel:
  "Away 10:12–10:41 (29 min)" with **Discard idle time** (stop entry at idle start, start a
  new one now with same details), **Keep**, **Stop at 10:12**.
- **Reminder** notifications (tauri-plugin-notification): timer running ≥ long_timer_hours.

### UI (Paper concept, see wireframes below)
- Layout: Calendar-style sidebar (Timer, Reports, Projects, Tags, Settings; "This week
  31:20 / 40h"; project list with glyphs), collapsible with `\`.
- **Timer home**: description field + `@project /task #tag $` pickers on the running timer;
  the big number in Literata, tabular figures, ~72px, `h:mm`, updated once a minute (no
  seconds; no animation); a hairline under it filling toward the daily goal ("5:10 of 8:00
  today"); "since 09:58 · A$71 so far" when billable. Accent colour ONLY on the running dot
  and "today". When nothing runs: one big "What are you working on?" line; Enter starts;
  favourites and recent entries listed below as plain lines (click = start).
- Quick-entry grammar in the description field and ⌘K: free text, `@project` (fuzzy match
  existing), `/task`, `#tag`, `$` = billable; for manual entries a time phrase: `1h30`,
  `45m`, `9:00-10:30`, plus `yesterday` / `today`.
- **Entries list** under the timer: grouped by day (heading "Friday 11 December · today",
  day total right-aligned), each a ruled line: time range · description · glyph + project ·
  #tags (secondary ink) · € mark if billable · duration right-aligned (tabular). Overlaps
  show a small `↕` in the margin. Click → side panel editor (description, project, task,
  tags, billable, start, stop, date) with Split, Continue, Delete (Undo toast).
- **Manual entry**: `N` opens the editor for a new past entry.
- **Projects** screen: list + editor (name, glyph, colour, client name (create inline),
  billable default, hourly/fixed, rate, fixed fee, estimate hours, archive) with tracked vs
  estimate as "31 of 40 h" and a hairline progress bar. Tasks within a project (name,
  estimate, done). **Tags** screen: list, rename, colour, delete.
- **Reports**: range picker (this week / last week / this month / custom), totals line
  ("31:20 total · 24:05 billable · A$2,408"), bar per day in ink (solid/hatched/dotted per
  project rank — grayscale-safe), breakdown table by project → task (or by tag/client),
  "Export CSV" (save dialog via tauri-plugin-dialog + fs, or write to ~/Downloads and say so),
  Weekly timesheet grid (rows project/task, columns Mon–Sun, totals).
- **Settings**: server URL, token, "Sync now", status; currency (AUD), default rate (A$100/h),
  daily/weekly goals, idle minutes, rounding.
- Keyboard: ⌃⌥Space (global), ⌘K command/quick entry, S start/stop, N new entry, C continue
  selected, E edit selected, ⌘D split, T today, / search, \ sidebar, ⌘Z undo.
- Warm Night via `prefers-color-scheme` (tokens already do this). No shadows, gradients or
  cards; hairlines; selection inverted.
- First run seeds a few sample projects (Calm Time ■, Work ▲, Personal ●) and tags (#dev,
  #design, #admin) only when the local DB is empty and no server is configured. Seeded rows
  are normal rows (they sync once a server is set).

Wireframe — Mac Timer home:
```
┌──────────────┬─────────────────────────────────────────────────────────────┐
│ Calm Time    │  ● Calm Time API        ■ Calm Time  / Sync   #dev   €       │
│ ▸ Timer      │     1:42                                         Stop  ⌃⌥␣  │
│   Reports    │  ━━━━━━━━━━━━━━━━━━━━━━───────────────   5:10 of 8:00 today   │
│   Projects   │  since 09:58 · A$71 so far                                   │
│   Tags       │  Friday 11 December · today                           5:10  │
│   Settings   │ ─────────────────────────────────────────────────────────── │
│ THIS WEEK    │  09:58 –      ● Calm Time API    ■ Calm Time  #dev      1:42  │
│ 31:20 / 40h  │  09:00–09:55    Standup           ▲ Work                0:55  │
│ PROJECTS     │ ─────────────────────────────────────────────────────────── │
│ ■ Calm Time  │  Thursday 10 December                                 7:45  │
└──────────────┴─────────────────────────────────────────────────────────────┘
```
(Use "A$" for money; the `€` in the wireframe is just the billable mark — render it as `$`.)

## 8. Definition of done (overnight)

Server: `uv run pytest` green including every case in timer.json and a two-device sync test
(two simulated devices push running entries in both orders → same end state); `uv run
uvicorn app.main:app --port 8484` serves `/docs`; MCP tools listed by an MCP client test
(e.g. `mcp` SDK client in a pytest, or a script) and `time_start_timer` → `time_status` →
`time_stop_timer` works.

Mac: `cargo test` green (rules vs vectors, mutation/outbox, sync apply); `npm run check`
clean; `npm run tauri build -- --debug` (or `tauri dev`) produces a running app; with the
server running locally and a token configured, starting a timer in the app appears in
`GET /v1/time/timer`, and a timer started via REST appears in the app's menu bar within ~30 s.
