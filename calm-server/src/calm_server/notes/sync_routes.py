"""HTTP doors into the Notes sync engine: `/v1/notes/sync/push`, `/pull` and `/stream` (spec §9).

Deliberately thin, like Calm Time's: check the token, hand the JSON to
`calm_server.notes.sync`, return its answer. The body of a push is read as
plain JSON (not a strict pydantic model) so one malformed mutation is
`rejected` on its own, with a reason, instead of failing the whole push.

The stream is the same SSE design as Calendar's (`calm_server.events.Broker`),
with its own broker so Notes devices are only nudged by Notes changes, and the
`changed` event carries the Notes cursor.
"""

from __future__ import annotations

import asyncio
import json
from typing import Any

from fastapi import APIRouter, Depends, Query, Request
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import StreamingResponse

from calm_server.notes import db, sync
from calm_server.notes.errors import invalid
from calm_server.time.auth import Device, require_device

router = APIRouter(prefix="/v1/notes/sync", tags=["notes sync"])


@router.post("/push")
async def push(request: Request, device: Device = Depends(require_device)) -> dict[str, Any]:
    try:
        body = await request.json()
    except ValueError:
        raise invalid("body must be JSON") from None
    mutations = body.get("mutations") if isinstance(body, dict) else None
    if not isinstance(mutations, list):
        raise invalid('body must be {"mutations": [...]}')
    if len(mutations) > sync.MAX_BATCH:
        raise invalid(f"at most {sync.MAX_BATCH} mutations per push")
    results, last_seq = await run_in_threadpool(sync.push, db.session_factory(), device.id, mutations)
    db.announce(last_seq)  # nudge open streams
    return {"results": results}


@router.get("/pull")
def pull(
    since: int = Query(0, ge=0, description="The cursor from the previous pull (0 = everything)."),
    limit: int = Query(sync.PULL_DEFAULT, ge=1, le=sync.PULL_MAX),
    device: Device = Depends(require_device),
) -> dict[str, Any]:
    with db.session_scope() as session:
        return sync.pull(session, since, limit)


@router.get("/stream")
async def stream(request: Request, device: Device = Depends(require_device)) -> StreamingResponse:
    broker = request.app.state.notes_broker
    ping = request.app.state.settings.sse_ping_seconds
    sub = broker.subscribe()

    async def events():
        _loop, queue = sub
        try:
            yield ": connected\n\n"
            while True:
                try:
                    cursor = await asyncio.wait_for(queue.get(), timeout=ping)
                except asyncio.TimeoutError:
                    if await request.is_disconnected():
                        break
                    yield ": ping\n\n"
                    continue
                yield f"event: changed\ndata: {json.dumps({'cursor': int(cursor)})}\n\n"
        finally:
            broker.unsubscribe(sub)

    return StreamingResponse(events(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})
