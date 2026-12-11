# calm-server

The one server for the whole Calm suite: Calm Calendar's sync, Calm Time's and Calm Notes' sync, REST APIs and Ada's MCP tools. Every Calm app keeps its own local database and works offline; this server is the meeting point where devices swap changes. It implements [`docs/sync-protocol.md`](../docs/sync-protocol.md), which is the contract. If this README and that file disagree, the protocol wins, except for the gaps listed under "Protocol notes".

It is a small Python app: FastAPI handles HTTP, SQLAlchemy handles the database, and uvicorn runs it. It makes no outbound network calls and sends no telemetry.

## How sync works (in 6 bullets)

- **Each device registers once** with the pairing code and gets a secret token. The server stores only a SHA-256 hash of that token. Every later request sends `Authorization: Bearer <token>`.
- **Devices push mutations**: "set these fields on event X" or "delete override Y". Each mutation has its own id, so if a device retries the same push, the server answers `duplicate` and does nothing twice.
- **Every row has a version, and the server remembers which version last changed each field.** A mutation says which version it was based on (`base_version`). If another device has changed the same field since then, both edits are kept in a sense: the incoming value wins (last arrival wins), the old value goes into the `history` table, and the result is `merged`. Edits to *different* fields never conflict.
- **Deletes are tombstones.** The row keeps a `deleted_at` instead of disappearing, so other devices learn about the delete. Once a row is deleted it stays deleted, and later edits get `ignored_deleted` (delete wins).
- **Every change bumps a global counter (`change_seq`).** A device pulls "everything after cursor N" page by page, then stores the new cursor. Because the counter is updated inside the same transaction as the row, the cursor never skips a change.
- **Live nudges**: while a device holds `GET /v1/sync/stream` open, the server sends `event: changed` after each push, and the device pulls. It also sends a `: ping` every 25 s to keep the connection alive.

## What each file does

```
calm-server/
├── pyproject.toml          dependencies and the pytest config (managed by uv)
├── uv.lock                 exact dependency versions
├── alembic.ini             Alembic's settings (the database URL comes from CALM_DATABASE_URL, like the server)
├── alembic/
│   ├── env.py              how Alembic connects, and which models `--autogenerate` compares with
│   └── versions/           the migrations, in order: 0001_baseline.py, 0002_…
├── .env.example            every setting, documented. Copy it to .env
├── .env                    your real settings, including the pairing code (gitignored)
├── src/calm_server/
│   ├── config.py           reads settings from the environment / .env; refuses to start without a pairing code
│   ├── db.py               database tables: sync_rows, counters, devices, applied_mutations, history
│   ├── migrations.py       runs `alembic upgrade head` on startup, and adopts pre-migration databases
│   ├── schema.py           the entity/field table from the protocol, and value checks (UUIDs, dates, colours…)
│   ├── sync.py             push (apply mutations, detect field conflicts) and pull (cursor pages)
│   ├── calendar_read.py    GET /v1/calendar/events and Ada's calendar_list_events: repeating events expanded
│   ├── auth.py             device registration, token hashing, bearer-token lookup
│   ├── events.py           in-memory pub/sub that feeds the SSE stream
│   ├── main.py             the FastAPI app: every HTTP endpoint and the structured error format
│   ├── serve.py            starts uvicorn on one or more addresses (CALM_HOST may list several)
│   ├── admin.py            `calm-admin`: device tokens, and export/import of the whole database
│   ├── transfer.py         the export/import itself (one consistent snapshot, one transaction)
│   ├── time/               Calm Time: its tables, rules (R1–R7), sync engine, REST routes, reports and MCP tools
│   └── notes/              Calm Notes: tables, sync + conflict rules, assets, Markdown, queries/formulas,
│                           search, REST routes and MCP tools (see notes/__init__.py for a file-by-file map)
├── tests/                  pytest suite (auth, push, pull, SSE, a two-device scenario)
│   ├── time/               Calm Time's tests (shared rule vectors, sync, REST, MCP over real HTTP)
│   └── notes/              Calm Notes' tests (every shared vector in Calm Notes/shared/test-vectors, sync,
│                           conflict scenarios, assets, REST, search, MCP over real HTTP, a 5,000-row speed check)
├── scripts/
│   ├── run-local.sh        run on this Mac: 127.0.0.1 + the Tailscale IP, port 8787
│   └── new-pairing-code.sh print a fresh random pairing code
├── Dockerfile              image for Tower
├── docker-compose.yml      the same stack for a machine with compose (untested; Tower uses deploy/tower.sh)
├── deploy/
│   ├── push-to-tower.sh    from the Mac: copy the source to Tower and redeploy
│   ├── tower.sh            on Tower: build the image, (re)start calm-db, calm-server, calm-backup, tailscale serve
│   └── backup.sh           the backup loop: pg_dump nightly, keep 14 days
└── data/                   the SQLite database for the prototype (gitignored)
```

