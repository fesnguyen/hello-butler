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
    deleted = await mutate(
        client,
        headers,
        {"operation": "delete", "event_id": event["id"], "expected_revision": 2},
    )
    assert deleted["event"]["lifecycle"] == "deleted" and deleted["event"]["title"] is None
    assert await day_events(client, headers) == []
    stale = await mutate(
        client,
        headers,
        {
            "operation": "update",
            "event_id": event["id"],
            "expected_revision": 3,
            "changes": {"title": "Back again"},
        },
    )
    assert stale == {"outcome": "invalid", "event": None, "reason": "not_found"}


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
        assert result == {"outcome": "invalid", "event": None, "reason": reason}
    assert await day_events(client, headers) == []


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
    assert blocked == {"outcome": "invalid", "event": None, "reason": "fixed_commitment_conflict"}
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
    assert result == {"outcome": "invalid", "event": None, "reason": "not_found"}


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
    names = {record["value"]["content"] for record in response.json()}
    assert names == {"Ongoing project", "Trip next month"}
