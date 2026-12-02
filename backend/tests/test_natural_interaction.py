"""Verify request replay, temporal context, and revision checks against PostgreSQL."""

from uuid import UUID, uuid4

import pytest
from test_auth import bearer, register

from app.butler_processing import interaction_graph, next_attempt
from app.main import database, settings
from app.openai_provider import parse_decision


@pytest.mark.asyncio
async def test_context_receipt_replay_and_account_isolation(client):
    headers = bearer(await register(client))
    path = f"/account/context/mutations/{uuid4()}"
    add = {"action": "add", "value": {"category": "preference", "content": "  I prefer tea. "}}
    accepted = await client.put(path, headers=headers, json=add)
    data = accepted.json()
    assert data["outcome"] == "accepted"
    assert data["record"]["value"]["content"] == "I prefer tea."
    assert (await client.put(path, headers=headers, json=add)).json() == data
    other = bearer(await register(client))
    assert (await client.get("/account/context", headers=other)).json() == []
    remove = {"action": "remove", "record_id": data["record"]["id"], "expected_revision": 1}
    assert (await client.put(path, headers=headers, json=remove)).status_code == 409
    removed = await client.put(
        f"/account/context/mutations/{uuid4()}", headers=headers, json=remove
    )
    assert removed.json()["record"]["deleted"]
    stale = await client.put(f"/account/context/mutations/{uuid4()}", headers=headers, json=remove)
    assert stale.json()["outcome"] == "conflict"


@pytest.mark.asyncio
async def test_cancellation_and_supersession_cover_late_uploads(client):
    headers = bearer(await register(client))
    base = "/account/interactions"
    first, second, late = uuid4(), uuid4(), uuid4()
    request = {"text": "  Keep the original words.  ", "timezone": "Asia/Bangkok"}
    await client.post(f"{base}/{late}/cancel", headers=headers)
    result = await client.put(f"{base}/{late}", headers=headers, data=request)
    assert result.json()["status"] == "cancelled"
    started = await client.put(f"{base}/{first}", headers=headers, data=request)
    assert started.json()["messages"][0]["text"] == request["text"]
    blank = await client.put(f"{base}/{second}", headers=headers, data={**request, "text": " "})
    assert blank.status_code == 422
    assert (await client.get(f"{base}/{first}", headers=headers)).json()["status"] == "accepted"
    submitted = await client.put(f"{base}/{second}", headers=headers, data=request)
    assert submitted.json()["status"] == "accepted"
    replay = await client.put(f"{base}/{second}", headers=headers, data=request)
    assert replay.json()["messages"] == submitted.json()["messages"]
    assert (await client.get(f"{base}/{first}", headers=headers)).json()["status"] == "superseded"
    await client.post(f"{base}/{second}/cancel", headers=headers)


