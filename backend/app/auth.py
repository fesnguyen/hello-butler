"""Authentication, refresh-session and account profile API."""

import hashlib
import secrets
from collections.abc import AsyncIterator
from datetime import UTC, datetime, timedelta
from typing import Any, cast
from uuid import UUID, uuid4

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import VerifyMismatchError
from fastapi import APIRouter, Depends, Header, HTTPException, status
from google.auth.transport import requests
from google.oauth2.id_token import (  # pyright: ignore[reportUnknownVariableType]
    verify_oauth2_token,
)
from pydantic import BaseModel, EmailStr, Field, field_validator
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.main import database, settings
from app.models import Account, ProviderIdentity, RefreshSession

router = APIRouter(tags=["authentication"])
passwords = PasswordHasher()


class EmailRequest(BaseModel):
    email: EmailStr
    password: str = Field(min_length=8)

    @field_validator("email")
    @classmethod
    def normalize_email(cls, value: EmailStr) -> str:
        return str(value).strip().lower()


class LoginRequest(BaseModel):
    email: EmailStr
    password: str = Field(min_length=1)

    @field_validator("email")
    @classmethod
    def normalize_email(cls, value: EmailStr) -> str:
        return str(value).strip().lower()


class GoogleRequest(BaseModel):
    id_token: str = Field(min_length=1)


class RefreshRequest(BaseModel):
    refresh_token: str = Field(min_length=1)


class ProfileUpdate(BaseModel):
    display_name: str | None = Field(default=None, max_length=120)
    profile_version: int = Field(gt=0)

    @field_validator("display_name")
    @classmethod
    def normalize_display_name(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip()
        return value or None

    model_config = {"extra": "forbid"}


class ProfileResponse(BaseModel):
    id: str
    email: str
    display_name: str | None
    profile_version: int


class SessionResponse(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    profile: ProfileResponse


def now() -> datetime:
    return datetime.now(UTC)


def digest_refresh_token(token: str) -> str:
    return hashlib.sha256(token.encode("ascii")).hexdigest()


def create_access_token(account: Account, current_settings: Settings) -> str:
    issued = now()
    payload = {
        "sub": str(account.id),
        "iss": current_settings.jwt_issuer,
        "aud": current_settings.jwt_audience,
        "iat": issued,
        "exp": issued + timedelta(minutes=current_settings.access_token_minutes),
    }
    return jwt.encode(  # pyright: ignore[reportUnknownMemberType]
        payload,
        current_settings.jwt_secret,
        algorithm=current_settings.jwt_algorithm,
    )


async def create_session(session: AsyncSession, account: Account) -> SessionResponse:
    refresh_token = secrets.token_urlsafe(48)
    refresh_id = uuid4()
    refresh = RefreshSession(
        id=refresh_id,
        account_id=account.id,
        token_digest=digest_refresh_token(refresh_token),
        expires_at=now() + timedelta(days=settings.refresh_session_days),
        revoked_at=None,
        created_at=now(),
    )
    session.add(refresh)
    await session.commit()
    return SessionResponse(
        access_token=create_access_token(account, settings),
        refresh_token=refresh_token,
        profile=profile_response(account),
    )


def profile_response(account: Account) -> ProfileResponse:
    return ProfileResponse(
        id=str(account.id),
        email=account.email,
        display_name=account.display_name,
        profile_version=account.profile_version,
    )


async def get_session() -> AsyncIterator[AsyncSession]:
    async for session in database.session():
        yield session


async def resolve_bearer_account(
    authorization: str | None = Header(default=None),
    session: AsyncSession = Depends(get_session),
) -> Account:
    if not authorization or not authorization.startswith("Bearer "):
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
                settings.jwt_secret,
                algorithms=[settings.jwt_algorithm],
                issuer=settings.jwt_issuer,
                audience=settings.jwt_audience,
            ),
        )
        account_id = UUID(payload["sub"])
    except (jwt.PyJWTError, KeyError, ValueError, TypeError):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid session",
        ) from None

    account = await session.get(Account, account_id)
    if account is None:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid session")
    return account


