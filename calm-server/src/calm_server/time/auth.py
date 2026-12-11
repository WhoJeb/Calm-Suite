"""Calm Time uses the server's device tokens (`calm_server.auth`).

A request proves who it is with `Authorization: Bearer <token>`, the same
token a device got from `POST /v1/devices` or `calm-admin add-device`. REST
routes use `require_device` (a FastAPI dependency); the MCP endpoint is not a
FastAPI route, so `BearerAuthMiddleware` runs the same check in front of it.
"""

from __future__ import annotations

import json

from fastapi import Request
from sqlalchemy.orm import sessionmaker

from calm_server.auth import authenticate
from calm_server.db import Device
from calm_server.time.errors import CalmError

__all__ = ["Device", "BearerAuthMiddleware", "require_device"]


def bearer_token(header_value: str | None) -> str | None:
    if not header_value:
        return None
    scheme, _, token = header_value.partition(" ")
    if scheme.lower() != "bearer":
        return None
    return token.strip() or None


def _device(session_factory: sessionmaker, header_value: str | None) -> Device | None:
    token = bearer_token(header_value)
    return authenticate(session_factory, token) if token else None


def require_device(request: Request) -> Device:
    """FastAPI dependency: the calling device, or a 401 error."""
    device = _device(request.app.state.session_factory, request.headers.get("authorization"))
    if device is None:
        raise CalmError("unauthorized", "missing or invalid bearer token")
    return device


class BearerAuthMiddleware:
    """Plain ASGI middleware guarding every path under the given prefixes."""

    def __init__(self, app, session_factory: sessionmaker, prefixes: tuple[str, ...] = ("/mcp",)):
        self.app = app
        self.session_factory = session_factory
        self.prefixes = prefixes

    async def __call__(self, scope, receive, send):
        if scope["type"] == "http" and any(
            scope["path"] == p or scope["path"].startswith(p + "/") for p in self.prefixes
        ):
            headers = {k.decode().lower(): v.decode() for k, v in scope.get("headers", [])}
            device = _device(self.session_factory, headers.get("authorization"))
            if device is None:
                body = json.dumps(
                    CalmError("unauthorized", "missing or invalid bearer token").to_dict()
                ).encode()
                await send({
                    "type": "http.response.start",
                    "status": 401,
                    "headers": [(b"content-type", b"application/json"), (b"www-authenticate", b"Bearer")],
                })
                await send({"type": "http.response.body", "body": body})
                return
            scope.setdefault("state", {})["device_id"] = device.id
        await self.app(scope, receive, send)
