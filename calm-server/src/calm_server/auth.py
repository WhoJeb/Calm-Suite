"""Device registration and bearer-token auth. Only SHA-256 hashes of tokens are stored."""

from __future__ import annotations

import hashlib
import hmac
import secrets
import uuid
from datetime import timedelta

from sqlalchemy import select
from sqlalchemy.orm import sessionmaker

from .db import Device, utcnow

# "other" is for agents and scripts (Ada, a shell script) rather than an app.
PLATFORMS = {"mac", "android", "other"}
LAST_SEEN_RESOLUTION = timedelta(seconds=60)


def hash_token(token: str) -> str:
    # Tokens are 256-bit random values, so a plain SHA-256 is enough (no salt/KDF needed).
    return hashlib.sha256(token.encode()).hexdigest()


def normalise_code(code: str) -> str:
    return "".join(code.split()).replace("-", "").upper()


def pairing_code_ok(given: str, expected: str) -> bool:
    return hmac.compare_digest(normalise_code(given).encode(), normalise_code(expected).encode())


def register_device(Session_: sessionmaker, name: str, platform: str) -> tuple[str, str]:
    token = secrets.token_urlsafe(32)
    device_id = str(uuid.uuid4())
    now = utcnow()
    with Session_.begin() as s:
        s.add(Device(
            id=device_id, name=name, platform=platform, token_hash=hash_token(token),
            created_at=now, last_seen_at=now, revoked_at=None,
        ))
    return device_id, token


def authenticate(Session_: sessionmaker, token: str) -> Device | None:
    """Return the active device for this token (updating last_seen_at), or None."""
    with Session_.begin() as s:
        dev = s.execute(
            select(Device).where(Device.token_hash == hash_token(token))
        ).scalar_one_or_none()
        if dev is None or dev.revoked_at is not None:
            return None
        now = utcnow()
        if dev.last_seen_at is None or now - dev.last_seen_at >= LAST_SEEN_RESOLUTION:
            dev.last_seen_at = now
        return dev
