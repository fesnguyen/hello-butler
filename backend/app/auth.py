"""Authentication, refresh-session and account profile API."""

import hashlib
import logging
import secrets
from collections.abc import AsyncIterator
from datetime import UTC, datetime, timedelta
from typing import Annotated, Any, cast
from uuid import UUID, uuid4

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import VerifyMismatchError
from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from google.auth.exceptions import GoogleAuthError, TransportError
from google.auth.transport import requests
from google.oauth2.id_token import (  # pyright: ignore[reportUnknownVariableType]
    verify_oauth2_token,
)
from pydantic import BaseModel, EmailStr, Field, field_validator
from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.concurrency import run_in_threadpool

from app.config import Settings
from app.database import Database
from app.logging_config import diagnostic_fields
from app.models import Account, ProviderIdentity, RefreshSession

router = APIRouter(tags=["authentication"])
passwords = PasswordHasher()
logger = logging.getLogger(__name__)


def _log_auth(
    operation: str,
    outcome: str,
    *,
    reason: str | None = None,
    account_id: UUID | None = None,
    **counts: int | None,
) -> None:
    """Record an authentication or session outcome by stable operation, outcome and reason."""
    logger.info(
        "%s",
        diagnostic_fields(
            component="auth",
            phase=operation,
            outcome=outcome,
            reason=reason,
            account_id=account_id,
            **counts,
        ),
    )


class LoginRequest(BaseModel):
    """Accept existing credentials without applying new registration password rules."""

    email: EmailStr
    password: str = Field(min_length=1)

    @field_validator("email")
    @classmethod
    def normalize_email(cls, value: EmailStr) -> str:
        """Match email identities independently of letter case."""
        return str(value).lower()


class EmailRequest(LoginRequest):
    """Require the minimum password length when creating an email account."""

    password: str = Field(min_length=8)


class GoogleRequest(BaseModel):
    """Carry the ID proof obtained from Credential Manager."""

    id_token: str = Field(min_length=1)


class RefreshRequest(BaseModel):
    """Carry the opaque credential used for rotation or revocation."""

    refresh_token: str = Field(min_length=1)


class ProfileUpdate(BaseModel):
    """Accept only display-name changes against a known profile version."""

    display_name: str | None = Field(default=None, max_length=120)
    profile_version: int = Field(gt=0)

    @field_validator("display_name")
    @classmethod
    def normalize_display_name(cls, value: str | None) -> str | None:
        """Store blank display names as absent."""
        return (value.strip() or None) if value is not None else None

    model_config = {"extra": "forbid"}


class ProfileResponse(BaseModel):
    """Expose only the accepted account fields used by Settings."""

    id: str
    email: str
    display_name: str | None
    profile_version: int


class SessionResponse(BaseModel):
    """Return installed credentials, their offline expiry and their bound profile."""

    access_token: str
    refresh_token: str
    refresh_expires_at: int
    token_type: str = "bearer"
    profile: ProfileResponse


def now() -> datetime:
    """Read UTC time for credentials and account records."""
    return datetime.now(UTC)


def digest_refresh_token(token: str) -> str:
    """Look up opaque credentials by digest, including safely rejecting Unicode input."""
    return hashlib.sha256(token.encode("utf-8", errors="surrogatepass")).hexdigest()


def create_access_token(account: Account, family_id: UUID, settings: Settings) -> str:
    """Mint an API token bound to a revocable sign-in session."""
    issued = now()
    payload = {
        "sub": str(account.id),
        "sid": str(family_id),
        "jti": str(uuid4()),
        "iss": settings.jwt_issuer,
        "aud": settings.jwt_audience,
        "iat": issued,
        "exp": issued + timedelta(minutes=settings.access_token_minutes),
    }
    return jwt.encode(  # pyright: ignore[reportUnknownMemberType]
        payload,
        settings.jwt_secret.get_secret_value(),
        algorithm=settings.jwt_algorithm,
    )


async def create_session(
    session: AsyncSession, account: Account, settings: Settings, family_id: UUID | None = None
) -> SessionResponse:
    """Commit a new sign-in or a replacement token within the locked session family."""
    refresh_token = secrets.token_urlsafe(48)
    refresh_id = uuid4()
    family_id = family_id or refresh_id
    created_at = now()
    expires_at = created_at + timedelta(days=settings.refresh_session_days)
    session.add(
        RefreshSession(
            id=refresh_id,
            family_id=family_id,
            account_id=account.id,
            token_digest=digest_refresh_token(refresh_token),
            expires_at=expires_at,
            created_at=created_at,
        )
    )
    await session.commit()
    return SessionResponse(
        access_token=create_access_token(account, family_id, settings),
        refresh_token=refresh_token,
        refresh_expires_at=int(expires_at.timestamp()),
        profile=profile_response(account),
    )


