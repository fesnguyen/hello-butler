"""Verify request replay, temporal context, and revision checks against PostgreSQL."""

from uuid import uuid4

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
                {{"change": {{"action": "unknown"}}}}
            ],
            "response": "I saved all the changes."
        }}''')

    await interaction_graph(database, settings, decide).ainvoke(state)
    result = (await client.get(request_path, headers=headers)).json()
    assert calls == 1
    assert result["status"] == "resolved"
    assert [outcome["outcome"] for outcome in result["outcomes"]] == [
        "conflict",
        "accepted",
        "invalid",
    ]
    assert result["messages"][-1]["text"] == "I saved 1 of 3 requested context changes."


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
    await asyncio.wait_for(graph, timeout=5)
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

    await interaction_graph(database, settings, decide).ainvoke(state)
    result = (await client.get(path, headers=headers)).json()
    assert calls == 1
    assert result["status"] == "resolved"
    assert result["outcomes"] == []
    assert [entry["text"] for entry in result["messages"]] == [
        "What do you know about me?",
        "We have not saved anything yet.",
    ]
