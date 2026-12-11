"""REST endpoints under /v1/time (spec section 5), for Ada, scripts and curl.

Each route checks the token (`require_device`), opens a database session,
and calls one function in `service.py` or `reports.py`. No rules live here:
that's what keeps REST, MCP and sync behaving the same.
"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Body, Depends, Query
from fastapi.responses import Response
from sqlalchemy.orm import Session

from calm_server.time.auth import Device, require_device
from calm_server.time.db import get_session
from calm_server.time.errors import invalid
from calm_server.time.sync import row_to_dict
from calm_server.time import reports, service
from calm_server.time.schemas import ENTRY_BODY_EXAMPLE, Continue, Split, TimerStart, TimerStop

router = APIRouter(prefix="/v1/time", tags=["time"])
SOURCE = "api"


# ---- timer ---------------------------------------------------------------


@router.get("/timer")
def get_timer(device: Device = Depends(require_device), session: Session = Depends(get_session)) -> dict:
    return service.timer_status(session)


@router.post("/timer/start")
def start_timer(
    body: TimerStart = Body(default_factory=TimerStart),
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    return service.start_timer(session, **body.model_dump(), source=SOURCE, device_id=device.id)


@router.post("/timer/stop")
def stop_timer(
    body: TimerStop = Body(default_factory=TimerStop),
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    return service.stop_timer(session, stopped_at=body.stopped_at, tz=body.tz, device_id=device.id)


# ---- entries -------------------------------------------------------------


def _filter(session: Session, date, from_, to, project, task, tag, client, billable, q, tz) -> service.EntryFilter:
    return service.build_filter(
        session, date=date, from_=from_, to=to, project=project, task=task, tag=tag,
        client=client, billable=billable, q=q, tz=tz,
    )


@router.get("/entries")
def list_entries(
    date: str | None = Query(None, description="today, yesterday or YYYY-MM-DD"),
    from_: str | None = Query(None, alias="from"),
    to: str | None = None,
    project: str | None = None,
    task: str | None = None,
    tag: str | None = None,
    client: str | None = None,
    billable: bool | None = None,
    q: str | None = Query(None, description="text in the description"),
    tz: str | None = None,
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    flt = _filter(session, date, from_, to, project, task, tag, client, billable, q, tz)
    return service.list_entries(session, flt)


@router.get("/entries/recent")
def recent_entries(device: Device = Depends(require_device), session: Session = Depends(get_session)) -> dict:
    return service.recent_entries(session)


@router.put("/entries/{entry_id}")
def put_entry(
    entry_id: str,
    body: dict[str, Any] = Body(examples=[ENTRY_BODY_EXAMPLE]),
    tz: str | None = None,
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    return service.put_entry(session, entry_id, body, tz=tz, source=SOURCE, device_id=device.id)


@router.patch("/entries/{entry_id}")
def patch_entry(
    entry_id: str,
    body: dict[str, Any] = Body(examples=[{"description": "Standup", "tags": ["admin"]}]),
    tz: str | None = None,
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    return service.patch_entry(session, entry_id, body, tz=tz, device_id=device.id)


@router.delete("/entries/{entry_id}")
def delete_entry(
    entry_id: str, device: Device = Depends(require_device), session: Session = Depends(get_session)
) -> dict:
    return service.delete_entry(session, entry_id, device_id=device.id)


@router.post("/entries/{entry_id}/split")
def split_entry(
    entry_id: str, body: Split, device: Device = Depends(require_device), session: Session = Depends(get_session)
) -> dict:
    return service.split_entry(session, entry_id, body.at, tz=body.tz, device_id=device.id)


@router.post("/entries/{entry_id}/continue")
def continue_entry(
    entry_id: str,
    body: Continue = Body(default_factory=Continue),
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    return service.continue_entry(session, entry_id, tz=body.tz, source=SOURCE, device_id=device.id)


# ---- projects, tasks, clients, tags --------------------------------------


def _catalog_routes(table: str) -> None:
    """The same five routes for each of projects/tasks/clients/tags."""

    @router.get(f"/{table}", name=f"list_{table}")
    def list_rows(
        include_archived: bool = False,
        project: str | None = Query(None, description="tasks only: filter by project"),
        device: Device = Depends(require_device),
        session: Session = Depends(get_session),
    ) -> dict:
        return service.list_catalog(session, table, include_archived=include_archived, project=project)

    @router.post(f"/{table}", name=f"create_{table}")
    def create_row(
        body: dict[str, Any] = Body(), device: Device = Depends(require_device),
        session: Session = Depends(get_session),
    ) -> dict:
        return service.create_catalog(session, table, body, device_id=device.id)

    @router.patch(f"/{table}/{{row_id}}", name=f"update_{table}")
    def update_row(
        row_id: str, body: dict[str, Any] = Body(), device: Device = Depends(require_device),
        session: Session = Depends(get_session),
    ) -> dict:
        return service.update_catalog(session, table, row_id, body, device_id=device.id)

    @router.delete(f"/{table}/{{row_id}}", name=f"delete_{table}")
    def delete_row(
        row_id: str, device: Device = Depends(require_device), session: Session = Depends(get_session)
    ) -> dict:
        return service.delete_catalog(session, table, row_id, device_id=device.id)


for _table in service.CATALOG_TABLES:
    _catalog_routes(_table)


@router.get("/resolve")
def resolve(
    project: str | None = None,
    task: str | None = None,
    tag: str | None = None,
    client: str | None = None,
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    given = {k: v for k, v in {"project": project, "task": task, "tag": tag, "client": client}.items() if v}
    if len(given) != 1:
        raise invalid("give exactly one of project, task, tag, client")
    (kind, query), = given.items()
    return service.resolve_matches(session, kind, query)


@router.get("/settings")
def get_settings(device: Device = Depends(require_device), session: Session = Depends(get_session)) -> dict:
    return {"settings": row_to_dict(service.get_settings(session))}


# ---- reports -------------------------------------------------------------


@router.get("/reports/summary")
def summary(
    from_: str | None = Query(None, alias="from"),
    to: str | None = None,
    date: str | None = None,
    group_by: str = Query("project", description="project, task, tag, client, day; comma list for 2 levels"),
    project: str | None = None,
    task: str | None = None,
    tag: str | None = None,
    client: str | None = None,
    billable: bool | None = None,
    q: str | None = None,
    tz: str | None = None,
    format: str = Query("json", pattern="^(json|csv)$"),
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
):
    flt = _filter(session, date, from_, to, project, task, tag, client, billable, q, tz)
    report = reports.summary(session, flt, group_by)
    if format == "csv":
        filename = f"calm-time-{report['from']}-to-{report['to']}.csv"
        return Response(
            reports.summary_csv(report),
            media_type="text/csv; charset=utf-8",
            headers={"Content-Disposition": f'attachment; filename="{filename}"'},
        )
    return report


@router.get("/reports/weekly")
def weekly(
    week: str | None = Query(None, description="any day in the week (YYYY-MM-DD, today, ...)"),
    tz: str | None = None,
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict:
    return reports.weekly(session, week, tz)


@router.get("/goals")
def goals(
    tz: str | None = None, device: Device = Depends(require_device), session: Session = Depends(get_session)
) -> dict:
    return reports.goals(session, tz)
