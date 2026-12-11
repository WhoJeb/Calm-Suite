"""Initial tables: panel_cache, settings, commitments, flag_acks (spec §7).

Revision ID: 0001
Revises:
Create Date: 2026-12-12
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "panel_cache",
        sa.Column("source", sa.String(32), primary_key=True),
        sa.Column("payload", sa.JSON(), nullable=False),
        sa.Column("fetched_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_table(
        "settings",
        sa.Column("id", sa.String(16), primary_key=True),
        sa.Column("rollover_hour", sa.Integer(), nullable=False, server_default="6"),
        sa.Column("gap_min_minutes", sa.Integer(), nullable=False, server_default="15"),
        sa.Column("tz_override", sa.Text(), nullable=True),
        sa.Column("sources_enabled", sa.JSON(), nullable=False),
        sa.Column("links", sa.JSON(), nullable=False),
        sa.Column("notes_link_scheme", sa.Text(), nullable=True),
    )
    op.create_table(
        "commitments",
        sa.Column("id", sa.String(36), primary_key=True),
        sa.Column("name", sa.Text(), nullable=False),
        sa.Column("project_id", sa.Text(), nullable=False),
        sa.Column("period", sa.String(8), nullable=False),
        sa.Column("target_minutes", sa.Integer(), nullable=False),
        sa.Column("plan_prefix", sa.Text(), nullable=True),
        sa.Column("sort", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("active", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_table(
        "flag_acks",
        sa.Column("entry_id", sa.String(64), primary_key=True),
        sa.Column("entry_updated_at", sa.Text(), nullable=False),
        sa.Column("acked_at", sa.DateTime(timezone=True), nullable=False),
    )


def downgrade() -> None:
    op.drop_table("flag_acks")
    op.drop_table("commitments")
    op.drop_table("settings")
    op.drop_table("panel_cache")
