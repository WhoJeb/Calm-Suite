"""Baseline: the Calendar and Time tables exactly as they were before migrations.

Revision ID: 0001
Revises: (none, this is the first)

Before Alembic, the server made its tables on startup with SQLAlchemy's
`create_all`. This migration is a frozen copy of what `create_all` made at that
point (generated with `alembic revision --autogenerate` against an empty
database, then tidied). It deliberately does NOT import the model classes:
models change over time, but a migration must always do the same thing.

Every table is created only if it does not exist yet. On an empty database that
makes no difference. On a database that `create_all` already built (Tower's
Postgres, or the Mac's data/calm.sqlite3) it creates nothing and Alembic just
records "0001" in `alembic_version`, which is exactly what `alembic stamp 0001`
would do. If such a database predates Calm Time, its missing Time tables are
created here, so every database leaves this step with the same tables.

Never edit this file. To change the schema, add a new migration (see README).
"""

from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

# revision identifiers, used by Alembic.
revision: str = "0001"
down_revision: Union[str, Sequence[str], None] = None
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

# Every table this migration owns, in creation order (downgrade drops them in reverse).
TABLES = [
    # Calm Calendar and the shared device list (calm_server/db.py)
    "applied_mutations", "counters", "devices", "history", "sync_rows",
    # Calm Time
    "clients", "entries", "favourites", "projects", "row_history", "settings",
    "sync_counter", "sync_mutations", "tags", "tasks",
]


def _create_table(existing: set[str], name: str, *columns, indexes=()) -> None:
    """Create `name` with its indexes, unless a table of that name is already there."""
    if name in existing:
        return
    op.create_table(name, *columns)
    for index_name, index_columns, unique in indexes:
        op.create_index(index_name, name, index_columns, unique=unique)


