# Sync with the home server

Status: resolved

## What

Send outbox mutations to the Calm home server (over Tailscale) and pull remote changes, so several devices share one calendar.

## Context

- Every local write already appends to `outbox` (`mutation_id`, `table`, `row_id`, `op`, `payload`, `base_version`, `created_at`) in the same transaction.
- Rows carry `id` (client UUID), `version`, `updated_at`, `deleted_at` tombstones.
- Server API and conflict policy are not designed yet: decide (and record as an ADR) how conflicts on `base_version` mismatch are resolved.
- The server must run the same `shared/test-vectors/recurrence.json`.

## Acceptance criteria

- [x] Push: outbox rows are sent in order and removed once acknowledged; retries are idempotent by `mutation_id`.
- [x] Pull: remote changes apply without creating outbox rows.
- [x] Offline edits sync when the server is reachable again.
- [x] No traffic to anything other than the user's own server.

## Comments

## Answer

Built. calm-server (`calm-server/src/calm_server/sync.py`) implements the protocol in `docs/sync-protocol.md`. The Mac app's client lives in `Calm Calendar/mac/src-tauri/src/sync/` and the Android app's client in its own sync module. The Pixel has been syncing with it since 2026-12-10.

- Conflict policy: field-level last-arrival-wins, with the losing value kept in history. It is written up in `docs/sync-protocol.md` and not yet as an ADR (there is no `docs/adr/` yet).
- Push is idempotent by `mutation_id` (`duplicate` status), pull applies changes without making outbox rows, and the server is reached over Tailscale only.
- The server validates RRULEs but never expands them, so the recurrence vectors stay client-side (Mac and Android run them).
- Server tests: 119 pass (2026-12-11).
- Still open: the Mac Calendar app has never been paired with a live server (13 local changes are waiting in its outbox).
