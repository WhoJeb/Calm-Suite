# Follow-ups: reminders, menu bar, import, trash, undo

Status: needs-triage

## What

Pieces deferred from tickets 07 and 09 and from the trash/undo work.

## Context

- **Drag-and-drop .ics** onto the window (09 allowed picker *or* drop; only the picker exists).
- **Clicking a notification** activates the app but does not open that event. `tauri-plugin-notification` desktop `on_action` could route it (needs the event id in the payload and a frontend handler).
- **Notification permission**: the desktop plugin always reports "granted"; macOS prompts on first post. A debug (unbundled) build may not be able to post notifications at all; verify with a bundled build (`npm run tauri build -- --debug`).
- **Menu-bar icon** was not visually checked in the unattended run (no screen-recording permission); the app started and created the tray without errors.
- **Trash across devices**: a restored event is a new event; other devices still list the old tombstone in their Trash (`trash_restored` is local). Could sync a "restored_as" marker.
- **Reminders of hidden calendars** still fire (hiding is a view choice). Confirm with the user.
- **Import gaps**: RDATE, EXRULE, RANGE=THISANDFUTURE exceptions and timed alarms *after* the start are kept as "Imported details" only; uncommon Windows zone names fall back to the viewer zone; VTIMEZONE blocks without `X-LIC-LOCATION` and with a non-IANA TZID are not converted from their offset rules.
- **Undo** is in memory (50 steps, cleared on restart) and covers changes made through commands (not show/hide of calendars, not sync pulls).

## Acceptance criteria

- [ ] Decide which of these to do; split into tickets.

## Comments
