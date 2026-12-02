"""FastAPI application entry point: startup report, HTTP correlation, outcomes and readiness."""

import asyncio
import logging
import time
import uuid
from collections.abc import Awaitable, Callable
from contextlib import asynccontextmanager, suppress
from pathlib import Path
from typing import Any

from fastapi import FastAPI, Request, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, Response
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError
from starlette.routing import Match

from alembic.config import Config
from alembic.script import ScriptDirectory
from app.auth import router
from app.butler_processing import process_interactions
from app.config import load_settings
from app.daily_events import router as event_router
from app.database import Database
from app.interactions import router as interaction_router
from app.logging_config import (
    bind_correlation,
    configure_logging,
    diagnostic_fields,
    exception_location,
    reset_correlation,
)
from app.openai_provider import openai_decider
from app.personal_context import router as context_router

settings = load_settings()
logger = configure_logging(settings.effective_log_level)
database = Database(settings.database_url)
logger_http = logging.getLogger("app.http")
# Polling and probe routes succeed constantly; their successes stay at DEBUG to avoid noise.
ROUTINE_ROUTES = frozenset({"/health", "/ready", "/account/interactions/{request_id}"})
UNMATCHED_ROUTE = "unmatched"


def expected_schema_head() -> str | None:
    """Read the Alembic head this code expects from the bundled migration scripts."""
    alembic_config = Config(str(Path(__file__).resolve().parents[1] / "alembic.ini"))
    return ScriptDirectory.from_config(alembic_config).get_current_head()


async def database_state() -> str:
    """Verify connectivity and schema head; return ready, unavailable or schema_mismatch."""
    try:
        async with database.engine.connect() as connection:
            await connection.execute(text("SELECT 1"))
            result = await connection.execute(text("SELECT version_num FROM alembic_version"))
            current = result.scalar_one_or_none()
        expected = expected_schema_head()
    except (SQLAlchemyError, OSError, TimeoutError) as exc:
        logger.error(
            "%s",
            diagnostic_fields(
                component="database",
                phase="connectivity",
                outcome="failed",
                reason="unavailable",
                exception_type=type(exc).__name__,
                location=exception_location(exc),
            ),
        )
        return "unavailable"
    if current != expected:
        logger.warning(
            "%s",
            diagnostic_fields(
                component="database",
                phase="schema",
                outcome="failed",
                reason="schema_mismatch",
                expected_revision=expected,
                current_revision=current,
            ),
        )
        return "schema_mismatch"
    return "ready"


async def report_startup() -> None:
    """Log configuration presence and verified database state without calling AI providers."""
    database_status = await database_state()
    openai_key = settings.openai_api_key is not None
    capabilities = {
        "google_signin": bool(settings.google_oauth_client_id),
        "text_input": openai_key and bool(settings.openai_model),
        "voice_input": openai_key and bool(settings.butler_audio_model),
    }
    unavailable = sorted(name for name, enabled in capabilities.items() if not enabled)
    logger.info(
        "%s",
        diagnostic_fields(
            component="startup",
            phase="report",
            environment=settings.app_env,
            log_level=settings.effective_log_level,
            database=database_status,
            schema="ready" if database_status == "ready" else "unverified",
            jwt_configuration="configured",
            google_signin="configured" if capabilities["google_signin"] else "unavailable",
            openai_credential="configured" if openai_key else "missing",
            text_model=settings.openai_model or "unconfigured",
            text_capability="configured" if capabilities["text_input"] else "unavailable",
            audio_model=settings.butler_audio_model or "unconfigured",
            audio_capability="configured" if capabilities["voice_input"] else "unavailable",
            provider_connectivity="unverified",
            unavailable_capabilities=",".join(unavailable) or None,
            history_window_minutes=settings.butler_history_window_minutes,
            history_limit=settings.butler_history_limit,
        ),
    )


@asynccontextmanager
async def lifespan(_app: FastAPI):
    """Start the interaction worker after reporting configuration and database readiness."""
    await report_startup()
    worker = asyncio.create_task(process_interactions(database, settings, openai_decider(settings)))
    logger.info(
        "%s",
        diagnostic_fields(component="worker", phase="start", outcome="started"),
    )
    try:
        yield
    finally:
        logger.info("%s", diagnostic_fields(component="startup", phase="shutdown", outcome="begin"))
        worker.cancel()
        with suppress(asyncio.CancelledError):
            await worker
        await database.close()
        logger.info("%s", diagnostic_fields(component="startup", phase="shutdown", outcome="end"))


