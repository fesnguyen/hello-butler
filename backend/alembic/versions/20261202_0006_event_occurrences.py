"""Add source occurrence identity and explicit overlap authorization to Daily Events."""

import sqlalchemy as sa

from alembic import op

revision = "20261202_0006"
down_revision = "20261201_0005"


def upgrade() -> None:
    """Keep occurrence identity and overlap intent with authoritative event records."""
    op.add_column("daily_events", sa.Column("source_occurrence_key", sa.String(160)))
    op.add_column(
        "daily_events",
        sa.Column("overlap_authorized", sa.Boolean(), nullable=False, server_default=sa.false()),
    )
    op.create_unique_constraint(
        "uq_daily_event_source_occurrence",
        "daily_events",
        ["account_id", "source_context_id", "source_occurrence_key"],
    )


def downgrade() -> None:
    """Remove only the added event relationship metadata."""
    op.drop_constraint("uq_daily_event_source_occurrence", "daily_events", type_="unique")
    op.drop_column("daily_events", "overlap_authorized")
    op.drop_column("daily_events", "source_occurrence_key")