def upgrade() -> None:
    existing = set(sa.inspect(op.get_bind()).get_table_names())

    # --- Calm Calendar and the shared device list (calm_server/db.py) ---
    _create_table(
        existing,
        'applied_mutations',
        sa.Column('mutation_id', sa.String(length=64), nullable=False),
        sa.Column('device_id', sa.String(length=36), nullable=False),
        sa.Column('applied_at', sa.DateTime(), nullable=False),
        sa.Column('status', sa.String(length=20), nullable=False),
        sa.Column('entity', sa.String(length=32), nullable=False),
        sa.Column('row_id', sa.String(length=36), nullable=False),
        sa.PrimaryKeyConstraint('mutation_id'),
        indexes=[
            ('ix_applied_mutations_applied_at', ['applied_at'], False),
        ],
    )
    _create_table(
        existing,
        'counters',
        sa.Column('name', sa.String(length=32), nullable=False),
        sa.Column('value', sa.BigInteger(), nullable=False),
        sa.PrimaryKeyConstraint('name'),
    )
    _create_table(
        existing,
        'devices',
        sa.Column('id', sa.String(length=36), nullable=False),
        sa.Column('name', sa.String(length=200), nullable=False),
        sa.Column('platform', sa.String(length=16), nullable=False),
        sa.Column('token_hash', sa.String(length=64), nullable=False),
        sa.Column('created_at', sa.DateTime(), nullable=False),
        sa.Column('last_seen_at', sa.DateTime(), nullable=True),
        sa.Column('revoked_at', sa.DateTime(), nullable=True),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_devices_token_hash', ['token_hash'], True),
        ],
    )
    _create_table(
        existing,
        'history',
        sa.Column('pk', sa.Integer(), autoincrement=True, nullable=False),
        sa.Column('entity', sa.String(length=32), nullable=False),
        sa.Column('row_id', sa.String(length=36), nullable=False),
        sa.Column('field', sa.String(length=64), nullable=False),
        sa.Column('losing_value', sa.JSON(), nullable=True),
        sa.Column('losing_version', sa.Integer(), nullable=False),
        sa.Column('winning_version', sa.Integer(), nullable=False),
        sa.Column('device_id', sa.String(length=36), nullable=False),
        sa.Column('losing_device_id', sa.String(length=36), nullable=True),
        sa.Column('mutation_id', sa.String(length=64), nullable=False),
        sa.Column('at', sa.DateTime(), nullable=False),
        sa.PrimaryKeyConstraint('pk'),
        indexes=[
            ('ix_history_entity', ['entity'], False),
            ('ix_history_row_id', ['row_id'], False),
        ],
    )
    _create_table(
        existing,
        'sync_rows',
        sa.Column('entity', sa.String(length=32), nullable=False),
        sa.Column('id', sa.String(length=36), nullable=False),
        sa.Column('data', sa.JSON(), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('field_versions', sa.JSON(), nullable=False),
        sa.Column('field_devices', sa.JSON(), nullable=False),
        sa.Column('created_at', sa.DateTime(), nullable=False),
        sa.Column('updated_at', sa.DateTime(), nullable=False),
        sa.Column('deleted_at', sa.DateTime(), nullable=True),
        sa.Column('change_seq', sa.BigInteger(), nullable=False),
        sa.PrimaryKeyConstraint('entity', 'id'),
        indexes=[
            ('ix_sync_rows_change_seq', ['change_seq'], True),
        ],
    )

    # --- Calm Time (calm_server/time/models.py and time/sync.py) ---
    _create_table(
        existing,
        'clients',
        sa.Column('name', sa.Text(), nullable=False),
        sa.Column('rate_cents', sa.Integer(), nullable=True),
        sa.Column('archived', sa.Boolean(), nullable=False),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_clients_change_seq', ['change_seq'], False),
        ],
    )
    _create_table(
        existing,
        'entries',
        sa.Column('start_at', sa.String(length=32), nullable=False),
        sa.Column('stop_at', sa.String(length=32), nullable=True),
        sa.Column('timezone', sa.String(length=64), nullable=False),
        sa.Column('description', sa.Text(), nullable=False),
        sa.Column('project_id', sa.String(length=64), nullable=True),
        sa.Column('task_id', sa.String(length=64), nullable=True),
        sa.Column('tag_ids', sa.JSON(), nullable=False),
        sa.Column('billable', sa.Boolean(), nullable=False),
        sa.Column('rate_cents_snapshot', sa.Integer(), nullable=True),
        sa.Column('source', sa.String(length=16), nullable=False),
        sa.Column('device_id', sa.String(length=64), nullable=True),
        sa.Column('stopped_by', sa.String(length=16), nullable=True),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_entries_change_seq', ['change_seq'], False),
            ('ix_entries_project_id', ['project_id'], False),
            ('ix_entries_start_at', ['start_at'], False),
            ('ix_entries_stop_at', ['stop_at'], False),
        ],
    )
    _create_table(
        existing,
        'favourites',
        sa.Column('description', sa.Text(), nullable=False),
        sa.Column('project_id', sa.String(length=64), nullable=True),
        sa.Column('task_id', sa.String(length=64), nullable=True),
        sa.Column('tag_ids', sa.JSON(), nullable=False),
        sa.Column('billable', sa.Boolean(), nullable=False),
        sa.Column('sort_order', sa.Integer(), nullable=False),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_favourites_change_seq', ['change_seq'], False),
        ],
    )
    _create_table(
        existing,
        'projects',
        sa.Column('name', sa.Text(), nullable=False),
        sa.Column('glyph', sa.String(length=8), nullable=False),
        sa.Column('colour', sa.String(length=16), nullable=False),
        sa.Column('client_id', sa.String(length=64), nullable=True),
        sa.Column('billable_default', sa.Boolean(), nullable=False),
        sa.Column('fee_type', sa.String(length=16), nullable=False),
        sa.Column('rate_cents', sa.Integer(), nullable=True),
        sa.Column('fixed_fee_cents', sa.Integer(), nullable=True),
        sa.Column('estimate_minutes', sa.Integer(), nullable=True),
        sa.Column('active', sa.Boolean(), nullable=False),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_projects_change_seq', ['change_seq'], False),
        ],
    )
    _create_table(
        existing,
        'row_history',
        sa.Column('id', sa.Integer(), autoincrement=True, nullable=False),
        sa.Column('table_name', sa.String(length=64), nullable=False),
        sa.Column('row_id', sa.String(length=64), nullable=False),
        sa.Column('row_version', sa.Integer(), nullable=False),
        sa.Column('base_version', sa.Integer(), nullable=False),
        sa.Column('fields', sa.JSON(), nullable=False),
        sa.Column('incoming', sa.JSON(), nullable=False),
        sa.Column('device_id', sa.String(length=64), nullable=True),
        sa.Column('mutation_id', sa.String(length=64), nullable=True),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_row_history_row_id', ['row_id'], False),
            ('ix_row_history_table_name', ['table_name'], False),
        ],
    )
    _create_table(
        existing,
        'settings',
        sa.Column('currency', sa.String(length=8), nullable=False),
        sa.Column('default_rate_cents', sa.Integer(), nullable=False),
        sa.Column('week_start', sa.Integer(), nullable=False),
        sa.Column('home_timezone', sa.String(length=64), nullable=False),
        sa.Column('idle_minutes', sa.Integer(), nullable=False),
        sa.Column('rounding_minutes', sa.Integer(), nullable=False),
        sa.Column('long_timer_hours', sa.Integer(), nullable=False),
        sa.Column('daily_goal_minutes', sa.Integer(), nullable=False),
        sa.Column('weekly_goal_minutes', sa.Integer(), nullable=False),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_settings_change_seq', ['change_seq'], False),
        ],
    )
    _create_table(
        existing,
        'sync_counter',
        sa.Column('id', sa.Integer(), nullable=False),
        sa.Column('value', sa.Integer(), nullable=False),
        sa.PrimaryKeyConstraint('id'),
    )
    _create_table(
        existing,
        'sync_mutations',
        sa.Column('mutation_id', sa.String(length=64), nullable=False),
        sa.Column('device_id', sa.String(length=64), nullable=True),
        sa.Column('table_name', sa.String(length=64), nullable=False),
        sa.Column('row_id', sa.String(length=64), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.PrimaryKeyConstraint('mutation_id'),
        indexes=[
            ('ix_sync_mutations_created_at', ['created_at'], False),
        ],
    )
    _create_table(
        existing,
        'tags',
        sa.Column('name', sa.Text(), nullable=False),
        sa.Column('colour', sa.String(length=16), nullable=True),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_tags_change_seq', ['change_seq'], False),
        ],
    )
    _create_table(
        existing,
        'tasks',
        sa.Column('project_id', sa.String(length=64), nullable=False),
        sa.Column('name', sa.Text(), nullable=False),
        sa.Column('rate_cents', sa.Integer(), nullable=True),
        sa.Column('estimate_minutes', sa.Integer(), nullable=True),
        sa.Column('done', sa.Boolean(), nullable=False),
        sa.Column('id', sa.String(length=64), nullable=False),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.String(length=32), nullable=False),
        sa.Column('updated_at', sa.String(length=32), nullable=False),
        sa.Column('deleted_at', sa.String(length=32), nullable=True),
        sa.Column('change_seq', sa.Integer(), nullable=False),
        sa.Column('owner_id', sa.String(length=64), nullable=False),
        sa.PrimaryKeyConstraint('id'),
        indexes=[
            ('ix_tasks_change_seq', ['change_seq'], False),
            ('ix_tasks_project_id', ['project_id'], False),
        ],
    )


def downgrade() -> None:
    # Dropping a table drops its indexes too.
    for name in reversed(TABLES):
        op.drop_table(name)
