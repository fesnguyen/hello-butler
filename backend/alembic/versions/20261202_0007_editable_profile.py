"""Extend the existing account with editable profile and email challenge fields."""

import sqlalchemy as sa

from alembic import op

revision = "20261202_0007"
down_revision = "20261202_0006"
branch_labels = None
depends_on = None


def upgrade() -> None:
    """Keep existing identities and allow accounts to populate new fields gradually."""
    op.add_column("accounts", sa.Column("timezone", sa.String(80), nullable=True))
    op.add_column("accounts", sa.Column("about_me", sa.String(10000), nullable=True))
    op.add_column("accounts", sa.Column("email_change_digest", sa.String(64), nullable=True))
    op.add_column("accounts", sa.Column("email_change_expires_at", sa.DateTime(timezone=True)))


def downgrade() -> None:
    """Remove only the fields introduced by this revision."""
    op.drop_column("accounts", "email_change_expires_at")
    op.drop_column("accounts", "email_change_digest")
    op.drop_column("accounts", "about_me")
    op.drop_column("accounts", "timezone")
