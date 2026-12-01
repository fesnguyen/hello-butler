"""FastAPI application entry point for the Hello Butler foundation."""

import asyncio
from contextlib import asynccontextmanager, suppress
from pathlib import Path

from fastapi import FastAPI, Request, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError

from alembic.config import Config
from alembic.script import ScriptDirectory
from app.auth import router
from app.butler_processing import process_interactions
from app.config import load_settings
from app.database import Database
from app.interactions import router as interaction_router
from app.openai_provider import openai_decider
from app.personal_context import router as context_router

settings = load_settings()
database = Database(settings.database_url)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    """Manage database resources for the application process."""

    worker = asyncio.create_task(process_interactions(database, settings, openai_decider(settings)))
    try:
        yield
    finally:
        worker.cancel()
        with suppress(asyncio.CancelledError):
            await worker
        await database.close()


app = FastAPI(title="Hello Butler", lifespan=lifespan)
app.state.settings = settings
app.state.database = database
app.include_router(router)
app.include_router(context_router)
app.include_router(interaction_router)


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
            return JSONResponse(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                content={"status": "not_ready"},
            )
    except (SQLAlchemyError, OSError, TimeoutError):
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"status": "not_ready"},
        )

    return JSONResponse(status_code=status.HTTP_200_OK, content={"status": "ready"})
