"""The FastAPI app: one server for the whole Calm suite.

- `/v1/health`, `/v1/devices*`: shared by every app (one device list, one pairing code).
- `/v1/sync/*`: Calm Calendar's sync (docs/sync-protocol.md).
- `/v1/calendar/events`: Calm Calendar read with repeating events expanded (calendar_read.py).
- `/v1/time/*`: Calm Time's REST API, and its own sync at `/v1/time/sync/*`.
- `/v1/notes/*`: Calm Notes' REST API for Ada, its sync at `/v1/notes/sync/*`
  and its image/file storage at `/v1/notes/assets/*`.
- `/mcp`: Ada's tools for Calm Time, Calm Notes and the calendar (MCP over streamable HTTP, bearer token).
"""

from __future__ import annotations

import asyncio
import json
import logging
from contextlib import asynccontextmanager
from typing import Any

from fastapi import Depends, FastAPI, Query, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from fastapi.concurrency import run_in_threadpool
from mcp.server.transport_security import TransportSecuritySettings
from sqlalchemy import select
from starlette.exceptions import HTTPException as StarletteHTTPException

from . import PROTOCOL_VERSION
from .auth import PLATFORMS, authenticate, pairing_code_ok, register_device
from .calendar_read import register_tools as register_calendar_tools
from .calendar_read import router as calendar_router
from .config import Settings
from .db import Device, fmt_ts, init_db, make_engine, utcnow
from .events import Broker
from .sync import InvalidCursor, parse_cursor, prune_applied_mutations, pull, push
from .notes import db as notes_db
from .notes.assets import router as notes_assets_router
from .notes.mcp import register_tools as register_notes_tools
from .notes.routes import router as notes_router
from .notes.sync_routes import router as notes_sync_router
from .time import db as time_db
from .time.auth import BearerAuthMiddleware
from .time.errors import CalmError
from .time.mcp import build_mcp_server
from .time.routes import router as time_router
from .time.service import ensure_settings
from .time.sync_routes import router as time_sync_router

log = logging.getLogger("calm_server")

MAX_BATCH = 1000
MAX_PULL_LIMIT = 1000


class ApiError(Exception):
    STATUS = {"unauthorized": 401, "forbidden": 403, "invalid": 400, "not_found": 404, "server": 500}

    def __init__(self, kind: str, message: str):
        self.kind, self.message = kind, message


