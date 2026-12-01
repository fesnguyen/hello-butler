"""FastAPI application entry point for the Hello Butler foundation."""

import asyncio
import time
import uuid
from collections.abc import Awaitable, Callable
from contextlib import asynccontextmanager, suppress
from pathlib import Path

from fastapi import FastAPI, Request, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, Response
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError

from alembic.config import Config
from alembic.script import ScriptDirectory
from app.auth import router
from app.butler_processing import process_interactions
from app.config import load_settings
from app.database import Database
from app.interactions import router as interaction_router
from app.logging_config import configure_logging, diagnostic_fields
from app.openai_provider import openai_decider
from app.personal_context import router as context_router

settings = load_settings()
logger = configure_logging(settings.log_level)
database = Database(settings.database_url)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    """Manage database resources for the application process."""

    logger.info(
        "startup %s",
        diagnostic_fields(
            environment=settings.app_env,
            log_level=settings.log_level,
            database="configured",
            schema="checking",
            google_signin="enabled" if settings.google_oauth_client_id else "unavailable",
            openai="enabled"
            if settings.openai_api_key and settings.openai_model
            else "unavailable",
            text_model=settings.openai_model or None,
            audio_model=settings.butler_audio_model or None,
            history_window_minutes=settings.butler_history_window_minutes,
            history_limit=settings.butler_history_limit,
        ),
    )
    worker = asyncio.create_task(process_interactions(database, settings, openai_decider(settings)))
    logger.info("worker_start phase=background owner=interaction_queue outcome=started")
    try:
        yield
    finally:
        logger.info("shutdown phase=begin outcome=stopping")
        worker.cancel()
        with suppress(asyncio.CancelledError):
            await worker
        await database.close()
        logger.info("shutdown phase=end outcome=stopped")


app = FastAPI(title="Hello Butler", lifespan=lifespan)
app.state.settings = settings
app.state.database = database
app.include_router(router)
app.include_router(context_router)
app.include_router(interaction_router)


@app.middleware("http")
async def correlate_and_measure(
    request: Request,
    call_next: Callable[[Request], Awaitable[Response]],
) -> Response:
    """Correlate and time HTTP work without recording request or response bodies."""
    supplied = request.headers.get("x-request-id")
    try:
        request_id = str(uuid.UUID(supplied)) if supplied else str(uuid.uuid4())
    except (ValueError, AttributeError, TypeError):
        request_id = str(uuid.uuid4())
    request.state.request_id = request_id
    started = time.perf_counter()
    status_code: int = 500
    try:
        response = await call_next(request)
        status_code = response.status_code
        response.headers["X-Request-ID"] = request_id
        return response
    except Exception as exc:
        logger.error(
            "http_outcome %s",
            diagnostic_fields(
                request_id=request_id,
                method=request.method,
                route=request.url.path,
                status=status_code,
                duration_ms=round((time.perf_counter() - started) * 1000, 1),
                phase="dispatch",
                exception_type=type(exc).__name__,
                outcome="failed",
            ),
            exc_info=False,
        )
        raise
    finally:
        elapsed_ms = round((time.perf_counter() - started) * 1000, 1)
        if status_code != 500:
            route = request.scope.get("route")
            route_path = getattr(route, "path", request.url.path)
            logger.info(
                "http_outcome %s",
                diagnostic_fields(
                    request_id=request_id,
                    method=request.method,
                    route=route_path,
                    status=status_code,
                    duration_ms=elapsed_ms,
                    outcome="succeeded" if status_code < 400 else "rejected",
                ),
            )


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

    try:
        async with database.engine.connect() as connection:
            await connection.execute(text("SELECT 1"))
            result = await connection.execute(text("SELECT version_num FROM alembic_version"))
            current = result.scalar_one_or_none()

        alembic_config = Config(str(Path(__file__).resolve().parents[1] / "alembic.ini"))
        expected = ScriptDirectory.from_config(alembic_config).get_current_head()
        if current != expected:
            logger.warning(
                "readiness %s",
                diagnostic_fields(
                    phase="schema",
                    outcome="not_ready",
                    reason="schema_mismatch",
                ),
            )
            return JSONResponse(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                content={"status": "not_ready"},
            )
    except (SQLAlchemyError, OSError, TimeoutError) as exc:
        logger.error(
            "readiness %s",
            diagnostic_fields(
                phase="database",
                outcome="not_ready",
                reason="connectivity_or_schema_failure",
                exception_type=type(exc).__name__,
            ),
            exc_info=False,
        )
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"status": "not_ready"},
        )

    logger.info("readiness phase=database_schema outcome=ready")
    return JSONResponse(status_code=status.HTTP_200_OK, content={"status": "ready"})