def profile_response(account: Account) -> ProfileResponse:
    """Map a stored account to the shared profile payload."""
    return ProfileResponse(
        id=str(account.id),
        email=account.email,
        display_name=account.display_name,
        profile_version=account.profile_version,
    )


def get_settings(request: Request) -> Settings:
    """Use the validated configuration attached to this FastAPI application."""
    return cast(Settings, request.app.state.settings)


async def get_session(request: Request) -> AsyncIterator[AsyncSession]:
    """Share one database transaction between each handler and its auth dependency."""
    database = cast(Database, request.app.state.database)
    async with database.sessions() as session:
        yield session


AuthSettings = Annotated[Settings, Depends(get_settings)]
AuthSession = Annotated[AsyncSession, Depends(get_session)]


async def resolve_bearer_account(
    request: Request,
    session: AuthSession,
    settings: AuthSettings,
    authorization: Annotated[str | None, Header()] = None,
) -> Account:
    """Gate profile operations by both the signed account and its active session."""
    # 1. Verify the signed claims before using either identifier.
    if not authorization or not authorization.startswith("Bearer "):
        _log_auth("session", "rejected", reason="missing_bearer")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Authentication required",
        )
    token = authorization.removeprefix("Bearer ").strip()
    try:
        payload = cast(
            dict[str, Any],
            jwt.decode(  # pyright: ignore[reportUnknownMemberType]
                token,
                settings.jwt_secret.get_secret_value(),
                algorithms=[settings.jwt_algorithm],
                issuer=settings.jwt_issuer,
                audience=settings.jwt_audience,
                options={"require": ["sub", "sid", "exp", "iat", "iss", "aud"]},
            ),
        )
        account_id = UUID(payload["sub"])
        family_id = UUID(payload["sid"])
    except (jwt.PyJWTError, KeyError, ValueError, TypeError):
        _log_auth("session", "rejected", reason="invalid_token")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid session",
        ) from None

    # 2. A logout revokes this family while leaving other sign-ins intact.
    active_session = select(RefreshSession.id).where(
        RefreshSession.account_id == Account.id,
        RefreshSession.family_id == family_id,
        RefreshSession.revoked_at.is_(None),
        RefreshSession.expires_at > now(),
    )
    account = await session.scalar(
        select(Account).where(Account.id == account_id, active_session.exists())
    )
    if account is None:
        _log_auth("session", "rejected", reason="revoked_or_expired")
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid session")
    request.state.session_family_id = family_id
    return account


@router.post("/auth/register", response_model=SessionResponse, status_code=status.HTTP_201_CREATED)
async def register(
    request: EmailRequest,
    session: AuthSession,
    settings: AuthSettings,
) -> SessionResponse:
    """Register a unique normalized email and start its first session."""
    # 1. Reject an existing account before doing password work.
    existing = await session.scalar(select(Account).where(Account.email == request.email))
    if existing is not None:
        _log_auth("register", "rejected", reason="email_registered")
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Email is already registered",
        )

    # 2. Let the database enforce uniqueness even if another registration raced.
    account = Account(
        id=uuid4(),
        email=request.email,
        password_hash=await run_in_threadpool(passwords.hash, request.password),
        display_name=None,
        profile_version=1,
        created_at=now(),
    )
    session.add(account)
    try:
        await session.flush()
    except IntegrityError:
        await session.rollback()
        _log_auth("register", "rejected", reason="email_conflict")
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Email is already registered",
        ) from None
    result = await create_session(session, account, settings)
    _log_auth("register", "succeeded", account_id=account.id)
    return result


@router.post("/auth/login", response_model=SessionResponse)
async def login(
    request: LoginRequest,
    session: AuthSession,
    settings: AuthSettings,
) -> SessionResponse:
    """Verify an email account password and issue a separate sign-in session."""
    account = await session.scalar(select(Account).where(Account.email == request.email))
    if account is None or account.password_hash is None:
        _log_auth("login", "rejected", reason="invalid_credentials")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Email or password is incorrect",
        )
    try:
        await run_in_threadpool(passwords.verify, account.password_hash, request.password)
    except VerifyMismatchError:
        _log_auth("login", "rejected", reason="invalid_credentials")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Email or password is incorrect",
        ) from None
    result = await create_session(session, account, settings)
    _log_auth("login", "succeeded", account_id=account.id)
    return result


