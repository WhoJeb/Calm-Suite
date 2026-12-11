"""Shapes of REST request bodies (pydantic models).

pydantic checks incoming JSON against these classes before our code runs,
and FastAPI uses them to draw the `/docs` page. Responses are plain dicts
built in `service.py`/`reports.py`, documented in the README.

Name fields (`project`, `task`, `tags`) take names or ids. Times take ISO
8601 (`2026-12-11T09:30:00Z`), a local ISO time without zone, or `HH:MM`
(local, in `tz` or the home timezone).
"""

from __future__ import annotations

from pydantic import BaseModel, ConfigDict, Field


class TimerStart(BaseModel):
    model_config = ConfigDict(extra="forbid")
    description: str = ""
    project: str | None = Field(None, description="Project name or id")
    task: str | None = Field(None, description="Task name or id")
    tags: list[str] | None = Field(None, description="Tag names or ids")
    billable: bool | None = Field(None, description="Default: the project's billable_default")
    started_at: str | None = Field(None, description="Default: now")
    tz: str | None = Field(None, description="IANA zone the timer runs in. Default: home timezone")


class TimerStop(BaseModel):
    model_config = ConfigDict(extra="forbid")
    stopped_at: str | None = Field(None, description="Default: now")
    tz: str | None = None


class Split(BaseModel):
    model_config = ConfigDict(extra="forbid")
    at: str = Field(description="Where to cut: ISO time or HH:MM on the entry's day")
    tz: str | None = None


class Continue(BaseModel):
    model_config = ConfigDict(extra="forbid")
    tz: str | None = None


ENTRY_BODY_EXAMPLE = {
    "description": "Calm Time API",
    "project": "Calm Time",
    "tags": ["dev"],
    "billable": True,
    "start_at": "2026-12-11T09:00:00Z",
    "stop_at": "2026-12-11T10:30:00Z",
}
