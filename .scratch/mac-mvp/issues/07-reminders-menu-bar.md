# Reminders, notifications and menu bar

Status: resolved

## What

Deliver event reminders as macOS notifications, and add a menu-bar item showing the next event and today's agenda.

## Context

- Reminders are already stored per event as minutes-before-start (`reminders`), with calendar defaults (`default_reminders`).
- Use the official Tauri notification plugin and Tauri tray support; scheduling should live in Rust and survive app restarts (recompute on launch and after each change).
- Must work without the main window open.

## Acceptance criteria

- [x] A reminder fires at the right local time, including across DST changes.
- [x] Notification permission is requested once, with a clear explanation. (The desktop plugin always reports "granted"; macOS itself prompts on the first notification. Settings → Reminders explains where to allow it.)
- [x] Menu bar shows the next event and opens the app on click.

## Comments

## Answer

Done in the Mac app (`src-tauri/src/reminders.rs`, `tray.rs`, wiring in `lib.rs`).

- **Fire times** (`reminders::fires_between`): from occurrences with overrides applied (moved, cancelled, exdates, per-occurrence reminders). Timed: N minutes before the real start instant. All-day `{days_before, at}`: wall-clock in the viewer's current zone (resolved with the `event_time` gap/overlap policy). Tests cover DST, all-day at 09:00 in two zones, "on the day" (negative), overrides and dedupe.
- **Scheduler** (`ReminderEngine`): a thread that sleeps until the next fire time but at most 30 s (the monotonic clock stops during sleep; wall-clock jumps and zone changes are detected each tick). The 14-day schedule is rebuilt after every local write and every sync pull that changed rows, on zone change/clock jump, and every 5 min.
- **Once only**: `reminders_fired` (migration 4) keeps `event|recurrence id|minutes` → fire time. Reminders up to 10 min late (wake from sleep) still fire once; moving an event re-arms it.
- **Notifications**: `tauri-plugin-notification`, title "■ Standup", body "09:00–09:15 · Room 2".
- **Menu bar**: template-image calendar glyph; menu lists what is left of today (up to 5, "09:00 ■ Standup", all-day first), then Open Calm Calendar, Sync now, Quit. Rebuilt with the schedule.
- **Window**: closing hides it (reminders keep firing); ⌘Q / menu-bar Quit ends the app; the Dock icon stays standard and reopens the window.
- **Defaults**: new events take their calendar's `default_reminders` (EventEditor and quick add already did this).

Follow-ups: `11-reminders-import-followups.md`.
