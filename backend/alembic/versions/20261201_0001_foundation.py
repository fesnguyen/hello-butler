"""Establish the foundation schema revision.

Revision ID: 20261201_0001
Revises:
"""

from collections.abc import Sequence

revision: str = "20261201_0001"
down_revision: str | None = None
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    """Create no speculative business tables in the foundation revision."""


def downgrade() -> None:
    """The foundation revision has no schema objects to remove."""
