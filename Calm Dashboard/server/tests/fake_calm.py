"""An in-process fake calm-server for the dashboard's tests (an httpx transport).

It answers the calls the dashboard makes with calm-server's real response
shapes (`calm-server/src/calm_server/time/service.py` `rich_entry`,
`list_entries`, `list_catalog`, `reports.summary`; `calendar_read.py`), from the
mockup week in `friday.py`. Like the real server it measures running entries
against *its own* clock (`server_now`), which tests set apart from the
dashboard's `now` to check the dashboard never trusts it.

Switches:
- `fail[path_prefix] = "timeout" | "connect" | <status code>`
- `calendar` / `notes_home`: None → 404 (endpoint not built yet), else the payload
"""

from __future__ import annotations

from collections import defaultdict
from datetime import UTC, date, datetime
from typing import Any
from zoneinfo import ZoneInfo

import httpx

from . import friday as F

TOKEN = "dashboard-token"


def z(dt: datetime | None) -> str | None:
    return None if dt is None else dt.astimezone(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


class FakeCalm:
    def __init__(self, *, server_now: datetime | None = None, with_history: bool = True):
        self.server_now = server_now or datetime(2026, 12, 12, 9, 0, tzinfo=F.Z)  # later than the demo's now
        self.settings = {
            "id": "settings", "currency": "AUD", "default_rate_cents": 10000, "week_start": 1,
            "home_timezone": F.TZ, "idle_minutes": 5, "rounding_minutes": 0, "long_timer_hours": 3,
            "daily_goal_minutes": 480, "weekly_goal_minutes": 2400,
        }
        self.projects = [dict(p, fee_type="hourly", fixed_fee_cents=None) for p in F.PROJECTS]
        self.tasks = [dict(t) for t in F.TASKS]
        self.clients = [dict(c) for c in F.CLIENTS]
        rows = F.raw_entries() + (F.history() if with_history else [])
        self.entries: dict[str, dict] = {}
        for r in rows:
            self.entries[r["id"]] = {
                "id": r["id"], "start_at": z(r["start"]), "stop_at": z(r["end"]), "timezone": F.TZ,
                "description": r["description"], "project_id": r["project_id"], "task_id": r["task_id"],
                "tag_ids": [], "billable": r["billable"],
                "rate_cents_snapshot": r["rate_cents"] if r["end"] is not None else None,
                "updated_at": r["updated_at"], "created_at": r["updated_at"], "deleted_at": None, "version": 1,
            }
        # Archived extra project with an estimate, to check pass-through filtering.
        self.calendar: dict | None = None
        self.notes_home: dict | None = None
        self.fail: dict[str, Any] = {}
        self.requests: list[httpx.Request] = []

    # ---- helpers ----

    def with_calendar(self) -> "FakeCalm":
        self.calendar = {"events": [
            {**{k: v for k, v in ev.items() if k not in ("start", "end")},
             "start": ev["start"].isoformat(), "end": ev["end"].isoformat(),
             "timezone": F.TZ, "location": None, "recurring": False}
            for ev in F.raw_events()
        ]}
        return self

    def calls(self, path: str) -> list[httpx.Request]:
        return [r for r in self.requests if r.url.path == path]

    def _duration(self, e: dict) -> int:
        start = datetime.fromisoformat(e["start_at"].replace("Z", "+00:00"))
        end = datetime.fromisoformat(e["stop_at"].replace("Z", "+00:00")) if e["stop_at"] else self.server_now
        return max(0, int((end - start).total_seconds()))

    def _rate(self, e: dict) -> int | None:
        if e["rate_cents_snapshot"] is not None:
            return e["rate_cents_snapshot"]
        project = next((p for p in self.projects if p["id"] == e["project_id"]), None)
        task = next((t for t in self.tasks if t["id"] == e["task_id"]), None)
        client = next((c for c in self.clients if project and c["id"] == project.get("client_id")), None)
        for rate in ((task or {}).get("rate_cents"), (project or {}).get("rate_cents"),
                     (client or {}).get("rate_cents"), self.settings["default_rate_cents"]):
            if rate is not None:
                return rate
        return None

    def rich(self, e: dict) -> dict:
        project = next((p for p in self.projects if p["id"] == e["project_id"]), None)
        task = next((t for t in self.tasks if t["id"] == e["task_id"]), None)
        seconds = self._duration(e)
        rate = self._rate(e)
        cents = (seconds * rate + 1800) // 3600 if e["billable"] and rate is not None else 0
        return {
            **e,
            "project": {"id": project["id"], "name": project["name"], "glyph": project["glyph"]} if project else None,
            "task": {"id": task["id"], "name": task["name"]} if task else None,
            "tags": [], "duration_seconds": seconds, "duration": "…", "earnings_cents": cents,
            "earnings": "…", "running": e["stop_at"] is None, "day": self.day(e).isoformat(),
        }

    def day(self, e: dict) -> date:
        return datetime.fromisoformat(e["start_at"].replace("Z", "+00:00")).astimezone(ZoneInfo(e["timezone"])).date()

    def catalog_row(self, row: dict, column: str) -> dict:
        tracked = sum(self._duration(e) for e in self.entries.values() if e[column] == row["id"])
        return {**row, "tracked_seconds": tracked}

    # ---- the transport ----

    def handler(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        path = request.url.path
        for prefix, how in self.fail.items():
            if path.startswith(prefix):
                if how == "timeout":
                    raise httpx.ReadTimeout("timed out", request=request)
                if how == "connect":
                    raise httpx.ConnectError("connection refused", request=request)
                return httpx.Response(how, json={"error": {"kind": "server", "message": "boom"}})
        if request.headers.get("authorization") != f"Bearer {TOKEN}":
            return httpx.Response(401, json={"error": {"kind": "unauthorized", "message": "unknown or revoked token"}})
        q = request.url.params
        if path == "/v1/time/settings":
            return httpx.Response(200, json={"settings": self.settings})
        if path == "/v1/time/timer":
            running = [e for e in self.entries.values() if e["stop_at"] is None]
            return httpx.Response(200, json={"running": self.rich(running[-1]) if running else None})
        if path == "/v1/time/entries":
            lo, hi = date.fromisoformat(q["from"]), date.fromisoformat(q["to"])
            rows = sorted((e for e in self.entries.values() if lo <= self.day(e) <= hi), key=lambda e: e["start_at"])
            rich = [self.rich(e) for e in rows]
            return httpx.Response(200, json={"from": q["from"], "to": q["to"], "tz": q.get("tz"), "entries": rich,
                                             "total_seconds": sum(r["duration_seconds"] for r in rich)})
        if path == "/v1/time/projects":
            rows = [self.catalog_row(p, "project_id") for p in self.projects if p.get("active", True)]
            for r in rows:
                c = next((c for c in self.clients if c["id"] == r.get("client_id")), None)
                r["client"] = {"id": c["id"], "name": c["name"]} if c else None
            return httpx.Response(200, json={"projects": rows})
        if path == "/v1/time/tasks":
            return httpx.Response(200, json={"tasks": [self.catalog_row(t, "task_id") for t in self.tasks]})
        if path == "/v1/time/clients":
            return httpx.Response(200, json={"clients": self.clients})
        if path == "/v1/time/reports/summary":
            return httpx.Response(200, json=self.summary(q["from"], q["to"]))
        if path == "/v1/calendar/events" and self.calendar is not None:
            return httpx.Response(200, json=self.calendar)
        if path == "/v1/notes/home" and self.notes_home is not None:
            return httpx.Response(200, json=self.notes_home)
        return httpx.Response(404, json={"error": {"kind": "not_found", "message": "Not Found"}})

    def summary(self, lo: str, hi: str) -> dict:
        start, end = date.fromisoformat(lo), date.fromisoformat(hi)
        groups: dict[str | None, dict] = {}
        for e in self.entries.values():
            if not start <= self.day(e) <= end:
                continue
            g = groups.setdefault(e["project_id"], {"key": "project", "id": e["project_id"], "total_seconds": 0,
                                                    "tasks": defaultdict(int)})
            secs = self._duration(e)
            g["total_seconds"] += secs
            g["tasks"][e["task_id"]] += secs
        out = []
        for pid, g in groups.items():
            out.append({"key": "project", "id": pid, "name": pid or "(no project)", "total_seconds": g["total_seconds"],
                        "groups": [{"key": "task", "id": tid, "name": tid or "(no task)", "total_seconds": s}
                                   for tid, s in g["tasks"].items()]})
        return {"from": lo, "to": hi, "group_by": ["project", "task"], "groups": out,
                "total_seconds": sum(g["total_seconds"] for g in out)}

    def transport(self) -> httpx.MockTransport:
        return httpx.MockTransport(self.handler)
