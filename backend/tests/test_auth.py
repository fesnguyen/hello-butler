"""Verify authentication and account isolation against a disposable PostgreSQL database."""

import asyncio
import os
import subprocess
import sys
from datetime import timedelta
from uuid import UUID, uuid4

import jwt
import pytest
from google.auth.exceptions import TransportError
from sqlalchemy import select, text, update

from app import auth
from app.main import database, settings
from app.models import Account, RefreshSession

PASSWORD = "test-password-only"


async def register(client, email=None):
    """Create a unique test account and return its installed session."""
    response = await client.post(
        "/auth/register",
        json={"email": email or f"test-{uuid4()}@example.com", "password": PASSWORD},
    )
    assert response.status_code == 201, response.text
    return response.json()


def bearer(session):
    """Attach the test account's credential to private requests."""
    return {"Authorization": f"Bearer {session['access_token']}"}


@pytest.mark.asyncio
async def test_register_duplicate_and_sign_in(client):
    email = f"test-{uuid4()}@example.com"
    session = await register(client, email.upper())
    assert session["profile"]["email"] == email
    assert session["refresh_expires_at"] > auth.now().timestamp()

    duplicate = await client.post("/auth/register", json={"email": email, "password": PASSWORD})
    assert duplicate.status_code == 409

    signed_in = await client.post("/auth/login", json={"email": email, "password": PASSWORD})
    assert signed_in.status_code == 200
    assert signed_in.json()["profile"] == session["profile"]

    rejected = await client.post("/auth/login", json={"email": email, "password": "wrong-password"})
    assert rejected.status_code == 401


@pytest.mark.asyncio
async def test_profile_requires_session_and_only_updates_its_account(client):
    account_a = await register(client)
    account_b = await register(client)
    assert (await client.get("/account/profile")).status_code == 401

    updated = await client.put(
        "/account/profile",
        headers=bearer(account_a),
        json={"display_name": "  Ada  ", "profile_version": 1},
    )
    assert updated.status_code == 200
    assert updated.json() == {**account_a["profile"], "display_name": "Ada", "profile_version": 2}
    saved_profile = await client.get("/account/profile", headers=bearer(account_a))
    assert saved_profile.json() == updated.json()
    assert (await client.get("/account/profile", headers=bearer(account_b))).json() == account_b[
        "profile"
    ]
    forbidden = await client.put(
        "/account/profile",
        headers=bearer(account_a),
        json={"display_name": "Ada", "profile_version": 2, "id": account_b["profile"]["id"]},
    )
    assert forbidden.status_code == 422


@pytest.mark.asyncio
async def test_concurrent_profile_updates_accept_one_version(client):
    account = await register(client)

    async def save(name):
        return await client.put(
            "/account/profile",
            headers=bearer(account),
            json={"display_name": name, "profile_version": 1},
        )

    # Both requests must reach their UPDATE before the test lets either commit.
    async with database.sessions() as guard, database.engine.connect() as observer:
        account_id = UUID(account["profile"]["id"])
        await guard.scalar(select(Account.id).where(Account.id == account_id).with_for_update())
        first = asyncio.create_task(save("First edit"))
        second = asyncio.create_task(save("Second edit"))
        try:
            async with asyncio.timeout(5):
                while True:
                    waiting = await observer.scalar(
                        text(
                            "SELECT count(*) FROM pg_stat_activity "
                            "WHERE datname = current_database() AND wait_event_type = 'Lock' "
                            "AND query LIKE 'UPDATE accounts%'"
                        )
                    )
                    if waiting == 2:
                        break
                    await observer.rollback()
                    await asyncio.sleep(0.01)
        finally:
            await guard.rollback()
            results = await asyncio.gather(first, second)

    assert sorted(result.status_code for result in results) == [200, 409]
    accepted = next(result.json() for result in results if result.status_code == 200)
    assert accepted["profile_version"] == 2
    assert (await client.get("/account/profile", headers=bearer(account))).json() == accepted


@pytest.mark.asyncio
async def test_concurrent_refresh_rotates_once_and_old_token_can_logout(client):
    initial = await register(client)
    request = {"refresh_token": initial["refresh_token"]}
    first, second = await asyncio.gather(
        client.post("/auth/refresh", json=request), client.post("/auth/refresh", json=request)
    )
    assert sorted([first.status_code, second.status_code]) == [200, 401]
    replacement = (first if first.status_code == 200 else second).json()
    assert replacement["refresh_token"] != initial["refresh_token"]
    assert replacement["access_token"] != initial["access_token"]

    independent = await client.post(
        "/auth/login", json={"email": initial["profile"]["email"], "password": PASSWORD}
    )
    assert independent.status_code == 200
    assert (await client.post("/auth/logout", json=request)).status_code == 204
    assert (await client.post("/auth/logout", json=request)).status_code == 204
    assert (
        await client.post("/auth/refresh", json={"refresh_token": replacement["refresh_token"]})
    ).status_code == 401
    assert (await client.get("/account/profile", headers=bearer(replacement))).status_code == 401
    assert (
        await client.get("/account/profile", headers=bearer(independent.json()))
    ).status_code == 200