@router.post("/auth/register", response_model=SessionResponse, status_code=status.HTTP_201_CREATED)
async def register(
    request: EmailRequest,
    session: AsyncSession = Depends(get_session),
) -> SessionResponse:
    existing = await session.scalar(select(Account).where(Account.email == request.email))
    if existing is not None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Email is already registered",
        )

    account = Account(
        id=uuid4(),
        email=request.email,
        password_hash=passwords.hash(request.password),
        display_name=None,
        profile_version=1,
        created_at=now(),
    )
    session.add(account)
    try:
        await session.flush()
    except IntegrityError:
        await session.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Email is already registered",
        ) from None
    return await create_session(session, account)


@router.post("/auth/login", response_model=SessionResponse)
async def login(
    request: LoginRequest,
    session: AsyncSession = Depends(get_session),
) -> SessionResponse:
    account = await session.scalar(select(Account).where(Account.email == request.email))
    if account is None or account.password_hash is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Email or password is incorrect",
        )
    try:
        passwords.verify(account.password_hash, request.password)
    except VerifyMismatchError:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Email or password is incorrect",
        ) from None
    return await create_session(session, account)


@router.post("/auth/google", response_model=SessionResponse)
async def google_login(
    request: GoogleRequest,
    session: AsyncSession = Depends(get_session),
) -> SessionResponse:
    if not settings.google_oauth_client_id:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Google sign-in is not configured",
        )
    try:
        claims = cast(
            dict[str, object],
            verify_oauth2_token(  # pyright: ignore[reportUnknownVariableType]
                request.id_token,
                requests.Request(),
                settings.google_oauth_client_id,
            ),
        )
    except Exception:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Google sign-in could not be verified",
        ) from None

    issuer = claims.get("iss")
    subject = claims.get("sub")
    email = claims.get("email")
    email_verified = claims.get("email_verified") is True
    if issuer not in {"accounts.google.com", "https://accounts.google.com"}:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Google identity rejected",
        )
    if not isinstance(subject, str) or not subject.strip():
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Google identity rejected",
        )
    if not isinstance(email, str) or not email.strip() or not email_verified:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Google identity rejected",
        )
    email = email.strip().lower()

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
        return await create_session(session, account)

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
    return await create_session(session, account)


@router.post("/auth/refresh", response_model=SessionResponse)
async def refresh(
    request: RefreshRequest,
    session: AsyncSession = Depends(get_session),
) -> SessionResponse:
    digest = digest_refresh_token(request.refresh_token)
    refresh_session = await session.scalar(
        select(RefreshSession).where(RefreshSession.token_digest == digest).with_for_update()
    )
    if (
        refresh_session is None
        or refresh_session.revoked_at is not None
        or refresh_session.expires_at <= now()
    ):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session is invalid")

    account = await session.get(Account, refresh_session.account_id)
    if account is None:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session is invalid")

    refresh_session.revoked_at = now()
    await session.flush()
    return await create_session(session, account)


@router.post("/auth/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(request: RefreshRequest, session: AsyncSession = Depends(get_session)) -> None:
    digest = digest_refresh_token(request.refresh_token)
    refresh_session = await session.scalar(
        select(RefreshSession).where(RefreshSession.token_digest == digest)
    )
    if refresh_session is not None and refresh_session.revoked_at is None:
        refresh_session.revoked_at = now()
        await session.commit()


@router.get("/account/profile", response_model=ProfileResponse)
async def get_profile(account: Account = Depends(resolve_bearer_account)) -> ProfileResponse:
    return profile_response(account)


@router.put("/account/profile", response_model=ProfileResponse)
async def update_profile(
    request: ProfileUpdate,
    account: Account = Depends(resolve_bearer_account),
    session: AsyncSession = Depends(get_session),
) -> ProfileResponse:
    if account.profile_version != request.profile_version:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Profile changed elsewhere",
        )
    account.display_name = request.display_name
    account.profile_version += 1
    await session.commit()
    await session.refresh(account)
    return profile_response(account)
