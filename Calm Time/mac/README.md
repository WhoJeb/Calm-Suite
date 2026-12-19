# Calm Time — Mac app

A personal time tracker (like Toggl Track, for one person) in the suite's
Meridian look (Inter, navy/peach; light and dark follow the Mac). It works
fully on its own; point it at your Calm server and it syncs with your phone
and with Ada.

Tauri 2 (Rust) + SvelteKit (Svelte 5) + TypeScript, built like `Calm Calendar/mac`.

## Run it

```sh
npm install
npm run tauri dev        # the app, with live reload
```

Build a real app bundle:

```sh
npm run tauri build -- --debug --bundles app
open "src-tauri/target/debug/bundle/macos/Calm Time.app"
```

Your data lives in `~/Library/Application Support/app.calm.time/calm-time.sqlite3`.
The first launch adds three sample projects (Calm Time ■, Work ▲, Personal ●) and
three tags (#dev #design #admin). They're ordinary rows and sync like everything else.

Closing the window keeps Calm Time in the menu bar. Quit from the menu-bar menu.

## Connect to the server

1. Start the server (see `calm-server/time-server/README.md`), e.g. on this Mac:
   `cd calm-server/time-server && CALM_DEV_TOKEN=dev uv run uvicorn app.main:app --port 8484`
2. Make a token for this Mac: `uv run python -m app.cli create-device --name mac`
   (or use the dev token `dev` while testing).
3. In the app: **Settings → Sync**. Put in the address (`http://127.0.0.1:8484`, or
   `http://tower:8484` over Tailscale later) and the token, then **Save**.

The app syncs every 30 seconds, 2 seconds after you change something, and when
you press **Sync now**. The title band shows "Synced 10:42", "Offline — 3 changes
waiting" or "Local only". Leave the address empty to stay local only.

## Keyboard

| Key | What it does |
| --- | --- |
| ⌃⌥Space | from anywhere on the Mac: stop the timer, or open Calm Time ready to type |
| ⌘K | quick entry from anywhere in the window |
| S | start (focuses the field) / stop |
| N | new manual entry |
| C | continue the selected entry |
| E or Enter | edit the selected entry |
| ⌘D | split the selected entry |
| ↑ ↓ (or J K) | move the selection |
| ⌫ | delete the selected entry (Undo in the bar at the bottom) |
| ⌘Z | undo the last delete |
| T | today (back to the top of the Timer screen) |
| / | search entries (Week screen) |
| \ | show / hide the Timer screen's right panel |
| Esc | close the editor or the ⌘K bar |

Quick entry: `Fix sync bug @calm /sync #dev $` starts a timer on project
"Calm Time", task "Sync", tag #dev, billable. Add a time to log a finished entry
instead: `Standup @work 45m yesterday`, `Review 9:00-10:30`. `@`, `/` and `#`
only match things that already exist; nothing is created from a typo.

## Tests

```sh
cd src-tauri && cargo test     # rules vs Calm Time/shared/test-vectors/timer.json, outbox, sync
npm test                       # quick-entry parser, formatting, reports, ribbon, periods, swatches
npm run check                  # Svelte + TypeScript
```

`src-tauri/tests/e2e_server.rs` runs the sync client against a real server; it's
skipped unless you ask for it (instructions at the top of that file).

## Where things are

- `src-tauri/src/rules.rs` — the time rules R1–R7 (same cases as the server)
- `src-tauri/src/mutation.rs` — the only code that writes rows and the sync outbox
- `src-tauri/src/store.rs` — start/stop/edit/split, projects, tags …
- `src-tauri/src/sync.rs` — push the outbox, pull changes
- `src-tauri/src/background.rs`, `tray.rs`, `idle.rs` — sync loop, menu bar, idle time, reminders
- `src/lib/api.ts` — the only door from the UI to Rust (with a browser mock for `npm run dev`)
- `src/lib/quickEntry.ts`, `report.ts`, `format.ts`, `period.ts`, `ribbon.ts`, `look.ts` — pure TypeScript, unit-tested
- `src/lib/components/` — the screens: Timer (running card, day ribbon, today), Week, Reports,
  Projects, Tags, Settings; Tags and Settings are under the sliders button

In a plain browser (`npm run dev`, mock data) `?view=reports` (or week, projects, tags,
settings) opens that screen directly, for looking at layouts.

## Not done yet

- The menu-bar item is text only (no icon), and the app icon is Calm Calendar's for now.
- Notifications from an unsigned debug build may not appear until macOS allows them
  (System Settings → Notifications → Calm Time).
- No invoices, no share links, no activity tracking, no Android (later phases).
- Fixed-fee projects show their fee next to the report total, not inside it.
- Reports: one level of grouping chosen from a list (project → task, tag, client);
  the timesheet shows the week of the range (its last week for longer ranges).
  No "untracked" tile (gaps aren't worked out anywhere yet) and no PDF/HTML export.
- The Timer screen has no "Next on calendar" list: Calm Time doesn't read Calm Calendar yet.
- Undo covers deletes only. Deleted entries come back with a new id.
- Settings: currency is fixed to A$ and weeks always start on Monday.
- Several quick edits to a brand-new row before it syncs are sent as separate
  changes; the server keeps the "losing" values in its history table (harmless).
