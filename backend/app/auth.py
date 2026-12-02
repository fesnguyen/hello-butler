"""Authentication, refresh-session and account profile API."""

import hashlib
import logging
import secrets
import smtplib
import ssl
from collections.abc import AsyncIterator
from datetime import UTC, datetime, timedelta
from email.message import EmailMessage
from typing import Annotated, Any, cast
from uuid import UUID, uuid4
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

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
    """Accept submitted profile fields against a known version."""

    display_name: str | None = Field(default=None, max_length=120)
    timezone: str | None = Field(default=None, max_length=80)
    about_me: str | None = Field(default=None, max_length=10000)
    email: EmailStr | None = None
    email_change_code: str | None = Field(default=None, max_length=64)
    profile_version: int = Field(gt=0)

    @field_validator("display_name", "about_me")
    @classmethod
    def normalize_profile_text(cls, value: str | None) -> str | None:
        """Store blank optional profile text as absent."""
        return (value.strip() or None) if value is not None else None

    @field_validator("timezone")
    @classmethod
    def validate_timezone(cls, value: str | None) -> str | None:
        """Accept only zones the backend can use for local reasoning."""
        if value is not None:
            try:
                ZoneInfo(value)
            except (ValueError, ZoneInfoNotFoundError):
                raise ValueError("Choose a valid timezone") from None
        return value

    model_config = {"extra": "forbid"}


class EmailChangeRequest(BaseModel):
    """Request a mailbox challenge after proving the existing sign-in credential."""

    email: EmailStr
    profile_version: int = Field(gt=0)
    password: str | None = Field(default=None, max_length=1024)
    google_id_token: str | None = Field(default=None, max_length=8192)


class ProfileResponse(BaseModel):
    """Expose only the accepted account fields used by Settings."""

    id: str
    email: str
    display_name: str | None
    profile_version: int
    timezone: str | None = None
    about_me: str | None = None
    requires_google_reauthentication: bool = False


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
        timezone=account.timezone,
        about_me=account.about_me,
        requires_google_reauthentication=account.password_hash is None,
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


async def verified_google_identity(id_token: str, settings: Settings) -> tuple[str, str]:
    """Validate a Google proof before using its stable subject or claimed address."""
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
                id_token,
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
    return subject, email.strip().lower()


@router.post("/auth/google", response_model=SessionResponse)
async def google_login(
    request: GoogleRequest,
    session: AuthSession,
    settings: AuthSettings,
) -> SessionResponse:
    """Resolve a verified Google identity without merging accounts by email."""
    # 1. Verify the provider proof off the event loop.
    subject, email = await verified_google_identity(request.id_token, settings)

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


def email_change_digest(account_id: UUID, version: int, address: str, code: str) -> str:
    """Bind an opaque mailbox code to its account, profile revision and destination."""
    return hashlib.sha256(f"{account_id}\0{version}\0{address}\0{code}".encode()).hexdigest()


def send_email_challenge(settings: Settings, old: str, new: str, code: str) -> None:
    """Notify the accepted address and deliver the challenge over authenticated TLS."""
    with smtplib.SMTP_SSL(
        settings.profile_smtp_host,
        settings.profile_smtp_port,
        timeout=8,
        context=ssl.create_default_context(),
    ) as mailer:
        if settings.profile_smtp_username and settings.profile_smtp_password:
            mailer.login(
                settings.profile_smtp_username, settings.profile_smtp_password.get_secret_value()
            )
        for recipient, body in (
            (new, f"Enter this code in Hello Butler within 15 minutes:\n\n{code}"),
            (old, "A change to your Hello Butler account email was requested."),
        ):
            message = EmailMessage()
            message["From"] = settings.profile_smtp_sender
            message["To"] = recipient
            message["Subject"] = "Hello Butler email change"
            message.set_content(body)
            try:
                mailer.send_message(message)
            except smtplib.SMTPRecipientsRefused:
                if recipient == new:
                    raise
                logger.warning(
                    "%s",
                    diagnostic_fields(
                        component="auth",
                        phase="email_change",
                        outcome="failed",
                        reason="old_address_notice_refused",
                    ),
                )