@pytest.mark.asyncio
async def test_refresh_racing_logout_cannot_leave_replacement_active(client):
    initial = await register(client)
    request = {"refresh_token": initial["refresh_token"]}
    rotated, logged_out = await asyncio.gather(
        client.post("/auth/refresh", json=request), client.post("/auth/logout", json=request)
    )
    assert logged_out.status_code == 204
    assert rotated.status_code in (200, 401)
    assert (await client.post("/auth/refresh", json=request)).status_code == 401
    assert (await client.get("/account/profile", headers=bearer(initial))).status_code == 401
    if rotated.status_code == 200:
        replacement = rotated.json()
        assert (
            await client.post("/auth/refresh", json={"refresh_token": replacement["refresh_token"]})
        ).status_code == 401
        profile = await client.get("/account/profile", headers=bearer(replacement))
        assert profile.status_code == 401


@pytest.mark.asyncio
async def test_expired_and_malformed_credentials(client):
    session = await register(client)
    token = session["refresh_token"]
    async with database.sessions() as transaction:
        await transaction.execute(
            update(RefreshSession)
            .where(RefreshSession.token_digest == auth.digest_refresh_token(token))
            .values(expires_at=auth.now() - timedelta(seconds=1))
        )
        await transaction.commit()

    assert (await client.post("/auth/refresh", json={"refresh_token": token})).status_code == 401
    assert (await client.get("/account/profile", headers=bearer(session))).status_code == 401

    assert (await client.post("/auth/refresh", json={"refresh_token": "é"})).status_code == 401
    assert (await client.post("/auth/logout", json={"refresh_token": "é"})).status_code == 204
    malformed = await client.post(
        "/auth/register", json={"email": "not-an-email", "password": "private"}
    )
    assert malformed.status_code == 422
    assert "private" not in malformed.text


@pytest.mark.asyncio
async def test_jwt_requires_claims_and_rejects_expired_access(client):
    session = await register(client)
    secret = settings.jwt_secret.get_secret_value()
    claims = jwt.decode(
        session["access_token"],
        secret,
        algorithms=[settings.jwt_algorithm],
        audience=settings.jwt_audience,
    )
    for missing in ("exp", "sub", "sid"):
        incomplete = {key: value for key, value in claims.items() if key != missing}
        token = jwt.encode(incomplete, secret, algorithm=settings.jwt_algorithm)
        assert (
            await client.get("/account/profile", headers=bearer({"access_token": token}))
        ).status_code == 401
    claims["exp"] = auth.now() - timedelta(seconds=1)
    token = jwt.encode(claims, secret, algorithm=settings.jwt_algorithm)
    assert (
        await client.get("/account/profile", headers=bearer({"access_token": token}))
    ).status_code == 401


@pytest.mark.parametrize(
    ("key", "value"),
    [
        ("JWT_SECRET", None),
        ("JWT_SECRET", ""),
        ("JWT_SECRET", "short-private-secret"),
        ("JWT_SECRET", "development-only-secret-change-before-production"),
        ("JWT_SECRET", "replace-with-a-random-secret-at-least-32-bytes"),
        ("JWT_ALGORITHM", "none"),
    ],
)
def test_invalid_jwt_configuration_blocks_startup(key, value):
    env = os.environ.copy()
    if value is None:
        env.pop(key, None)
    else:
        env[key] = value
    startup = subprocess.run(
        [sys.executable, "-c", "import app.main"],
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )
    assert startup.returncode != 0
    assert key.lower() in startup.stderr
    if key == "JWT_SECRET" and value:
        assert value not in startup.stderr


@pytest.mark.asyncio
async def test_google_transport_failure_is_distinct_from_rejected_proof(client, monkeypatch):
    request = {"id_token": "test-id-token"}
    assert (await client.post("/auth/google", json=request)).status_code == 503
    monkeypatch.setattr(settings, "google_oauth_client_id", "test-audience")

    def unavailable(*_):
        raise TransportError("certificate service unreachable")

    def rejected(*_):
        raise ValueError("proof rejected")

    monkeypatch.setattr(auth, "verify_oauth2_token", unavailable)
    assert (await client.post("/auth/google", json=request)).status_code == 503
    monkeypatch.setattr(auth, "verify_oauth2_token", rejected)
    assert (await client.post("/auth/google", json=request)).status_code == 401


