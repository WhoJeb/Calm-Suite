# ADR 0002: Calm Dashboard reads calm-server only over HTTP, and computes everything once in the shift snapshot

Status: accepted, 2026-12-12
Context: Calm Dashboard (spec `Calm Dashboard/spec.md` §1, §3–§6; reasoning in `.scratch/calm-dashboard/design-read.md`)

## Context

Calm Dashboard shows one shift (see GLOSSARY "Shift") from data that belongs to other apps: Calm Time's entries, Calendar's events, Notes' pages, later the phone's screen time. All of it lives in calm-server's database on Tower. The dashboard also has three themes (Lantern, Logbook, Telemetry) that draw the same facts very differently. We need to decide:

- **how the dashboard gets its data**: read calm-server's database directly, or go through its HTTP API;
- **where the derived facts are worked out** (shift totals, gaps, held-out long timers, streaks, estimates): in the backend once, or in each theme.

It has to stay correct when calm-server's schema moves (it has migrations now, and Notes and Time each have their own sync engine), keep working when one upstream is down, and never let two themes show two different numbers for the same night.

## Options considered

| Option | Why not / why |
| --- | --- |
| Open calm-server's Postgres directly (read-only login) | Rejected: couples the dashboard to every table, column and tombstone rule in three apps. calm-server's rules (one running timer, rate snapshots, recurrence expansion, Notes' Trash and rows) would be re-implemented, and every calm-server migration could silently break the dashboard. |
| A dashboard module inside calm-server | Rejected: calm-server is the sync meeting point for every device; a UI with its own settings, cache and themes doesn't belong in it, and a dashboard bug shouldn't be able to take sync down. |
| **A separate service that reads calm-server's HTTP API with its own device token** | **Chosen.** The API is already the contract for Ada and the apps, has tests, and hides storage. Two small read endpoints are added where none existed (`/v1/calendar/events`, `/v1/notes/home`). |
| Each theme computes from raw entries in the browser | Rejected: three copies of the shift rules in TypeScript, and the themes would disagree the first time one is fixed and the others aren't. |
| **The backend computes one shift snapshot; themes only format and draw it** | **Chosen.** |

## Decision

1. **HTTP only.** The dashboard talks to calm-server only through its HTTP API, with its own device token (`CALM_SERVER_TOKEN`, made with `calm-admin add-device`). It never opens calm-server's database, even though both live in the same `calm-db`; its own tables are in a separate database, `calm_dashboard`.
2. **Use the server's numbers where it has them.** Entry durations, `billable` and `earnings_cents` come from Calm Time's responses; the dashboard clips and scales them but never recomputes rates. Recurrences are expanded by calm-server.
3. **Cache raw responses, per source.** The last good response of each source is kept (`panel_cache`). A failing source shows as `stale` or `unavailable` (GLOSSARY "Freshness") and never fails the page: `GET /api/snapshot` answers 200 whenever the dashboard itself is up. The computations always run on the best data available, so a stale Notes list doesn't freeze the live timer.
4. **One shift snapshot.** All derived facts (the shift, the active window, gaps, flags and held-out entries, totals, week, goals and streaks, commitments, estimates) are computed once, by pure functions in `shift.py` with `now` passed in, and sent as one JSON object. Themes receive only that object; they format values with the shared `format.ts` and never derive a number of their own. The one thing the browser computes is the running timer's tick, from `timer.start`.

## Consequences

- calm-server can change its storage freely; only its HTTP responses are a contract, and those already have tests.
- The dashboard needs calm-server endpoints for anything it shows. Adding one (as for calendar events and Notes' home list) means a calm-server change with tests, not a quick query.
- Each snapshot costs a handful of HTTP calls on Tower's local Docker network (1.5 s timeout each, the 90-day history fetched at most every 10 minutes). Fine for one user and a 30 s refresh.
- A new theme is only drawing: it can't get a total wrong, and a fixed rule is fixed in every theme at once. Rules are tested once, in pytest, against fixtures with an explicit `now`.
- The dashboard's own data (settings, commitments, acknowledgements, cache) is small and rebuildable; losing it loses no tracked time.
