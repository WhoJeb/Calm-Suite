# Calm Time — prototype

Good morning. This is the first working prototype: the server (with Ada's MCP tools) and the
Mac app. Android and the automatic activity tracker are not built yet (build-plan phases 4 and 3).

## Try it in 3 steps

1. **The server** is calm-server on Tower (the same one Calm Calendar uses):
   `https://unraid-server.tailfc0f2a.ts.net:8787`, reachable over Tailscale.

2. **Open the Mac app** from Applications (or run it from source with live reload:
   `cd "Calm Time/mac" && npm run tauri dev`).

3. **Pair them:** in the app, Settings → Sync: the server address and the server's pairing code
   (the same code Calm Calendar uses; on Tower it is `CALM_PAIRING_CODE` in
   `/mnt/user/appdata/calm/.env`), then **Pair this Mac**.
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
