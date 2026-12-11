"""Calm Notes: page snapshots (issue #35).

Revision ID: 0003
Revises: 0002

One new table, `notes_page_snapshots`: a whole page (its row and its live
blocks, as JSON) as it was just before the first edit after 10 minutes of
quiet, kept 90 days, so a page can be put back the way it was. It is the
server's own record and never synced (`calm_server/notes/snapshots.py`).

Like 0001 and 0002 this does not import the model classes; a migration must
keep doing the same thing even after the models change.

Never edit this file once it has run on Tower; add 0004 instead.
"""

from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

revision: str = "0003"
down_revision: Union[str, Sequence[str], None] = "0002"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.create_table(
        "notes_page_snapshots",
        sa.Column("id", sa.String(length=36), nullable=False),
        sa.Column("page_id", sa.String(length=36), nullable=False),
        sa.Column("created_at", sa.String(length=32), nullable=False),
        sa.Column("reason", sa.String(length=16), nullable=False),
        sa.Column("title", sa.Text(), nullable=False),
        sa.Column("block_count", sa.Integer(), nullable=False),
        sa.Column("page", sa.JSON(), nullable=False),
        sa.Column("blocks", sa.JSON(), nullable=False),
        sa.PrimaryKeyConstraint("id"),
    )
    # Listing is "this page's snapshots, newest first"; pruning is "older than 90 days".
    op.create_index("ix_notes_page_snapshots_page_id", "notes_page_snapshots", ["page_id"], unique=False)
    op.create_index("ix_notes_page_snapshots_created_at", "notes_page_snapshots", ["created_at"], unique=False)


def downgrade() -> None:
    op.drop_table("notes_page_snapshots")  # its indexes go with it
