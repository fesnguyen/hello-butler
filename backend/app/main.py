"""FastAPI application entry point for the Hello Butler foundation."""

from contextlib import asynccontextmanager

from fastapi import FastAPI, status
from fastapi.responses import JSONResponse
from pydantic import ValidationError
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError

from alembic.config import Config
from alembic.script import ScriptDirectory
from app.config import Settings
from app.database import Database


def load_settings() -> Settings:
    """Load and validate explicitly selected development configuration."""

    try:
        return Settings()  # type: ignore[call-arg]
    except ValidationError as exc:
        raise RuntimeError("Invalid foundation environment configuration") from exc


settings = load_settings()
database = Database(settings.database_url)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    """Manage database resources for the application process."""

    try:
        yield
    finally:
        await database.close()


app = FastAPI(title="Hello Butler", lifespan=lifespan)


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

        alembic_config = Config(str(__file__).replace("app/main.py", "alembic.ini"))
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


from app.auth import router  # noqa: E402

app.include_router(router)
