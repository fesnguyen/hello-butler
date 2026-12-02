"""Verify Daily Event rules, revisions, tombstones, ownership and Butler partial outcomes."""

import json
from uuid import UUID, uuid4

import pytest
from test_auth import bearer, register

from app.butler_processing import interaction_graph, next_attempt
from app.main import database, settings
from app.openai_provider import parse_decision

DAY = "2026-12-02"
EVENTS = "/account/events"


async def mutate(client, headers, operation: dict, operation_id=None):
    """Submit one direct event operation and return its actual outcome."""
    response = await client.put(
        f"{EVENTS}/mutations/{operation_id or uuid4()}", headers=headers, json=operation
    )
    assert response.status_code == 200, response.text
    return response.json()


async def create(client, headers, **fields):
    """Create one event and return its accepted record."""
    body = {"operation": "create", "title": "Gym", "local_date": DAY, **fields}
    result = await mutate(client, headers, body)
    assert result["outcome"] == "accepted", result
    return result["event"]


async def day_events(client, headers):
    """Read the visible timeline for the test date."""
    return (await client.get(EVENTS, headers=headers, params={"day": DAY})).json()


@pytest.mark.asyncio
async def test_timed_event_with_duration_derives_end_and_anytime_has_no_time(client):
    """A duration creates an end, while an Anytime event stores no invented time."""
    headers = bearer(await register(client))
    timed = await create(client, headers, start_time="18:00", duration_minutes=60)
    anytime = await create(client, headers, title="Read a book")
    assert timed["end_time"] == "19:00:00" and timed["precision"] == "exact"
    assert anytime["start_time"] is None and anytime["end_time"] is None
    timeline = await day_events(client, headers)
    assert [event["id"] for event in timeline] == [timed["id"], anytime["id"]]


@pytest.mark.asyncio
async def test_reschedule_preserves_identity_achievement_and_duration(client):
    """Moving a completed event keeps its ID and achievement and reapplies its duration."""
    headers = bearer(await register(client))
    event = await create(client, headers, start_time="06:30", duration_minutes=15)
    corrected = await mutate(
        client,
        headers,
        {
            "operation": "correct_achievement",
            "event_id": event["id"],
            "expected_revision": 1,
            "achievement": "completed",
        },
    )
    assert corrected["event"]["achievement"] == "completed"
    moved = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 2,
            "changes": {"start_time": "07:30"},
        },
    )
    assert moved["outcome"] == "accepted"
    assert moved["event"]["id"] == event["id"]
    assert moved["event"]["achievement"] == "completed"
    assert moved["event"]["end_time"] == "07:45:00"


@pytest.mark.asyncio
async def test_explicit_null_clears_precision_instead_of_defaulting_exact(client):
    headers = bearer(await register(client))
    event = await create(client, headers, start_time="09:00", precision=None)
    assert event["precision"] is None

    updated = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"precision": None},
        },
    )
    assert updated["outcome"] == "accepted"
    assert updated["event"]["precision"] is None


@pytest.mark.asyncio
async def test_cancel_retains_record_and_delete_leaves_no_resurrectable_content(client):
    """Cancellation keeps the lifecycle; deletion leaves a tombstone that rejects later edits."""
    headers = bearer(await register(client))
    event = await create(client, headers, start_time="09:00")
    cancelled = await mutate(
        client,
        headers,
        {"operation": "cancel", "event_id": event["id"], "expected_revision": 1},
    )
    assert cancelled["event"]["lifecycle"] == "cancelled"
    assert (await day_events(client, headers))[0]["lifecycle"] == "cancelled"
    corrected = await mutate(
        client,
        headers,
        {
            "operation": "correct_achievement",
            "event_id": event["id"],
            "expected_revision": 2,
            "achievement": "completed",
        },
    )
    assert corrected["event"]["achievement"] == "completed"
    deleted = await mutate(
        client,
        headers,
        {"operation": "delete", "event_id": event["id"], "expected_revision": 3},
    )
    assert deleted["event"]["lifecycle"] == "deleted" and deleted["event"]["title"] is None
    assert await day_events(client, headers) == []
    stale = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 4,
            "changes": {"title": "Back again"},
        },
    )
    assert stale["outcome"] == "invalid" and stale["reason"] == "not_found"


