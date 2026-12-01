"""Load the V2 backend's environment settings."""

from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Supply application identity and the connection URL for the V2 database."""

    app_name: str = "Hello Butler V2 Backend"
    app_env: str = "development"
    database_url: str = (
        "postgresql+asyncpg://hello_butler_v2:hello_butler_v2_dev"
        "@127.0.0.1:5434/hello_butler_v2_dev"
    )

    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")


@lru_cache
def get_settings() -> Settings:
    """Read and cache settings for this backend process."""
    return Settings()