@router.post("/account/profile/email-change", status_code=status.HTTP_204_NO_CONTENT)
async def request_email_change(
    request: EmailChangeRequest,
    session: AuthSession,
    settings: AuthSettings,
    account: Account = Depends(resolve_bearer_account),
) -> None:
    """Reauthenticate the owner and send a new-address verification challenge."""
    # 1. Verify the sign-in credential already associated with this account.
    if not settings.profile_smtp_host or not settings.profile_smtp_sender:
        raise HTTPException(503, "Email verification is unavailable")
    verified = False
    if account.password_hash and request.password:
        try:
            verified = await run_in_threadpool(
                passwords.verify, account.password_hash, request.password
            )
        except VerifyMismatchError:
            pass
    elif account.password_hash is None and request.google_id_token:
        try:
            subject, _ = await verified_google_identity(request.google_id_token, settings)
        except HTTPException as error:
            if error.status_code == 401:
                raise HTTPException(403, "Could not verify the sign-in credential") from None
            raise
        verified = (
            await session.scalar(
                select(ProviderIdentity.id).where(
                    ProviderIdentity.account_id == account.id,
                    ProviderIdentity.provider == "google",
                    ProviderIdentity.subject == subject,
                )
            )
            is not None
        )
    if not verified:
        _log_auth("email_change", "rejected", reason="reauthentication", account_id=account.id)
        raise HTTPException(403, "Could not verify the sign-in credential")

    # 2. Serialize issues and enforce a resend delay and the current profile version.
    locked = await session.scalar(
        select(Account)
        .where(Account.id == account.id)
        .with_for_update()
        .execution_options(populate_existing=True)
    )
    if locked is None or locked.profile_version != request.profile_version:
        raise HTTPException(409, "Profile changed elsewhere")
    address = str(request.email).lower()
    if address == locked.email:
        raise HTTPException(422, "Enter a different email address")
    if await session.scalar(select(Account.id).where(Account.email == address)) is not None:
        raise HTTPException(409, "Email is unavailable")
    instant = now()
    if locked.email_change_expires_at and locked.email_change_expires_at > (
        instant + timedelta(minutes=14)
    ):
        raise HTTPException(429, "Wait before requesting another code")
    code = secrets.token_urlsafe(24)

    # 3. Activate the challenge only after the mail service accepts delivery.
    try:
        await run_in_threadpool(send_email_challenge, settings, locked.email, address, code)
    except (OSError, ValueError):
        _log_auth("email_change", "failed", reason="delivery", account_id=locked.id)
        raise HTTPException(503, "Email verification is unavailable") from None
    locked.email_change_digest = email_change_digest(
        locked.id, locked.profile_version, address, code
    )
    locked.email_change_expires_at = instant + timedelta(minutes=15)
    await session.commit()
    _log_auth("email_change", "challenge_sent", account_id=account.id)


@router.put("/account/profile", response_model=ProfileResponse)
async def update_profile(
    request: ProfileUpdate,
    session: AuthSession,
    account: Account = Depends(resolve_bearer_account),
) -> ProfileResponse:
    """Accept the submitted fields and consume any verified email code atomically."""
    if account.profile_version != request.profile_version:
        raise HTTPException(409, "Profile changed elsewhere")
    fields = request.model_dump(
        include={"display_name", "timezone", "about_me"}, exclude_unset=True
    )
    query = update(Account).where(
        Account.id == account.id, Account.profile_version == request.profile_version
    )
    address = str(request.email).lower() if request.email is not None else account.email
    if address != account.email:
        digest = email_change_digest(
            account.id, request.profile_version, address, request.email_change_code or ""
        )
        if (
            not account.email_change_digest
            or not secrets.compare_digest(account.email_change_digest, digest)
            or not account.email_change_expires_at
            or account.email_change_expires_at <= now()
        ):
            raise HTTPException(422, "Email verification code is invalid or expired")
        query = query.where(
            Account.email_change_digest == digest, Account.email_change_expires_at > now()
        )
        fields["email"] = address
    try:
        accepted = await session.scalar(
            query.values(
                **fields,
                profile_version=Account.profile_version + 1,
                email_change_digest=None,
            )
            .returning(Account)
            .execution_options(populate_existing=True)
        )
    except IntegrityError:
        await session.rollback()
        raise HTTPException(409, "Email is unavailable") from None
    if accepted is None:
        raise HTTPException(409, "Profile changed elsewhere")
    await session.commit()
    return profile_response(accepted)
