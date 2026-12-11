"""The FastAPI app: the dashboard's HTTP API (spec §9) and its static web build.

No auth: the tailnet is the boundary. Errors are calm-server's shape,
`{"error": {"kind", "message"}}`.
"""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager
from datetime import UTC, datetime
from pathlib import Path
from typing import Any, Callable

import httpx
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse
from sqlalchemy import select
from starlette.exceptions import HTTPException as StarletteHTTPException

from . import VERSION
from .calm_client import CalmClient, Ok
from .config import Config
from .db import Commitment, FlagAck, init_db, make_engine, utcnow
from .settings_store import (
    ApiError,
    commitment_dict,
    create_commitment,
    ensure_settings,
    get_commitment,
    settings_dict,
    update_commitment,
    update_settings,
)
from .snapshot import Catalog, Context, build_snapshot, parse_instant
from .sources import PanelStore, TimeSource

log = logging.getLogger("calm_dashboard")


def error_response(kind: str, message: str, status: int) -> JSONResponse:
    return JSONResponse({"error": {"kind": kind, "message": message}}, status_code=status)


def create_app(
    config: Config | None = None,
    *,
    transport: httpx.AsyncBaseTransport | None = None,
    clock: Callable[[], datetime] | None = None,
) -> FastAPI:
    """`transport` and `clock` are for tests: a fake calm-server and a fixed real time."""
    config = config or Config.from_env()
    clock = clock or (lambda: datetime.now(UTC).replace(microsecond=0))
    engine = make_engine(config.database_url)
    sessions = init_db(engine)
    client = CalmClient(config.calm_server_url, config.calm_server_token, transport=transport)
    store = PanelStore(sessions)
    ctx = Context(sessions=sessions, client=client, store=store, time_source=TimeSource(client, store))

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        yield
        await client.aclose()
        engine.dispose()

    app = FastAPI(title="calm-dashboard", version=VERSION, lifespan=lifespan,
                  docs_url=None, redoc_url=None, openapi_url=None)
    app.state.config = config
    app.state.ctx = ctx

    # ---- errors ----------------------------------------------------------

    @app.exception_handler(ApiError)
    async def _api_error(_req, exc: ApiError):
        return error_response(exc.kind, exc.message, exc.status)

    @app.exception_handler(RequestValidationError)
    async def _validation_error(_req, exc: RequestValidationError):
        first = exc.errors()[0] if exc.errors() else {}
        where = ".".join(str(p) for p in first.get("loc", ()))
        return error_response("invalid", f"{where}: {first.get('msg', 'invalid request')}", 400)

    @app.exception_handler(StarletteHTTPException)
    async def _http_error(_req, exc: StarletteHTTPException):
        kind = {404: "not_found", 405: "invalid"}.get(exc.status_code, "server" if exc.status_code >= 500 else "invalid")
        return error_response(kind, str(exc.detail), exc.status_code)

    @app.exception_handler(Exception)
    async def _unhandled(_req, exc: Exception):
        log.exception("unhandled error")
        return error_response("server", "internal error", 500)

    async def json_body(request: Request) -> Any:
        raw = await request.body()
        if not raw.strip():
            return {}
        try:
            return await request.json()
        except ValueError:
            raise ApiError("invalid", "body must be JSON") from None

    # ---- API -------------------------------------------------------------

    @app.get("/api/health")
    def health():
        return {"ok": True, "version": VERSION}

    @app.get("/api/snapshot")
    async def snapshot(tz: str | None = None, now: str | None = None):
        moment = clock()
        if now and config.allow_fake_now:
            try:
                moment = parse_instant(now)
            except ValueError:
                raise ApiError("invalid", f"now must be an ISO 8601 instant: {now!r}") from None
        return await build_snapshot(ctx, now=moment, tz_param=tz)

    @app.get("/api/settings")
    def get_settings():
        with sessions.begin() as s:
            return settings_dict(ensure_settings(s))

    @app.put("/api/settings")
    async def put_settings(request: Request):
        body = await json_body(request)
        with sessions.begin() as s:
            return update_settings(s, body)

    @app.get("/api/commitments")
    def list_commitments():
        with sessions() as s:
            rows = s.scalars(select(Commitment).order_by(Commitment.sort, Commitment.created_at)).all()
            return {"commitments": [commitment_dict(c) for c in rows]}

    @app.post("/api/commitments")
    async def post_commitment(request: Request):
        body = await json_body(request)
        with sessions.begin() as s:
            return commitment_dict(create_commitment(s, body))

    @app.put("/api/commitments/{commitment_id}")
    async def put_commitment(commitment_id: str, request: Request):
        body = await json_body(request)
        with sessions.begin() as s:
            return commitment_dict(update_commitment(s, commitment_id, body))

    @app.delete("/api/commitments/{commitment_id}")
    def delete_commitment(commitment_id: str):
        with sessions.begin() as s:
            s.delete(get_commitment(s, commitment_id))
        return {"deleted": True, "id": commitment_id}

    @app.get("/api/projects")
    async def projects():
        """Calm Time's active projects, for the commitments form. Falls back to the cache."""
        result = await client.catalog("projects")
        if isinstance(result, Ok):
            payload = {"projects": result.data.get("projects", []), "clients": []}
        else:
            cached = store.load("time")
            if cached is None or (cached[0] or {}).get("projects") is None:
                raise ApiError("unavailable", "couldn't reach calm-server")
            payload = cached[0]
        catalog = Catalog(payload)
        return {"projects": [{**catalog.project_ref(p["id"]), "client": catalog.client_name(p["id"])}
                             for p in payload["projects"] if p.get("id")]}

    @app.post("/api/flags/{entry_id}/ack")
    async def ack_flag(entry_id: str, request: Request):
        """Put a long timer back into totals, until the entry is next edited.

        The entry's `updated_at` comes from the body (`{"updated_at": ...}`) or from
        the last Calm Time data the dashboard fetched.
        """
        body = await json_body(request)
        updated_at = body.get("updated_at") if isinstance(body, dict) else None
        if updated_at is not None and not isinstance(updated_at, str):
            raise ApiError("invalid", "updated_at must be text")
        if not updated_at:
            cached = store.load("time")
            entries = ((cached[0] or {}).get("entries") or []) if cached else []
            match = next((e for e in entries if e.get("id") == entry_id), None)
            if match is None:
                raise ApiError("not_found", f"no entry with id {entry_id} in the dashboard's Calm Time data")
            updated_at = match.get("updated_at") or ""
        with sessions.begin() as s:
            row = s.get(FlagAck, entry_id)
            if row is None:
                row = FlagAck(entry_id=entry_id, entry_updated_at=updated_at, acked_at=utcnow())
                s.add(row)
            else:
                row.entry_updated_at, row.acked_at = updated_at, utcnow()
            return {"ack": {"entry_id": entry_id, "entry_updated_at": updated_at,
                            "acked_at": row.acked_at.isoformat()}}

    @app.api_route("/api/{rest:path}", methods=["GET", "POST", "PUT", "PATCH", "DELETE"])
    def api_not_found(rest: str):
        raise ApiError("not_found", f"no such endpoint: /api/{rest}")

    # ---- the web build (SPA fallback to index.html) ------------------------

    web_dir = Path(config.web_dir)

    @app.get("/{path:path}", include_in_schema=False)
    def static(path: str):
        root = web_dir.resolve()
        if not root.is_dir():
            raise ApiError("not_found", f"the web build isn't there ({root}); run `npm run build` in web/")
        candidate = (root / path).resolve() if path else root
        if candidate.is_relative_to(root):
            for option in (candidate, candidate.with_name(candidate.name + ".html"), candidate / "index.html"):
                if option.is_file():
                    return FileResponse(option)
        for fallback in ("index.html", "200.html"):
            if (root / fallback).is_file():
                return FileResponse(root / fallback)
        raise ApiError("not_found", "the web build has no index.html")

    return app
