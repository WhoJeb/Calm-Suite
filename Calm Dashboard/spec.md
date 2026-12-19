# Calm Dashboard: build contract

This is the contract every piece of Calm Dashboard is built against. If code, issues or the plan disagree with this file, this file wins; change it first, then the code.

Background: `.scratch/calm-dashboard/design-read.md`, `build-plan.md`, `ui-concepts.md` and `mockups/` (in the main checkout). Look: **Meridian** (the suite's look, `.scratch/suite-meridian/mockups/07-dashboard-web.png` and `08-dashboard-phone.png`) is the default theme; **Lantern** (`mockups/lantern.png`), **Logbook** and **Telemetry** are switchable themes.

## 1. Shape

```
Calm Dashboard/
├── spec.md               this file
├── README.md             run, test, deploy
├── Dockerfile            multi-stage: node builds web/, python serves everything
├── server/               FastAPI app (Python 3.12+, uv, pytest), package `calm_dashboard`
│   ├── pyproject.toml, uv.lock, alembic.ini, alembic/
│   ├── src/calm_dashboard/
│   │   ├── config.py     env settings (§8)
│   │   ├── db.py         SQLAlchemy tables (§7)
│   │   ├── calm_client.py  HTTP client for calm-server (§3)
│   │   ├── sources.py    fetch + last-good cache per source (§4)
│   │   ├── shift.py      the shift engine: pure functions, no I/O (§5)
│   │   ├── snapshot.py   builds the shift snapshot (§6)
│   │   └── main.py       routes (§9) + serves web/build as static files
│   └── tests/            pytest; calm-server is faked (respx or a fake app), never called for real
├── web/                  SvelteKit + adapter-static + Vite + vitest (same stack as Calm Time/mac)
│   └── src/lib/themes/   one folder per theme (§10)
├── scripts/seed-demo.py  fills a *local* calm-server with the Friday demo data (§11)
└── deploy/               tower.sh, push-to-tower.sh (§12)
```

The dashboard talks to calm-server **only over its HTTP API** with its own device token. It never opens calm-server's database.

## 2. Words

- **Rollover hour** `R` (default 6): the local hour a day ends. The **shift day** D runs from D at R:00 to D+1 at R:00, local time.
- **Current shift**: the shift day containing *now*.
- **Active window**: from the earliest start of a counted (not held-out, rule §5.5) entry or timed calendar event in the shift, to `min(now, shift end)`. No entries or events → no active window → no gaps.
- **Gap**: a maximal stretch inside the active window covered by no entry (a running entry covers up to now), at least `gap_min_minutes` long (default 15).
- **Flag**: a fact the user should see that isn't a gap. Phase 1 has one kind, `long_timer`.
- **Commitment**: something the user means to do regularly, e.g. "Reading, 30 min a day": an *actual* side (a Calm Time project) and, from Phase 2, a *plan* side (calendar events whose title starts with a prefix).
- **Source**: one upstream (`time`, `calendar`, `notes`, `screen`). **Freshness**: a source's state (§4).
- **Shift snapshot**: the one JSON object the backend computes and every theme draws (§6).

## 3. What the dashboard reads from calm-server

All requests send `Authorization: Bearer $CALM_SERVER_TOKEN`; timeout 1.5 s each; no retries within a request.

| Source | Call | Used for |
| --- | --- | --- |
| time | `GET /v1/time/settings` | `home_timezone`, `week_start` (1=Mon), `daily_goal_minutes`, `weekly_goal_minutes`, `long_timer_hours`, `currency` |
| time | `GET /v1/time/timer` | running entry |
| time | `GET /v1/time/entries?from=YYYY-MM-DD&to=YYYY-MM-DD&tz=…` | entries (dates are whole local days; fetch every date the needed shifts touch, then clip) |
| time | `GET /v1/time/projects`, `/tasks`, `/clients` | names, colours, glyphs, `estimate_minutes`, `billable_default`, rates |
| calendar | `GET /v1/calendar/events?from=ISO&to=ISO&tz=…` (new, §13) | events |
| notes | `GET /v1/notes/home?limit=5` (new, §13) | pinned + recent pages |

Read the real response shapes from calm-server's code (`calm-server/src/calm_server/time/routes.py`, `service.py`) and its tests, not from memory. Entries carry `duration_seconds`, `billable` and `earnings_cents`; use the server's billable and earnings values rather than recomputing rates.

History: the snapshot needs the current week (for totals) and up to 90 shift days back (for best streaks and "last tracked"). Fetch the week on every snapshot; fetch the 90-day history at most every 10 minutes and keep it in memory.

## 4. Sources, cache and freshness

Each source is fetched independently. The **raw** upstream responses are cached (not the computed snapshot), so the computations always run on the best data available:

- Success → upsert `panel_cache(source, payload, fetched_at)`; state `live`.
- Failure (timeout, connection error, 5xx) → use the cached payload; state `stale`, `as_of = fetched_at`, `error` = a short human string ("couldn't reach calm-server"). No cache → state `unavailable`, data empty.
- Upstream answers 404 for the endpoint, or the source is switched off in settings → state `not_connected` (used for calendar and notes until their endpoints exist on Tower, and for `screen` always until Phase 5).

One failing source never fails the snapshot. `GET /api/snapshot` returns 200 whenever the dashboard itself is up.

## 5. The shift engine (`shift.py`)

Pure functions: inputs are plain data (entries, events, settings, `now`, tz), outputs are plain data. All test fixtures pass `now` explicitly.

0. **Running time is measured against the dashboard's own `now`** (which may be faked), never against calm-server's `duration_seconds` or the timer's elapsed, which use the server's real clock.
1. **Time zone**: the `tz` query parameter from the browser (its `Intl` zone), else the dashboard setting `tz_override`, else Calm Time's `home_timezone`.
2. **Clipping**: an entry or event crossing a shift boundary is clipped to the shift; only the part inside counts.
3. **Totals**: `tracked` = clipped seconds of entries in the shift (a running entry counts up to now), excluding held-out entries (rule 5). `billable` and `earnings_cents` scale the server's values by the clipped fraction.
4. **Gaps**: as defined in §2. `untracked` = sum of gap seconds. Mark the longest gap `longest: true` (earliest wins on a tie). For each gap, list what overlapped it: calendar events (title + seconds) and, when `screen` exists, screen-time apps (name + seconds).
5. **Long timers**: a *stopped* entry longer than `long_timer_hours` is flagged `long_timer` and **held out** of totals, goals, streaks, estimates' actuals and the active window's start until acknowledged (`POST /api/flags/{entry_id}/ack`, stored with the entry's `updated_at`; a later edit to the entry clears the acknowledgement). Held-out entries still cover their time (they never create a gap). A *running* entry past the threshold is flagged but still counts.
6. **After midnight**: tracked seconds between local 00:00 and R:00 inside the shift.
7. **Week**: weeks start on Calm Time's `week_start`. The week of shift day D contains D. Per day: tracked, goal met, is_today.
8. **Goals**: daily goal met when shift-day tracked ≥ `daily_goal_minutes`. The weekly goal compares the week's tracked against `weekly_goal_minutes`. **Streak** (like Calm Time): consecutive Monday–Friday shift days meeting the daily goal, walking back from today; weekends neither count nor break it; today counts only once met. `best` = the longest run in the 90-day history.
9. **Commitments**: for each commitment, `tracked` in its period (day = the current shift day; week = the current week); `streak_days` = consecutive shift days (all seven weekdays) with any tracked time on its project, walking back from today, where today counts only once tracked; `last_tracked_day`. From Phase 2: `planned` = seconds of calendar events in the period whose title starts with `plan_prefix` (case-insensitive); an event in the past with zero tracked commitment time overlapping it is `missed`.
10. **Estimates**: for projects and tasks with `estimate_minutes`: `actual` = all-time tracked (from Calm Time's summary report, `GET /v1/time/reports/summary?from=2000-01-01&to=today&group_by=project,task`) **minus held-out entries** (rule 5), `ratio` = actual / estimate. List projects first, then tasks, each only if it has an estimate.
11. **Week-by-hour grid** (for Telemetry): `hours[7][24]` = tracked minutes per local clock hour (rounded, 0–60) for each calendar day of the week, row 0 = the week's first day. Counted entries only (held-out ones excluded); a running entry counts up to now. Themes may regroup the cells into shift-day rows.

## 6. The shift snapshot (`GET /api/snapshot`)

Durations are integer **seconds**; instants are ISO 8601 with offset; dates are `YYYY-MM-DD`. A project reference is `{"id","name","colour","glyph"}` or null. A task reference is `{"id","name"}` or null; in `entries[]` and `timer` it also carries its project's `colour` and `glyph`. Themes format everything; the backend sends no preformatted strings except `error`.

```json
{
  "version": 1,
  "generated_at": "2026-12-12T02:48:00+11:00",
  "tz": "Australia/Sydney",
  "currency": "AUD",
  "shift": {"day": "2026-12-11", "start": "2026-12-11T06:00:00+11:00", "end": "2026-12-12T06:00:00+11:00",
            "rollover_hour": 6, "active_start": "2026-12-11T13:30:00+11:00", "left": 11520},
  "sources": {
    "time":     {"state": "live", "as_of": "…", "error": null},
    "calendar": {"state": "live", "as_of": "…", "error": null},
    "notes":    {"state": "stale", "as_of": "2026-12-12T02:31:00+11:00", "error": "couldn't reach calm-server"},
    "screen":   {"state": "not_connected", "as_of": null, "error": null}
  },
  "timer": {"entry_id": "…", "description": "Dashboard design read", "project": {…}, "task": null,
            "billable": false, "start": "2026-12-12T01:58:00+11:00", "elapsed": 3000},
  "entries": [{"id": "…", "start": "…", "end": "…|null", "running": false, "seconds": 2700,
               "description": "Ch. 7 — modal verbs", "project": {…}, "task": null,
               "billable": false, "earnings_cents": 0, "flag": null}],
  "gaps": [{"start": "…", "end": "…", "seconds": 7380, "longest": true,
            "overlaps": [{"kind": "screen", "label": "YouTube", "seconds": 2880}]}],
  "flags": [{"kind": "long_timer", "entry_id": "…", "description": "deploy", "project": {…},
             "start": "…", "end": "…", "seconds": 33120, "held_out": true, "running": false}],
  "calendar": {
    "today": [{"id": "…", "title": "Reading — Pachinko", "start": "…", "end": "…", "all_day": false,
               "calendar": {"name": "…", "colour": "…", "glyph": "…"}, "status": "past|now|next|later",
               "commitment_id": "…|null", "missed": true}],
    "next": {…event…} ,
    "tomorrow": [{…event…}]
  },
  "totals": {
    "today": {"tracked": 25800, "untracked": 21480, "billable": 13800, "earnings_cents": 38333,
              "after_midnight": 3000, "goal": 28800, "goal_left": 3000},
    "week":  {"start": "2026-12-07", "end": "2026-12-13", "tracked": 135600, "goal": 144000,
              "goal_left": 8400, "billable": 69000, "earnings_cents": 191667, "after_midnight": 33600,
              "days": [{"day": "2026-12-07", "weekday": 1, "tracked": 27600, "goal_met": false, "is_today": false}]}
  },
  "projects": [{"project": {…}, "client": "Fjord Labs|null", "today": 13800, "week": 69000,
                "billable_week": 69000, "earnings_week_cents": 191667}],
  "estimates": [{"kind": "project|task", "label": "Fjord Labs · Invoice export", "project": {…}, "task": {"id": "…", "name": "Invoice export"}|null,
                 "estimate": 108000, "actual": 96000, "ratio": 0.889}],
  "goals": {"daily": {"goal": 28800, "tracked": 25800, "met": false},
            "weekly": {"goal": 144000, "tracked": 135600, "met": false},
            "streak": {"current": 1, "best": 9, "met_days": ["2026-12-08", "2026-12-10"]}},
  "commitments": [{"id": "…", "name": "Reading", "project": {…}, "period": "day|week", "target": 1800,
                   "tracked": 0, "planned": 1800, "streak_days": 0, "last_tracked_day": "2026-12-08",
                   "missed_event_ids": ["…"]}],
  "notes": {"items": [{"id": "…", "title": "Fjord Labs — Invoice export spec", "kind": "pinned|recent",
                       "edited_at": "…", "url": "calm-notes://page/…|null"}]},
  "screen": null,
  "hours": null,
  "links": {"time": null, "calendar": null, "notes": null}
}
```

`calendar` is `{"today": [], "next": null, "tomorrow": []}` and `notes` is `{"items": []}` when their source has nothing; themes read `sources` to decide between "not connected", "stale" and "empty". `screen` stays `null` until Phase 5: `{"apps": [{"name","today","after_midnight_today","week","after_midnight_week","last_week"}], "buckets": [{"start","app","seconds"}]}`. `hours` is null until Phase 4. `links` are the optional URLs from settings for the top strip. `notes.items` lists pinned items first (favourite order), then recent ones newest first. `label` in `estimates` is the one preformatted string besides `error` (project · task); themes may shorten it from the refs.

Query parameters: `tz` (IANA), and `now` (ISO, **only honoured when `DASHBOARD_ALLOW_FAKE_NOW=1`**, for demos and tests).

## 7. Database

Postgres in production (its own database `calm_dashboard` inside `calm-db`), SQLite for local runs and tests. SQLAlchemy 2 + Alembic; migrations run on startup like calm-server.

- `panel_cache(source text pk, payload json, fetched_at timestamptz)`
- `settings(id text pk = 'settings', rollover_hour int default 6, gap_min_minutes int default 15, tz_override text null, sources_enabled json default {"time":true,"calendar":true,"notes":true,"screen":false}, links json default {}, notes_link_scheme text null)`
- `commitments(id uuid pk, name text, project_id text, period text day|week, target_minutes int, plan_prefix text null, sort int, active bool, created_at)`
- `flag_acks(entry_id text pk, entry_updated_at text, acked_at timestamptz)`

## 8. Configuration (env, `.env` supported)

`CALM_SERVER_URL` (default `http://127.0.0.1:8787`), `CALM_SERVER_TOKEN` (required: refuse to start without it), `DASHBOARD_DATABASE_URL` (default SQLite in `server/data/`), `DASHBOARD_HOST` (default `127.0.0.1`), `DASHBOARD_PORT` (default 8788), `DASHBOARD_ALLOW_FAKE_NOW` (default off), `DASHBOARD_WEB_DIR` (default `../web/build`).

## 9. HTTP API of the dashboard

No auth (Tailnet is the boundary). Errors use calm-server's shape `{"error": {"kind", "message"}}`.

- `GET /api/health` → `{"ok": true, "version": "…"}`
- `GET /api/snapshot?tz=&now=` → §6
- `GET /api/settings`, `PUT /api/settings` (partial update, validated: 0 ≤ rollover_hour ≤ 12, 5 ≤ gap_min_minutes ≤ 120, valid IANA tz)
- Response shapes: `GET /api/settings` → the §7 settings columns as one object (no `id`); `GET /api/commitments` → `{"commitments": [{"id","name","project_id","period","target_minutes","plan_prefix","sort","active"}]}`; `GET /api/projects` → `{"projects": [{"id","name","colour","glyph","client"}]}`; POST/PUT return the saved object.
- `GET /api/commitments`, `POST /api/commitments`, `PUT /api/commitments/{id}`, `DELETE /api/commitments/{id}`; `GET /api/projects` (a pass-through of Calm Time's active projects, for the settings form)
- `POST /api/flags/{entry_id}/ack`
- Everything else: the static web build (SPA fallback to `index.html`).

## 10. Themes (web)

- `web/src/lib/snapshot.ts`: TypeScript types for §6, plus `fetchSnapshot()`. It refreshes every 30 s and keeps the last good snapshot when the dashboard itself can't be reached; the top strip then says "dashboard unreachable · showing 02:47".
- `web/src/lib/format.ts`: the shared formatting (`h:mm` durations, `A$383`, clock times in the snapshot tz, "in 42 min"), unit-tested. Themes never format on their own.
- `web/src/lib/themes/registry.ts`: `{id, name, component, tokens, light?}` for `meridian` (default), `lantern`, `logbook`, `telemetry`. Choice is stored in `localStorage["calm-dashboard-theme"]`; values are a theme id or `auto`; no stored choice (or an unknown id) means Meridian. `auto` = Logbook between local sunrise and sunset, Lantern otherwise, using the sun maths from `Calm Calendar/mac/src/lib/sun.ts` (copy it in, with its tests).
- A theme with `light` tokens (Meridian) follows the system's light/dark preference (`prefers-color-scheme`): `tokens` are its dark values, `light` its light ones, and the page switches live when the preference changes. Themes without `light` look the same either way.
- **Meridian** draws project and calendar colours as the nearest of the suite's twelve Meridian swatches (a swatch maps to itself; greys map to grey), so every pill takes dark ink. Below 760 px wide it switches to a phone layout: four screens (Tonight, Shift, Week, Streaks) behind a bottom nav, chosen by the URL hash (`#shift`, `#week`, `#streaks`); the Shift screen is a vertical day-view of the shift. At 760 px and up it is the one-page desktop layout.
- `web/src/lib/themes/<id>/Layout.svelte` takes `snapshot` as its only prop and draws the whole page at ≥1280×800 without page scroll at 1440×900 (Meridian's phone layout scrolls). Shared pieces (the running clock, the switcher) live in `web/src/lib/components/`.
- **The running timer ticks in the browser** from `timer.start`, once a second; it never waits for a refresh.
- **Every panel shows its source's freshness** (Lantern: a small dot plus "stale · 02:31" in the panel header; Meridian: "showing 02:31" in ochre). `not_connected` panels collapse to one quiet line ("Calendar not connected yet"), never an empty box or a spinner.
- Fonts are bundled with `@fontsource/*` (Geist, Geist Mono, Literata, Atkinson Hyperlegible, Manrope as each theme needs) and `@fontsource-variable/inter` (Meridian). **No CDN, no Google Fonts, no third-party requests at all.**
- Tone of every string: facts and numbers, one short line, never "you should".
- The look of each theme is its mockup: Meridian's in `.scratch/suite-meridian/mockups/` (`07-dashboard-web.html`, `08-dashboard-phone.html`, `meridian.css`), the others in `.scratch/calm-dashboard/mockups/` (`lantern.html`, `logbook.html`, `telemetry.html`); reuse their CSS freely.
- `/settings` page (plain, in the current theme's colours): the rollover hour, gap threshold, time zone override, sources on/off, top-strip links, and the commitments list (add/edit/remove: name, Calm Time project, day/week, target minutes, plan prefix).
- Register the three older themes in `design/tokens.json` under `themes` (`lantern`, `logbook`, `telemetry`) with their colours and fonts. Meridian is the suite's own `themes.meridian` entry: its `night` colours are the dashboard's dark tokens and its `day` colours the light ones (a test keeps them equal).

## 11. Demo data (`scripts/seed-demo.py`)

Fills a **local** calm-server (refuses any URL whose host isn't `127.0.0.1` or `localhost`) with the Friday data from `ui-concepts.md` and the mockups, **moved one day earlier because 12 Dec 2026 is a Saturday**: the demo shift is **Fri 11 Dec 2026**, *now* = **2026-12-12T02:48+11:00**, the week is Mon 7 – Sun 13 Dec, Reading was last tracked Tue 8 Dec (the mockup images still say 12/13 Dec; ignore their dates, keep their numbers). Projects: **Fjord Labs** (client Fjord Labs, billable) with task **Invoice export** (estimate 30 h), Calm Suite with task Notes (estimate 20 h), Norwegian, Reading, Admin; five weekdays of entries adding up to Mon 7:40, Tue 8:15, Wed 6:05, Thu 8:30, Fri 7:10 (with Friday's exact entries and gaps), Thursday's 9h12 overnight timer, a running timer started 50 min before the chosen *now*, settings with a daily goal of 8 h and a weekly goal of 40 h, and (from Phase 2) the calendar events for the day. The dashboard is then viewed with `DASHBOARD_ALLOW_FAKE_NOW=1` and `?now=2026-12-12T02:48:00+11:00`. Its output must make the Lantern page match `lantern.png`'s numbers.

## 12. Deploy (Tower)

Same pattern as `calm-server/deploy/` (read it first):
- `deploy/tower.sh` (runs on Tower): builds the image; creates the database `calm_dashboard` and its login in `calm-db` if missing; (re)starts container `calm-dashboard` on the `calm-net` Docker network with `--restart unless-stopped`, `CALM_SERVER_URL=http://calm-server:8787`, publishing `127.0.0.1:8788`; then `tailscale serve --bg --https=8788 http://127.0.0.1:8788`. Secrets live in `/mnt/user/appdata/calm-dashboard/.env` (chmod 600).
- `deploy/push-to-tower.sh` (runs on the Mac): copies the source to Tower and runs `tower.sh`, like calm-server's.
- calm-backup's nightly dump must include the new database (a change in `calm-server/deploy/backup.sh` or `tower.sh`, kept minimal).

## 13. New calm-server endpoints

Both need tests in `calm-server/tests/`, run on SQLite and on Postgres where calm-server's suite already does that.

**`GET /v1/calendar/events?from=&to=&tz=`** (`from`/`to` ISO instants or dates; `tz` for interpreting dates and all-day events, default UTC). It returns `{"events": [...]}`, sorted by start. Each event is `{"id": "<event id>", "occurrence_id": "<event id>/<recurrence id>|<event id>", "title", "start", "end", "all_day", "timezone", "location", "recurring": bool, "calendar": {"id","name","colour","glyph"}}`.
- Recurrences are expanded with python-dateutil `rrulestr` from the series `start` in its `timezone` (so DST keeps local wall time), minus `exdates`. Overrides then apply: `cancelled` removes the occurrence; non-null fields replace the series' values (a moved start/end moves it).
- Deleted rows (tombstones) are excluded, and so is anything in a deleted calendar. An occurrence is included if it overlaps [from, to).
- Expansion is capped at 1,000 occurrences per series per request.
- Also add the MCP tool `calendar_list_events(from, to, tz)` to calm-server's `/mcp`, beside `time_*` and `notes_*`.

Settled while building: timed `start`/`end` carry the offset of the requested `tz`; all-day events give dates with an exclusive `end`. Overrides whose recurrence id the rule no longer generates ("orphans") are hidden, like the apps do. A stored rule that can't be parsed shows the event once. An event whose calendar row is missing is still listed (calendar fields null); only a *deleted* calendar hides it.

**`GET /v1/notes/home?limit=5`** → `{"pinned": [{"id","title","icon","edited_at"}], "recent": [...]}`. `pinned` = every favourite, in order (`limit` doesn't apply). `recent` = up to `limit` (1–50) most recently edited live pages (not in Trash, not database rows, not templates), excluding pinned ones. `edited_at` = the newest `updated_at` of the page or any of its blocks.
