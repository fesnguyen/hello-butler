"""Environment configuration for the foundation backend."""

from typing import Literal

from pydantic import Field, SecretStr, ValidationError, field_validator, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict
from sqlalchemy.engine import make_url

from app.logging_config import LogLevel


class Settings(BaseSettings):
    """Validated backend settings loaded from explicitly exported environment variables."""

    model_config = SettingsConfigDict(extra="ignore", hide_input_in_errors=True)

    app_env: str = Field(min_length=1)
    log_level: LogLevel | None = None
    database_url: str = Field(min_length=1)
    postgres_db: str = Field(min_length=1)
    postgres_user: str = Field(min_length=1)
    postgres_password: str = Field(min_length=1)
    postgres_host_port: int = Field(gt=0, lt=65536)
    jwt_secret: SecretStr
    jwt_algorithm: Literal["HS256", "HS384", "HS512"] = "HS256"
    jwt_issuer: str = "hello-butler"
    jwt_audience: str = "hello-butler-api"
    access_token_minutes: int = Field(default=15, gt=0)
    refresh_session_days: int = Field(default=30, gt=0)
    google_oauth_client_id: str = ""
    profile_smtp_host: str = ""
    profile_smtp_port: int = Field(default=465, gt=0, lt=65536)
    profile_smtp_sender: str = ""
    profile_smtp_username: str = ""
    profile_smtp_password: SecretStr | None = None
    openai_api_key: SecretStr | None = None
    openai_model: str = ""
    butler_audio_model: str = ""
    butler_history_window_minutes: int = Field(default=30, ge=1)
    butler_history_limit: int = Field(default=6, ge=1)

    @field_validator("jwt_secret")
    @classmethod
    def validate_jwt_secret(cls, secret: SecretStr) -> SecretStr:
        """Reject missing-strength keys and the documented development placeholders."""
        value = secret.get_secret_value()
        normalized = value.strip().lower()
        if len(value.strip().encode("utf-8")) < 32 or normalized.startswith(
            ("replace-with-", "development-only-secret", "change-me", "changeme")
        ):
            raise ValueError("JWT_SECRET must be a private signing key of at least 32 bytes")
        return secret

    @property
    def effective_log_level(self) -> LogLevel:
        """Resolve LOG_LEVEL, defaulting to DEBUG in development and INFO elsewhere."""
        return self.log_level or ("DEBUG" if self.app_env == "development" else "INFO")

    @model_validator(mode="after")
    def validate_foundation_settings(self) -> "Settings":
        """Keep this milestone connected to the isolated development database."""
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


def load_settings() -> Settings:
    """Fail startup with field names while keeping configuration values out of errors."""
    try:
        return Settings()  # type: ignore[call-arg]
    except ValidationError as exc:
        fields = ", ".join(
            ".".join(map(str, error["loc"])) or "configuration"
            for error in exc.errors(include_input=False, include_context=False)
        )
        raise RuntimeError(f"Invalid foundation environment configuration: {fields}") from None
