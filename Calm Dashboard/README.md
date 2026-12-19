# Calm Dashboard

One page that answers "where did tonight go": the current shift's timer, entries, gaps, calendar, goals, streaks and Notes, read from calm-server. Single user, self-hosted, tailnet only. The contract is [`spec.md`](spec.md); if this README and the spec disagree, the spec wins.

```
Calm Dashboard/
├── spec.md          the build contract
├── server/          FastAPI backend, package calm_dashboard (uv, pytest)
├── web/             SvelteKit + adapter-static (vitest); built into web/build, served by the backend
├── scripts/seed-demo.py   fills a LOCAL calm-server with the demo week
├── deploy/          tower.sh (on Tower), push-to-tower.sh (from the Mac)
└── Dockerfile       node builds web/, python serves everything on one port
```

The dashboard reads calm-server **only over its HTTP API**, with its own device token, and never opens calm-server's database (ADR 0002). Its own small database holds settings, commitments, flag acknowledgements and the last good response per source.

## Run it on the Mac

You need a calm-server to read from and a device token for it (`cd calm-server && uv run calm-admin add-device --name calm-dashboard` prints one).

```sh
cd "Calm Dashboard/web" && npm ci && npm run build        # once, and after web changes
cd ../server && uv sync
CALM_SERVER_TOKEN=… uv run calm-dashboard                  # http://127.0.0.1:8788
```

Settings come from the environment or `server/.env` (spec §8):

| Variable | Default | |
| --- | --- | --- |
| `CALM_SERVER_URL` | `http://127.0.0.1:8787` | calm-server's base URL |
| `CALM_SERVER_TOKEN` | (required) | the dashboard refuses to start without it |
| `DASHBOARD_DATABASE_URL` | SQLite in `server/data/` | Postgres in production |
| `DASHBOARD_HOST` / `DASHBOARD_PORT` | `127.0.0.1` / `8788` | |
| `DASHBOARD_ALLOW_FAKE_NOW` | off | `1` lets `?now=` override the clock (demos, tests) |
| `DASHBOARD_WEB_DIR` | `../web/build` | the static build to serve |

For web work, `cd web && npm run dev` serves the page on `127.0.0.1:5178` and proxies `/api` to the backend on 8788.

### The web page and its themes

Four themes draw the same shift snapshot (spec §6, §10); pick one with the switcher in the top strip (Meridian: the sliders button) (saved per browser in `localStorage["calm-dashboard-theme"]`, applied instantly):

