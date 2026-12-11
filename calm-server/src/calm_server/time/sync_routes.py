"""HTTP doors into Calm Time's sync engine: `/v1/time/sync/push` and `/pull`.

These are deliberately thin: check the token, turn JSON into `Change`
objects, hand them to `calm_server.time.sync`, turn the results back into JSON.
"""

from __future__ import annotations

from typing import Any, Literal

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from calm_server.time import sync
from calm_server.time.auth import Device, require_device
from calm_server.time.db import get_session

router = APIRouter(prefix="/v1/time/sync")


class Mutation(BaseModel):
    mutation_id: str = Field(min_length=1, max_length=64)
    table: str
    row_id: str
    op: Literal["upsert", "delete"]
    base_version: int = 0
    fields: dict[str, Any] = Field(default_factory=dict)


class PushBody(BaseModel):
    mutations: list[Mutation]


@router.post("/push", tags=["sync"])
def push(
    body: PushBody,
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict[str, Any]:
    changes = [
        sync.Change(
            table=m.table,
            row_id=m.row_id,
            op=m.op,
            fields=m.fields,
            base_version=m.base_version,
            mutation_id=m.mutation_id,
        )
        for m in body.mutations
    ]
    results = sync.apply_changes(session, changes, device_id=device.id)
    return {"results": [r.public() for r in results]}


@router.get("/pull", tags=["sync"])
def pull(
    since: int = Query(0, ge=0),
    limit: int = Query(sync.PULL_PAGE, ge=1, le=sync.PULL_PAGE),
    device: Device = Depends(require_device),
    session: Session = Depends(get_session),
) -> dict[str, Any]:
    return sync.pull(session, since, limit)