## What lives where on the server

| Path | What |
| --- | --- |
| `/v1/health`, `/v1/devices…` | shared by every app: one device list, one pairing code, one token per device |
| `/v1/sync/push`, `/pull`, `/stream` | Calm Calendar's sync (this protocol) |
| `/v1/calendar/events` | Calm Calendar read: occurrences in a window, repeating events expanded (for Calm Dashboard and Ada) |
| `/v1/time/sync/push`, `/pull` | Calm Time's sync (its own engine, because the one-running-timer rule needs the server to change other rows) |
| `/v1/time/…` | Calm Time's REST API: timer, entries, projects, tags, reports, CSV |
| `/v1/notes/sync/push`, `/pull`, `/stream` | Calm Notes' sync (its own engine: field merges, edit-beats-delete, home placements) |
| `/v1/notes/assets/{sha256}` | Calm Notes' images and files: PUT once (hash checked, max 50 MB), GET by hash |
| `/v1/notes/…` | Calm Notes' REST API for Ada: search, pages, append, databases, query, rows, daily note, Trash, page snapshots, home (pinned + recent) |
| `/mcp` | Ada's tools (MCP, streamable HTTP, same bearer tokens): `time_*`, `notes_*` and `calendar_list_events` |

All apps keep their tables in the same database; Notes' tables are all prefixed `notes_`, so names don't overlap. Errors everywhere are `{"error": {"kind", "message"}}`, plus `candidates` when the server can't tell which project, tag, page, database, property or option a name meant.

**Ada's token.** Make it with `calm-admin add-device --name ada`. Notes edits made with a token named `ada` (and every `notes_*` MCP tool call) are marked `ada_unreviewed`, which the apps show as a small `a` badge until a person edits the block. Other tokens write with `source = "api"` and no badge.

**Notes page snapshots.** Just before the first edit to a page after 10 quiet minutes (from any device, REST or MCP), the server saves the whole page (its row and live blocks) in `notes_page_snapshots`, and keeps it 90 days. `GET /v1/notes/pages/{page}/snapshots` lists them, `GET /v1/notes/snapshots/{id}?format=markdown|blocks` reads one, and `POST /v1/notes/snapshots/{id}/restore` puts the page back through the sync engine (devices pull it like any edit; the state before the restore is saved first, so it can be undone). On the server: `calm-admin notes-snapshots <page id or title>` and `calm-admin notes-restore <snapshot id>`. No app shows them yet.

**Notes assets live on disk, not in the database.** Images and files are stored under `CALM_ASSETS_DIR` (default `data/assets`), sharded by the first two characters of their hash (`ab/abcdef…`). The database only knows their hash, name and type. **A backup must include that folder as well as the database**: `pg_dump` alone loses every image. **Before Notes goes to Tower:** `deploy/tower.sh` does not yet mount a volume for the assets or pass `CALM_ASSETS_DIR`, so in the container they would land in `/app/data/assets` and vanish on the next redeploy. The deploy scripts are deliberately unchanged in this phase; the fix is one `-v "$BASE/assets:/assets" -e CALM_ASSETS_DIR=/assets` on the calm-server container, plus adding `$BASE/assets` to whatever backs up appdata. `calm-admin export` does not include Notes yet either.