@pytest.mark.asyncio
async def test_one_decision_keeps_independent_changes_when_a_revision_goes_stale(client):
    headers = bearer(await register(client))
    path = "/account/context/mutations"
    baseline = {"category": "routine", "content": "I work from home on Fridays."}
    saved = await client.put(
        f"{path}/{uuid4()}",
        headers=headers,
        json={
            "action": "add",
            "value": baseline,
        },
    )
    record_id = saved.json()["record"]["id"]
    request_id = uuid4()
    request_path = f"/account/interactions/{request_id}"
    submitted = await client.put(
        request_path,
        headers=headers,
        data={
            "text": "I work from home on Mondays. I prefer tea.",
            "timezone": "Asia/Bangkok",
        },
    )
    assert submitted.json()["status"] == "accepted"
    state = await next_attempt(database)
    assert state and state["request_id"] == request_id
    calls = 0

    async def decide(context, audio):
        nonlocal calls
        calls += 1
        assert audio is None
        assert str(record_id) in str(context.payload["applicable_context"])
        changed = await client.put(
            f"{path}/{uuid4()}",
            headers=headers,
            json={
                "action": "update",
                "record_id": record_id,
                "expected_revision": 1,
                "value": {**baseline, "content": "I work from home Wednesdays."},
            },
        )
        assert changed.json()["outcome"] == "accepted"
        return parse_decision(f'''{{
            "proposals": [
                {{"change": {{"action": "update", "record_id": "{record_id}",
                "expected_revision": 1,
                "value": {{"category": "routine", "content": "I work from home Mondays."}}}}}},
                {{"change": {{"action": "add",
                "value": {{"category": "preference", "content": "I prefer tea."}}}}}},
                {{"change": {{"action": "unknown"}}}},
                {{"change": {{"action": "add",
                "value": {{"category": "preference", "content": "I prefer cakes."}}}},
                "depends_on": [0]}}
            ],
            "response": "I saved all the changes.",
            "independent_response": "Monday comes before Friday.",
            "clarification": "Which week did you mean?"
        }}''')

    await interaction_graph(database, settings, decide).ainvoke(state)
    result = (await client.get(request_path, headers=headers)).json()
    assert calls == 1
    assert result["status"] == "resolved"
    assert [outcome["outcome"] for outcome in result["outcomes"]] == [
        "conflict",
        "accepted",
        "invalid",
        "invalid",
    ]
    assert all(outcome["kind"] == "context" for outcome in result["outcomes"])
    operation_ids = [UUID(outcome["operation_id"]) for outcome in result["outcomes"]]
    assert len(set(operation_ids)) == len(result["outcomes"])
    replay = (await client.get(request_path, headers=headers)).json()
    assert replay["outcomes"] == result["outcomes"]
    reply = result["messages"][-1]["text"]
    assert "Monday comes before Friday." in reply
    assert "I saved all the changes" not in reply
    assert "saved “I prefer tea.”" in reply
    assert "“I work from home Mondays.” because the saved information changed" in reply
    assert "details were unclear" in reply
    assert "an earlier required change couldn't be made" in reply
    assert reply.endswith("Which week did you mean?")


@pytest.mark.asyncio
async def test_superseded_provider_is_cancelled_before_committing(client):
    """Check that supersession makes an in-flight decision lose write authority."""
    import asyncio

    headers = bearer(await register(client))
    base = "/account/interactions"
    original = uuid4()
    await client.put(
        f"{base}/{original}", headers=headers, data={"text": "Save tea", "timezone": "UTC"}
    )
    state = await next_attempt(database)
    assert state and state["request_id"] == original
    started, stopped = asyncio.Event(), asyncio.Event()

    async def decide(_context, _audio):
        started.set()
        try:
            await asyncio.Future()
        finally:
            stopped.set()

    graph = asyncio.create_task(interaction_graph(database, settings, decide).ainvoke(state))
    await asyncio.wait_for(started.wait(), timeout=5)
    replacement = uuid4()
    await client.put(
        f"{base}/{replacement}", headers=headers, data={"text": "Just answer", "timezone": "UTC"}
    )
    final = await asyncio.wait_for(graph, timeout=5)
    assert final["outcome"] == "superseded"
    assert stopped.is_set()
    result = (await client.get(f"{base}/{original}", headers=headers)).json()
    assert result["status"] == "superseded"
    assert len(result["messages"]) == 1
    assert (await client.get("/account/context", headers=headers)).json() == []
    await client.post(f"{base}/{replacement}/cancel", headers=headers)


