"""Focused authentication and profile behavior tests."""

import uuid

import httpx
import pytest
import pytest_asyncio

from app.main import app, database


@pytest_asyncio.fixture(autouse=True)
async def reset_database_pool():
    await database.engine.dispose()
    yield
    await database.engine.dispose()


@pytest.mark.asyncio
async def test_register_duplicate_and_sign_in() -> None:
    email = f"test-{uuid.uuid4()}@example.com"
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        registered = await client.post(
            "/auth/register",
            json={"email": email.upper(), "password": "password123"},
        )
        assert registered.status_code == 201
        session = registered.json()
        assert session["profile"]["email"] == email

        duplicate = await client.post(
            "/auth/register",
            json={"email": email, "password": "password123"},
        )
        assert duplicate.status_code == 409

        rejected = await client.post(
            "/auth/login",
            json={"email": email, "password": "wrong-password"},
        )
        assert rejected.status_code == 401


@pytest.mark.asyncio
async def test_profile_requires_session_and_rejects_stale_update() -> None:
    email = f"test-{uuid.uuid4()}@example.com"
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        registered = await client.post(
            "/auth/register",
            json={"email": email, "password": "password123"},
        )
        session = registered.json()
        access = session["access_token"]

        unauthorized = await client.get("/account/profile")
        assert unauthorized.status_code == 401

        headers = {"Authorization": f"Bearer {access}"}
        updated = await client.put(
            "/account/profile",
            headers=headers,
            json={"display_name": "Ada", "profile_version": 1},
        )
        assert updated.status_code == 200
        assert updated.json()["profile_version"] == 2

        stale = await client.put(
            "/account/profile",
            headers=headers,
            json={"display_name": "Older edit", "profile_version": 1},
        )
        assert stale.status_code == 409


@pytest.mark.asyncio
async def test_refresh_rotates_and_logout_repeats_safely() -> None:
    email = f"test-{uuid.uuid4()}@example.com"
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        registered = await client.post(
            "/auth/register",
            json={"email": email, "password": "password123"},
        )
        session = registered.json()

        rotated = await client.post(
            "/auth/refresh",
            json={"refresh_token": session["refresh_token"]},
        )
        assert rotated.status_code == 200
        new_refresh = rotated.json()["refresh_token"]
        assert new_refresh != session["refresh_token"]

        revoked = await client.post(
            "/auth/refresh",
            json={"refresh_token": session["refresh_token"]},
        )
        assert revoked.status_code == 401

        logout = await client.post(
            "/auth/logout",
            json={"refresh_token": new_refresh},
        )
        assert logout.status_code == 204
        logout_again = await client.post(
            "/auth/logout",
            json={"refresh_token": new_refresh},
        )
        assert logout_again.status_code == 204


@pytest.mark.asyncio
async def test_google_is_unconfigured_locally_and_accounts_are_isolated() -> None:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        google = await client.post(
            "/auth/google",
            json={"id_token": "not-a-real-token"},
        )
        assert google.status_code == 503

        account_a = await client.post(
            "/auth/register",
            json={"email": f"a-{uuid.uuid4()}@example.com", "password": "password123"},
        )
        account_b = await client.post(
            "/auth/register",
            json={"email": f"b-{uuid.uuid4()}@example.com", "password": "password123"},
        )
        profile_a = await client.get(
            "/account/profile",
            headers={"Authorization": f"Bearer {account_a.json()['access_token']}"},
        )
        profile_b = await client.get(
            "/account/profile",
            headers={"Authorization": f"Bearer {account_b.json()['access_token']}"},
        )
        assert profile_a.json()["email"] != profile_b.json()["email"]
