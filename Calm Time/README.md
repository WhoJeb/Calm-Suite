# Calm Time — prototype

Good morning. This is the first working prototype: the server (with Ada's MCP tools) and the
Mac app. Android and the automatic activity tracker are not built yet (build-plan phases 4 and 3).

## Try it in 3 steps

1. **Start the server** (the same one Calm Calendar uses; leave it running). If it's already
   running from before the merge, stop it with Ctrl-C and start it again so it has Calm Time:

   ```bash
   cd calm-server && scripts/run-local.sh
   ```

   First time only, make the Mac app a token (printed once, copy it):

   ```bash
   cd calm-server && uv run calm-admin add-device --name "Calm Time Mac" --platform mac
   ```

2. **Open the Mac app** (a debug build is already made):

   ```bash
   open "Calm Time/mac/src-tauri/target/debug/bundle/macos/Calm Time.app"
   ```

   Or run it from source with live reload: `cd "Calm Time/mac" && npm run tauri dev`.

3. **Connect them:** in the app, Settings → Sync: server `http://127.0.0.1:8787`, the token from step 1, Save.
   Without this the app works fully on its own ("Local only").

## Things to try

- Type "fix sync bug @calm /sync #dev $" and press Enter: starts a billable timer on Calm Time.
- ⌃⌥Space from anywhere stops it, or opens quick start; the menu bar shows `● 1:42 …`.
- Start a timer from the terminal; the app picks it up within 30 s and stops its own:
  `curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"description":"From curl"}' http://127.0.0.1:8787/v1/time/timer/start`
- Leave the Mac idle for 5 min with a timer running, then come back: the "Away …" panel.
- Reports → This week → Export CSV (saved to ~/Downloads).

## Ada

MCP endpoint: `http://127.0.0.1:8787/mcp` (streamable HTTP), header `Authorization: Bearer <token>`.
Make Ada its own token: `cd calm-server && uv run calm-admin add-device --name ada`.
Details in `calm-server/README.md`.

## Where things are

| What | Where | Tests |
| --- | --- | --- |
| Server (shared with Calm Calendar): sync, REST, MCP | `calm-server/`, Calm Time's part in `src/calm_server/time/` | `uv run pytest` — 117 pass (Calendar + Time) |
| Mac app | `Calm Time/mac/` | `cargo test` 38 pass (+1 end-to-end, passes against a running server); vitest 24 pass; `npm run check` clean |
| Shared rule cases | `Calm Time/shared/test-vectors/timer.json` | run by both sides |
| Spec the prototype was built from | `.scratch/calm-time-prototype/spec.md` | |

## Known kinks to work out together

- Seen only in a browser preview, not yet in the real window: the menu-bar title and the
  long-timer notification. Notifications from an unsigned debug build may need allowing in
  System Settings → Notifications.
- CSV export saves straight to ~/Downloads (no save dialog yet). Undo after delete brings the
  entry back with a new id. The app icon is borrowed from Calm Calendar.
- Not committed to git; nothing deployed to Tower.
