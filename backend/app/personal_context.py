"""Validate account context and apply revisioned edits from devices and Butler."""

import hashlib
import logging
from datetime import date, time, timedelta
from typing import Annotated, Literal
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, ConfigDict, Field, StringConstraints, model_validator
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import AuthSession, resolve_bearer_account
from app.logging_config import diagnostic_fields
from app.models import Account, ContextMutationReceipt, PersonalContext

router = APIRouter(prefix="/account/context", tags=["personal-context"])
CurrentAccount = Annotated[Account, Depends(resolve_bearer_account)]
logger = logging.getLogger(__name__)


class ContextValue(BaseModel):
    """Describe editable meaning, local applicability and recurrence."""

    model_config = ConfigDict(extra="forbid")
    category: Literal["personal_information", "preference", "routine", "commitment", "temporary"]
    content: Annotated[
        str, StringConstraints(strip_whitespace=True, min_length=1, max_length=10000)
    ]
    start_date: date | None = None
    end_date: date | None = None
    local_time: time | None = None
    weekdays: list[Literal[0, 1, 2, 3, 4, 5, 6]] | None = None
    exception_to: UUID | None = None
    suppressed: bool = False

    @model_validator(mode="after")
    def validate_scope(self) -> "ContextValue":
        """Require coherent local dates, recurrence and occurrence links."""
        if self.start_date and self.end_date and self.start_date > self.end_date:
            raise ValueError("End date precedes start date")
        if self.category == "temporary" and (not self.start_date or not self.end_date):
            raise ValueError("Temporary circumstances require both dates")
        if self.local_time and self.local_time.tzinfo is not None:
            raise ValueError("Time must be local")
        if self.weekdays is not None:
            if not self.weekdays or len(self.weekdays) != len(set(self.weekdays)):
                raise ValueError("Select distinct recurrence days")
            self.weekdays.sort()
        if self.exception_to and (
            self.start_date is None or self.end_date != self.start_date or self.weekdays is not None
        ):
            raise ValueError("Exceptions must target exactly one date")
        if self.suppressed and self.exception_to is None:
            raise ValueError("Only a one-date exception can suppress an occurrence")
        return self

    def applies_on(self, day: date) -> bool:
        """Check inclusive bounds and applicable weekday in the user's timezone."""
        return (
            (self.start_date is None or day >= self.start_date)
            and (self.end_date is None or day <= self.end_date)
            and (self.weekdays is None or day.weekday() in self.weekdays)
        )


class ContextMutation(BaseModel):
    """Carry an add or a revision-checked update or removal."""

    model_config = ConfigDict(extra="forbid")
    action: Literal["add", "update", "remove"]
    record_id: UUID | None = None
    expected_revision: int | None = Field(default=None, ge=1)
    value: ContextValue | None = None

    @model_validator(mode="after")
    def validate_action(self) -> "ContextMutation":
        """Apply the operation-specific input contract."""
        if self.action == "add":
            if (
                self.record_id is not None
                or self.expected_revision is not None
                or self.value is None
            ):
                raise ValueError("Add requires a value and receives its ID on acceptance")
        elif self.record_id is None or self.expected_revision is None:
            raise ValueError("Update and remove require a record ID and revision")
        elif (self.action == "update") != (self.value is not None):
            raise ValueError("Only an update supplies a replacement value")
        return self


class ContextRecord(BaseModel):
    """Expose an accepted record or its versioned deletion marker."""

    id: UUID
    revision: int
    deleted: bool
    value: ContextValue | None


class UpcomingOccurrence(BaseModel):
    """Project a relevant Personal Context record for one locally applicable date."""

    record: ContextRecord
    occurrence_date: date


class ContextMutationResult(BaseModel):
    """Report what a mutation achieved for reconciliation and truthful replies."""

    outcome: Literal["accepted", "conflict", "invalid"]
    operation_id: UUID | None = None
    record: ContextRecord | None = None
    reason: str | None = None


def context_record(row: PersonalContext) -> ContextRecord:
    """Project accepted data while keeping deleted content out of responses."""
    return ContextRecord(
        id=row.id,
        revision=row.revision,
        deleted=row.deleted,
        value=None if row.deleted else ContextValue.model_validate(row.value),
    )


def resolve_applicable_context(records: list[ContextRecord], day: date) -> list[ContextRecord]:
    """Overlay single-date exceptions on the eligible baseline records."""
    active = [record for record in records if record.value and record.value.applies_on(day)]
    baselines = {record.id for record in active if record.value and not record.value.exception_to}
    overrides = {record.value.exception_to for record in active if record.value}
    return [
        record
        for record in active
        if record.value
        and not record.value.suppressed
        and record.id not in overrides
        and (record.value.exception_to is None or record.value.exception_to in baselines)
    ]


async def lock_account(session: AsyncSession, account_id: UUID) -> None:
    """Serialize short writes for one account without locking account foreign keys."""
    await session.execute(
        select(Account.id).where(Account.id == account_id).with_for_update(key_share=True)
    )


async def load_context(session: AsyncSession, account_id: UUID) -> list[ContextRecord]:
    """Read the account snapshot and the deletion markers needed by devices."""
    rows = await session.scalars(
        select(PersonalContext)
        .where(PersonalContext.account_id == account_id)
        .order_by(PersonalContext.id)
    )
    return [context_record(row) for row in rows]


