# Calm Dashboard: build plan

Written 2026-12-12. Direction chosen: **Lantern is the default look; Logbook and Telemetry are themes you can switch to.** Read with `design-read.md`, `ui-concepts.md` and `mockups/`.

Until you answer the open questions (end of this file), the plan uses these defaults: the day rolls over at 06:00, it's a standalone container, desktop-first, and screen time waits for a phone collector.

## The one architectural idea: one snapshot, three layouts

Logbook, Lantern and Telemetry differ in layout, not just in colour, so a "theme" here means a **layout plus its colours and fonts**. To keep three layouts affordable:

- **The backend computes everything once**, into one JSON object: the **shift snapshot**. It holds the shift window, the running timer, entries, gaps, calendar items, per-project totals for today and the week, estimates, goals, streaks, flags (long timers, missed plans), the Notes links, and a `freshness` block per source (`live` / `stale since 02:31` / `not connected`).
- **Each theme is only a Svelte layout component plus a token set.** It reads the snapshot and draws it. None of them does maths or calls calm-server, so the three themes can never disagree about a number.
- Adding a fourth theme later means one layout file and one token entry, with no backend work.

The theme switcher sits in the top strip next to "synced 02:47" (the same idea as the suite's Settings "Theme" dropdown). The choice is saved per browser. An optional **Auto** mode is cheap to add: Logbook while the sun is up and Lantern after sunset, reusing the Daylight theme's sunrise maths. It's off by default; say if you want it.

From the other two concepts, Lantern borrows:
- a small **freshness dot** on every panel header (from Telemetry);
- **gaps as first-class rows/lanes**, which it already has. The Logbook theme covers Lantern's weak spot, daylight.

## Facts the plan relies on (checked in calm-server)

- Calm Time's `/v1/time/entries` and `/reports/*` filter by **whole dates** (midnight to midnight), and `/goals` counts streaks on midnight days, Monday to Friday. So the dashboard fetches raw entries for the dates a shift touches (Friday and Saturday) and does all shift-day maths itself, using `daily_goal_minutes`, `weekly_goal_minutes`, `long_timer_hours` and `home_timezone` from `/v1/time/settings`. Calm Time doesn't change.
- Calendar has no read API; events are stored with an unexpanded RRULE. → Phase 2 adds one.
- Notes has favourites and search but no "home" list; it isn't on Tower yet (issue #18). → Phase 3.

## Phase 0: Foundations (small)

- Folder `Calm Dashboard/` with:
  - `server/`: FastAPI, uv, pytest. Same layout and conventions as calm-server.
  - `web/`: Svelte + Vite, built to static files that FastAPI serves.
  - `deploy/`: `tower.sh`, `push-to-tower.sh`.
  - `README.md`.
- A Dockerfile with a multi-stage build: node builds `web/`, python serves both.
- The database `calm_dashboard` inside the existing `calm-db`, with its own login. Alembic from the start (one migration: `panel_cache`, `settings`).
- Glossary terms in `GLOSSARY.md`: **Shift**, **Rollover hour**, **Active window**, **Gap**, **Flag**, **Commitment**, **Freshness**, **Shift snapshot**.
- One ADR: "Dashboard reads calm-server only through its HTTP API; all derived facts live in the snapshot".
- A device token for the dashboard: `calm-admin add-device --name dashboard`, kept in `/mnt/user/appdata/calm-dashboard/.env`.

## Phase 1: MVP, Calm Time + Lantern (the first useful version)

**Backend**
1. `calm_client.py`: a thin HTTP client for calm-server (timer, entries, projects, settings). It uses a 1.5 s timeout and turns every failure into a typed "unavailable" result.
2. `shift.py`, **the core, written test-first**. It works out:
   - the shift window: rollover hour, plus the active window from the first entry or event to now;
   - entries clipped to the shift;
   - **gaps** (untracked stretches of 15 min or more, longest marked);
   - **flags** (a timer running longer than `long_timer_hours`, held out of totals until edited);
   - after-midnight minutes;
   - per-project today and week totals, estimate vs actual, billable hours and A$;
   - goals and streaks on shift days.

   The test fixtures reproduce the mockup data exactly (Friday 12 Dec, 7:10 tracked, 5:58 untracked, the 2:03 longest gap, Thursday's 9:12 timer), so the numbers in the mockups double as test expectations.
3. `snapshot.py`: builds the shift snapshot from the sources. Each source succeeds or falls back to its row in `panel_cache` with its time; a missing source is `not connected`.
4. `GET /api/snapshot` (plus `GET /api/health`).

**Frontend**
5. The theme registry and token loading, with one theme (Lantern) registered.
6. The Lantern layout:
   - the timer hero, which ticks in the browser from the start time;
   - "next" (empty until Phase 2: the one line "Calendar not connected yet");
   - the shift timeline with the tracked and untracked lanes (the calendar and phone lanes are hidden when they have no source);
   - Tonight by project, Five nights, Gaps, Streaks;
   - the Notes column as one quiet line.
7. Refresh every 30 s; the page shows "stale since…" when a refresh fails.

**Deploy**
8. `tower.sh` runs `calm-dashboard` on the `calm` network, reaches `http://calm-server:8787`, and publishes on `127.0.0.1:8788`. Then `tailscale serve --https=8788` → `https://unraid-server.tailfc0f2a.ts.net:8788`. Add the new database to calm-backup's dump.

**Done when:** the page on your tailnet shows tonight's real Calm Time data in Lantern, the numbers match Calm Time's own reports, and stopping calm-server turns it into "showing 02:31" instead of an error page.

## Phase 2: Calendar

1. **In calm-server:** `GET /v1/calendar/events?from=&to=&tz=` expands RRULEs (python-dateutil) and applies overrides and exceptions, with tests including DST and cross-midnight events. Add the matching MCP tool `calendar_list_events` for Ada, since it costs little once the endpoint exists.
2. **Dashboard:**
   - the calendar lane on the timeline;
   - the "next" cue;
   - tomorrow's first items;
   - **missed plans**: an event whose matching commitment has no tracked time.
3. **Commitments:** a table plus a small settings page. Each commitment has a name, a target per day or week, a match rule for the plan (calendar title starts with "Reading"), and a match rule for the actual (Calm Time project "Reading"). Lantern shows them in the Gaps column ("Reading planned 3:30 this week. Tracked 0:45.").

## Phase 3: Notes

1. **In calm-server:** `GET /v1/notes/home` returns favourites plus the last 5 pages you edited, with titles and ids.
2. **Dashboard:** the Notes panel with links out. **Open point:** a link from a browser can only open the Mac app if Calm Notes registers a URL scheme (e.g. `calm-notes://page/<id>`). If it doesn't have one, adding it to the Tauri app is a small task, and the dashboard falls back to plain titles.
3. Depends on Notes being deployed to Tower (#18, which needs the assets volume fix first).

## Phase 4: Logbook and Telemetry themes

Pure frontend on the finished snapshot:
1. The **Logbook** layout (Paper tokens: sand `#EFE9DF`, ink `#1A1A1A`).
2. The **Telemetry** layout, which needs a week-by-hour grid. The snapshot adds an `hours[7][24]` block, which is cheap to compute in `shift.py`.
3. The theme switcher in the top strip, and the optional Auto mode.
4. Register the three themes in `design/tokens.json` as `lantern`, `logbook` and `telemetry`, so the suite's token build knows them.

**Note:** Telemetry is light-only, as mocked. At 3 a.m. that's bright. A dark Telemetry variant is a small extra if you want one.

## Phase 5: Screen time (needs your go-ahead)

A small Android collector, either standalone or later part of Calm Time Android. It reads the Pixel's usage stats (per-app minutes, split into hour buckets) and pushes them to a new `/v1/pulse/*` module in calm-server. The dashboard then fills the phone lane and the YouTube/Instagram lines. Until then those lines don't appear; they don't sit there blank.

## Later, when useful

- Live refresh over calm-server's existing SSE streams instead of a 30 s poll.
- A read-only token scope in calm-server, so the dashboard's token can't write.
- A one-column layout for Chrome on the Pixel.
- A daily summary row written at rollover, so history and "vs last week" stay fast.

## Open questions (the defaults above apply until answered)

1. What hour does your day end? (06:00 assumed.)
2. Should Phase 5 (the phone-usage collector) happen?
3. Which commitments, with numbers? (Reading 30 min/day, Norwegian 45 min/day and YouTube under 30 min after midnight are placeholders.)
4. Standalone container (assumed) or a module in calm-server?
5. Should it work in Chrome on the Pixel too?
6. New: do you want Auto theme switching (Logbook by day, Lantern by night)?