@pytest.mark.asyncio
async def test_audio_persists_transcript_and_plain_answer_in_one_attempt(client):
    """Verify both canonical voice entries and reject silence before supersession."""
    import io
    import wave

    def wav(sample: int) -> bytes:
        stream = io.BytesIO()
        with wave.open(stream, "wb") as capture:
            capture.setparams((1, 2, 16000, 0, "NONE", ""))
            capture.writeframes(sample.to_bytes(2, "little", signed=True) * 6400)
        return stream.getvalue()

    assert (await client.get("/health")).json() == {"status": "ok"}
    assert (await client.get("/ready")).json() == {"status": "ready"}
    headers = bearer(await register(client))
    path = f"/account/interactions/{uuid4()}"
    accepted = await client.put(
        path,
        headers=headers,
        data={"timezone": "Asia/Bangkok"},
        files={"audio": ("voice.wav", wav(400), "audio/wav")},
    )
    silent = await client.put(
        f"/account/interactions/{uuid4()}",
        headers=headers,
        data={"timezone": "Asia/Bangkok"},
        files={"audio": ("voice.wav", wav(0), "audio/wav")},
    )
    assert silent.status_code == 422
    assert accepted.json()["status"] == "accepted"
    state = await next_attempt(database)
    assert state and path.endswith(str(state["request_id"]))
    calls = 0

    async def decide(context, audio):
        nonlocal calls
        calls += 1
        assert audio == wav(400)
        assert context.payload["current_circumstances"]["timezone"] == "Asia/Bangkok"
        return parse_decision(
            '{"transcript":"What do you know about me?",'
            '"proposals":[],"response":"We have not saved anything yet."}'
        )

    final = await interaction_graph(database, settings, decide).ainvoke(state)
    assert final["outcome"] == "resolved"
    result = (await client.get(path, headers=headers)).json()
    assert result["status"] == "resolved"
    assert result["outcomes"] == []
    assert [entry["text"] for entry in result["messages"]] == [
        "What do you know about me?",
        "We have not saved anything yet.",
    ]


@pytest.mark.asyncio
async def test_recent_context_uses_only_the_newest_account_messages_in_order(client):
    """Keep expired and other-account messages out of the prompt while retaining history."""
    from datetime import UTC, datetime, timedelta

    headers = bearer(await register(client))
    foreign = bearer(await register(client))
    base = "/account/interactions"

    async def submit(text, owner=headers, at=None):
        request_id = uuid4()
        response = await client.put(
            f"{base}/{request_id}",
            headers=owner,
            data={"text": text, "timezone": "Asia/Bangkok", **({"submitted_at": at} if at else {})},
        )
        assert response.status_code == 200
        return request_id

    anchor = datetime.now(UTC)
    old = await submit("Old but still in history", at=(anchor - timedelta(hours=2)).isoformat())
    await client.post(f"{base}/{old}/cancel", headers=headers)
    other = await submit("Another account", owner=foreign)
    await client.post(f"{base}/{other}/cancel", headers=foreign)
    for phrase in ("First recent", "Second recent", "Third recent"):
        await submit(phrase)
    current = await submit("Current text stays separate")
    state = await next_attempt(database)
    assert state and state["request_id"] == current

    async def decide(context, _audio):
        recent = context.payload["recent_conversation"]
        assert [entry["text"] for entry in recent] == ["Second recent", "Third recent"]
        assert context.payload["current_input"]["text"] == "Current text stays separate"
        return parse_decision('{"proposals":[],"response":"Understood."}')

    limited = settings.model_copy(update={"butler_history_limit": 2})
    await interaction_graph(database, limited, decide).ainvoke(state)
    conversation = await client.get("/account/conversation", headers=headers)
    assert [entry["text"] for entry in conversation.json()] == [
        "Old but still in history",
        "First recent",
        "Second recent",
        "Third recent",
        "Current text stays separate",
        "Understood.",
    ]


@pytest.mark.asyncio
async def test_failed_attempt_retries_without_duplicating_canonical_text(client):
    """Exercise the worker's durable failure state and the same-ID retry contract."""
    import asyncio

    from app.butler_processing import process_interactions

    headers = bearer(await register(client))
    path = f"/account/interactions/{uuid4()}"
    original = {"text": "  What do you know about me?  ", "timezone": "UTC"}
    submit = await client.put(path, headers=headers, data=original)
    assert submit.json()["status"] == "accepted"
    calls = 0

    async def decide(_context, _audio):
        nonlocal calls
        calls += 1
        if calls == 1:
            raise RuntimeError("Simulated transport failure")
        return parse_decision('{"proposals":[],"response":"You have no saved context."}')

    async def wait_for_status(expected):
        async with asyncio.timeout(8):
            while True:
                result = (await client.get(path, headers=headers)).json()
                if result["status"] == expected:
                    return result
                await asyncio.sleep(0.05)

    worker = asyncio.create_task(process_interactions(database, settings, decide))
    try:
        failed = await wait_for_status("failed")
        assert failed["attempt"] == 1
        assert len(failed["messages"]) == 1
        retry = await client.post(path + "/retry", headers=headers, data={"expected_attempt": 1})
        assert retry.json()["status"] == "accepted"
        resolved = await wait_for_status("resolved")
        assert calls == 2
        assert resolved["attempt"] == 2
        assert [message["text"] for message in resolved["messages"]] == [
            original["text"],
            "You have no saved context.",
        ]
        replay = await client.post(path + "/retry", headers=headers, data={"expected_attempt": 1})
        assert replay.json() == resolved
    finally:
        worker.cancel()
        await asyncio.gather(worker, return_exceptions=True)


