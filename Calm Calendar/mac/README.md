# Calm Calendar — Mac app

The desktop app of Calm Calendar, built with [Tauri 2](https://tauri.app): a Rust
back end that owns the data, and a Svelte 5 + TypeScript front end that draws it.
Your data lives on your Mac and the app works offline. If you pair it with your
Calm server (see "Sync with your server" below), it also syncs with your other
devices; unpaired, it makes no network requests.

## Run it

You need Rust (`rustup`), Node 20+ and the Xcode command-line tools.

```sh
cd "Calm Calendar/mac"
npm install            # once, and after dependencies change
npm run tauri dev      # opens the app with live reload
```

Other useful commands (run from `Calm Calendar/mac`):

| Command | What it does |
| --- | --- |
| `npm run check` | Type-checks the Svelte/TypeScript code |
| `npm test` | Runs the TypeScript unit tests (vitest) |
| `npm run build` | Builds the front end into `build/` |
| `npm run tauri build -- --debug` | Builds a runnable `Calm Calendar.app` (debug) |
| `npm run tokens` | Regenerates CSS variables from `design/tokens.json` |
| `cd src-tauri && cargo test` | Runs the Rust tests: recurrence vectors, series edits, sync against a fake server |
| `cd src-tauri && CALM_E2E_URL=http://127.0.0.1:8787 CALM_E2E_PAIRING_CODE=… cargo test --test sync_e2e -- --nocapture` | Sync round trip against a real running calm-server (skipped without the variables) |
| `npm run dev` | Front end only, in a normal browser, with fake data (layout work) |

Your data lives in `~/Library/Application Support/app.calm.calendar/calm-calendar.sqlite3`.
Delete that file to start again with fresh sample data.

## Sync with your server

1. Start `calm-server` (see `Project Calm/calm-server/README.md`). Its pairing
   code is `CALM_PAIRING_CODE` in `calm-server/.env`.
2. In the app, click the sync label at the top right of the window (or
   Calendars → Settings, or ⌘,). Enter the server address (default `http://127.0.0.1:8787`; over
   Tailscale use the server's tailnet name) and the pairing code, then
   **Pair this Mac**.
3. That's it. The app syncs on start, ~3 s after each change, every 5 minutes,
   when the server announces a change (live event stream), and on **Sync now**.
   The label at the top right shows the state ("Synced 2 min ago",
   "Offline · 3 changes waiting", …).

First sync: if the server already has calendars, the untouched sample data on
this Mac is dropped and the server's data comes down. If the server is empty,
the sample calendars are uploaded and become shared. Anything you created or
edited yourself is always uploaded.

**Unpair** first asks the server to revoke this Mac
(`POST /v1/devices/{id}/revoke`, 5 s timeout), then forgets the token and
device id whatever the answer; your local data stays. If the server can't be
reached (or refuses), the Mac is still unpaired and Settings says so: revoke
it later on the server with `uv run calm-admin revoke-device --id <id>`
(a device can only revoke itself). The device token is
kept in `~/Library/Application Support/app.calm.calendar/sync-token` (readable
only by you, mode 0600), not in the Keychain, because debug builds are re-signed
on every build and macOS would then ask for your password on each launch. Server
address, device id and the pull cursor live in the database (`sync_state`).
Calendar show/hide is per device and is never synced.

## Reminders and the menu bar

Reminders appear as macOS notifications ("■ Standup" / "09:00–09:15 · Room 2").
Calm Calendar adds a calendar icon to the menu bar listing what is left of
today (up to 5 events), with **Open Calm Calendar**, **Sync now** and **Quit**.
Closing the window only hides it, so reminders keep firing; quit with ⌘Q or
the menu-bar item. The Dock icon behaves as for any app (it stays while the
app runs; clicking it shows the window again). We kept the standard Dock
behaviour so the app is easy to find and ⌘Tab works.

- A timed event's reminder fires N minutes before its real start (DST-safe);
  an all-day reminder ("1 day before at 09:00") fires at that wall-clock time
  in this Mac's current time zone.
- Overrides, cancelled occurrences and skipped dates are respected; an
  occurrence's own reminders replace the series'.
- Each reminder fires once (remembered in `reminders_fired`). If the Mac was
  asleep, reminders up to 10 minutes late still fire once after waking; older
  ones are dropped. The schedule is rebuilt after every change, every sync
  pull, on a time-zone change or clock jump, and at least every 5 minutes.
- macOS asks for notification permission the first time a reminder fires
  (debug builds may appear as a different app in System Settings →
  Notifications).
- Hiding a calendar only hides it from view; its reminders still fire.
- Clicking a reminder notification shows the window, jumps to that day and
  opens the event (that occurrence, for a repeating event). Clicking one of
  today's events in the menu-bar menu does the same. Rust emits
  `open-occurrence` `{event_id, recurrence_id, date}`; `+page.svelte` listens.
  Clicks need the app bundle: in a built `Calm Calendar.app` (`npm run tauri
  build -- --debug`) reminders are posted through Apple's
  UNUserNotificationCenter (`src-tauri/src/mac_notify.rs`), whose delegate
  reports the click. In `npm run tauri dev` (no bundle) they go through
  `tauri-plugin-notification` and show as Terminal; clicking them does not
  open the event (that plugin's macOS click reporting gives up after 2 s
  there). If macOS refuses the bundled app's notification permission, the
  reminder falls back to the plugin too. The menu-bar lines work in both.

## Import, export, Trash, undo

- **Import .ics** (Calendars sheet): choose a file, then a calendar (or a new one
  named after the file). Works with Proton, Google, Apple, Outlook and
  Thunderbird exports: time zones (IANA, Windows names, VTIMEZONE locations),
  all-day events, repeat rules, skipped dates, changed and cancelled
  occurrences, alarms, attendees and categories (as labels). Anything Calm
  does not use is kept at the end of the description under "Imported
  details:" and counted in the summary. Importing the same file again updates
  the events it imported before instead of duplicating them.
- **Export everything** (Calendars sheet): all calendars, as a standard .ics file.
- **Trash** (Calendars sheet, bottom): events deleted in the last 30 days. Restoring
  creates a *new* event with the same details (the server treats deletions
  as final). Deleted rows are removed for good after 30 days, or when you
  empty the Trash, but only once the deletion has reached the server.
- **Undo** on the toast after every change, and **⌘Z / ⇧⌘Z**, undo and redo
  the last 50 changes made in this session (an import or a "this and following"
  edit is one step). Undoing a delete
  restores the event as a new event, as above.

## Folder structure

```
mac/
├── src/                         Svelte front end (what you see)
│   ├── routes/
│   │   ├── +layout.svelte       loads the Inter font + global styles
│   │   └── +page.svelte         the window: state, every save, keyboard shortcuts
│   └── lib/
│       ├── api.ts               the only file that calls Rust (invoke) or listens to its events
│       ├── mock.ts              fake data when running in a plain browser
│       ├── types.ts             TypeScript copies of the Rust data shapes
│       ├── dates.ts             date helpers working on "YYYY-MM-DD" strings
│       ├── monthLayout.ts       where events go in the month grid (pure logic)
│       ├── daySpans.ts          which days an event touches, clipped per day (all views)
│       ├── timeGrid.ts          Week/Day layout: columns, all-day lanes, drag maths
│       ├── quickAdd.ts          the New event box's natural-language parser (pure, tested)
│       ├── rrule.ts             repeat presets + custom repeat ↔ RRULE text (pure, tested)
│       ├── prefs.svelte.ts      per-device preferences (Settings), kept in localStorage
│       ├── settings.ts          constants (calendar glyphs)
│       ├── syncStatus.svelte.ts shared, live sync status (from the `sync-status` event)
│       ├── syncText.ts          words for the sync status label
│       ├── styles/
│       │   ├── tokens.css       GENERATED from design/tokens.json (Meridian theme)
│       │   └── global.css       base styles: fields, buttons, switches, dialogs
│       └── ui/
│           ├── Header.svelte         title band, big title, New event box, views, tools
│           ├── QuickAddBox.svelte    the New event box (⌘K) with its live preview card
│           ├── MonthView.svelte      the month (week numbers, bars, drag to move)
│           ├── TimeView.svelte       Week and Day (hour grid, drag to create/move/resize,
│           │                         second time zone, now line)
│           ├── AgendaView.svelte     the Upcoming list
│           ├── SidePanel.svelte      mini month, the day's list, Up next, or the selected event
│           ├── MiniMonth.svelte
│           ├── QuickCreate.svelte    the small New event card beside a clicked time
│           ├── EventEditor.svelte    the full editor (sheet on the right)
│           ├── RepeatDialog.svelte   custom repeat: every N, weekdays, ends
│           ├── ScopeDialog.svelte    this / this and following / all
│           ├── CalendarsSheet.svelte show/hide, colours, default reminders, .ics, Trash
│           ├── SettingsDialog.svelte preferences, look, sync (pair, Sync now, Unpair)
│           ├── SearchDialog.svelte
│           ├── TrashDialog.svelte
│           ├── Toast.svelte + toasts.svelte.ts   "Saved … · Undo"
│           ├── Dialog.svelte         the shared modal frame
│           ├── Icon.svelte           line icons
│           └── look.ts               colours, readable ink, swatches, date words
├── src-tauri/                   Rust back end (where data lives)
│   ├── src/
│   │   ├── lib.rs               starts Tauri, opens the DB, registers commands
│   │   ├── commands.rs          functions the UI can call (thin; writes are undo steps, poke sync + reminders)
│   │   ├── reminders.rs         when reminders fire (pure-ish) + the scheduler thread
│   │   ├── mac_notify.rs        macOS notifications that open their event when clicked (.app only)
│   │   ├── tray.rs              the menu-bar item: icon, today's events, Open/Sync/Quit;
│   │   │                        opening one occurrence (`open-occurrence` event)
│   │   ├── ics/                 .ics files: parse.rs (format), import.rs (mapping), export.rs
│   │   ├── trash.rs             deleted events: list, restore-as-new, purge
│   │   ├── undo.rs              undo/redo log built from the mutation journal
│   │   ├── store.rs             the app's operations: reads, writes (via mutation), search
│   │   ├── mutation.rs          the ONLY writer of rows + the outbox; applies server rows (rebase);
│   │   │                        change journal for undo; purging old tombstones
│   │   ├── series_edit.rs       what edit/delete "this / following / all" means (pure)
│   │   ├── occurrence.rs        a series' occurrences with overrides applied (pure)
│   │   ├── recurrence.rs        expands repeat rules into occurrences (pure)
│   │   ├── event_time.rs        wall-clock + zone times, DST policy (pure)
│   │   ├── sync/                sync with calm-server
│   │   │   ├── mod.rs           SyncEngine: pairing, status events, triggers, backoff
│   │   │   ├── round.rs         one push + pull round, first-sync seed rule
│   │   │   ├── wire.rs          local schema <-> protocol (names, reminders, SSE)
│   │   │   ├── client.rs        HTTP calls (reqwest, rustls)
│   │   │   └── settings.rs      sync_state keys, token file
│   │   ├── db.rs                SQLite schema migrations
│   │   ├── models.rs            data shapes
│   │   ├── seed.rs              sample data on first run (not synced until adopted)
│   │   └── error.rs
│   ├── tests/recurrence_vectors.rs  runs ../../shared/test-vectors/recurrence.json
│   ├── tests/series_edit_vectors.rs
│   ├── tests/sync_round.rs      sync rounds against tests/support/fake_server.rs
│   ├── tests/sync_e2e.rs        against a real calm-server (opt-in, see above)
│   ├── tests/ics.rs             .ics import/export with sample files in tests/fixtures/
│   └── tauri.conf.json          window title/size, security policy
└── scripts/build-tokens.mjs     design tokens → CSS variables
```

Shared with the rest of the suite (outside this folder):

- `design/tokens.json` (suite root) — colours, fonts, sizes for every Calm app.
- `Calm Calendar/shared/test-vectors/recurrence.json` — recurrence cases that the
  Mac app, the server and Android must all agree on.

## How the pieces fit

**Two halves, one app.** Tauri gives you a native Mac window with a web view
inside. The web view runs the Svelte code (HTML/CSS/TypeScript). Next to it runs
a Rust program. They talk through *commands*: Svelte calls
`invoke("get_occurrences", {...})`, Rust runs the matching `#[tauri::command]`
function and sends back JSON.

**Rust owns the data; Svelte only draws.** The SQLite database, the rules about
what makes a valid event, and the maths of repeating events all live in Rust.
The Svelte side never stores anything permanently. It asks Rust for "everything
visible between these two dates" and draws the answer. This keeps the tricky
logic in one place that we can test with `cargo test`.

**How events are stored.**
- A timed event stores its local clock time plus a time zone, for example
  `2027-03-22T09:00:00` in `Europe/London`. That way a weekly 9 am meeting stays
  at 9 am when the clocks change.
- An all-day event stores dates only, and the end date is the day *after* it
  finishes (so a one-day event on the 4th is `start 04, end 05`).
- A repeating event is stored once, with a rule such as `FREQ=MONTHLY;BYDAY=2TU`
  ("2nd Tuesday of every month"). `recurrence.rs` turns it into individual
  *occurrences* when the month view asks. Skipping one date adds it to
  `exdates`; changing one date ("This event") adds a row to `event_overrides`.

**What the outbox is for.** Every change the app makes (create, update,
delete) is also written as a row in the `outbox` table, in the same database
transaction, holding only the changed fields. The sync round sends those rows
to the server (protocol: `Project Calm/docs/sync-protocol.md`) and removes them
once answered, then pulls other devices' changes. A pulled row replaces the
local one; if the row still has unsent local changes, those fields are put back
on top (rebase) and sent next. Related
columns on every table:
- `id` is a random UUID made on this Mac, so two devices never pick the same id.
- `version` goes up by one on each change, so the server can spot conflicts.
- `deleted_at` marks a row as deleted instead of erasing it (a *tombstone*), so
  the deletion itself can be synced.

**Where the look comes from.** `design/tokens.json` holds the colours, fonts
and sizes. `npm run tokens` (run automatically by `npm run dev` / `build`) turns
it into CSS variables like `--color-ink`; this app uses the Meridian theme
(the suite's default look). Dark and light follow the Mac, or the Appearance
setting, which sets the window's own theme. The Inter font is installed from
npm and bundled into the app; nothing is downloaded at runtime.

## Keyboard

| Key | Action |
| --- | --- |
| M / W / D / A | Month / Week / Day / Agenda view |
| T | Go to today |
| ← / K, → / J | Previous / next period (month, week, day; a week in Agenda) |
| N | New event (selected day) |
| ⌘K | New event box ("Lunch with Sam fri 1pm #personal @Café", "go to 4 March", "week") |
| / or ⌘F | Search |
| ⌘, | Settings |
| Return | Edit the selected event |
| ⌫ | Delete the selected event (a repeating one asks which) |
| ⌘D | Duplicate the selected event |
| ⌘Z / ⇧⌘Z | Undo / redo the last change |
| ⌘Return | Save, in the editor |
| Alt+↑/↓, Alt+←/→ | On a focused event in Week/Day: move 15 minutes / a day (Month: Alt+←/→) |
| Alt+Shift+↑/↓ | On a focused event in Week/Day: end 15 minutes earlier / later |
| Esc | Close what is open (card, dialog, editor), cancel a drag, else clear the selection |

Mouse: click a time to add an event there, drag down empty time to choose its
length, drag an event to move it, drag its bottom edge to change its end;
double-click a day in Month to add one that day.
