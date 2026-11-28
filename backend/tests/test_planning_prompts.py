"""Verify instruction selection and temporal context at the provider boundary."""

import json
import unittest
from datetime import date, datetime, timedelta
from types import SimpleNamespace
from unittest.mock import AsyncMock
from zoneinfo import ZoneInfo

from app.application.planning.contracts import (
    DayPlanningInput,
    GoodNightSummaryDraft,
    GoodNightSummaryInput,
    MorningBriefDraft,
    PlannedDayProposal,
    PlanningContextEntry,
)
from app.infrastructure.ai.instructions.daily_planning import DAY_PLANNING_INSTRUCTIONS
from app.infrastructure.ai.instructions.good_night_summary import GOOD_NIGHT_SUMMARY_INSTRUCTIONS
from app.infrastructure.ai.instructions.morning_brief import MORNING_BRIEF_INSTRUCTIONS
from app.infrastructure.ai.instructions.temporal import TEMPORAL_CONTEXT_INSTRUCTIONS
from app.infrastructure.ai.openai_provider import OpenAIButlerProvider


class PlanningPromptTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.provider = OpenAIButlerProvider(api_key="", model="test-model")
        self.parse = AsyncMock(return_value=SimpleNamespace(output_parsed=object()))
        self.provider._client = SimpleNamespace(responses=SimpleNamespace(parse=self.parse))
        self.now = datetime(2026, 11, 28, 22, 30, tzinfo=ZoneInfo("Asia/Bangkok"))

    def planning_input(self, days_ahead=1):
        target = self.now.date() + timedelta(days=days_ahead)
        return DayPlanningInput(
            now=self.now,
            target_date=target,
            weekday=target.strftime("%A"),
            timezone="Asia/Bangkok",
            user_context=[PlanningContextEntry(context_type="routine_daily", content="Wake early")],
            upcoming_events=[],
            known_events=[],
        )

    async def test_planning_keeps_actual_time_and_uses_shared_rules(self):
        await self.provider.plan_day(self.planning_input())
        request = self.parse.await_args.kwargs
        self.assertIs(request["text_format"], PlannedDayProposal)
        self.assertEqual(
            request["instructions"],
            f"{DAY_PLANNING_INSTRUCTIONS}\n\n{TEMPORAL_CONTEXT_INSTRUCTIONS}",
        )
        payload = json.loads(request["input"])
        self.assertEqual(payload["now"], self.now.isoformat())
        self.assertEqual(payload["target_date"], "2026-11-29")
        self.assertEqual(payload["user_context"][0]["content"], "Wake early")
        instructions = request["instructions"]
        for rule in (
            "a separate wake-up event, or generic morning preparation",
            "explicitly requested, distinct morning activities",
            "Breakfast should normally be the",
            "next activity, with explicitly requested activities allowed",
            "Preserve the commitment",
        ):
            self.assertIn(rule, instructions)

    async def test_morning_brief_uses_target_date_for_every_generation_date(self):
        final_events = [{"title": "Meeting", "start_time": "09:00:00"}]
        for days_ahead in (1, 0, 5):
            with self.subTest(days_ahead=days_ahead):
                planning = self.planning_input(days_ahead)
                await self.provider.compose_morning_brief(planning, final_events)
                request = self.parse.await_args.kwargs
                self.assertIs(request["text_format"], MorningBriefDraft)
                self.assertEqual(request["instructions"], MORNING_BRIEF_INSTRUCTIONS)
                self.assertIn("Refer to that date as today", request["instructions"])
                self.assertIn("do not open with Good morning", request["instructions"])
                self.assertEqual(
                    json.loads(request["input"]),
                    {
                        "target_date": planning.target_date.isoformat(),
                        "narration_reference_date": planning.target_date.isoformat(),
                        "timezone": planning.timezone,
                        "final_events": final_events,
                    },
                )

    async def test_good_night_summary_keeps_its_evening_perspective(self):
        summary = GoodNightSummaryInput(
            now=self.now,
            summary_date=self.now.date(),
            tomorrow_date=date(2026, 11, 29),
            timezone="Asia/Bangkok",
            user_context=[],
            events=[],
        )
        await self.provider.compose_good_night_summary(summary)
        request = self.parse.await_args.kwargs
        self.assertIs(request["text_format"], GoodNightSummaryDraft)
        self.assertEqual(request["instructions"], GOOD_NIGHT_SUMMARY_INSTRUCTIONS)
        self.assertIn("do not open with Good evening", request["instructions"])
        self.assertEqual(json.loads(request["input"]), summary.model_dump(mode="json"))

    def test_greeting_guard_preserves_substantive_content(self):
        self.assertEqual(
            MorningBriefDraft(content="Good morning, sir! Your meeting is at 9.").content,
            "Your meeting is at 9.",
        )
        self.assertEqual(
            GoodNightSummaryDraft(content="Good night! Tomorrow begins at 8.").content,
            "Tomorrow begins at 8.",
        )
        self.assertEqual(
            MorningBriefDraft(content="Your first meeting is at 9.").content,
            "Your first meeting is at 9.",
        )