@pytest.mark.asyncio
async def test_text_and_talk_can_use_every_non_deleted_record(client):
    """Give either input mode an unfiltered snapshot, including expired and future records."""
    import io
    import wave

    headers = bearer(await register(client))
    records = [{"category": "preference", "content": f"Tea blend {index}"} for index in range(25)]
    records += [
        {"category": "commitment", "content": f"Future {index}", "start_date": "2099-12-01"}
        for index in range(17)
    ]
    records += [
        {"category": "commitment", "content": "Past visit", "end_date": "2000-12-01"},
        {"category": "preference", "content": "Deleted item"},
    ]
    for value in records:
        saved = await client.put(
            f"/account/context/mutations/{uuid4()}",
            headers=headers,
            json={"action": "add", "value": value},
        )
        assert saved.json()["outcome"] == "accepted"
    record = saved.json()["record"]
    removed = await client.put(
        f"/account/context/mutations/{uuid4()}",
        headers=headers,
        json={
            "action": "remove",
            "record_id": record["id"],
            "expected_revision": record["revision"],
        },
    )
    assert removed.json()["outcome"] == "accepted"

    async def decide(context, audio):
        active = context.payload["applicable_context"]
        additional = context.payload["additional_context"]
        assert {record["value"]["content"] for record in active} == {
            value["content"] for value in records[:25]
        }
        assert {record["value"]["content"] for record in additional} == {
            value["content"] for value in records[25:-1]
        }
        assert [record["id"] for record in additional] == sorted(
            record["id"] for record in additional
        )
        return parse_decision(
            '{"transcript":"Which blend was that?", "proposals":[], "response":"Let me check."}'
            if audio
            else '{"proposals":[], "response":"Let me check."}'
        )

    stream = io.BytesIO()
    with wave.open(stream, "wb") as capture:
        capture.setparams((1, 2, 16000, 0, "NONE", ""))
        capture.writeframes((400).to_bytes(2, "little") * 6400)

    for voice in (False, True):
        request_id = uuid4()
        path = f"/account/interactions/{request_id}"
        payload = {"timezone": "UTC"} if voice else {"timezone": "UTC", "text": "What did I like?"}
        await client.put(
            path,
            headers=headers,
            data=payload,
            files={"audio": ("voice.wav", stream.getvalue(), "audio/wav")} if voice else None,
        )
        state = await next_attempt(database)
        assert state and state["request_id"] == request_id
        await interaction_graph(database, settings, decide).ainvoke(state)
        result = (await client.get(path, headers=headers)).json()
        assert result["status"] == "resolved"


@pytest.mark.asyncio
async def test_context_capacity_failure_is_reported_without_retrying_the_model(client):
    """Expose a provider size rejection as a specific failed interaction."""
    import asyncio

    from app.butler_processing import process_interactions
    from app.openai_provider import InteractionCapacityError

    headers = bearer(await register(client))
    path = f"/account/interactions/{uuid4()}"
    await client.put(path, headers=headers, data={"timezone": "UTC", "text": "Use my context."})
    calls = 0

    async def decide(_context, _audio):
        nonlocal calls
        calls += 1
        raise InteractionCapacityError

    worker = asyncio.create_task(process_interactions(database, settings, decide))
    try:
        async with asyncio.timeout(8):
            while True:
                result = (await client.get(path, headers=headers)).json()
                if result["status"] == "failed":
                    break
                await asyncio.sleep(0.05)
        assert calls == 1
        assert "exceed Butler's input capacity" in result["error"]
        assert [message["author"] for message in result["messages"]] == ["user"]
    finally:
        worker.cancel()
        await asyncio.gather(worker, return_exceptions=True)
