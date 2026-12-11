# Calm Dashboard: design read

Written 2026-12-12. No code yet: this is the read and the decisions, for you to confirm before a concept is picked and a build plan is written.

## 0. What the suite already gives us (this changes the brief a bit)

The brief imagines three app APIs to aggregate. In the repo there is **one** server, `calm-server` (FastAPI, Postgres on Tower, port 8787 behind `tailscale serve`), and all three apps already live in it:

| App | What the server has today | Can the dashboard read it? |
| --- | --- | --- |
| Calm Time | Full REST API: `/v1/time/timer`, `/entries`, `/reports/summary`, `/reports/weekly`, `/goals`, projects with `estimate_minutes`, rates, daily/weekly goal minutes in settings | **Yes, now.** Everything the Today, Breakdown and Goals panels need is there. |
| Calm Calendar | Sync only (`/v1/sync/push`, `/pull`). Events are stored with their RRULE; the server never expands recurrences. No read endpoint. | **Not yet.** Needs a small read endpoint added to calm-server (see 2). |
| Calm Notes | REST API: search, pages, databases, daily note; a favourites table (pinned pages) | **Mostly.** Needs a tiny "favourites + recently edited" endpoint. Notes isn't deployed to Tower yet (issue #18). |

Two consequences:

- **"One app is offline" mostly means "calm-server is offline"**, and then all three are offline together. The per-app outage case still exists (a bug in one module, Notes not deployed yet, an endpoint that errors), but the main failure to design for is the whole server being unreachable.
- **Some data the brief wants has no source yet**: phone screen time (YouTube, Instagram), Mac activity, "reading". See 5.

## 1. Where the dashboard lives

**Recommendation: its own project and its own container, as you asked**: folder `Calm Dashboard/`, container `calm-dashboard` on Tower, talking to calm-server over HTTP like any other client. It never reads calm-server's tables directly; it goes through the same API as the apps and Ada, so a change inside calm-server can't silently break it.

The honest alternative: make it a module inside calm-server (one less container, no token, no network hop). It's simpler, but it mixes "the place data lives" with "a page that looks at data", and every dashboard tweak would mean redeploying the server all your devices sync through. Standalone is the better shape for something you'll iterate on visually a lot.

## 2. How it aggregates: hybrid, request-time with a last-good cache

- **On each page load (and every 30 s while open), the dashboard's backend calls calm-server live.** It's the same machine and the same Docker network, so calls take milliseconds; a sync job would only add staleness.
- **Every successful answer is saved as "last good"** (one row per panel, in Postgres). If a call fails or takes over ~1.5 s, the panel shows the last good copy with its time: "Couldn't reach Calm Notes · showing 02:31". If the whole server is down, the page still renders from cache with one line at the top.
- **Each panel is independent**: one failing source greys one panel, never the page.
- **Live updates**: the running timer ticks in the browser from its start time, so it needs no polling. Later, the dashboard can listen to calm-server's existing change streams (SSE) for instant refresh; not needed for the MVP.

Freshness vs resilience, plainly: live calls give you the truth to the second while the server is up; the cache gives you something useful when it isn't. A full sync copy in Postgres would add a worker and a second copy of your data for no real gain on a single-user LAN.

**What calm-server needs (small, and useful to Ada too):**
- `GET /v1/calendar/events?from=&to=`: events in a window with recurrences expanded (python-dateutil's rrule plus the stored overrides). Ada can use the same endpoint as a `calendar_*` MCP tool later.
- `GET /v1/notes/recent` (recently edited) and favourites in the same answer.
- Optionally `GET /v1/time/gaps?day=`: untracked stretches computed next to the data. (It could live in the dashboard instead; see 4.)

## 3. Stack

- **Backend: FastAPI (Python, uv)**, the same as calm-server, so you have one language, one test style and one Dockerfile pattern. Its jobs: hold the calm-server token (the browser never sees it), call the APIs, compute the accountability facts (gaps, night patterns), cache the last good answers.
- **Frontend: Svelte + Vite, built to static files and served by the same FastAPI process.** Your Tauri apps are already Svelte, so components, theme tokens (`design/tokens.json`) and habits carry over. **No Tauri**: there's nothing native to reach, and a browser tab is the client.
- **One container**, multi-stage build (node builds the UI, python serves it).

## 4. Database

**Recommendation: use the existing `calm-db` Postgres instance, but give the dashboard its own database in it** (`calm_dashboard`, its own login). You get one Postgres to run and back up (the nightly `pg_dump` in calm-backup just adds a second database), and the dashboard can't touch suite data even by accident.

What it stores (little):
- the last-good cache, one row per panel;
- **commitments** (see 5): "Reading, 30 min a day, counts Calm Time project *Reading*, planned in the calendar as events titled *Reading…*";
- a daily summary row written at day rollover (tracked, untracked, after-midnight minutes, screen time), so streaks and "this week vs last week" don't need to rescan history.

## 5. Accountability data: what exists and what doesn't

| Signal | Source | Status |
| --- | --- | --- |
| Untracked stretches | Calm Time entries vs your active window for the day | Computable now |
| Timer left running | Calm Time (`long_timer_hours` is already a setting) | Now |
| Planned reading vs actual | Calendar events titled "Reading…" vs Calm Time project "Reading" | Now for Time, needs the calendar endpoint |
| Norwegian streak | Calm Time project "Norwegian" | Now |
| After-midnight work | Entry timestamps | Now |
| Phone screen time (YouTube, Instagram) | Android's usage-stats API, read by an Android app and pushed to calm-server | **Doesn't exist.** Calm Time Android isn't built; a small "Calm Pulse" collector or a module of Calm Time Android could do it |
| Mac screen time | Calm Time Mac's planned activity tracking (the Search browser's tab URLs) | Planned, not built |

