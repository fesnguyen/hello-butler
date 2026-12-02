"""Account and session persistence models."""

from datetime import date, datetime, time
from uuid import UUID

from sqlalchemy import (
    JSON,
    DateTime,
    ForeignKey,
    ForeignKeyConstraint,
    Index,
    Integer,
    String,
    UniqueConstraint,
    text,
)
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, relationship


class Base(DeclarativeBase):
    """Registers the ORM tables used by the backend."""


class Account(Base):
    """Stores the stable identity and versioned profile of a Butler account."""

    __tablename__ = "accounts"

    id: Mapped[UUID] = mapped_column(primary_key=True)
    email: Mapped[str] = mapped_column(String(320), unique=True, index=True)
    password_hash: Mapped[str | None] = mapped_column(String(255), nullable=True)
    display_name: Mapped[str | None] = mapped_column(String(120), nullable=True)
    timezone: Mapped[str | None] = mapped_column(String(80), nullable=True)
    about_me: Mapped[str | None] = mapped_column(String(10000), nullable=True)
    email_change_digest: Mapped[str | None] = mapped_column(String(64), nullable=True)
    email_change_expires_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True), nullable=True
    )
    profile_version: Mapped[int] = mapped_column(Integer, default=1, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)

    identities: Mapped[list["ProviderIdentity"]] = relationship(back_populates="account")
    sessions: Mapped[list["RefreshSession"]] = relationship(back_populates="account")


class ProviderIdentity(Base):
    """Binds an externally verified provider subject to a Butler account."""

    __tablename__ = "provider_identities"
    __table_args__ = (UniqueConstraint("provider", "subject", name="uq_provider_subject"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    account_id: Mapped[UUID] = mapped_column(
        ForeignKey("accounts.id", ondelete="CASCADE"),
        index=True,
    )
    provider: Mapped[str] = mapped_column(String(32))
    subject: Mapped[str] = mapped_column(String(255))
    email: Mapped[str] = mapped_column(String(320))

    account: Mapped[Account] = relationship(back_populates="identities")


class RefreshSession(Base):
    """Stores one token generation in an independently revocable sign-in session."""

    __tablename__ = "refresh_sessions"

    id: Mapped[UUID] = mapped_column(primary_key=True)
    account_id: Mapped[UUID] = mapped_column(
        ForeignKey("accounts.id", ondelete="CASCADE"),
        index=True,
    )
    family_id: Mapped[UUID] = mapped_column(index=True)
    token_digest: Mapped[str] = mapped_column(String(64), unique=True, index=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)

    account: Mapped[Account] = relationship(back_populates="sessions")


class PersonalContext(Base):
    """Keep an account's accepted context revision and any occurrence exception."""

    __tablename__ = "personal_context"
    __table_args__ = (
        Index(
            "ix_context_occurrence",
            "account_id",
            "exception_to",
            "occurrence_date",
            unique=True,
            postgresql_where=text("NOT deleted AND exception_to IS NOT NULL"),
        ),
    )
    account_id: Mapped[UUID] = mapped_column(
        ForeignKey("accounts.id", ondelete="CASCADE"), primary_key=True
    )
    id: Mapped[UUID] = mapped_column(primary_key=True)
    revision: Mapped[int]
    deleted: Mapped[bool]
    value: Mapped[dict[str, object]] = mapped_column(JSON)
    exception_to: Mapped[UUID | None]
    occurrence_date: Mapped[date | None]


class ContextMutationReceipt(Base):
    """Return the original outcome when Android replays a direct mutation."""

    __tablename__ = "context_mutation_receipts"
    account_id: Mapped[UUID] = mapped_column(
        ForeignKey("accounts.id", ondelete="CASCADE"), primary_key=True
    )
    id: Mapped[UUID] = mapped_column(primary_key=True)
    digest: Mapped[str] = mapped_column(String(64))
    result: Mapped[dict[str, object]] = mapped_column(JSON)


class InteractionRequest(Base):
    """Persist canonical input references and ownership of each processing attempt."""

    __tablename__ = "interaction_requests"
    __table_args__ = (Index("ix_interaction_queue", "status", "created_at"),)
    account_id: Mapped[UUID] = mapped_column(
        ForeignKey("accounts.id", ondelete="CASCADE"), primary_key=True
    )
    id: Mapped[UUID] = mapped_column(primary_key=True)
    session_family_id: Mapped[UUID]
    medium: Mapped[str] = mapped_column(String(8))
    status: Mapped[str] = mapped_column(String(16))
    fingerprint: Mapped[str] = mapped_column(String(64))
    timezone: Mapped[str] = mapped_column(String(80))
    input_text: Mapped[str | None]
    audio: Mapped[bytes | None]
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    input_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    lease_until: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    attempt: Mapped[int]
    result: Mapped[dict[str, object] | None] = mapped_column(JSON(none_as_null=True))


class ConversationEntry(Base):
    """Store the user's original text or transcript and the actual Butler reply."""

    __tablename__ = "conversation_entries"
    __table_args__ = (
        UniqueConstraint("account_id", "request_id", "author"),
        Index("ix_conversation_timeline", "account_id", "created_at", "id"),
        ForeignKeyConstraint(
            ("account_id", "request_id"),
            ("interaction_requests.account_id", "interaction_requests.id"),
            ondelete="CASCADE",
        ),
    )
    account_id: Mapped[UUID] = mapped_column(primary_key=True)
    id: Mapped[UUID] = mapped_column(primary_key=True)
    request_id: Mapped[UUID]
    author: Mapped[str] = mapped_column(String(8))
    text: Mapped[str]
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


class DailyEvent(Base):
    """Persist an authoritative daily occurrence; deleted rows keep identity as tombstones."""

    __tablename__ = "daily_events"
    __table_args__ = (
        Index("ix_daily_events_day", "account_id", "local_date"),
        UniqueConstraint(
            "account_id",
            "source_context_id",
            "source_occurrence_key",
            name="uq_daily_event_source_occurrence",
        ),
    )

    account_id: Mapped[UUID] = mapped_column(
        ForeignKey("accounts.id", ondelete="CASCADE"), primary_key=True
    )
    id: Mapped[UUID] = mapped_column(primary_key=True)
    revision: Mapped[int]
    lifecycle: Mapped[str] = mapped_column(String(16))
    title: Mapped[str | None] = mapped_column(String(120))
    description: Mapped[str | None] = mapped_column(String(2000))
    local_date: Mapped[date]
    start_time: Mapped[time | None]
    end_time: Mapped[time | None]
    precision: Mapped[str | None] = mapped_column(String(16))
    flexibility: Mapped[str | None] = mapped_column(String(16))
    classification: Mapped[str | None] = mapped_column(String(16))
    achievement: Mapped[str | None] = mapped_column(String(16))
    reminder_lead_minutes: Mapped[int | None]
    source_context_id: Mapped[UUID | None]
    source_occurrence_key: Mapped[str | None] = mapped_column(String(160))
    overlap_authorized: Mapped[bool] = mapped_column(default=False, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