def error_response(kind: str, message: str, status: int | None = None) -> JSONResponse:
    return JSONResponse(
        {"error": {"kind": kind, "message": message}},
        status_code=status or ApiError.STATUS[kind],
        headers={"WWW-Authenticate": "Bearer"} if kind == "unauthorized" else None,
    )


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    engine = make_engine(settings.database_url)
    Session_ = init_db(engine)
    broker = Broker()

    # Calm Time's tables live in the same database.
    time_db.bind(engine)
    with time_db.session_scope() as s:
        ensure_settings(s)

    # Calm Notes too: its tables were made by the same migrations (0002). It has
    # its own SSE broker, so Notes devices are only nudged by Notes changes.
    notes_broker = Broker()
    notes_db.bind(engine, notes_broker)

    mcp_server = build_mcp_server()
    register_notes_tools(mcp_server)  # Notes' tools join Calm Time's on the one /mcp server
    register_calendar_tools(mcp_server, Session_)  # and calendar_list_events
    # The MCP SDK guards against "DNS rebinding" by checking the Host header,
    # which would refuse Tower's Tailscale name. Every /mcp request must carry
    # a valid bearer token anyway, so that guard is switched off here.
    mcp_app = mcp_server.streamable_http_app(
        streamable_http_path="/mcp",
        transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=False),
    )

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        pruned = prune_applied_mutations(Session_, settings.mutation_retention_days)
        if pruned:
            log.info("pruned %d applied mutation records older than %d days",
                     pruned, settings.mutation_retention_days)
        async with mcp_server.session_manager.run():
            yield
        engine.dispose()

    app = FastAPI(title="calm-server", version=PROTOCOL_VERSION, lifespan=lifespan,
                  docs_url=None, redoc_url=None, openapi_url=None)
    app.state.settings = settings
    app.state.session_factory = Session_
    app.state.broker = broker
    app.state.notes_broker = notes_broker

    # --- errors: always {"error": {"kind", "message"}} -------------------

    @app.exception_handler(ApiError)
    async def _api_error(_req, exc: ApiError):
        return error_response(exc.kind, exc.message)

    @app.exception_handler(CalmError)
    async def _calm_error(_req, exc: CalmError):
        return JSONResponse(exc.to_dict(), status_code=exc.status,
                            headers={"WWW-Authenticate": "Bearer"} if exc.kind == "unauthorized" else None)

    @app.exception_handler(RequestValidationError)
    async def _validation_error(_req, exc: RequestValidationError):
        first = exc.errors()[0] if exc.errors() else {}
        where = ".".join(str(p) for p in first.get("loc", ()))
        return error_response("invalid", f"{where}: {first.get('msg', 'invalid request')}")

    @app.exception_handler(StarletteHTTPException)
    async def _http_error(_req, exc: StarletteHTTPException):
        kind = {401: "unauthorized", 403: "forbidden", 404: "not_found"}.get(exc.status_code)
        if kind is None:
            kind = "server" if exc.status_code >= 500 else "invalid"
        return error_response(kind, str(exc.detail), exc.status_code)

    @app.exception_handler(Exception)
    async def _unhandled(_req, exc: Exception):
        log.exception("unhandled error")
        return error_response("server", "internal server error")

    # --- auth dependency -------------------------------------------------

    def current_device(request: Request) -> Device:
        header = request.headers.get("authorization", "")
        scheme, _, token = header.partition(" ")
        if scheme.lower() != "bearer" or not token.strip():
            raise ApiError("unauthorized", "missing bearer token")
        device = authenticate(Session_, token.strip())
        if device is None:
            raise ApiError("unauthorized", "unknown or revoked token")
        return device

    async def json_body(request: Request) -> Any:
        try:
            return await request.json()
        except Exception:
            raise ApiError("invalid", "body must be JSON") from None

    # --- endpoints -------------------------------------------------------

    @app.get("/v1/health")
    def health():
        return {"ok": True, "version": PROTOCOL_VERSION}

    @app.post("/v1/devices")
    async def devices_register(request: Request):
        body = await json_body(request)
        if not isinstance(body, dict):
            raise ApiError("invalid", "body must be an object")
        code = body.get("pairing_code")
        if not isinstance(code, str) or not pairing_code_ok(code, settings.pairing_code):
            raise ApiError("forbidden", "wrong pairing code")
        name, platform = body.get("name"), body.get("platform")
        if not isinstance(name, str) or not name.strip() or len(name) > 200:
            raise ApiError("invalid", "name must be a non-empty string (max 200 chars)")
        if platform not in PLATFORMS:
            raise ApiError("invalid", f"platform must be one of {sorted(PLATFORMS)}")
        device_id, token = await run_in_threadpool(register_device, Session_, name.strip(), platform)
        return {"device_id": device_id, "token": token}

    @app.get("/v1/devices")
    def devices_list(_device: Device = Depends(current_device)):
        with Session_() as s:
            devs = s.execute(select(Device).order_by(Device.created_at)).scalars().all()
        return {"devices": [
            {"device_id": d.id, "name": d.name, "platform": d.platform,
             "created_at": fmt_ts(d.created_at), "last_seen_at": fmt_ts(d.last_seen_at),
             "revoked_at": fmt_ts(d.revoked_at)} for d in devs
        ]}

    @app.post("/v1/devices/{device_id}/revoke")
    def devices_revoke(device_id: str, device: Device = Depends(current_device)):
        # A device may only revoke its own token (unpairing). Revoking another
        # device is done on the server with `calm-admin revoke-device`, so a
        # leaked token (Ada's, a script's) can't unpair the user's other devices.
        if device_id != device.id:
            raise ApiError("forbidden", "a device can only revoke itself; "
                                        "use `calm-admin revoke-device` on the server")
        with Session_.begin() as s:
            dev = s.get(Device, device_id)
            if dev is None:
                raise ApiError("not_found", "no such device")
            if dev.revoked_at is None:
                dev.revoked_at = utcnow()
            return {"device_id": dev.id, "revoked_at": fmt_ts(dev.revoked_at)}

    @app.post("/v1/sync/push")
    async def sync_push(request: Request, device: Device = Depends(current_device)):
        body = await json_body(request)
        mutations = body.get("mutations") if isinstance(body, dict) else None
        if not isinstance(mutations, list):
            raise ApiError("invalid", "body must be {\"mutations\": [...]}")
        if len(mutations) > MAX_BATCH:
            raise ApiError("invalid", f"at most {MAX_BATCH} mutations per push")
        results, last_seq = await run_in_threadpool(push, Session_, device.id, mutations)
        if last_seq is not None:
            broker.publish(str(last_seq))
        return {"results": results}

    @app.get("/v1/sync/pull")
    def sync_pull(
        since: str | None = Query(default=None),
        limit: int = Query(default=500, ge=1, le=MAX_PULL_LIMIT),
        _device: Device = Depends(current_device),
    ):
        try:
            cursor = parse_cursor(since)
        except InvalidCursor as e:
            raise ApiError("invalid", str(e)) from None
        return pull(Session_, cursor, limit)

    @app.get("/v1/sync/stream")
    async def sync_stream(request: Request, _device: Device = Depends(current_device)):
        sub = broker.subscribe()
        ping = settings.sse_ping_seconds

        async def gen():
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
                    yield f"event: changed\ndata: {json.dumps({'cursor': cursor})}\n\n"
            finally:
                broker.unsubscribe(sub)

        return StreamingResponse(
            gen(), media_type="text/event-stream",
            headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
        )

    # --- Calm Calendar (read) --------------------------------------------

    app.include_router(calendar_router)

    # --- Calm Time ------------------------------------------------------

    app.include_router(time_router)
    app.include_router(time_sync_router)

    # --- Calm Notes -----------------------------------------------------

    app.include_router(notes_sync_router)
    app.include_router(notes_assets_router)
    app.include_router(notes_router)
    app.router.routes.extend(mcp_app.routes)  # exactly /mcp
    app.add_middleware(BearerAuthMiddleware, session_factory=Session_, prefixes=("/mcp",))

    return app