**Reading the calendar.** `GET /v1/calendar/events?from=…&to=…&tz=…` returns `{"events": [...]}`, every occurrence overlapping `[from, to)`, sorted by start. `from`/`to` are dates (midnight in `tz`), local date-times (in `tz`) or instants with `Z`/an offset; `tz` defaults to UTC. Repeating events are expanded with python-dateutil in the series' own zone and wall-clock time (a weekly 09:00 stays 09:00 across DST), with the same rules as Calm Calendar's apps (the server passes `Calm Calendar/shared/test-vectors/recurrence.json`): exdates skip occurrences, `cancelled` overrides remove them, other overrides replace fields (null = inherit; a new start/end moves the occurrence); an override the rule no longer generates is not shown; tombstoned events and anything in a deleted calendar are left out; at most 1,000 occurrences per series per request; a rule that can't be parsed shows the event once. Timed `start`/`end` carry the offset of `tz` (`2026-12-14T09:00:00+11:00`); all-day ones are dates with an exclusive `end`. Each event: `id`, `occurrence_id` (`<id>/<recurrence id>` for a repeat, else `<id>`), `title`, `start`, `end`, `all_day`, `timezone` (the event's own zone, null when all-day), `location`, `recurring`, `calendar` (`id`, `name`, `colour`, `glyph`). Ada's `calendar_list_events(from, to, tz)` returns the same.

**Notes home.** `GET /v1/notes/home?limit=5` returns `{"pinned": [...], "recent": [...]}`, items `{"id", "title", "icon", "edited_at"}`. `pinned` is every favourite in its order; `recent` is the `limit` (1–50) most recently edited live pages, leaving out pinned pages, the Trash, database rows and templates. A page's `edited_at` is the newest of its own `updated_at` and its blocks' (typing changes only blocks).

## Run it on the Mac

```sh
cd "calm-server"
uv sync                    # first time only
scripts/run-local.sh       # Ctrl-C to stop
```

`run-local.sh` listens on `127.0.0.1:8787` and on the Mac's Tailscale IP (found with `tailscale ip -4`, falling back to `100.124.253.88`). It does **not** listen on `0.0.0.0`, so the server is not reachable from the home LAN. It is one process with two sockets.

**macOS firewall.** The Application Firewall is on, and it blocks incoming connections to the Python that uv installed (`~/.local/share/uv/python/cpython-3.12*/bin/python3.12`) until you allow it. Until then, requests to the Tailscale IP hang (localhost works). Fix it once, either by clicking "Allow" when macOS asks whether `python3.12` may accept incoming connections, or in System Settings → Network → Firewall → Options. If uv later installs a newer Python, you will need to allow that one too.

Other settings are in `.env.example`. The database defaults to `data/calm.sqlite3`. Set `CALM_DATABASE_URL` to use something else.

## Run the tests

```sh
uv run pytest -q
```

## Pair a device

1. The pairing code is `CALM_PAIRING_CODE` in `calm-server/.env`. To make a new one, run `scripts/new-pairing-code.sh`, paste the output into `.env`, and restart the server. Already-paired devices keep working.
2. In the app's sync settings, enter the base URL (`http://100.124.253.88:8787` for the Mac prototype) and the code. The app calls:

```sh
curl -X POST http://127.0.0.1:8787/v1/devices \
  -H 'content-type: application/json' \
  -d '{"name": "My Mac", "platform": "mac", "pairing_code": "XXXXXXXX"}'
# → {"device_id": "…", "token": "…"}   keep the token secret
```

3. Revoke a lost device from any paired device:

```sh
curl -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8787/v1/devices                        # list
curl -X POST -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8787/v1/devices/<its own id>/revoke   # unpair this device
```

For clients that can't pair themselves (Ada or a script), make a token on the server machine:

```sh
uv run calm-admin add-device --name ada            # platform defaults to "other"
uv run calm-admin add-device --name "Calm Time Mac" --platform mac
uv run calm-admin list-devices
uv run calm-admin revoke-device --id <id>
uv run calm-admin notes-snapshots "Garden plan"    # a Notes page's saved versions (page id or exact title)
uv run calm-admin notes-restore <snapshot id>      # put the page back; prints the id that undoes it
```

Calm Time's home timezone (used when an entry doesn't say) is seeded from `CALM_TIMEZONE` on first start, default `Australia/Sydney`.

## Tower (Unraid) deployment

Running since 2026-12-11 at **`https://unraid-server.tailfc0f2a.ts.net:8787`** (tailnet only, HTTPS by Tailscale). Unraid has no `docker compose`, so `deploy/tower.sh` starts the containers with plain `docker run`.

**Deploy or update** (from the Mac; uses Tailscale SSH as root):

```sh
deploy/push-to-tower.sh
```