@router.post("/auth/google", response_model=SessionResponse)
async def google_login(
    request: GoogleRequest,
    session: AuthSession,
    settings: AuthSettings,
) -> SessionResponse:
    """Resolve a verified Google identity without merging accounts by email."""
    # 1. Verify the provider proof off the event loop.
    if not settings.google_oauth_client_id:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Google sign-in is not configured",
        )
    try:
        claims = cast(
            dict[str, object],
            await run_in_threadpool(
                verify_oauth2_token,  # pyright: ignore[reportUnknownArgumentType]
                request.id_token,
                requests.Request(),
                settings.google_oauth_client_id,
            ),
        )
    except TransportError:
        _log_auth("google", "failed", reason="provider_unavailable")
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Google verification is temporarily unavailable",
        ) from None
    except (ValueError, GoogleAuthError):
        _log_auth("google", "rejected", reason="verification_failed")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Google sign-in could not be verified",
        ) from None

    issuer = claims.get("iss")
    subject = claims.get("sub")
    email = claims.get("email")
    if (
        issuer not in ("accounts.google.com", "https://accounts.google.com")
        or not isinstance(subject, str)
        or not subject.strip()
        or len(subject) > 255
        or not isinstance(email, str)
        or not email.strip()
        or len(email.strip()) > 320
        or claims.get("email_verified") is not True
    ):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Google identity rejected",
        )
    email = email.strip().lower()

    # 2. Reuse the provider identity or create an account only for an unused email.
    identity = await session.scalar(
        select(ProviderIdentity).where(
            ProviderIdentity.provider == "google",
            ProviderIdentity.subject == subject,
        )
    )
    if identity is not None:
        account = await session.get(Account, identity.account_id)
        if account is None:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Google identity rejected",
            )
        result = await create_session(session, account, settings)
        _log_auth("google", "succeeded", account_id=account.id)
        return result

    existing = await session.scalar(select(Account).where(Account.email == email))
    if existing is not None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="This email uses another sign-in method",
        )

    account = Account(
        id=uuid4(),
        email=email,
        password_hash=None,
        display_name=None,
        profile_version=1,
        created_at=now(),
    )
    identity = ProviderIdentity(
        account=account,
        provider="google",
        subject=subject,
        email=email,
    )
    session.add_all([account, identity])
    try:
        await session.flush()
    except IntegrityError:
        await session.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Google identity conflict",
        ) from None
    return await create_session(session, account, settings)


async def lock_refresh_family(session: AsyncSession, digest: str) -> UUID | None:
    """Serialize rotation and logout on the original row, even for retired tokens."""
    family_id = await session.scalar(
        select(RefreshSession.family_id).where(RefreshSession.token_digest == digest)
    )
    if family_id is None:
        return None
    return await session.scalar(
        select(RefreshSession.id).where(RefreshSession.id == family_id).with_for_update()
    )


@router.post("/auth/refresh", response_model=SessionResponse)
async def refresh(
    request: RefreshRequest,
    session: AuthSession,
    settings: AuthSettings,
) -> SessionResponse:
    """Consume a live refresh credential and atomically rotate it within its family."""
    # 1. Read token state only after acquiring the same lock used by logout.
    digest = digest_refresh_token(request.refresh_token)
    family_id = await lock_refresh_family(session, digest)
    refresh_session = (
        await session.scalar(select(RefreshSession).where(RefreshSession.token_digest == digest))
        if family_id is not None
        else None
    )
    if (
        refresh_session is None
        or refresh_session.revoked_at is not None
        or refresh_session.expires_at <= now()
    ):
        logger.info("authentication phase=refresh outcome=rejected reason=session_invalid")
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session is invalid")

    # 2. Commit retirement and replacement in the same transaction.
    account = await session.get(Account, refresh_session.account_id)
    if account is None:
        _log_auth("refresh", "rejected", reason="session_invalid")
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session is invalid")
    refresh_session.revoked_at = now()
    result = await create_session(session, account, settings, family_id)
    _log_auth("refresh", "succeeded", account_id=account.id)
    return result


@router.post("/auth/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(request: RefreshRequest, session: AuthSession) -> None:
    """Revoke this sign-in family even if the supplied credential just rotated."""
    family_id = await lock_refresh_family(session, digest_refresh_token(request.refresh_token))
    if family_id is None:
        _log_auth("logout", "ignored", reason="unknown_credential")
        return
    revoked = await session.execute(
        update(RefreshSession)
        .where(RefreshSession.family_id == family_id, RefreshSession.revoked_at.is_(None))
        .values(revoked_at=now())
    )
    await session.commit()
    _log_auth("logout", "succeeded", revoked_sessions=revoked.rowcount)


@router.get("/account/profile", response_model=ProfileResponse)
async def get_profile(account: Account = Depends(resolve_bearer_account)) -> ProfileResponse:
    """Return the accepted profile for the caller's account."""
    return profile_response(account)


@router.put("/account/profile", response_model=ProfileResponse)
async def update_profile(
    request: ProfileUpdate,
    session: AuthSession,
    account: Account = Depends(resolve_bearer_account),
) -> ProfileResponse:
    """Accept one edit per expected version and return the row from that exact write."""
    accepted = await session.scalar(
        update(Account)
        .where(Account.id == account.id, Account.profile_version == request.profile_version)
        .values(display_name=request.display_name, profile_version=Account.profile_version + 1)
        .returning(Account)
        .execution_options(populate_existing=True)
    )
    if accepted is None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Profile changed elsewhere",
        )
    await session.commit()
    return profile_response(accepted)