app = FastAPI(title="Hello Butler", lifespan=lifespan)
app.state.settings = settings
app.state.database = database
app.include_router(router)
app.include_router(context_router)
app.include_router(interaction_router)
app.include_router(event_router)


def route_template(request: Request) -> tuple[str, dict[str, Any]]:
    """Resolve the matched route template and its path parameters without using the raw URL."""
    for route in app.routes:
        match, child_scope = route.matches(request.scope)
        if match == Match.FULL:
            return getattr(route, "path", UNMATCHED_ROUTE), child_scope.get("path_params", {})
    return UNMATCHED_ROUTE, {}


def valid_request_id(supplied: str | None) -> str:
    """Accept only a UUID supplied by a client; otherwise generate a fresh correlation ID."""
    if supplied:
        try:
            return str(uuid.UUID(supplied))
        except ValueError:
            pass
    return str(uuid.uuid4())


def log_http_outcome(request: Request, request_id: str, status_code: int, started: float) -> None:
    """Record one HTTP outcome by route template, status class and monotonic duration."""
    route, params = route_template(request)
    fields: dict[str, object] = {
        "component": "http",
        "phase": "request",
        "http_request_id": request_id,
        "method": request.method,
        "route": route,
        "status": status_code,
        "duration_ms": round((time.perf_counter() - started) * 1000, 1),
        "interaction_id": params.get("request_id") if "interactions" in route else None,
        "operation_id": params.get("operation_id"),
    }
    if status_code >= 500:
        fields.update(
            outcome="failed",
            reason="unavailable" if status_code == 503 else "server_failure",
        )
        level = logging.WARNING if status_code == 503 else logging.ERROR
    elif status_code >= 400:
        fields.update(outcome="rejected", reason=f"client_{status_code}")
        level = logging.INFO
    else:
        fields["outcome"] = "succeeded"
        level = logging.DEBUG if route in ROUTINE_ROUTES else logging.INFO
    logger_http.log(level, "%s", diagnostic_fields(**fields))


@app.middleware("http")
async def correlate_and_measure(
    request: Request,
    call_next: Callable[[Request], Awaitable[Response]],
) -> Response:
    """Correlate, time and classify each HTTP request without recording its body or raw URL."""
    request_id = valid_request_id(request.headers.get("x-request-id"))
    request.state.request_id = request_id
    token = bind_correlation(http_request_id=request_id)
    started = time.perf_counter()
    try:
        response = await call_next(request)
    except Exception as exc:
        logger_http.error(
            "%s",
            diagnostic_fields(
                component="http",
                phase="dispatch",
                http_request_id=request_id,
                method=request.method,
                route=route_template(request)[0],
                status=500,
                duration_ms=round((time.perf_counter() - started) * 1000, 1),
                outcome="failed",
                reason="unhandled_exception",
                exception_type=type(exc).__name__,
                location=exception_location(exc),
            ),
        )
        response = JSONResponse(status_code=500, content={"detail": "Internal server error"})
    finally:
        reset_correlation(token)
    response.headers["X-Request-ID"] = request_id
    log_http_outcome(request, request_id, response.status_code, started)
    return response


@app.exception_handler(RequestValidationError)
async def invalid_request(_request: Request, error: RequestValidationError) -> JSONResponse:
    """Report invalid fields without echoing submitted credentials or request bodies."""
    return JSONResponse(
        status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
        content={
            "detail": [
                {key: issue[key] for key in ("loc", "type", "msg")} for issue in error.errors()
            ],
        },
    )


@app.get("/health")
async def health() -> dict[str, str]:
    """Report process liveness independently of database availability."""

    return {"status": "ok"}


@app.get("/ready")
async def ready() -> JSONResponse:
    """Verify database connectivity and the expected Alembic head revision."""

    if await database_state() != "ready":
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"status": "not_ready"},
        )
    return JSONResponse(status_code=status.HTTP_200_OK, content={"status": "ready"})