@pytest.mark.asyncio
async def test_invalid_timing_and_reminders_are_rejected(client):
    """Cross-midnight spans, zero leads and reminders without a start never persist."""
    headers = bearer(await register(client))
    cases = {
        "cross_midnight_not_supported": {"start_time": "23:00", "duration_minutes": 120},
        "end_not_after_start": {"start_time": "10:00", "end_time": "09:00"},
        "reminder_lead_out_of_range": {"start_time": "10:00", "reminder_lead_minutes": 0},
        "reminder_requires_start": {"reminder_lead_minutes": 5},
    }
    for reason, fields in cases.items():
        result = await mutate(
            client, headers, {"operation": "create", "title": "X", "local_date": DAY, **fields}
        )
        assert result["outcome"] == "invalid" and result["reason"] == reason
    assert await day_events(client, headers) == []


@pytest.mark.asyncio
async def test_unknown_duration_conflicts_when_an_interval_covers_its_known_start(client):
    headers = bearer(await register(client))
    await create(client, headers, start_time="10:00")
    conflict = await mutate(
        client,
        headers,
        {
            "operation": "create",
            "title": "Work block",
            "local_date": DAY,
            "start_time": "09:00",
            "end_time": "11:00",
        },
    )
    adjacent = await create(
        client,
        headers,
        title="Before gym",
        start_time="09:00",
        end_time="10:00",
    )
    assert conflict["outcome"] == "invalid"
    assert conflict["reason"] == "schedule_conflict"
    assert adjacent["end_time"] == "10:00:00"


@pytest.mark.asyncio
async def test_stale_revision_is_a_conflict_and_keeps_current_state(client):
    """An update at an older revision reports the current record and changes nothing."""
    headers = bearer(await register(client))
    event = await create(client, headers, start_time="10:00", duration_minutes=30)
    await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"title": "Newer"},
        },
    )
    stale = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"start_time": "15:00"},
        },
    )
    assert stale["outcome"] == "conflict" and stale["reason"] == "revision_mismatch"
    assert stale["event"]["title"] == "Newer" and stale["event"]["start_time"] == "10:00:00"


@pytest.mark.asyncio
async def test_fixed_commitment_blocks_overlap_and_separate_occurrences_stay_independent(client):
    """A flexible activity cannot take a fixed slot; morning and afternoon work stay separate."""
    headers = bearer(await register(client))
    await create(
        client,
        headers,
        title="John meeting",
        start_time="14:00",
        duration_minutes=60,
        flexibility="fixed",
    )
    blocked = await mutate(
        client,
        headers,
        {
            "operation": "create",
            "title": "Study",
            "local_date": DAY,
            "start_time": "14:30",
            "duration_minutes": 60,
        },
    )
    assert blocked["outcome"] == "invalid" and blocked["reason"] == "schedule_conflict"
    morning = await create(
        client, headers, title="Work AM", start_time="08:00", duration_minutes=180
    )
    afternoon = await create(
        client, headers, title="Work PM", start_time="15:30", duration_minutes=90
    )
    await mutate(
        client,
        headers,
        {
            "operation": "correct_achievement",
            "event_id": morning["id"],
            "expected_revision": 1,
            "achievement": "completed",
        },
    )
    states = {event["id"]: event["achievement"] for event in await day_events(client, headers)}
    assert states[morning["id"]] == "completed"
    assert states[afternoon["id"]] == "unknown"


@pytest.mark.asyncio
async def test_replay_returns_original_outcome_and_reused_id_is_rejected(client):
    """The same operation ID and body replay once; a different body cannot reuse the ID."""
    headers = bearer(await register(client))
    operation_id = uuid4()
    body = {"operation": "create", "title": "Tea", "local_date": DAY}
    first = await mutate(client, headers, body, operation_id)
    replay = await mutate(client, headers, body, operation_id)
    assert replay == first
    assert len(await day_events(client, headers)) == 1
    response = await client.put(
        f"{EVENTS}/mutations/{operation_id}",
        headers=headers,
        json={"operation": "create", "title": "Other", "local_date": DAY},
    )
    assert response.status_code == 409


@pytest.mark.asyncio
async def test_other_accounts_cannot_read_or_change_events(client):
    """Account isolation hides another account's events and rejects its identifiers."""
    owner = bearer(await register(client))
    other = bearer(await register(client))
    event = await create(client, owner, start_time="11:00")
    assert await day_events(client, other) == []
    result = await mutate(
        client,
        other,
        {"operation": "cancel", "event_id": event["id"], "expected_revision": 1},
    )
    assert result["outcome"] == "invalid" and result["reason"] == "not_found"


