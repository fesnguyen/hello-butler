"""Persist V2 account context, operation outcomes, requests and messages."""

from uuid import UUID

import sqlalchemy as sa

from alembic import op

revision = "20261201_0004"
down_revision = "20261201_0003"


def account_key() -> sa.Column[UUID]:
    """Create an account ownership column for a feature table."""
    return sa.Column(
        "account_id", sa.Uuid(), sa.ForeignKey("accounts.id", ondelete="CASCADE"), primary_key=True
    )


def upgrade() -> None:
    """Add the feature tables without rewriting existing account or session data."""
    op.create_table(
        "personal_context",
        account_key(),
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("revision", sa.Integer(), sa.CheckConstraint("revision > 0"), nullable=False),
        sa.Column("deleted", sa.Boolean(), nullable=False),
        sa.Column("value", sa.JSON(), nullable=False),
        sa.Column("exception_to", sa.Uuid()),
        sa.Column("occurrence_date", sa.Date()),
    )
    op.create_index(
        "ix_context_occurrence",
        "personal_context",
        ["account_id", "exception_to", "occurrence_date"],
        unique=True,
        postgresql_where=sa.text("NOT deleted AND exception_to IS NOT NULL"),
    )
    op.create_table(
        "context_mutation_receipts",
        account_key(),
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("digest", sa.String(64), nullable=False),
        sa.Column("result", sa.JSON(), nullable=False),
    )
    op.create_table(
        "interaction_requests",
        account_key(),
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("session_family_id", sa.Uuid(), nullable=False),
        sa.Column("medium", sa.String(8), nullable=False),
        sa.Column("status", sa.String(16), nullable=False),
        sa.Column("fingerprint", sa.String(64), nullable=False),
        sa.Column("timezone", sa.String(80), nullable=False),
        sa.Column("input_text", sa.String()),
        sa.Column("audio", sa.LargeBinary()),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("input_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("lease_until", sa.DateTime(timezone=True)),
        sa.Column("attempt", sa.Integer(), nullable=False),
        sa.Column("result", sa.JSON()),
    )
    op.create_index("ix_interaction_queue", "interaction_requests", ["status", "created_at"])
    op.create_table(
        "conversation_entries",
        sa.Column("account_id", sa.Uuid(), primary_key=True),
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("request_id", sa.Uuid(), nullable=False),
        sa.Column("author", sa.String(8), nullable=False),
        sa.Column("text", sa.String(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.UniqueConstraint("account_id", "request_id", "author"),
        sa.ForeignKeyConstraint(
            ["account_id", "request_id"],
            ["interaction_requests.account_id", "interaction_requests.id"],
            ondelete="CASCADE",
        ),
    )
    op.create_index(
        "ix_conversation_timeline", "conversation_entries", ["account_id", "created_at", "id"]
    )


def downgrade() -> None:
    """Drop the tables owned by the feature revision."""
    for table in (
        "conversation_entries",
        "interaction_requests",
        "context_mutation_receipts",
        "personal_context",
    ):
        op.drop_table(table)
