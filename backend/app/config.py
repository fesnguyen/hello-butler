"""Environment configuration for the foundation backend."""

from pydantic import Field, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict
from sqlalchemy.engine import make_url


class Settings(BaseSettings):
    """Validated backend settings loaded from explicitly exported environment variables."""

    model_config = SettingsConfigDict(extra="ignore")

    app_env: str = Field(min_length=1)
    database_url: str = Field(min_length=1)
    postgres_db: str = Field(min_length=1)
    postgres_user: str = Field(min_length=1)
    postgres_password: str = Field(min_length=1)
    postgres_host_port: int = Field(gt=0, lt=65536)
    jwt_secret: str = "development-only-secret-change-before-production"
    jwt_algorithm: str = "HS256"
    jwt_issuer: str = "hello-butler"
    jwt_audience: str = "hello-butler-api"
    access_token_minutes: int = Field(default=15, gt=0)
    refresh_session_days: int = Field(default=30, gt=0)
    google_oauth_client_id: str = ""

    @model_validator(mode="after")
    def validate_foundation_settings(self) -> "Settings":
        if self.app_env != "development":
            raise ValueError("foundation backend requires APP_ENV=development")
        if not self.database_url.startswith("postgresql+asyncpg://"):
            raise ValueError("DATABASE_URL must use the postgresql+asyncpg async driver")
        url = make_url(self.database_url)
        if url.database != self.postgres_db:
            raise ValueError("DATABASE_URL database must match POSTGRES_DB")
        if url.username != self.postgres_user:
            raise ValueError("DATABASE_URL role must match POSTGRES_USER")
        if url.password != self.postgres_password:
            raise ValueError("DATABASE_URL password must match POSTGRES_PASSWORD")
        if url.host not in {"127.0.0.1", "localhost"}:
            raise ValueError("Development DATABASE_URL must use a loopback host")
        if url.port != self.postgres_host_port:
            raise ValueError("DATABASE_URL port must match POSTGRES_HOST_PORT")
        if self.postgres_db != "hello_butler_dev":
            raise ValueError("POSTGRES_DB must be hello_butler_dev")
        return self
