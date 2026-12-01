"""Group rotated refresh tokens by their original sign-in session."""

import sqlalchemy as sa

from alembic import op

revision = "20261201_0003"
down_revision = "20261201_0002"


def upgrade() -> None:
    """Start a separate family for each existing token and index future rotations."""
    op.add_column("refresh_sessions", sa.Column("family_id", sa.Uuid(), nullable=True))
    op.execute("UPDATE refresh_sessions SET family_id = id")
    op.alter_column("refresh_sessions", "family_id", nullable=False)
    op.create_index("ix_refresh_sessions_family_id", "refresh_sessions", ["family_id"])


def downgrade() -> None:
    """Remove family tracking when reverting to the previous schema."""
    op.drop_index("ix_refresh_sessions_family_id", table_name="refresh_sessions")
    op.drop_column("refresh_sessions", "family_id")
