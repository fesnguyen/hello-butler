"""Generate, validate, and persist the schedule and spoken Morning Brief for a day."""

from __future__ import annotations

import uuid
from collections.abc import Sequence
from datetime import date, datetime, time

from sqlalchemy import Select, or_, select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.application.credits import consume_credits
from app.application.planning.contracts import (
    DayPlanningAIProvider,
    DayPlanningInput,
    PlannedDayProposal,
    PlanningContextEntry,
    PlanningKnownEvent,
    PlanningUpcomingEvent,
    PreparedDayResult,
    PreparedEvent,
    ProposedDailyEvent,
)
from app.application.push.changes import DailyPlanChanges
from app.application.upcoming import project_upcoming
from app.core.config import Settings
from app.infrastructure.db.models import DailyEventModel, DailyPlanModel, UserContextEntryModel


class PlanningValidationError(ValueError):
    """A plan cannot be prepared without violating a scheduling requirement."""


class DayPlanningService:
    """Turn an AI proposal into a persisted plan while protecting user-owned events."""

    def __init__(
        self,
        settings: Settings,
        session_factory: async_sessionmaker[AsyncSession],
        ai_provider: DayPlanningAIProvider,
        changes: DailyPlanChanges,
    ) -> None:
        """Wire the existing data, AI, and plan-change boundaries for preparation."""
        self._settings = settings
        self._session_factory = session_factory
        self._ai = ai_provider
        self._changes = changes

    async def prepare(
        self,
        user_id: uuid.UUID,
        target_date: date,
        morning_brief_time: time | None = None,
    ) -> PreparedDayResult:
        """Prepare the target day and regenerate its narration from the validated schedule."""
        # 1. Load the planning context and request a proposal.
        async with self._session_factory() as session, session.begin():
            await consume_credits(session, user_id, self._settings.butler_reasoning_credit_cost)
        planning_input = await self._load_input(user_id, target_date)
        proposal = await self._ai.plan_day(planning_input)
        # 2. Resolve the schedule before asking for narration.
        known_events = [
            event for event in planning_input.known_events if event.event_type != "morning_brief"
        ]
        proposed = self._normalize(proposal, known_events)
        final_events = sorted(
            [*known_events, *(self._known(event) for event in proposed)],
            key=lambda event: self._time_sort_key(event.start_time),
        )
        brief_time = self._brief_time(
            planning_input.known_events,
            final_events,
            morning_brief_time,
            proposal.morning_brief_time,
        )
        final_for_brief = [event.model_dump(mode="json") for event in final_events]
        brief = await self._ai.compose_morning_brief(planning_input, final_for_brief)
        # 3. Commit the validated schedule and its spoken brief together.
        return await self._persist(
            user_id, target_date, proposed, brief.content, brief_time, planning_input.known_events
        )

    async def _load_input(self, user_id: uuid.UUID, target_date: date) -> DayPlanningInput:
        """Load the active context and user-owned events that planning must consider."""
        async with self._session_factory() as session:
            context_result = await session.execute(
                select(UserContextEntryModel)
                .where(
                    UserContextEntryModel.user_id == user_id,
                    UserContextEntryModel.deleted_at.is_(None),
                    UserContextEntryModel.context_type != "note",
                    or_(
                        UserContextEntryModel.starts_on.is_(None),
                        UserContextEntryModel.starts_on <= target_date,
                    ),
                    or_(
                        UserContextEntryModel.ends_on.is_(None),
                        UserContextEntryModel.ends_on >= target_date,
                    ),
                )
                .order_by(UserContextEntryModel.created_at.desc())
                .limit(self._settings.butler_user_context_limit)
            )
            contexts = context_result.scalars().all()
            known = (
                await session.scalars(
                    self._day_events(user_id, target_date).where(
                        DailyEventModel.deleted_at.is_(None),
                        DailyEventModel.origin != "planner",
                    )
                )
            ).all()

        return DayPlanningInput(
            now=datetime.now(self._settings.timezone),
            target_date=target_date,
            weekday=target_date.strftime("%A"),
            timezone=self._settings.butler_default_timezone,
            user_context=[
                PlanningContextEntry(
                    context_type=row.context_type,
                    content=row.content,
                    starts_on=row.starts_on,
                    ends_on=row.ends_on,
                )
                for row in contexts
            ],
            upcoming_events=[
                PlanningUpcomingEvent(
                    source_context_id=item.source_context_id,
                    occurrence_date=item.occurrence_date,
                    title=item.title,
                    description=item.description,
                    starts_on=item.starts_on,
                    ends_on=item.ends_on,
                    start_time=item.start_time,
                    end_time=item.end_time,
                )
                for item in project_upcoming(list(contexts), target_date)
                if item.starts_on <= target_date <= item.ends_on
            ],
            known_events=[self._known_model(row) for row in known],
        )

    @staticmethod
    def _day_events(user_id: uuid.UUID, target_date: date) -> Select[tuple[DailyEventModel]]:
        """Select the day's saved events in stable schedule order."""
        return (
            select(DailyEventModel)
            .where(
                DailyEventModel.user_id == user_id,
                DailyEventModel.event_date == target_date,
            )
            .order_by(
                DailyEventModel.start_time.is_(None),
                DailyEventModel.start_time,
                DailyEventModel.sort_order,
                DailyEventModel.id,
            )
        )

    @staticmethod
    def _time_sort_key(value: time | None) -> tuple[bool, time]:
        """Sort local wall times, leaving unscheduled activities at the end."""
        return value is None, value.replace(tzinfo=None) if value is not None else time.max

    def _brief_time(
        self,
        known_events: Sequence[PlanningKnownEvent],
        final_events: Sequence[PlanningKnownEvent],
        override: time | None,
        proposed: time | None,
    ) -> time:
        """Place the brief before the first timed activity or report a fixed-time conflict."""
        existing = [event for event in known_events if event.event_type == "morning_brief"]
        if len(existing) > 1:
            raise PlanningValidationError("Multiple user-owned Morning Brief events exist")
        saved_time = existing[0].start_time if existing else None
        if saved_time is not None and override is not None and saved_time != override:
            raise PlanningValidationError("Morning Brief override conflicts with its saved time")
        fixed_time = saved_time or override
        preferred = (fixed_time or proposed or self._settings.morning_brief_default_time).replace(
            tzinfo=None
        )
        first = next(
            (event.start_time for event in final_events if event.start_time is not None), None
        )
        if first is None or preferred < first.replace(tzinfo=None):
            return preferred
        if fixed_time is not None or first.replace(tzinfo=None) == time.min:
            raise PlanningValidationError(
                "Morning Brief must be before the first scheduled activity"
            )

        # Move only the flexible brief when a protected or proposed activity starts earlier.
        minute = max(first.hour * 60 + first.minute - 1, 0)
        return time(minute // 60, minute % 60)

    @staticmethod
    def _normalize(
        proposal: PlannedDayProposal,
        known_events: Sequence[PlanningKnownEvent],
    ) -> list[ProposedDailyEvent]:
        """Keep ordinary AI proposals that are valid and leave protected events in place."""
        events: list[ProposedDailyEvent] = []
        for event in proposal.events:
            # The brief owns wake-up. Accept these model outputs only so we can discard them.
            if event.event_type in ("morning_brief", "wake_up"):
                continue
            if event.start_time is None:
                if event.end_time is not None:
                    raise PlanningValidationError("An unscheduled event cannot have an end time")
                event = event.model_copy(update={"scheduled_precision": "unscheduled"})
            elif event.end_time is not None and event.end_time <= event.start_time:
                raise PlanningValidationError("Event end time must be after its start time")
            elif event.scheduled_precision == "unscheduled":
                event = event.model_copy(update={"scheduled_precision": "exact"})
            if DayPlanningService._overlaps_known(event, known_events):
                continue  # Protected commitments win over speculative generated events.
            events.append(event.model_copy(update={"speak_aloud": False}))
        return sorted(
            events,
            key=lambda event: (
                *DayPlanningService._time_sort_key(event.start_time),
                event.title.casefold(),
            ),
        )

    @staticmethod
    def _overlaps_known(
        proposed: ProposedDailyEvent,
        known_events: Sequence[PlanningKnownEvent],
    ) -> bool:
        """Check whether a proposed event conflicts with a protected time window."""
        proposed_bounds = DayPlanningService._bounds(
            proposed.start_time, proposed.end_time, proposed.duration_minutes
        )
        if proposed_bounds is None:
            return False
        for known in known_events:
            known_bounds = DayPlanningService._bounds(
                known.start_time, known.end_time, known.duration_minutes
            )
            if (
                known_bounds
                and proposed_bounds[0] < known_bounds[1]
                and known_bounds[0] < proposed_bounds[1]
            ):
                return True
        return False

    @staticmethod
    def _bounds(
        start: time | None, end: time | None, duration_minutes: int | None
    ) -> tuple[int, int] | None:
        """Estimate an event's minute range for overlap checks."""
        if start is None:
            return None
        start_minutes = start.hour * 60 + start.minute
        if end is not None:
            return start_minutes, end.hour * 60 + end.minute
        return start_minutes, min(start_minutes + (duration_minutes or 30), 1440)

    async def _persist(
        self,
        user_id: uuid.UUID,
        target_date: date,
        proposed: Sequence[ProposedDailyEvent],
        brief_content: str,
        brief_time: time,
        known_events: Sequence[PlanningKnownEvent],
    ) -> PreparedDayResult:
        """Replace planner-owned events and reuse or create the single canonical brief."""
        async with self._changes.transaction(user_id) as session:
            # 1. Recheck commitments after the AI calls so stale proposals cannot overwrite them.
            await session.execute(
                insert(DailyPlanModel)
                .values(id=uuid.uuid4(), user_id=user_id, plan_date=target_date, status="planned")
                .on_conflict_do_nothing(index_elements=["user_id", "plan_date"])
            )
            plan = (
                await session.execute(
                    select(DailyPlanModel)
                    .where(
                        DailyPlanModel.user_id == user_id,
                        DailyPlanModel.plan_date == target_date,
                    )
                    .with_for_update()
                )
            ).scalar_one()
            rows = (
                await session.scalars(self._day_events(user_id, target_date).with_for_update())
            ).all()
            protected = [row for row in rows if row.origin != "planner" and row.deleted_at is None]
            if [self._known_model(row) for row in protected] != list(known_events):
                raise PlanningValidationError(
                    "Scheduled activities changed during planning. Retry."
                )
            plan.deleted_at = None
            plan.status = "planned"
            generated = [row for row in rows if row.origin == "planner"]
            by_key = {event.planner_key: event for event in generated if event.planner_key}
            saved_brief = next(
                (row for row in protected if row.event_type == "morning_brief"), None
            )
            # 2. Reuse ordinary planner slots and remove stale rows, including legacy duplicates.
            desired = [(f"planned_{index:03d}", event) for index, event in enumerate(proposed)]
            desired_keys = {key for key, _ in desired}
            if saved_brief is None:
                desired_keys.add("morning_brief")
            for stale in generated:
                if stale.planner_key not in desired_keys:
                    await session.delete(stale)

            for sort_order, (key, event) in enumerate(desired, start=1):
                row = by_key.get(key)
                if row is None:
                    row = DailyEventModel(
                        id=uuid.uuid4(),
                        user_id=user_id,
                        daily_plan_id=plan.id,
                        title=event.title,
                        event_type=event.event_type,
                        status="planned",
                        event_date=target_date,
                        origin="planner",
                        planner_key=key,
                    )
                self._apply(row, plan.id, event, sort_order, row in generated)
                row.deleted_at = None
                session.add(row)

            # 3. Keep a user-edited brief's identity and schedule across regeneration.
            brief = saved_brief or by_key.get("morning_brief")
            brief_exists = brief is not None
            if brief is None:
                brief = DailyEventModel(
                    id=uuid.uuid4(),
                    user_id=user_id,
                    daily_plan_id=plan.id,
                    title="Morning Brief",
                    event_type="morning_brief",
                    status="planned",
                    event_date=target_date,
                    origin="planner",
                    planner_key="morning_brief",
                )
            if saved_brief is None:
                brief.title = "Morning Brief"
                brief.description = "Butler's prepared introduction to your day"
                brief.event_type = "morning_brief"
                brief.status = "planned"
                brief.end_time = None
                brief.duration_minutes = None
                brief.reminder_minutes_before = None
            brief.daily_plan_id = plan.id
            brief.deleted_at = None
            brief.start_time = brief_time
            brief.scheduled_precision = "exact"
            brief.content = brief_content
            brief.speak_aloud = True
            brief.sort_order = 0
            if not brief_exists:
                brief.version = 1
            elif session.is_modified(brief):
                brief.version += 1
            session.add(brief)
            await session.flush()
            final_rows = list(
                (
                    await session.execute(
                        select(DailyEventModel)
                        .where(
                            DailyEventModel.user_id == user_id,
                            DailyEventModel.daily_plan_id == plan.id,
                            DailyEventModel.deleted_at.is_(None),
                        )
                        .order_by(
                            DailyEventModel.start_time.is_(None),
                            DailyEventModel.start_time,
                            DailyEventModel.sort_order,
                        )
                    )
                ).scalars()
            )

            return PreparedDayResult(
                plan_id=plan.id,
                target_date=target_date,
                events=[
                    PreparedEvent(
                        id=row.id,
                        title=row.title,
                        event_type=row.event_type,
                        start_time=row.start_time,
                        origin=row.origin,
                    )
                    for row in final_rows
                ],
                morning_brief=brief_content,
            )

    @staticmethod
    def _apply(
        row: DailyEventModel,
        plan_id: uuid.UUID,
        event: ProposedDailyEvent,
        sort_order: int,
        existing: bool,
    ) -> None:
        """Write a normalized ordinary event into its planner-owned slot."""
        desired = (
            plan_id,
            event.title,
            event.description,
            event.event_type,
            "planned",
            event.start_time,
            event.end_time,
            event.duration_minutes,
            event.scheduled_precision,
            event.content,
            event.reminder_minutes_before,
            False,
            sort_order,
            "planner",
        )
        current = (
            row.daily_plan_id,
            row.title,
            row.description,
            row.event_type,
            row.status,
            row.start_time,
            row.end_time,
            row.duration_minutes,
            row.scheduled_precision,
            row.content,
            row.reminder_minutes_before,
            row.speak_aloud,
            row.sort_order,
            row.origin,
        )
        row.daily_plan_id = plan_id
        row.title = event.title
        row.description = event.description
        row.event_type = event.event_type
        row.status = "planned"
        row.start_time = event.start_time
        row.end_time = event.end_time
        row.duration_minutes = event.duration_minutes
        row.scheduled_precision = event.scheduled_precision
        row.content = event.content
        row.reminder_minutes_before = event.reminder_minutes_before
        row.speak_aloud = False
        row.sort_order = sort_order
        row.origin = "planner"
        if existing and (current != desired or row.deleted_at is not None):
            row.version += 1
        elif not existing:
            row.version = 1

    @staticmethod
    def _known(event: ProposedDailyEvent) -> PlanningKnownEvent:
        """Project a generated event into the Brief's schedule context."""
        return PlanningKnownEvent(**event.model_dump(), origin="planner")

    @staticmethod
    def _known_model(row: DailyEventModel) -> PlanningKnownEvent:
        """Project a saved event into the planning input contract."""
        return PlanningKnownEvent(
            id=row.id,
            title=row.title,
            description=row.description,
            event_type=row.event_type,
            start_time=row.start_time,
            end_time=row.end_time,
            duration_minutes=row.duration_minutes,
            content=row.content,
            scheduled_precision=row.scheduled_precision,
            reminder_minutes_before=row.reminder_minutes_before,
            speak_aloud=row.speak_aloud,
            origin=row.origin,
        )