It copies the source to `/mnt/user/appdata/calm/app/`, builds the image, and recreates `calm-server` and `calm-backup`. The database, backups and secrets are never touched.

| On Tower | What |
| --- | --- |
| `calm-db` | Postgres 17, data in `/mnt/user/appdata/calm/postgres`, no host port |
| `calm-server` | the API, on Tower's `127.0.0.1:8787` only; `tailscale serve` publishes it on the tailnet at port 8787 (443 is Unraid's own web UI) |
| `calm-backup` | `pg_dump -Fc` at about 03:00 Adelaide time into `/mnt/user/appdata/calm/backups` (owner-only), keeps 14 days |
| `/mnt/user/appdata/calm/.env` | secrets made on first deploy: `POSTGRES_PASSWORD`, `CALM_PAIRING_CODE` (chmod 600), plus `CALM_TIMEZONE`/`TZ` = Australia/Adelaide |

Useful commands on Tower:

```sh
grep PAIRING /mnt/user/appdata/calm/.env                                # the pairing code for new devices
docker exec calm-server /app/.venv/bin/calm-admin add-device --name ada # a token for Ada or a script
docker logs -f calm-server
pg_restore -h … -U calm -d calm --clean <file>.dump                     # restore (inside calm-db)
```

The tests run against Postgres too: point `CALM_TEST_DATABASE_URL` at a **throwaway** database (every test drops all tables). All 118 passed on Postgres 17 before the first deploy (the migration tests added since have only run on SQLite so far).

**Moving data between servers.** The Mac prototype's database was copied to Tower on 2026-12-11 (row-for-row identical: devices and token hashes, rows, change counter), so devices keep their tokens and sync cursors and only need the new address. To copy again (for example if something synced to the Mac after that):

```sh
# on the Mac (read-only; the file holds token hashes, keep it private)
uv run calm-admin export --out /tmp/calm-export.json
scp /tmp/calm-export.json root@unraid-server:/root/
# on Tower
docker cp /root/calm-export.json calm-server:/tmp/ && docker exec -u 0 calm-server chown calm /tmp/calm-export.json
docker exec calm-server /app/.venv/bin/calm-admin import /tmp/calm-export.json --replace
```

`import` refuses a database that already has devices or rows unless you pass `--replace`, which empties only the tables in the file.

## Database migrations (Alembic)

The schema is no longer made by `create_all`. It is a numbered list of migrations in `alembic/versions/`, and each database remembers in its `alembic_version` table which one it has reached. **The server runs `alembic upgrade head` every time it starts** (`calm_server/migrations.py`, called from `db.init_db`, which `calm-admin` uses too), so deploying new code is enough to apply new migrations, on the Mac's SQLite and on Tower's Postgres alike.

`0001_baseline` is exactly the Calendar and Time tables as `create_all` made them before migrations existed (a test checks this column for column). It creates each table only if it isn't there yet.

**Existing databases (Tower).** A database made before migrations has tables but no `alembic_version`. On the first start with this code the server logs `database has tables but no alembic_version … adopting it at baseline 0001`, the baseline finds every table already present and creates nothing, Alembic records `0001`, and any later migrations run as normal. Data is never touched. That is the same as running `alembic stamp 0001` by hand; nothing needs doing manually. To check afterwards:

```sh
docker logs calm-server 2>&1 | grep alembic_version                              # the one-time adoption line
docker exec calm-server /app/.venv/bin/alembic -c /app/alembic.ini current      # -> 0001 (head)
```

Take a backup before that first deploy anyway (`calm-backup` keeps nightly `pg_dump`s, or run one by hand).

**Making a migration** (when you change or add a model):

```sh
cd calm-server
# 1. Change the model classes (e.g. add a column in src/calm_server/time/models.py, or a new notes/ table).
# 2. Draft a migration by comparing the models with a scratch database at head:
CALM_DATABASE_URL=sqlite:////tmp/calm-draft.sqlite3 uv run alembic upgrade head
CALM_DATABASE_URL=sqlite:////tmp/calm-draft.sqlite3 uv run alembic revision --autogenerate --rev-id 0002 -m "add notes tables"
# 3. Read alembic/versions/0002_add_notes_tables.py and fix what autogenerate can't know
#    (renames look like drop + add; data changes must be written by hand; give new
#    NOT NULL columns a server_default so existing rows get a value).
# 4. Run the tests: test_migrations.py fails if models and migrations disagree.
uv run pytest -q
```

