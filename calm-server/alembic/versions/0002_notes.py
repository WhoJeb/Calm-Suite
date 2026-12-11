"""Calm Notes: its tables (spec §2), all prefixed `notes_`.

Revision ID: 0002
Revises: 0001

Drafted with `alembic revision --autogenerate` against a database at 0001,
then tidied: the columns every synced row shares are written once
(`_row_metadata`). Like 0001 it does not import the model classes; a migration
must keep doing the same thing even after the models change.

Besides the synced tables (pages, placements, blocks, properties, views,
favourites, assets) it adds the server's own bookkeeping: mutation ids
(`notes_mutations`), old values (`notes_history`), the backlinks index
(`notes_links`) and replayable REST answers (`notes_idempotency`).

It also adds the row `notes_change_seq` to the shared `counters` table: the
counter that numbers every Notes change, so devices can pull "everything
after N". Seeding it here means the first write never has to create it.

Never edit this file once it has run on Tower; add 0003 instead.
"""

from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

revision: str = "0002"
down_revision: Union[str, Sequence[str], None] = "0001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

NOTES_COUNTER = "notes_change_seq"


def _position() -> sa.Column:
    # Fractional keys must sort by code point ("Z" < "a"): the "C" collation on Postgres.
    # SQLite's default comparison (BINARY) already does that, and has no "C" collation.
    return sa.Column(
        "position",
        sa.String(length=64).with_variant(sa.String(length=64, collation="C"), "postgresql"),
        nullable=False,
    )


def _row_metadata() -> list[sa.Column]:
    """The bookkeeping columns of every synced Notes row (models.NotesRow)."""
    return [
        sa.Column("id", sa.String(length=36), nullable=False),
        sa.Column("version", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.String(length=32), nullable=False),
        sa.Column("updated_at", sa.String(length=32), nullable=False),
        sa.Column("deleted_at", sa.String(length=32), nullable=True),
        sa.Column("change_seq", sa.BigInteger(), nullable=False),
        sa.Column("field_versions", sa.JSON(), nullable=False),
        sa.Column("field_devices", sa.JSON(), nullable=False),
        sa.PrimaryKeyConstraint("id"),
    ]


def _synced_table(name: str, *columns: sa.Column, indexed: tuple[str, ...] = ()) -> None:
    op.create_table(name, *columns, *_row_metadata())
    for column in ("change_seq", *indexed):
        op.create_index(f"ix_{name}_{column}", name, [column], unique=False)