async def submit(client, headers, text: str) -> UUID:
    """Accept a typed interaction and return its request identity."""
    request_id = uuid4()
    response = await client.put(
        f"/account/interactions/{request_id}",
        headers=headers,
        data={"text": text, "timezone": "Asia/Ho_Chi_Minh"},
    )
    assert response.status_code == 200, response.text
    return request_id


@pytest.mark.asyncio
async def test_partial_butler_success_keeps_independent_work_and_reports_truthfully(client):
    """One stale event change fails while an independent creation succeeds and is reported."""
    headers = bearer(await register(client))
    event = await create(client, headers, start_time="17:30", duration_minutes=60)
    await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"title": "Newer"},
        },
    )
    request_id = await submit(client, headers, "Move gym to 8 PM and add reading tonight")
    decision = parse_decision(
        json.dumps(
            {
                "proposals": [],
                "event_operations": [
                    {
                        "operation": "update",
                        "event_id": event["id"],
                        "expected_revision": 1,
                        "changes": {"start_time": "20:00"},
                    },
                    {"operation": "create", "title": "Reading", "local_date": DAY},
                ],
                "response": "Gym is at 8 PM and reading is added.",
            }
        )
    )

    async def decide(_context, _audio):
        return decision

    state = await next_attempt(database)
    assert state and state["request_id"] == request_id
    final = await interaction_graph(database, settings, decide).ainvoke(state)
    assert final["outcome"] == "resolved"
    result = (await client.get(f"/account/interactions/{request_id}", headers=headers)).json()
    assert [o["outcome"] for o in result["outcomes"]] == ["conflict", "accepted"]
    assert [o["kind"] for o in result["outcomes"]] == ["event", "event"]
    assert [o["operation_index"] for o in result["outcomes"]] == [0, 1]
    operation_ids = [o["operation_id"] for o in result["outcomes"]]
    assert all(operation_ids) and len(set(operation_ids)) == 2
    replay = (await client.get(f"/account/interactions/{request_id}", headers=headers)).json()
    assert replay["outcomes"] == result["outcomes"]
    reply = result["messages"][-1]["text"]
    assert "couldn't update" in reply and "I added “Reading”." in reply
    assert "Gym is at 8 PM" not in reply
    titles = {event["title"] for event in await day_events(client, headers)}
    assert titles == {"Newer", "Reading"}


@pytest.mark.asyncio
async def test_dependent_event_is_not_applied_when_its_prerequisite_fails(client):
    """A dependent creation waits for its earlier context change and is rejected when it fails."""
    headers = bearer(await register(client))
    request_id = await submit(client, headers, "Make a note and schedule it")
    decision = parse_decision(
        json.dumps(
            {
                "proposals": [
                    {
                        "change": {
                            "action": "update",
                            "record_id": str(uuid4()),
                            "expected_revision": 1,
                            "value": {"category": "preference", "content": "x"},
                        }
                    }
                ],
                "event_operations": [
                    {
                        "operation": "create",
                        "title": "Scheduled note",
                        "local_date": DAY,
                        "depends_on_context": [0],
                    }
                ],
                "response": "Done.",
            }
        )
    )

    async def decide(_context, _audio):
        return decision

    state = await next_attempt(database)
    assert state and state["request_id"] == request_id
    await interaction_graph(database, settings, decide).ainvoke(state)
    assert await day_events(client, headers) == []


@pytest.mark.asyncio
async def test_upcoming_derives_ongoing_and_future_commitments_without_storing_them(client):
    """Upcoming includes ongoing or future context and excludes ones that ended before the day."""
    headers = bearer(await register(client))

    async def add_context(name: str, end_date: str | None) -> None:
        value = {"category": "commitment", "content": name, "end_date": end_date}
        response = await client.put(
            f"/account/context/mutations/{uuid4()}",
            headers=headers,
            json={"action": "add", "value": value},
        )
        assert response.json()["outcome"] == "accepted", response.text

    await add_context("Ongoing project", None)
    await add_context("Trip next month", "2027-01-15")
    await add_context("Ended last week", "2026-11-20")
    response = await client.get("/account/context/upcoming", headers=headers, params={"day": DAY})
    names = {item["record"]["value"]["content"] for item in response.json()}
    assert names == {"Ongoing project", "Trip next month"}


