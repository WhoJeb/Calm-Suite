# Calm Calendar — Android app

Kotlin + Jetpack Compose, Room, WorkManager, AlarmManager, OkHttp + kotlinx.serialization, lib-recur.
Package `app.calm.calendar`, minSdk 34, compile/target SDK 36. Syncs with `calm-server` per `docs/sync-protocol.md`.

## Build, test, install

```sh
cd "Calm Calendar/android"
./gradlew testDebugUnitTest assembleDebug        # JVM tests incl. shared vectors, then the APK
adb -s <serial> install --user 0 -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell am start --user 0 -n app.calm.calendar/.MainActivity
```

The tests read the shared vectors from `../shared/test-vectors` (passed to the test JVM as
the system property `calm.vectors`). Each vector is its own JUnit case.

## Layout

```
app/src/main/java/app/calm/calendar/
├── core/           pure Kotlin, JVM-tested
│   ├── Model.kt        Room entities = wire entities (+ hidden, seeded), outbox, kv; JSON field mapping
│   ├── Time.kt         wall-clock + IANA zone rules, gap/overlap policy, When
│   ├── Recurrence.kt   lib-recur expansion in wall-clock time, rule rewriting (shift, split)
│   ├── SeriesEdit.kt   this / following / all edits and deletes → writer ops
│   ├── Writer.kt       the ONE module that mutates synced rows (outbox, cascades, rebase)
│   ├── Store.kt        storage interface (+ MemoryStore for tests)
│   ├── Occurrences.kt  effective occurrences for the UI
│   ├── QuickAdd.kt     on-device "Lunch with Sam fri 1pm #personal" parser
│   ├── RepeatSpec.kt   repeat picker ↔ RRULE: presets, custom rules, rules in words ("Monthly on the 3rd Saturday")
│   ├── ReminderPlan.kt which alarms to set (next 14 days)
│   ├── Undo.kt         one-step undo: the inverse ops of a change, from before/after snapshots
│   ├── Ics.kt          one occurrence as an .ics file (Share)
│   └── Seed.kt         first-run sample rows (seeded, no outbox)
├── data/           Room database + RoomStore, Repository (app-wide access, debounced sync, undo)
├── sync/           SyncApi (OkHttp), SyncEngine (push → pull → seed rule, unpair + revoke),
│                   LiveStream (SSE nudges while in the foreground), SyncWorker (15 min)
├── reminders/      exact alarms, notification channel "Reminders", boot/time-change rescheduling
└── ui/             Compose, in the Meridian look (navy / peach / Inter), laid out like Meridian's phone app
    ├── Root.kt         header, bottom bar (Month · Week · Day · Agenda), + button, snackbar with Undo, pages; Actions
    ├── MonthView.kt    swipeable month grid (week numbers optional) + the selected day's events
    ├── TimeGrid.kt     Week and Day: all-day lane, hour grid, teal now-line, pinch zoom, tap to create,
    │                   long-press drag to move, second time zone gutter; layoutDay (overlap columns)
    ├── AgendaView.kt   the next 12 months; swipe left deletes, right duplicates
    ├── Detail.kt       event details: Edit, Duplicate, Share (.ics), Delete
    ├── Editor.kt       full-screen editor, repeat presets + custom repeat, date/time/zone pickers
    ├── QuickCreate.kt  "New event" sheet: natural-language title with a live preview
    ├── Search.kt       upcoming and past matches
    ├── Calendars.kt    show/hide, colour (12 swatches), rename, default reminders, add, delete
    ├── Settings.kt     week start, open on, event length, default calendar, second zone, week numbers,
    │                   theme, notifications, sync pairing
    ├── Theme.kt        Meridian day/night colours, Inter type scale, swatches; Prefs.kt per-phone settings;
    └── Icons.kt, Format.kt, Components.kt
```

## Notes

- Sync triggers: launch, resume, 3 s after a local edit, every 15 minutes (WorkManager), and, while the
  app is visible, `GET /v1/sync/stream`: a `changed` nudge with a newer cursor pulls after 500 ms
  (debounced); the stream reconnects with backoff 1 s → 60 s, pulls once after each reconnect, and is
  closed when the app goes to the background (ProcessLifecycleOwner) or is unpaired.
- Unpair calls `POST /v1/devices/{id}/revoke` first; if that fails (offline, server error) the phone
  unpairs anyway and the status line says the server couldn't be told.
- Tapping a reminder notification opens that occurrence's details (its day selected underneath),
  also from a cold start.
- Every create, edit, move, duplicate and delete (events and calendars) shows a snackbar with Undo.
  Undo writes the inverse change through the Writer, so it syncs like any edit; a deleted row comes
  back under a new id (deletes win on the server).
- Labels are no longer shown or edited; `#tag` in quick add still picks a calendar, and labels already on
  events are kept and synced untouched.
- Per-phone settings (theme, open on, event length, default calendar, second zone, week numbers, hour
  height) are SharedPreferences `ui`, not synced, as on the Mac. Week start stays in the store.

- Server URL defaults to Tower, `https://unraid-server.tailfc0f2a.ts.net:8787`. Pairing is always offered in Settings (a phone paired with a server that has gone away can pair again), and switching servers unpairs first. Cleartext HTTP is allowed only for the old Mac address `100.124.253.88`
  host and loopback (`res/xml/network_security_config.xml`); during development the phone can reach
  the Mac's server through `adb reverse tcp:8787 tcp:8787` at `http://127.0.0.1:8787`.
- Pinch in Week and Day changes the hour height. Tapping the month title opens Go to date.
- Debug builds accept test commands from adb (for driving a locked phone), e.g.
  `am start --user 0 -n app.calm.calendar/.MainActivity --es calm_server_url http://127.0.0.1:8787 --es calm_pair CODE`.
  Extras: `calm_server_url`, `calm_pair`, `calm_quick_add`, `calm_edit_from` + `calm_edit_to`, `calm_sync`,
  `calm_unpair` (revokes and unpairs), `calm_notify_test` (posts the next reminder's notification now).
  Release builds ignore them.
- Font: Inter (variable, opsz + wght) bundled from google/fonts as `res/font/inter.ttf` under the SIL OFL;
  licence in `docs/OFL-Inter.txt`. Themes: Meridian day and night, following the phone unless set in Settings → Theme.