async def apply_context_mutation(
    session: AsyncSession,
    account_id: UUID,
    mutation: ContextMutation,
    *,
    observed_revisions: dict[UUID, int] | None = None,
) -> ContextMutationResult:
    """Validate and apply a direct edit or observed Butler proposal within a locked transaction."""
    # 1. Check the original model snapshot and the accepted record revision.
    value = mutation.value
    for target in (mutation.record_id, value.exception_to if value else None):
        if observed_revisions is not None and target is not None:
            if target not in observed_revisions:
                return ContextMutationResult(outcome="invalid", reason="Unknown context target")
    row = (
        await session.get(PersonalContext, (account_id, mutation.record_id))
        if mutation.record_id
        else None
    )
    if mutation.record_id and (
        not row
        or row.deleted
        or row.revision != mutation.expected_revision
        or (observed_revisions is not None and observed_revisions[row.id] != row.revision)
    ):
        return ContextMutationResult(
            outcome="conflict",
            record=context_record(row) if row else None,
            reason="The record changed",
        )

    # 2. Validate the baseline and prevent duplicate exceptions for the same day.
    if value and value.exception_to:
        parent = await session.get(PersonalContext, (account_id, value.exception_to))
        if not parent or parent.deleted or parent.id == mutation.record_id or parent.exception_to:
            return ContextMutationResult(outcome="invalid", reason="Invalid occurrence baseline")
        parent_value = ContextValue.model_validate(parent.value)
        if value.suppressed and parent_value.category not in {
            "routine",
            "commitment",
            "temporary",
        }:
            return ContextMutationResult(
                outcome="invalid", reason="Only an activity occurrence can be skipped"
            )
        if observed_revisions is not None and observed_revisions[parent.id] != parent.revision:
            return ContextMutationResult(outcome="conflict", reason="The baseline changed")
        if value.start_date is None or not parent_value.applies_on(value.start_date):
            return ContextMutationResult(
                outcome="invalid", reason="Baseline is inactive on that date"
            )
        duplicate = await session.scalar(
            select(PersonalContext.id).where(
                PersonalContext.account_id == account_id,
                PersonalContext.exception_to == parent.id,
                PersonalContext.occurrence_date == value.start_date,
                PersonalContext.deleted.is_(False),
            )
        )
        if duplicate is not None and duplicate != mutation.record_id:
            return ContextMutationResult(
                outcome="conflict", reason="This occurrence already has an exception"
            )

    # 3. Write the new immutable revision or deletion marker.
    if row is None:
        row = PersonalContext(account_id=account_id, id=uuid4(), revision=0)
        session.add(row)
    row.revision += 1
    row.deleted = mutation.action == "remove"
    row.value = value.model_dump(mode="json") if value else {}
    row.exception_to = value.exception_to if value else None
    row.occurrence_date = value.start_date if value and value.exception_to else None
    await session.flush()
    return ContextMutationResult(outcome="accepted", record=context_record(row))


@router.get("/upcoming")
async def list_upcoming(
    day: date,
    account: CurrentAccount,
    session: AuthSession,
    through: date | None = None,
) -> list[UpcomingOccurrence]:
    """Derive applicable routine and commitment occurrences; nothing is stored."""
    records = await load_context(session, account.id)
    final_day = through or day + timedelta(days=30)
    if final_day < day:
        raise HTTPException(422, "through must not precede day")
    if (final_day - day).days > 366:
        raise HTTPException(422, "Upcoming range cannot exceed 366 days")
    output: list[UpcomingOccurrence] = []
    for offset in range((final_day - day).days + 1):
        occurrence_date = day + timedelta(days=offset)
        applicable = resolve_applicable_context(records, occurrence_date)
        for record in applicable:
            if record.value and record.value.category in {"routine", "commitment", "temporary"}:
                output.append(UpcomingOccurrence(record=record, occurrence_date=occurrence_date))
    return output


@router.get("")
async def list_context(account: CurrentAccount, session: AuthSession) -> list[ContextRecord]:
    """Supply the latest snapshot for device reconciliation."""
    return await load_context(session, account.id)


@router.put("/mutations/{operation_id}")
async def mutate_context(
    operation_id: UUID, mutation: ContextMutation, account: CurrentAccount, session: AuthSession
) -> ContextMutationResult:
    """Apply one direct operation or replay the result after a lost response."""
    await lock_account(session, account.id)
    digest = hashlib.sha256(mutation.model_dump_json().encode()).hexdigest()
    receipt = await session.get(ContextMutationReceipt, (account.id, operation_id))
    if receipt:
        if receipt.digest != digest:
            logger.warning(
                "%s",
                diagnostic_fields(
                    component="context",
                    phase="mutation",
                    operation_id=operation_id,
                    outcome="rejected",
                    reason="operation_id_reused_with_different_input",
                ),
            )
            raise HTTPException(409, "Operation ID already used for different input")
        logger.info(
            "%s",
            diagnostic_fields(
                component="context",
                phase="mutation",
                operation_id=operation_id,
                outcome="idempotent_replay",
            ),
        )
        return ContextMutationResult.model_validate(receipt.result)
    result = await apply_context_mutation(session, account.id, mutation)
    result.operation_id = operation_id
    session.add(
        ContextMutationReceipt(
            account_id=account.id,
            id=operation_id,
            digest=digest,
            result=result.model_dump(mode="json"),
        )
    )
    await session.commit()
    logger.info(
        "%s",
        diagnostic_fields(
            component="context",
            phase="mutation",
            operation_id=operation_id,
            outcome=result.outcome,
            reason=result.reason,
            record_id=result.record.id if result.record else None,
            revision=result.record.revision if result.record else None,
        ),
    )
    return result