@pytest.mark.asyncio
async def test_edit_profile_and_verify_new_mailbox(client, monkeypatch):
    """A version-bound mailbox proof changes sign-in only for the authenticated account."""
    from app.main import settings

    account = await register(client)
    old_email = account["profile"]["email"]
    new_email = f"new-{uuid4()}@example.com"
    headers = bearer(account)
    sent = []
    monkeypatch.setattr(settings, "profile_smtp_host", "smtp.example.com")
    monkeypatch.setattr(settings, "profile_smtp_sender", "butler@example.com")
    monkeypatch.setattr(
        auth, "send_email_challenge", lambda _, old, new, code: sent.append((old, new, code))
    )

    endpoint = "/account/profile"
    change = {"email": new_email, "profile_version": 1}
    unverified = await client.put(endpoint, headers=headers, json=change)
    assert unverified.status_code == 422
    assert (
        await client.put(endpoint, headers=headers, json={"timezone": "Bogus/Zone", **change})
    ).status_code == 422

    challenge_url = endpoint + "/email-change"
    rejected = await client.post(challenge_url, headers=headers, json={**change, "password": "bad"})
    assert rejected.status_code == 403
    assert not sent
    challenge = await client.post(
        challenge_url, headers=headers, json={**change, "password": PASSWORD}
    )
    assert challenge.status_code == 204
    assert sent[0][:2] == (old_email, new_email)
    assert (await client.get(endpoint, headers=headers)).json()["email"] == old_email

    proof = {"email_change_code": sent[0][2], "profile_version": 1}
    wrong_destination = await client.put(
        endpoint, headers=headers, json={**proof, "email": f"other-{uuid4()}@example.com"}
    )
    assert wrong_destination.status_code == 422
    accepted = await client.put(
        endpoint,
        headers=headers,
        json={**proof, **change, "timezone": "Asia/Bangkok", "about_me": "  I enjoy hiking.  "},
    )
    assert accepted.status_code == 200
    assert accepted.json()["email"] == new_email
    assert accepted.json()["id"] == account["profile"]["id"]
    assert accepted.json()["timezone"] == "Asia/Bangkok"
    assert accepted.json()["about_me"] == "I enjoy hiking."
    assert (
        await client.put(endpoint, headers=headers, json={**proof, **change})
    ).status_code == 409
    assert (await client.get(endpoint, headers=headers)).json() == accepted.json()
    for address, expected in ((old_email, 401), (new_email, 200)):
        login = await client.post("/auth/login", json={"email": address, "password": PASSWORD})
        assert login.status_code == expected


@pytest.mark.asyncio
async def test_email_change_keeps_existing_google_subject(client, monkeypatch):
    """Only the account's bound Google identity can authorize mailbox verification."""
    from app.main import settings

    old_email = f"google-{uuid4()}@example.com"
    new_email = f"alternate-{uuid4()}@example.com"
    subject = str(uuid4())
    sent = []

    async def google_identity(token, _settings):
        return (subject if token == "owner" else str(uuid4())), old_email

    monkeypatch.setattr(auth, "verified_google_identity", google_identity)
    monkeypatch.setattr(settings, "profile_smtp_host", "smtp.example.com")
    monkeypatch.setattr(settings, "profile_smtp_sender", "butler@example.com")
    monkeypatch.setattr(auth, "send_email_challenge", lambda _, old, new, code: sent.append(code))

    signed_in = await client.post("/auth/google", json={"id_token": "owner"})
    assert signed_in.status_code == 200
    account = signed_in.json()
    assert account["profile"]["requires_google_reauthentication"] is True
    headers = bearer(account)
    change = {"email": new_email, "profile_version": 1}

    for token, expected in (("different-subject", 403), ("owner", 204)):
        challenge = await client.post(
            "/account/profile/email-change",
            headers=headers,
            json={**change, "google_id_token": token},
        )
        assert challenge.status_code == expected
    saved = await client.put(
        "/account/profile", headers=headers, json={**change, "email_change_code": sent[0]}
    )
    assert saved.status_code == 200
    assert saved.json()["email"] == new_email

    signed_in_again = await client.post("/auth/google", json={"id_token": "owner"})
    assert signed_in_again.status_code == 200
    assert signed_in_again.json()["profile"] == saved.json()