Rules: never edit a migration that has run on Tower (add a new one instead); use the next number as `--rev-id` so files sort in order; SQLite can't alter tables in place, so `env.py` turns on Alembic's "batch" mode there (it rebuilds the table behind the scenes), and the same migration works on Postgres.

**Applying by hand** is rarely needed (startup does it), but `uv run alembic current`, `uv run alembic history` and `uv run alembic upgrade head` work against whatever `CALM_DATABASE_URL` (or `.env`, or the default `data/calm.sqlite3`) points at.

## Protocol notes

These are the gaps and ambiguities in `docs/sync-protocol.md`, and how the server resolves them:

1. **A device does not conflict with itself.** The protocol says a conflict is a field changed "by another device", but its precise rule ("field version > base_version") would also flag a device's own queued edits. For example, two offline title edits both carry `base_version` 3. The server also records which device last changed each field (`field_devices`). A field only conflicts if its version is greater than `base_version` *and* a different device changed it.
2. **Full rows include every field.** A field that was never set comes back as `null`, so a client can always replace its local row with the server row. For overrides, `null` already means "inherit".
3. **Unchanged values are not changes.** If an upsert sets a field to the value it already has, that field is skipped: no version bump, no conflict, no new `change_seq`. If nothing changed, the status is `applied` with the existing row.
4. **Deleting a row the server has never seen** stores a tombstone (`version` 1, empty fields, status `applied`), so a later upsert of that id is still `ignored_deleted`. **Deleting an already-deleted row** returns `ignored_deleted`. There is no undelete.
5. **`base_version` is optional** and defaults to 0. Creating a row ignores it. A non-integer or negative value is `rejected`.
6. **Rejected mutations are not remembered.** Resending the same `mutation_id` is rejected again, not reported as `duplicate`. A mutation with no `mutation_id` is rejected, and its result has `"mutation_id": null`. These are also rejected: a `delete` carrying `fields`, unknown keys on a mutation, an `id` that is not a lowercase UUID, and metadata names (`version`, `id`…) inside `fields`.
7. **Validation is per field, not per row.** Upserts carry partial rows, so no field is required when creating, and `start`/`end`/`recurrence_id`/`exdates` accept either `YYYY-MM-DDTHH:MM:SS` or `YYYY-MM-DD`, whatever `all_day` is. Event `description`, `location`, `timezone` and `rrule` may be null. Override `event_id`, `recurrence_id` and `cancelled` may not. Colours are `#rgb`, `#rrggbb` or `#rrggbbaa`. Timezones must be IANA names.
8. **Cursor** is the decimal `change_seq` as a string. An empty pull returns the `since` it was given. A non-numeric or negative cursor is a 400 `invalid`. `limit` must be 1–1000 (it defaults to 500); a value outside that range is a 400, not clamped. A push holds at most 1000 mutations. If the server database is ever reset, clients holding an old cursor will see nothing new until they resync from `0`.
9. **SSE**: the stream opens with a `: connected` comment. There is one `changed` event per push request that changed something, carrying the newest cursor. Events are not sent per row.
10. **Errors**: FastAPI's 422 validation errors become 400 `invalid`. Unknown routes are 404 `not_found`. Any other 4xx is `invalid`, and 5xx is `server`. If a mutation hits an unexpected server error, the whole push returns 500. The mutations before it in the batch stay applied, which is safe because retries become `duplicate`.
11. **Pairing code** comparison ignores case, spaces and hyphens. It uses constant-time comparison. There is no rate limit, which is fine on a private tailnet; add one before exposing the server more widely.
12. **History** stores the losing value, the field's version before the merge (`losing_version`), the row version after the merge (`winning_version`), the device that pushed the winning value (`device_id`) and the device that wrote the losing value (`losing_device_id`).
13. `last_seen_at` is updated at most once a minute per device, to avoid a database write on every request.
14. **Extras beyond the protocol**: `GET /v1/devices` (list) and `POST /v1/devices/{id}/revoke`. Both require auth. A device may only revoke itself (unpairing); revoking another device is done on the server with `calm-admin revoke-device`, so a leaked token can't unpair the others.
