"""Add authoritative Daily Events without changing existing account or context data."""

import sqlalchemy as sa

from alembic import op

revision = "20261201_0005"
down_revision = "20261201_0004"


def upgrade() -> None:
    """Create the event table; existing conversation and Personal Context rows are untouched."""
    op.create_table(
        "daily_events",
        sa.Column(
            "account_id",
            sa.Uuid(),
            sa.ForeignKey("accounts.id", ondelete="CASCADE"),
            primary_key=True,
        ),
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("revision", sa.Integer(), sa.CheckConstraint("revision > 0"), nullable=False),
        sa.Column("lifecycle", sa.String(16), nullable=False),
        sa.Column("title", sa.String(120)),
        sa.Column("description", sa.String(2000)),
        sa.Column("local_date", sa.Date(), nullable=False),
        sa.Column("start_time", sa.Time()),
        sa.Column("end_time", sa.Time()),
        sa.Column("precision", sa.String(16)),
        sa.Column("flexibility", sa.String(16)),
        sa.Column("classification", sa.String(16)),
        sa.Column("achievement", sa.String(16)),
        sa.Column("reminder_lead_minutes", sa.Integer()),
        sa.Column("source_context_id", sa.Uuid()),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_index("ix_daily_events_day", "daily_events", ["account_id", "local_date"])


def downgrade() -> None:
    """Remove only the Daily Event table."""
    op.drop_index("ix_daily_events_day", table_name="daily_events")
    op.drop_table("daily_events")
