"""A thin HTTP client for calm-server (spec §3).

Every call sends the dashboard's own device token, waits at most 1.5 s, never
retries, and never raises: it returns one of three typed results, so a caller
can tell "the endpoint isn't there" (404 → the source is not connected) from
"calm-server didn't answer properly" (→ fall back to the cache).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

import httpx

TIMEOUT_SECONDS = 1.5


@dataclass(frozen=True)
class Ok:
    data: Any


@dataclass(frozen=True)
class NotFound:
    """The endpoint doesn't exist on this calm-server (yet)."""


@dataclass(frozen=True)
class Failed:
    error: str  # short and human: shown in the panel header


Result = Ok | NotFound | Failed

UNREACHABLE = "couldn't reach calm-server"


class CalmClient:
    def __init__(self, base_url: str, token: str, transport: httpx.AsyncBaseTransport | None = None,
                 timeout: float = TIMEOUT_SECONDS):
        self._client = httpx.AsyncClient(
            base_url=base_url.rstrip("/"),
            headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
            timeout=httpx.Timeout(timeout),
            transport=transport,
        )

    async def aclose(self) -> None:
        await self._client.aclose()

    async def get(self, path: str, params: dict[str, Any] | None = None) -> Result:
        try:
            response = await self._client.get(path, params=params)
        except httpx.TimeoutException:
            return Failed(UNREACHABLE)
        except httpx.HTTPError:
            return Failed(UNREACHABLE)
        if response.status_code == 404:
            return NotFound()
        if response.status_code in (401, 403):
            return Failed("calm-server refused the dashboard's token")
        if response.status_code >= 500:
            return Failed("calm-server had an error")
        if response.status_code >= 400:
            return Failed(f"calm-server said: {_message(response)}")
        try:
            return Ok(response.json())
        except ValueError:
            return Failed("calm-server sent something that isn't JSON")

    # ---- the calls the dashboard makes (spec §3) ----

    async def time_settings(self) -> Result:
        return await self.get("/v1/time/settings")

    async def timer(self) -> Result:
        return await self.get("/v1/time/timer")

    async def entries(self, start: str, end: str, tz: str) -> Result:
        return await self.get("/v1/time/entries", {"from": start, "to": end, "tz": tz})

    async def catalog(self, table: str) -> Result:
        """projects / tasks / clients (active ones, as calm-server lists them by default)."""
        return await self.get(f"/v1/time/{table}")

    async def summary_all_time(self, today: str, tz: str) -> Result:
        return await self.get("/v1/time/reports/summary",
                              {"from": "2000-01-01", "to": today, "group_by": "project,task", "tz": tz})

    async def calendar_events(self, start: str, end: str, tz: str) -> Result:
        return await self.get("/v1/calendar/events", {"from": start, "to": end, "tz": tz})

    async def notes_home(self, limit: int = 5) -> Result:
        return await self.get("/v1/notes/home", {"limit": limit})


def _message(response: httpx.Response) -> str:
    try:
        err = response.json().get("error", {})
        return str(err.get("message") or response.status_code)
    except (ValueError, AttributeError):
        return str(response.status_code)