@pytest.mark.asyncio
async def test_reminder_default_has_no_unapproved_maximum_and_requires_exact_start(client):
    headers = bearer(await register(client))
    defaulted = await create(
        client,
        headers,
        start_time="10:00",
        reminder_enabled=True,
    )
    long_lead = await create(
        client,
        headers,
        start_time="11:00",
        reminder_enabled=True,
        reminder_lead_minutes=2880,
    )
    approximate = await mutate(
        client,
        headers,
        {
            "operation": "create",
            "title": "Approximate",
            "local_date": DAY,
            "start_time": "12:00",
            "precision": "approximate",
            "reminder_enabled": True,
        },
    )
    assert defaulted["reminder_lead_minutes"] == 5
    assert long_lead["reminder_lead_minutes"] == 2880
    assert approximate["outcome"] == "invalid"
    assert approximate["reason"] == "reminder_requires_exact_start"


@pytest.mark.asyncio
async def test_flexible_overlap_and_same_start_without_end_are_detected(client):
    headers = bearer(await register(client))
    await create(client, headers, start_time="10:00", end_time="11:00")
    overlapping = await mutate(
        client,
        headers,
        {
            "operation": "create",
            "title": "Flexible overlap",
            "local_date": DAY,
            "start_time": "10:30",
            "end_time": "11:30",
        },
    )
    same_start = await mutate(
        client,
        headers,
        {
            "operation": "create",
            "title": "Same start",
            "local_date": DAY,
            "start_time": "10:00",
        },
    )
    authorized = await create(
        client,
        headers,
        title="Intentional overlap",
        start_time="10:30",
        end_time="11:30",
        allow_overlap=True,
    )
    later_unknown = await create(client, headers, title="Unknown end", start_time="11:30")
    assert overlapping["reason"] == "schedule_conflict"
    assert same_start["reason"] == "schedule_conflict"
    assert authorized["overlap_authorized"] is True
    assert later_unknown["end_time"] is None


@pytest.mark.asyncio
async def test_disabling_reminder_cannot_be_overridden_by_a_supplied_lead(client):
    headers = bearer(await register(client))
    event = await create(client, headers, start_time="10:00", reminder_enabled=True)
    contradictory = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"reminder_enabled": False, "reminder_lead_minutes": 5},
        },
    )
    disabled = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"reminder_enabled": False},
        },
    )
    assert contradictory["reason"] == "reminder_disabled_has_lead"
    assert disabled["outcome"] == "accepted"
    assert disabled["event"]["reminder_lead_minutes"] is None


@pytest.mark.asyncio
async def test_source_occurrence_is_account_owned_and_unique(client):
    headers = bearer(await register(client))
    response = await client.put(
        f"/account/context/mutations/{uuid4()}",
        headers=headers,
        json={
            "action": "add",
            "value": {
                "category": "routine",
                "content": "Gym",
                "weekdays": [2],
            },
        },
    )
    context_id = response.json()["record"]["id"]
    first = await create(client, headers, source_context_id=context_id)
    duplicate = await mutate(
        client,
        headers,
        {
            "operation": "create",
            "title": "Second gym",
            "local_date": DAY,
            "source_context_id": context_id,
        },
    )
    assert first["source_context_id"] == context_id
    assert first["source_occurrence_key"] == DAY
    assert duplicate["outcome"] == "invalid"
    assert duplicate["reason"] == "source_occurrence_exists"


@pytest.mark.asyncio
async def test_upcoming_filters_categories_and_applies_single_date_exceptions(client):
    headers = bearer(await register(client))

    async def add(value: dict) -> dict:
        response = await client.put(
            f"/account/context/mutations/{uuid4()}",
            headers=headers,
            json={"action": "add", "value": value},
        )
        assert response.status_code == 200, response.text
        return response.json()["record"]

    routine = await add(
        {
            "category": "routine",
            "content": "Gym",
            "start_date": DAY,
            "weekdays": [2],
        }
    )
    await add({"category": "preference", "content": "Prefers evenings"})
    await add({"category": "personal_information", "content": "Works in software"})
    await add(
        {
            "category": "commitment",
            "content": "Expired",
            "end_date": "2026-11-30",
        }
    )
    await add(
        {
            "category": "routine",
            "content": "Skip gym today",
            "start_date": DAY,
            "end_date": DAY,
            "exception_to": routine["id"],
        }
    )
    response = await client.get(
        "/account/context/upcoming",
        headers=headers,
        params={"day": DAY, "through": DAY},
    )
    items = response.json()
    assert len(items) == 1
    assert items[0]["record"]["value"]["content"] == "Skip gym today"
    assert items[0]["occurrence_date"] == DAY