def upgrade() -> None:
    _synced_table(
        "notes_pages",
        sa.Column("title", sa.Text(), nullable=False),
        sa.Column("icon", sa.String(length=64), nullable=True),
        sa.Column("cover", sa.String(length=64), nullable=True),
        sa.Column("cover_position", sa.Integer(), nullable=False),
        sa.Column("database_id", sa.String(length=36), nullable=True),
        sa.Column("is_database", sa.Boolean(), nullable=False),
        sa.Column("is_template", sa.Boolean(), nullable=False),
        sa.Column("template_of", sa.String(length=36), nullable=True),
        sa.Column("journal_date", sa.String(length=10), nullable=True),
        sa.Column("props", sa.JSON(), nullable=False),
        sa.Column("full_width", sa.Boolean(), nullable=False),
        sa.Column("source", sa.String(length=16), nullable=False),
        sa.Column("ada_unreviewed", sa.Boolean(), nullable=False),
        sa.Column("search_text", sa.Text(), nullable=False),
        indexed=("database_id",),
    )
    _synced_table(
        "notes_placements",
        sa.Column("page_id", sa.String(length=36), nullable=False),
        sa.Column("parent_page_id", sa.String(length=36), nullable=True),
        _position(),
        sa.Column("is_home", sa.Boolean(), nullable=False),
        indexed=("page_id", "parent_page_id"),
    )
    _synced_table(
        "notes_blocks",
        sa.Column("page_id", sa.String(length=36), nullable=False),
        sa.Column("parent_block_id", sa.String(length=36), nullable=True),
        _position(),
        sa.Column("type", sa.String(length=32), nullable=False),
        sa.Column("text", sa.JSON(), nullable=False),
        sa.Column("attrs", sa.JSON(), nullable=False),
        sa.Column("ada_unreviewed", sa.Boolean(), nullable=False),
        sa.Column("conflict_of", sa.String(length=36), nullable=True),
        sa.Column("plain", sa.Text(), nullable=False),
        indexed=("page_id", "parent_block_id"),
    )
    _synced_table(
        "notes_properties",
        sa.Column("database_id", sa.String(length=36), nullable=False),
        sa.Column("name", sa.Text(), nullable=False),
        sa.Column("type", sa.String(length=32), nullable=False),
        sa.Column("config", sa.JSON(), nullable=False),
        _position(),
        indexed=("database_id",),
    )
    _synced_table(
        "notes_views",
        sa.Column("database_id", sa.String(length=36), nullable=False),
        sa.Column("name", sa.Text(), nullable=False),
        sa.Column("type", sa.String(length=16), nullable=False),
        sa.Column("config", sa.JSON(), nullable=False),
        _position(),
        indexed=("database_id",),
    )
    _synced_table(
        "notes_favourites",
        sa.Column("page_id", sa.String(length=36), nullable=False),
        _position(),
        indexed=("page_id",),
    )
    _synced_table(
        "notes_assets",
        sa.Column("sha256", sa.String(length=64), nullable=False),
        sa.Column("mime", sa.String(length=128), nullable=False),
        sa.Column("bytes", sa.BigInteger(), nullable=False),
        sa.Column("filename", sa.Text(), nullable=False),
        sa.Column("width", sa.Integer(), nullable=True),
        sa.Column("height", sa.Integer(), nullable=True),
        indexed=("sha256",),
    )

    # --- server bookkeeping (not synced) ---
    op.create_table(
        "notes_mutations",
        sa.Column("mutation_id", sa.String(length=64), nullable=False),
        sa.Column("device_id", sa.String(length=36), nullable=True),
        sa.Column("table_name", sa.String(length=32), nullable=False),
        sa.Column("row_id", sa.String(length=36), nullable=False),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("created_at", sa.String(length=32), nullable=False),
        sa.PrimaryKeyConstraint("mutation_id"),
    )
    op.create_index("ix_notes_mutations_created_at", "notes_mutations", ["created_at"], unique=False)

    op.create_table(
        "notes_history",
        sa.Column("pk", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("kind", sa.String(length=16), nullable=False),
        sa.Column("table_name", sa.String(length=32), nullable=False),
        sa.Column("row_id", sa.String(length=36), nullable=False),
        sa.Column("field", sa.String(length=80), nullable=False),
        sa.Column("value", sa.JSON(), nullable=True),
        sa.Column("version", sa.Integer(), nullable=False),
        sa.Column("winning_version", sa.Integer(), nullable=True),
        sa.Column("device_id", sa.String(length=36), nullable=True),
        sa.Column("winning_device_id", sa.String(length=36), nullable=True),
        sa.Column("mutation_id", sa.String(length=64), nullable=True),
        sa.Column("created_at", sa.String(length=32), nullable=False),
        sa.PrimaryKeyConstraint("pk"),
    )
    op.create_index("ix_notes_history_created_at", "notes_history", ["created_at"], unique=False)
    op.create_index("ix_notes_history_row", "notes_history", ["table_name", "row_id", "version"], unique=False)

    op.create_table(
        "notes_links",
        sa.Column("pk", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("source_block_id", sa.String(length=36), nullable=False),
        sa.Column("source_page_id", sa.String(length=36), nullable=False),
        sa.Column("target_page_id", sa.String(length=36), nullable=False),
        sa.PrimaryKeyConstraint("pk"),
    )
    for column in ("source_block_id", "source_page_id", "target_page_id"):
        op.create_index(f"ix_notes_links_{column}", "notes_links", [column], unique=False)

    op.create_table(
        "notes_idempotency",
        sa.Column("key", sa.String(length=300), nullable=False),
        sa.Column("status_code", sa.Integer(), nullable=False),
        sa.Column("body", sa.JSON(), nullable=False),
        sa.Column("created_at", sa.String(length=32), nullable=False),
        sa.PrimaryKeyConstraint("key"),
    )
    op.create_index("ix_notes_idempotency_created_at", "notes_idempotency", ["created_at"], unique=False)

    counters = sa.table("counters", sa.column("name", sa.String), sa.column("value", sa.BigInteger))
    op.bulk_insert(counters, [{"name": NOTES_COUNTER, "value": 0}])


def downgrade() -> None:
    op.execute(sa.text("DELETE FROM counters WHERE name = :name").bindparams(name=NOTES_COUNTER))
    for table in ("notes_idempotency", "notes_links", "notes_history", "notes_mutations", "notes_assets",
                  "notes_favourites", "notes_views", "notes_properties", "notes_blocks", "notes_placements",
                  "notes_pages"):
        op.drop_table(table)  # dropping a table drops its indexes too
