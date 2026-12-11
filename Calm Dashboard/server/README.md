# Calm Dashboard: server

The FastAPI backend (package `calm_dashboard`). It reads calm-server over HTTP with its own device token, computes one **shift snapshot** (spec §6) and serves it at `/api/snapshot`, next to the settings/commitments API and the static web build. The contract is [`../spec.md`](../spec.md).

## Run

```sh
cd "Calm Dashboard/server"
uv sync                                   # first time
cp .env.example .env                      # then set CALM_SERVER_TOKEN (required)
uv run calm-dashboard                     # http://127.0.0.1:8788
```

`CALM_SERVER_TOKEN` comes from `uv run calm-admin add-device --name calm-dashboard` in `calm-server/`. Without it the server refuses to start. Settings (spec §8) come from the environment or `server/.env`; real environment variables win. The database defaults to `server/data/dashboard.sqlite3`; set `DASHBOARD_DATABASE_URL=postgresql+psycopg://…` for Postgres (`uv sync --extra postgres`). Migrations run on every start.

To view the demo week with a fake clock: `DASHBOARD_ALLOW_FAKE_NOW=1 uv run calm-dashboard`, then `/api/snapshot?now=2026-12-12T02:48:00%2B11:00&tz=Australia/Sydney` (see `../scripts/seed-demo.py`).

## Test

```sh
uv run pytest -q
```

calm-server is never called: `tests/fake_calm.py` is an in-process fake (an httpx transport) answering with calm-server's real response shapes, from the mockup week in `tests/friday.py`.

## Files

```
server/
├── alembic.ini, alembic/      migrations (0001: panel_cache, settings, commitments, flag_acks)
├── .env.example               every setting
└── src/calm_dashboard/
    ├── config.py              env settings; refuses to start without CALM_SERVER_TOKEN
    ├── db.py, migrations.py   tables; `alembic upgrade head` on start
    ├── calm_client.py         calm-server calls: bearer token, 1.5 s timeout, no retries, typed results
    ├── sources.py             per-source fetch + last-good cache (live / stale / unavailable / not_connected);
    │                          Calm Time's 90-day history and all-time summary refreshed at most every 10 min
    ├── shift.py               the shift engine: pure functions, no I/O (spec §5)
    ├── snapshot.py            sources → engine inputs → engine → §6 JSON
    ├── settings_store.py      settings and commitments: validation and writes
    ├── main.py                routes (spec §9) + the web build with SPA fallback
    └── serve.py               `calm-dashboard` entry point
```

## HTTP API (spec §9)

| Route | Answer |
| --- | --- |
| `GET /api/health` | `{"ok": true, "version"}` |
| `GET /api/snapshot?tz=&now=` | the shift snapshot (§6). Always 200 while the dashboard is up; `now` only with `DASHBOARD_ALLOW_FAKE_NOW=1` |
| `GET /api/settings` | the §7 settings columns as one object: `{rollover_hour, gap_min_minutes, tz_override, sources_enabled, links, notes_link_scheme}` |
| `PUT /api/settings` | partial update → the saved object. 0 ≤ rollover_hour ≤ 12, 5 ≤ gap_min_minutes ≤ 120, tz_override a real IANA zone or null; `links` keys `time`/`calendar`/`notes`; `notes_link_scheme` like `calm-notes://page/{id}` (or a prefix the id is appended to) |
| `GET /api/commitments` | `{"commitments": [{id, name, project_id, period, target_minutes, plan_prefix, sort, active}]}` |
| `POST /api/commitments` | body `{name, project_id, period: day\|week, target_minutes, plan_prefix?, sort?, active?}` → the saved commitment |
| `PUT /api/commitments/{id}` | partial update → the saved commitment |
| `DELETE /api/commitments/{id}` | `{"deleted": true, "id"}` |
| `GET /api/projects` | `{"projects": [{id, name, colour, glyph, client}]}` (client = name or null): Calm Time's active projects; the cached copy if calm-server is down; else 502 |
| `POST /api/flags/{entry_id}/ack` | optional body `{"updated_at"}` (else taken from the last Calm Time data) → `{"ack": {entry_id, entry_updated_at, acked_at}}` |

Errors are `{"error": {"kind", "message"}}` (`invalid` 400, `not_found` 404, `unavailable` 502). Every other path serves `DASHBOARD_WEB_DIR` (default `../web/build`), falling back to `index.html`.

## Choices the spec left open

- **Nothing counts after `now`**: a stopped entry's end is capped at now too, so a snapshot (also with a fake now) is "as of now".
- **Flags** list the flagged entries of the current week and of the current shift (a held-out timer is held out of the week's totals, so it is shown there). An acknowledged long timer is no longer listed.
- **Only things that have started by now open the active window** (a 17:00 event doesn't start the window at 15:00).
- **Calendar ids**: a snapshot event's `id` is calm-server's `occurrence_id` (repeating events share `id`); `missed_event_ids` uses the same ids. `calendar.next` is the first timed event after now among those fetched (to a week ahead).
- **Projects**: rows with time this week, sorted by today then week. Time without a project is a row with `project: null`.
- **`tz`**: an unknown zone is skipped (next in line: override, then Calm Time's home zone), rather than an error.
- **`hours`** (rule 11) is filled already, minutes rounded per hour and capped at 60; `null` only when Calm Time has never answered.
- **Task refs**: `estimates[].task` is `{id, name}` (§6); `entries[].task` and `timer.task` also carry `colour`/`glyph` (the task's project's), matching the web app's `ProjectRef` type.
- **Commitments without calendar data**: `planned` is `null` and `missed_event_ids` empty.
- **Running entries** are measured against the dashboard's `now`; their earnings use the effective rate (task → project → client → default), never calm-server's clock-based values.
