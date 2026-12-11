"""Settings, read from environment variables (and calm-server/.env if present)."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

from dotenv import load_dotenv

PROJECT_DIR = Path(__file__).resolve().parents[2]
DEFAULT_DB_PATH = PROJECT_DIR / "data" / "calm.sqlite3"


class ConfigError(RuntimeError):
    pass


def database_url_from_env() -> str:
    """CALM_DATABASE_URL, or the SQLite file in calm-server/data/ by default."""
    url = os.environ.get("CALM_DATABASE_URL", "").strip()
    if not url:
        DEFAULT_DB_PATH.parent.mkdir(parents=True, exist_ok=True)
        url = f"sqlite:///{DEFAULT_DB_PATH}"
    return url


@dataclass(frozen=True)
class Settings:
    pairing_code: str
    database_url: str
    hosts: tuple[str, ...] = ("127.0.0.1",)
    port: int = 8787
    sse_ping_seconds: float = 25.0
    mutation_retention_days: int = 30

    @classmethod
    def from_env(cls, load_env_file: bool = True) -> "Settings":
        if load_env_file:
            # Real environment variables win over the .env file.
            load_dotenv(PROJECT_DIR / ".env", override=False)
        code = os.environ.get("CALM_PAIRING_CODE", "").strip()
        if not code:
            raise ConfigError(
                "CALM_PAIRING_CODE is not set. Refusing to start: without it anyone "
                "could register a device. Set it in calm-server/.env (see .env.example)."
            )
        url = database_url_from_env()
        hosts = tuple(
            h.strip() for h in os.environ.get("CALM_HOST", "127.0.0.1").split(",") if h.strip()
        )
        return cls(
            pairing_code=code,
            database_url=url,
            hosts=hosts or ("127.0.0.1",),
            port=int(os.environ.get("CALM_PORT", "8787")),
            sse_ping_seconds=float(os.environ.get("CALM_SSE_PING_SECONDS", "25")),
        )