- **Meridian** (default): the suite's look (Calm Calendar v2), dark or light with the system setting; project colours drawn as Meridian swatches. Below 760 px wide it becomes a phone layout with a bottom nav (Tonight, Shift, Week, Streaks; `#shift`, `#week`, `#streaks`). `web/src/lib/themes/meridian/`.
- **Lantern**: dim and warm, for the night. `themes/lantern/`.
- **Logbook**: the Paper look as a written shift report; a ledger of entries, calendar events and gaps in time order, the shift to scale, and a margin column with the week, projects and estimates, gaps facts, streaks and notes. `themes/logbook/`.
- **Telemetry**: an instrument panel; every panel header names its sources and their freshness, a status bar along the bottom, and the week by hour from `snapshot.hours` (one quiet line plus bars by day while `hours` is null). Sources that aren't connected leave the grid and say so in the status bar. `themes/telemetry/`.
- **Auto**: Logbook between local sunrise and sunset, Lantern otherwise (Calm Calendar's sun maths, `lib/sun.ts`).

Themes only lay out; every number comes from shared, unit-tested modules: `lib/format.ts` (all formatting), `lib/time.ts` (live totals, the shift axis), `lib/shift.ts` (the ledger, the week by day, projects with estimates and plans, streaks, the week-by-hour grid), `lib/facts.ts` (gap facts), `lib/status.ts` (freshness). Fonts are bundled with `@fontsource` (Manrope, Atkinson Hyperlegible, Geist, Geist Mono, Literata) and `@fontsource-variable/inter` (Meridian); the page makes no third-party requests. Lantern, Logbook and Telemetry register their colours and fonts in `design/tokens.json` under `themes.<id>.dashboard`; Meridian uses the suite's `themes.meridian` (night = dark, day = light). Tests keep both equal to `themes/<id>/tokens.ts`.

Without a backend, `npm run dev` draws fixtures: `/?fixture=friday` (the demo Friday), `no-screen`, `phase1` (calendar, notes and screen not connected, no hour grid), `stale` (calm-server unreachable), `idle` (nothing running), `calendar-unavailable`, and `friday&unreachable=1` (the dashboard itself goes away after the first load). `/settings?fixture=1` uses an in-memory API. Each theme draws 1280×800 and up without page scroll.

```sh
cd web && npm test && npm run check && npm run build
```

## Tests

```sh
cd server && uv run pytest -q      # calm-server is faked, never called
cd web && npm test
```

## The demo week

`scripts/seed-demo.py` writes the mockups' Friday-night shift into a **local** calm-server (it refuses any host but `127.0.0.1`/`localhost`), so the page can be checked against `.scratch/calm-dashboard/mockups/lantern.png`. Use a throwaway calm-server, never your real one:

```sh
# 1. a throwaway calm-server on port 8797 with its own SQLite file
cd calm-server
CALM_PAIRING_CODE=DEMO2345 CALM_DATABASE_URL=sqlite:////tmp/calm-demo.sqlite3 \
  CALM_HOST=127.0.0.1 CALM_PORT=8797 CALM_TIMEZONE=Australia/Sydney \
  uv run python -m calm_server.serve

# 2. in another terminal: register a device and seed (prints the token)
python3 "Calm Dashboard/scripts/seed-demo.py" --url http://127.0.0.1:8797 --pairing-code DEMO2345
#    or, with a token you already have:
python3 "Calm Dashboard/scripts/seed-demo.py" --url http://127.0.0.1:8797 --token "$TOKEN"

# 3. the dashboard against it, with a fake clock
cd "Calm Dashboard/server"
CALM_SERVER_URL=http://127.0.0.1:8797 CALM_SERVER_TOKEN=<token> DASHBOARD_ALLOW_FAKE_NOW=1 \
  DASHBOARD_DATABASE_URL=sqlite:////tmp/calm-dashboard-demo.sqlite3 uv run calm-dashboard
open "http://127.0.0.1:8788/?now=2026-12-12T02:48:00%2B11:00&tz=Australia%2FSydney"
```

What it writes (all in Australia/Sydney, relative to the Friday given by `--friday`, default **Fri 11 Dec 2026**, viewed at *now* = Sat 12 Dec 02:48. The mockup images say 12/13 Dec; spec §11 moves the demo one day earlier because 12 Dec 2026 is a Saturday, and keeps their numbers):

- Calm Time settings: daily goal 8 h, weekly 40 h, A$100/h, AUD, week starts Monday, long timer 3 h.
- Projects: Fjord Labs (client Fjord Labs, billable; every entry on its task Invoice export, estimate 30 h), Calm Suite (task Notes, estimate 20 h), Norwegian, Reading, Admin, in the mockups' colours.
- The week by shift day (rollover 06:00): Mon 7:40, Tue 8:15, Wed 6:05, Thu 8:30, Fri 7:10 = 37:40; by project Fjord 19:10, Calm Suite 12:20, Norwegian 3:05, Admin 2:20, Reading 0:45; 9:20 after midnight. Friday's four entries and gaps are exactly the mockup's.
- Thursday's forgotten Fjord "deploy" timer, 22:28 Thu to 07:40 Fri (9:12): a long timer, held out of the totals above.
- The timer "Dashboard design read" (Calm Suite), running since 01:58 Saturday, as an entry with no stop time.
- Earlier weeks: a run of nine 8 h+ weekdays (best streak 9), Norwegian every day for the 23 days up to Friday, Reading last on Tue 8 Dec, and enough hours for Invoice export 26:40 (not counting the held-out 9:12) and Notes 31:30 to date.
- Calendar (Personal, Work): Friday's Norwegian lesson, the 19:00 Pachinko reading slot, the 21:00 Fjord call, Saturday's 03:30 reading, 11:00 Gym and 14:00 Norwegian lesson, plus reading blocks earlier in the week (3h30 planned in all).
- Notes: three pages (two of them favourites) and Friday's daily note. Their "edited" times are the real time of the run.

Ids are derived from the Friday, so running it again updates the same rows. At the end it prints the shift-day totals it computes from calm-server's entries, as a quick check.

calm-server's own reports count by **calendar day of the start time** and know nothing of rollover hours or held-out timers, so they differ from the dashboard on purpose: Thursday is 17:42 there (8:30 plus the 9:12 timer), Friday 6:20, the running timer sits on Saturday measured to the *real* clock, and Invoice export's all-time total is 35:52 (the dashboard subtracts held-out entries from estimates' actuals).

## Deploy (Tower)

```sh
"Calm Dashboard/deploy/push-to-tower.sh"     # from the Mac; CALM_TOWER=root@… to change host
```

It copies the source to `/mnt/user/appdata/calm-dashboard/app/` and runs `deploy/tower.sh` there, which:

1. checks calm-server's stack is up (`calm-db`, `calm-server`, network `calm-net`); deploy calm-server first;
2. makes `/mnt/user/appdata/calm-dashboard/.env` on first run (chmod 600) with a database password, and fills `CALM_SERVER_TOKEN` with a new device token from `calm-admin add-device --name calm-dashboard`;
3. builds the image, creates the login and database `calm_dashboard` in `calm-db` if missing (re-setting the password from `.env` every run);
4. recreates container `calm-dashboard` (restart unless-stopped) on `calm-net`, with `CALM_SERVER_URL=http://calm-server:8787`, published only on Tower's `127.0.0.1:8788`;
5. waits for `/api/health`, then `tailscale serve --bg --https=8788`, so it is at `https://<tower>:8788` on the tailnet only.

Re-running it is safe: secrets, the token and the database are kept.

**Backups.** `calm-backup` dumps every database in `calm-db` nightly: `calm-<stamp>.dump` as before and `calm_dashboard-<stamp>.dump` beside it, 14 days kept. That change lives in `calm-server/deploy/backup.sh`, so it starts once calm-server is redeployed (`calm-server/deploy/push-to-tower.sh`); `tower.sh` prints a note while the old loop is still running. Restore inside calm-db with `pg_restore -U calm -d calm_dashboard --clean <file>.dump`. Losing this database costs little: settings, commitments and acknowledgements; everything else is re-read from calm-server.

```sh
docker logs -f calm-dashboard
grep TOKEN /mnt/user/appdata/calm-dashboard/.env      # the dashboard's device token
```
