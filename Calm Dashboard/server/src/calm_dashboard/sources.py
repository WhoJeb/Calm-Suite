"""Fetching each source, with a last-good cache and a freshness state (spec §4).

Each source (`time`, `calendar`, `notes`, `screen`) is fetched on its own:

- success          → its raw payload is upserted into `panel_cache`; state `live`
- failure          → the cached payload, state `stale` (as_of = when it was fetched),
                     or `unavailable` with no data if nothing was ever cached
- 404 / switched off → `not_connected` (the endpoint doesn't exist yet, or the user
                     turned the source off); the cache is left alone

The raw upstream responses are cached, not the computed snapshot, so the shift
engine always runs on the best data there is.

The `time` source is several calls (settings, timer, projects, tasks, clients,
then the entries the needed shifts touch). Its 90-day history and the all-time
summary are fetched at most every 10 minutes and kept in memory.
"""

from __future__ import annotations

import asyncio
import time as _time
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from typing import Any, Callable

from sqlalchemy.orm import sessionmaker

from .calm_client import CalmClient, Failed, NotFound, Ok, Result
from .db import PanelCache, as_utc, utcnow

HISTORY_DAYS = 90
HISTORY_TTL_SECONDS = 600


@dataclass
class SourceResult:
    state: str  # live | stale | unavailable | not_connected
    payload: Any = None
    as_of: datetime | None = None
    error: str | None = None

    @property
    def has_data(self) -> bool:
        return self.payload is not None


class PanelStore:
    """`panel_cache` rows: the last good raw payload per source."""

    def __init__(self, session_factory: sessionmaker):
        self._sessions = session_factory

    def load(self, source: str) -> tuple[Any, datetime] | None:
        with self._sessions() as s:
            row = s.get(PanelCache, source)
            return (row.payload, as_utc(row.fetched_at)) if row is not None else None

    def store(self, source: str, payload: Any, fetched_at: datetime) -> None:
        with self._sessions.begin() as s:
            row = s.get(PanelCache, source)
            if row is None:
                s.add(PanelCache(source=source, payload=payload, fetched_at=fetched_at))
            else:
                row.payload = payload
                row.fetched_at = fetched_at


def settle(source: str, result: Result, store: PanelStore) -> SourceResult:
    """One upstream result → a freshness state, using and refreshing the cache."""
    if isinstance(result, Ok):
        fetched = utcnow().replace(microsecond=0)
        store.store(source, result.data, fetched)
        return SourceResult("live", result.data, fetched)
    if isinstance(result, NotFound):
        return SourceResult("not_connected")
    cached = store.load(source)
    if cached is None:
        return SourceResult("unavailable", error=result.error)
    payload, fetched_at = cached
    return SourceResult("stale", payload, fetched_at, result.error)


def first_problem(results: list[Result]) -> Result | None:
    """A failure beats a 404 (a 404 among answers means an older calm-server)."""
    failures = [r for r in results if isinstance(r, Failed)]
    if failures:
        return failures[0]
    return next((r for r in results if isinstance(r, NotFound)), None)


@dataclass
class TimePlan:
    """What the time fetch needs to know once Calm Time's settings are in."""

    tz: str
    first_date: date  # entries: every local date the needed shifts touch
    last_date: date
    today: date  # the current shift day (history and summary are keyed on it)


@dataclass
class _History:
    key: tuple[str, str]
    fetched: float
    entries: list[dict] = field(default_factory=list)
    first_date: str = ""
    last_date: str = ""
    summary: dict | None = None


class TimeSource:
    """Calm Time: two rounds of calls, one combined raw payload."""

    def __init__(self, client: CalmClient, store: PanelStore, monotonic: Callable[[], float] = _time.monotonic):
        self.client = client
        self.store = store
        self.monotonic = monotonic
        self._history: _History | None = None

    async def fetch(self, plan_for: Callable[[dict], TimePlan]) -> Result:
        c = self.client
        base = await asyncio.gather(
            c.time_settings(), c.timer(), c.catalog("projects"), c.catalog("tasks"), c.catalog("clients"),
        )
        problem = first_problem(list(base))
        if problem is not None:
            return problem
        settings_r, timer_r, projects_r, tasks_r, clients_r = base
        settings = settings_r.data.get("settings", {})
        plan = plan_for(settings)

        calls = [c.entries(plan.first_date.isoformat(), plan.last_date.isoformat(), plan.tz)]
        history_due = self._history_due(plan)
        if history_due:
            h_first = plan.today - timedelta(days=HISTORY_DAYS + 1)
            calls.append(c.entries(h_first.isoformat(), (plan.today + timedelta(days=1)).isoformat(), plan.tz))
            calls.append(c.summary_all_time(plan.last_date.isoformat(), plan.tz))
        results = await asyncio.gather(*calls)
        entries_r = results[0]
        if not isinstance(entries_r, Ok):
            return entries_r
        if history_due:
            hist_r, summary_r = results[1], results[2]
            if isinstance(hist_r, Ok):
                old_summary = self._history.summary if self._history else None
                self._history = _History(
                    key=(plan.tz, plan.today.isoformat()), fetched=self.monotonic(),
                    entries=hist_r.data.get("entries", []),
                    first_date=hist_r.data.get("from", ""), last_date=hist_r.data.get("to", ""),
                    summary=summary_r.data if isinstance(summary_r, Ok) else old_summary,
                )

        running = (timer_r.data or {}).get("running")
        payload = {
            "settings": settings,
            "timer": running,
            "entries": merge_entries(
                entries_r.data.get("entries", []),
                self._history.entries if self._history else [],
                plan.first_date, plan.last_date, running,
            ),
            "projects": projects_r.data.get("projects", []),
            "tasks": tasks_r.data.get("tasks", []),
            "clients": clients_r.data.get("clients", []),
            "summary": self._history.summary if self._history else None,
        }
        return Ok(payload)

    def _history_due(self, plan: TimePlan) -> bool:
        h = self._history
        if h is None or h.key != (plan.tz, plan.today.isoformat()):
            return True
        return self.monotonic() - h.fetched >= HISTORY_TTL_SECONDS


def merge_entries(fresh: list[dict], history: list[dict], first: date, last: date,
                  running: dict | None) -> list[dict]:
    """The fresh week wins for its dates; history fills in the days before; plus the timer."""
    lo, hi = first.isoformat(), last.isoformat()
    by_id: dict[str, dict] = {}
    for e in history:
        if not (lo <= str(e.get("day", "")) <= hi):
            by_id[e["id"]] = e
    for e in fresh:
        by_id[e["id"]] = e
    if running and running.get("id") and running["id"] not in by_id:
        by_id[running["id"]] = running
    return sorted(by_id.values(), key=lambda e: (e.get("start_at", ""), e["id"]))
