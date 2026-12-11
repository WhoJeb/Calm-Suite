"""Calm Time's own settings (the suite-wide ones live in `calm_server.config`)."""

from __future__ import annotations

import os

DEFAULT_TIMEZONE = "Australia/Sydney"


def home_timezone() -> str:
    """The timezone used to seed Calm Time's `settings.home_timezone` on first start."""
    return os.environ.get("CALM_TIMEZONE") or DEFAULT_TIMEZONE