**"Commitments" is the idea that ties it together:** a small list you define on the dashboard ("Reading 30 min/day", "Norwegian 45 min/day", "YouTube under 30 min after midnight"). Each says where its *plan* comes from (calendar) and where its *actual* comes from (a Calm Time project or a screen-time app). The dashboard then shows plan vs actual in one blunt line. It is the only "feature" the dashboard owns, and it's what makes it more than three widgets glued together.

## 6. Night work: when does "today" end?

A night worker's Friday shift ends at 4 a.m. on Saturday. If the dashboard splits days at midnight, every shift is cut in two and "today" is wrong half the time. **Recommendation: a day-rollover hour (default 06:00).** Everything ("today", daily goal, streaks, gaps) uses it. Calm Time's own reports split at midnight today; the dashboard would pass explicit time windows, so Calm Time doesn't have to change.

Gaps also need a definition: "untracked" counts only inside your **active window** (first tracked minute or first event of the shift until now), not while you sleep.

## 7. On Tower

- Container `calm-dashboard` on the same Docker network as `calm-db` and `calm-server` (`calm`), built and started by `Calm Dashboard/deploy/tower.sh`, redeployed from the Mac with `push-to-tower.sh`: the exact pattern calm-server uses.
- It reaches calm-server at `http://calm-server:8787` inside the network (no TLS hop, no Tailscale), with its own device token (`calm-admin add-device --name dashboard`).
- Exposed with `tailscale serve --https=8788` → `https://unraid-server.tailfc0f2a.ts.net:8788` (443 belongs to Unraid's UI, 8787 to calm-server). Tailnet only.
- No login page: being on your tailnet is the auth. An optional bearer token can be added later if you ever want it outside.
- Note: calm-server's device tokens aren't read-only, so the dashboard's token *could* write. It'll only use GETs; a read-only token scope in calm-server is a cheap later hardening.

## 8. Build order (useful from week one)

1. **Time only.** Today (timer, entries), breakdown, goals, gaps, long timers. Calm Time's API is complete, so this is a genuinely useful page on its own.
2. **Calendar.** Add the events endpoint to calm-server; then "what's next", the plan lane, and planned-vs-actual commitments.
3. **Notes.** Pinned + recent links; needs Notes on Tower (#18) and the small endpoint.
4. **Screen time.** Only once an Android collector exists; until then the panel says "no source yet" in one line, or is hidden.

Before an app's data exists, its panel shows one quiet line, not an empty box with a spinner.

## 9. Questions where your answer changes things

1. **Day rollover:** what hour does your "day" end: 06:00, or something else? Does it vary (e.g. weekends)?
2. **Screen time:** do you want the phone-usage collector built (an Android piece reading usage stats → calm-server)? It's the only way to get YouTube and Instagram numbers, and it's a separate small project.
3. **Commitments:** which ones, with numbers? (e.g. Reading 30 min/day, Norwegian 45 min/day, YouTube < 30 min after midnight.) And are "Reading" and "Norwegian" Calm Time projects you'll track under?
4. **Standalone container:** confirm standalone over a module in calm-server (I recommend standalone).
5. **Phone browser:** desktop-first as asked, but do you want it to work decently in Chrome on the Pixel too (one column)? It's cheap if planned now.
