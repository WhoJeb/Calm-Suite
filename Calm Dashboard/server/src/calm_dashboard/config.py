"""Settings from environment variables (and `server/.env` if present), spec §8."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

from dotenv import load_dotenv

PROJECT_DIR = Path(__file__).resolve().parents[2]  # Calm Dashboard/server
DEFAULT_DB_PATH = PROJECT_DIR / "data" / "dashboard.sqlite3"
DEFAULT_WEB_DIR = "../web/build"


class ConfigError(RuntimeError):
    pass


def database_url_from_env() -> str:
    """DASHBOARD_DATABASE_URL, or the SQLite file in server/data/ by default."""
    url = os.environ.get("DASHBOARD_DATABASE_URL", "").strip()
    if not url:
        DEFAULT_DB_PATH.parent.mkdir(parents=True, exist_ok=True)
        url = f"sqlite:///{DEFAULT_DB_PATH}"
    return url


def _flag(value: str | None) -> bool:
    return (value or "").strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Config:
    calm_server_token: str
    database_url: str
    calm_server_url: str = "http://127.0.0.1:8787"
    host: str = "127.0.0.1"
    port: int = 8788
    allow_fake_now: bool = False
    web_dir: Path = PROJECT_DIR / DEFAULT_WEB_DIR

    @classmethod
    def from_env(cls, load_env_file: bool = True) -> "Config":
        if load_env_file:
            # Real environment variables win over the .env file.
            load_dotenv(PROJECT_DIR / ".env", override=False)
        token = os.environ.get("CALM_SERVER_TOKEN", "").strip()
        if not token:
            raise ConfigError(
                "CALM_SERVER_TOKEN is not set. Refusing to start: the dashboard reads "
                "calm-server with its own device token (`calm-admin add-device --name dashboard`). "
                "Set it in Calm Dashboard/server/.env (see .env.example)."
            )
        web = Path(os.environ.get("DASHBOARD_WEB_DIR", "").strip() or DEFAULT_WEB_DIR)
        if not web.is_absolute():
            web = (PROJECT_DIR / web).resolve()
        return cls(
            calm_server_token=token,
            database_url=database_url_from_env(),
            calm_server_url=(os.environ.get("CALM_SERVER_URL", "").strip() or "http://127.0.0.1:8787").rstrip("/"),
            host=os.environ.get("DASHBOARD_HOST", "").strip() or "127.0.0.1",
            port=int(os.environ.get("DASHBOARD_PORT", "").strip() or "8788"),
            allow_fake_now=_flag(os.environ.get("DASHBOARD_ALLOW_FAKE_NOW")),
            web_dir=web,
        )
