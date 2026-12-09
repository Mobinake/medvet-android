import warnings
from functools import lru_cache

from pydantic import model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

_DEV_SECRET_FALLBACK = "dev-only-insecure-secret-key-change-me-32b"


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_name: str = "medvet-android-api"
    app_version: str = "0.1.0"
    environment: str = "development"

    database_url: str = "sqlite:///./medvet_dev.db"
    secret_key: str = _DEV_SECRET_FALLBACK
    jwt_algorithm: str = "HS256"
    access_token_expire_minutes: int = 30
    refresh_token_expire_days: int = 14

    timezone: str = "America/Asuncion"
    currency_symbol: str = "₲"
    cors_origins: str = "*"

    medvet_admin_user: str | None = None
    medvet_admin_password: str | None = None
    medvet_admin_email: str | None = None

    @model_validator(mode="after")
    def validate_production_secret(self) -> "Settings":
        is_prod = self.environment.lower() == "production"
        if is_prod and (self.secret_key == _DEV_SECRET_FALLBACK or len(self.secret_key) < 32):
            raise ValueError(
                "SECRET_KEY debe configurarse con al menos 32 caracteres en production."
            )
        if not is_prod and self.secret_key == _DEV_SECRET_FALLBACK:
            warnings.warn(
                "Usando SECRET_KEY insegura de desarrollo; definir SECRET_KEY en .env.",
                stacklevel=2,
            )
        return self

    @property
    def sqlalchemy_database_url(self) -> str:
        url = self.database_url.strip()
        if url.startswith("postgres://"):
            return "postgresql+psycopg://" + url.removeprefix("postgres://")
        if url.startswith("postgresql://"):
            return "postgresql+psycopg://" + url.removeprefix("postgresql://")
        return url

    @property
    def cors_origin_list(self) -> list[str]:
        raw = self.cors_origins.strip()
        if not raw:
            return []
        if raw == "*":
            return ["*"]
        return [item.strip() for item in raw.split(",") if item.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()