@pytest.mark.asyncio
async def test_upcoming_suppression_skips_one_occurrence_only(client):
    headers = bearer(await register(client))
    routine_response = await client.put(
        f"/account/context/mutations/{uuid4()}",
        headers=headers,
        json={"action": "add", "value": {"category": "routine", "content": "Gym"}},
    )
    routine = routine_response.json()["record"]
    skipped_response = await client.put(
        f"/account/context/mutations/{uuid4()}",
        headers=headers,
        json={
            "action": "add",
            "value": {
                "category": "routine",
                "content": "Gym",
                "start_date": DAY,
                "end_date": DAY,
                "exception_to": routine["id"],
                "suppressed": True,
            },
        },
    )
    assert skipped_response.json()["outcome"] == "accepted"

    skipped = await client.get(
        "/account/context/upcoming",
        headers=headers,
        params={"day": DAY, "through": DAY},
    )
    following = await client.get(
        "/account/context/upcoming",
        headers=headers,
        params={"day": "2026-12-03", "through": "2026-12-03"},
    )
    assert skipped.json() == []
    assert [item["record"]["value"]["content"] for item in following.json()] == ["Gym"]


@pytest.mark.asyncio
async def test_coordinated_schedule_swap_accepts_final_state_atomically(client):
    headers = bearer(await register(client))
    first = await create(client, headers, title="First", start_time="09:00", duration_minutes=60)
    second = await create(client, headers, title="Second", start_time="10:00", duration_minutes=60)
    request_id = await submit(client, headers, "Swap First and Second")
    decision = parse_decision(
        json.dumps(
            {
                "proposals": [],
                "event_operations": [
                    {
                        "operation": "update",
                        "event_id": first["id"],
                        "expected_revision": 1,
                        "coordination_group": "swap",
                        "changes": {"start_time": "10:00"},
                    },
                    {
                        "operation": "update",
                        "event_id": second["id"],
                        "expected_revision": 1,
                        "coordination_group": "swap",
                        "changes": {"start_time": "09:00"},
                    },
                ],
                "response": "I swapped them.",
            }
        )
    )

    async def decide(_context, _audio):
        return decision

    state = await next_attempt(database)
    assert state and state["request_id"] == request_id
    await interaction_graph(database, settings, decide).ainvoke(state)
    events = {event["id"]: event for event in await day_events(client, headers)}
    assert events[first["id"]]["start_time"] == "10:00:00"
    assert events[first["id"]]["end_time"] == "11:00:00"
    assert events[second["id"]]["start_time"] == "09:00:00"
    assert events[second["id"]]["end_time"] == "10:00:00"


@pytest.mark.asyncio
async def test_failed_coordinated_group_rolls_back_but_independent_event_succeeds(client):
    headers = bearer(await register(client))
    request_id = await submit(client, headers, "Plan two overlapping things and add a note")
    decision = parse_decision(
        json.dumps(
            {
                "proposals": [],
                "event_operations": [
                    {
                        "operation": "create",
                        "title": "First",
                        "local_date": DAY,
                        "start_time": "09:00",
                        "end_time": "10:00",
                        "coordination_group": "bad-plan",
                    },
                    {
                        "operation": "create",
                        "title": "Second",
                        "local_date": DAY,
                        "start_time": "09:30",
                        "end_time": "10:30",
                        "coordination_group": "bad-plan",
                    },
                    {"operation": "create", "title": "Note", "local_date": DAY},
                ],
                "response": "I made the changes.",
            }
        )
    )

    async def decide(_context, _audio):
        return decision

    state = await next_attempt(database)
    assert state and state["request_id"] == request_id
    await interaction_graph(database, settings, decide).ainvoke(state)
    events = await day_events(client, headers)
    assert [event["title"] for event in events] == ["Note"]


@pytest.mark.asyncio
async def test_event_idempotency_distinguishes_omitted_from_explicit_null(client):
    headers = bearer(await register(client))
    event = await create(client, headers, description="Keep until cleared")
    operation_id = uuid4()
    cleared = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {"description": None},
        },
        operation_id,
    )
    assert cleared["event"]["description"] is None
    replay_with_omission = await client.put(
        f"{EVENTS}/mutations/{operation_id}",
        headers=headers,
        json={
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 1,
            "changes": {},
        },
    )
    assert replay_with_omission.status_code == 409


def test_provider_decision_has_no_artificial_twelve_event_operation_limit():
    decision = parse_decision(
        json.dumps(
            {
                "proposals": [],
                "event_operations": [
                    {"operation": "create", "title": f"Event {index}", "local_date": DAY}
                    for index in range(20)
                ],
                "response": "Planned.",
            }
        )
    )
    assert len(decision.event_operations) == 20
