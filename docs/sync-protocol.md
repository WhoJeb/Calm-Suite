# Calm sync protocol v1

The wire contract between `calm-server` and every Calm client (Mac, Android). Clients map their local schema to these names in their sync module; the server stores rows generically and never interprets calendar semantics beyond what is listed here.

## Transport and auth

- Base URL: `http://<host>:8787` for the prototype (traffic rides the Tailscale tunnel, which is already encrypted). On Tower it will sit behind `tailscale serve` as HTTPS. Clients take the base URL from settings.
- `GET /v1/health` → `{"ok": true, "version": "1"}`. No auth.
- `POST /v1/devices` body `{"name": "Ethan's Mac", "platform": "mac" | "android" | "other", "pairing_code": "…"}` → `{"device_id": "<uuid>", "token": "<opaque>"}`. The pairing code is set on the server (`CALM_PAIRING_CODE`). Wrong code → 403.
- Every other endpoint needs `Authorization: Bearer <token>`. Unknown or revoked token → 401.
- `POST /v1/devices/{device_id}/revoke` (Bearer auth; self-only: `device_id` must be the caller's own, e.g. when unpairing) → `{"device_id": "…", "revoked_at": "<UTC timestamp>"}`; the token stops working. Any other id, unknown ones included → 403. Already-revoked or unknown token → 401. Other devices are revoked on the server with `calm-admin revoke-device --id <id>`.

## Entities and fields

All ids are client-generated UUIDs (lowercase, hyphenated). Times are strings:

- **Timed values**: wall-clock `YYYY-MM-DDTHH:MM:SS` plus an IANA `timezone` field on the row. Never UTC, never an offset.
- **All-day values**: `YYYY-MM-DD`. All-day `end` is exclusive.
- **Metadata** (`created_at`, `updated_at`, `deleted_at`): UTC `YYYY-MM-DDTHH:MM:SS.ffffffZ`, set by the server.

| entity | fields (besides metadata) |
| --- | --- |
| `calendar` | `name`, `colour` (hex), `glyph` (one of ● ■ ▲ ◆ ○ □), `sort_order` (int), `default_reminders` (list of reminder) |
| `label` | `name`, `colour` (hex) |
| `event` | `calendar_id`, `title`, `description`, `location`, `all_day` (bool), `start`, `end`, `timezone` (IANA or null when all-day), `rrule` (RFC 5545 RRULE body without `RRULE:`, or null), `exdates` (list of nominal recurrence ids), `label_ids` (list), `attendees` (list of `{"name","email"}`), `reminders` (list of reminder) |
| `override` | `event_id`, `recurrence_id` (the occurrence's nominal original start, same format as the series' `start`), `cancelled` (bool), and any of `title`, `description`, `location`, `all_day`, `start`, `end`, `timezone`, `calendar_id`, `label_ids`, `attendees`, `reminders`, where **null means "inherit from the series"** |

A **reminder** is `{"minutes_before": 10}` for timed events, or `{"days_before": 1, "at": "09:00"}` for all-day events.

**Not synced (per-device view state):** calendar show/hide, selected view, window state. Clients keep these locally.

Metadata on every row as returned by the server: `id`, `version` (int, starts at 1, +1 per applied change), `created_at`, `updated_at`, `deleted_at` (null or timestamp; a tombstone).

## Push

`POST /v1/sync/push`

```json
{
  "mutations": [
    {
      "mutation_id": "uuid",
      "entity": "event",
      "id": "uuid",
      "op": "upsert",
      "base_version": 3,
      "fields": { "title": "Standup", "start": "2026-12-14T09:00:00" }
    },
    { "mutation_id": "uuid", "entity": "override", "id": "uuid", "op": "delete", "base_version": 1 }
  ]
}
```

- `op: "upsert"`: `fields` holds **only the changed fields**. If the row does not exist it is created from `fields` (`base_version` is 0). If it exists, each field is applied in turn.
- `op: "delete"`: sets `deleted_at`. Clients send cascades (an event's overrides, a calendar's events) as their own delete mutations; the server does not cascade.
- Mutations apply in order within a batch, each in its own transaction.

Response: `{"results": [{"mutation_id", "status", "row"}]}`, one per mutation, in order.

- `applied`: applied cleanly. `row` is the full server row after the change.
- `merged`: applied, but at least one field had been changed by another device since `base_version`. The incoming value wins (last arrival wins, per field) and the losing value is recorded in history. `row` is the full row.
- `duplicate`: this `mutation_id` was already applied (kept 30 days). `row` is the current row. Retrying a batch is always safe.
- `ignored_deleted`: the row is tombstoned, so the upsert is ignored (delete wins). `row` is the tombstoned row.
- `rejected`: invalid (unknown entity, malformed fields). Includes `"error"`. The client drops the mutation and logs it.

**Field-level conflict detection.** The server keeps, per row, the version at which each field last changed. A field conflicts when that version is greater than the mutation's `base_version`.

## Pull

`GET /v1/sync/pull?since=<cursor>&limit=500`

- `since` is an opaque string; send `0` or omit it for the first sync.
- Returns `{"changes": [{"entity", "row"}], "cursor": "<string>", "has_more": bool}`. `changes` lists every row (tombstones included) whose server change sequence is greater than `since`, in change order.
- Loop while `has_more` is true.

**Client apply rule:**

- A row with no pending local mutations is replaced by the server row (origin remote, so no outbox entry).
- A row with pending local mutations takes the server row, and the pending changed fields are re-applied on top locally (rebase); they will be pushed next.

## Live nudges

`GET /v1/sync/stream` (Server-Sent Events, auth required) sends `event: changed` with `data: {"cursor": "<string>"}` whenever any row changes, plus a `: ping` comment every 25 s. Clients pull when nudged. Android does not hold this open in the background; it syncs on launch, on resume, after local edits, and every 15 minutes via WorkManager.

## Sync round (client)

1. Push all outbox mutations, oldest first, in batches of up to 200. Remove each one whose status is `applied`, `merged`, `duplicate`, `ignored_deleted` or `rejected`. On a network error stop and keep the outbox.
2. Pull until `has_more` is false. Store the cursor only after the rows are applied.
3. If any result was `merged` or `ignored_deleted`, the following pull carries the truth.

## First sync on a new device (seed data)

Seeded sample rows are local-only and never in the outbox. On the first successful pull:

- If the server returned any calendars, delete the local seed rows that have never been edited.
- If the server has no calendars, turn the seed rows into normal local creates (enqueue them), so the first device's starter calendars become shared.

## Errors

Every non-2xx response has the body `{"error": {"kind": "...", "message": "..."}}`, where `kind` is one of `unauthorized`, `forbidden`, `invalid`, `not_found` or `server`.
