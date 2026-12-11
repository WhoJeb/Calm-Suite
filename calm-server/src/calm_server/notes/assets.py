"""Images and files: `PUT` / `GET /v1/notes/assets/{sha256}` (spec §9, issue #12).

A pasted image is not stored in the database. Its bytes go to a file on disk,
named by their SHA-256 hash, and blocks refer to it by that hash. Why the hash:
- **idempotent**: uploading the same picture twice is the same file, so a retry
  (or the same image on two pages) costs nothing; a repeat upload is answered
  200 and the file is not rewritten;
- **verifiable**: the server hashes what arrives and refuses it (400) if it
  doesn't match the name, so a truncated upload can never be stored;
- **sync order is simple**: a device uploads the bytes first, then pushes the
  block that mentions the hash (and an `assets` row with filename, size, mime).

Files live under `CALM_ASSETS_DIR` (default `calm-server/data/assets`), sharded
by the first two hex characters (`ab/abcdef…`) so no folder gets huge.
The database backup does NOT include this folder; back it up too (README).

The MIME type is sniffed from the first bytes (a PNG says so itself); the
client's Content-Type is only used when the bytes say nothing recognisable.
"""

from __future__ import annotations

import hashlib
import os
import tempfile
from pathlib import Path

from fastapi import APIRouter, Depends, Request
from fastapi.responses import FileResponse, JSONResponse
from sqlalchemy import select

from calm_server.config import PROJECT_DIR
from calm_server.notes import db
from calm_server.notes.fields import SHA256_RE
from calm_server.notes.models import Asset
from calm_server.time.auth import Device, require_device
from calm_server.notes.errors import invalid, not_found, too_large

router = APIRouter(prefix="/v1/notes/assets", tags=["notes assets"])
MAX_BYTES = 50 * 1024 * 1024  # 50 MB per file
CHUNK = 1024 * 1024


def assets_dir() -> Path:
    """Read on every call (not at import), so tests can point it at a temporary folder."""
    configured = os.environ.get("CALM_ASSETS_DIR", "").strip()
    return Path(configured) if configured else PROJECT_DIR / "data" / "assets"


def path_for(sha256: str) -> Path:
    return assets_dir() / sha256[:2] / sha256


def sniff_mime(head: bytes, declared: str | None = None) -> str:
    """The file type from its first bytes ("magic numbers"), else the declared one."""
    if head.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if head.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if head.startswith((b"GIF87a", b"GIF89a")):
        return "image/gif"
    if head[:4] == b"RIFF" and head[8:12] == b"WEBP":
        return "image/webp"
    if head[4:8] == b"ftyp" and head[8:12] in (b"heic", b"heix", b"mif1", b"msf1"):
        return "image/heic"
    if head[4:8] == b"ftyp":
        return "video/mp4"
    if head.startswith(b"%PDF-"):
        return "application/pdf"
    if head.startswith(b"PK\x03\x04"):
        return "application/zip"
    stripped = head.lstrip()
    if stripped.startswith(b"<svg") or (stripped.startswith(b"<?xml") and b"<svg" in head):
        return "image/svg+xml"
    if declared:
        declared = declared.split(";")[0].strip().lower()
        if declared and declared != "application/octet-stream" and "/" in declared:
            return declared
    return "application/octet-stream"


def _check_hash(sha256: str) -> None:
    if not SHA256_RE.match(sha256):
        raise invalid("the asset id must be a lowercase hex SHA-256 (64 characters)")


@router.put("/{sha256}", summary="Upload an asset's bytes (raw body); idempotent")
async def put_asset(sha256: str, request: Request, device: Device = Depends(require_device)):
    _check_hash(sha256)
    target = path_for(sha256)
    if target.exists():
        # Same name = same bytes (it's their hash), so there is nothing to do.
        with target.open("rb") as f:
            head = f.read(512)
        return JSONResponse({"sha256": sha256, "bytes": target.stat().st_size, "mime": sniff_mime(head),
                             "stored": False}, status_code=200)
    declared_length = request.headers.get("content-length")
    if declared_length and declared_length.isdigit() and int(declared_length) > MAX_BYTES:
        raise too_large(f"assets are limited to {MAX_BYTES // (1024 * 1024)} MB")

    target.parent.mkdir(parents=True, exist_ok=True)
    digest, size, head = hashlib.sha256(), 0, b""
    # Write to a temporary file next to the target, then rename: a half-written
    # upload never appears under the real name.
    fd, tmp_name = tempfile.mkstemp(dir=target.parent, prefix=".upload-")
    try:
        with os.fdopen(fd, "wb") as tmp:
            async for chunk in request.stream():
                size += len(chunk)
                if size > MAX_BYTES:
                    raise too_large(f"assets are limited to {MAX_BYTES // (1024 * 1024)} MB")
                if len(head) < 512:
                    head += chunk[: 512 - len(head)]
                digest.update(chunk)
                tmp.write(chunk)
        if digest.hexdigest() != sha256:
            raise invalid(f"the body's SHA-256 is {digest.hexdigest()}, not {sha256}")
        os.replace(tmp_name, target)
    finally:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)
    mime = sniff_mime(head, request.headers.get("content-type"))
    return JSONResponse({"sha256": sha256, "bytes": size, "mime": mime, "stored": True}, status_code=201)


@router.get("/{sha256}", summary="Download an asset's bytes")
def get_asset(sha256: str, device: Device = Depends(require_device)):
    _check_hash(sha256)
    target = path_for(sha256)
    if not target.exists():
        raise not_found("no asset with that hash has been uploaded")
    with db.session_scope() as session:
        row = session.scalars(select(Asset).where(Asset.sha256 == sha256, Asset.deleted_at.is_(None))).first()
        mime = row.mime if row is not None and row.mime != "application/octet-stream" else None
    if mime is None:
        with target.open("rb") as f:
            mime = sniff_mime(f.read(512))
    return FileResponse(target, media_type=mime, headers={
        "X-Content-Type-Options": "nosniff",
        # An uploaded SVG could carry script; a sandbox stops it running if opened directly.
        "Content-Security-Policy": "sandbox",
        "Cache-Control": "private, max-age=31536000, immutable",
    })
