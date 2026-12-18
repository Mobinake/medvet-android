from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.schemas.users import clean_email

SmtpEncryption = Literal["none", "starttls", "tls"]


class ClinicConfigOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    currency_symbol: str
    pagination: int
    document_footer: str
    logo_url: str | None
    smtp_host: str | None
    smtp_port: int | None
    smtp_encryption: SmtpEncryption
    smtp_user: str | None
    smtp_password_configured: bool
    smtp_from_email: str | None
    smtp_reply_to_email: str | None


class ClinicConfigUpdate(BaseModel):
    currency_symbol: str | None = Field(default=None, min_length=1, max_length=8)
    pagination: int | None = Field(default=None, ge=1, le=100)
    document_footer: str | None = Field(default=None, max_length=2000)
    logo_url: str | None = Field(default=None, max_length=500)
    smtp_host: str | None = Field(default=None, max_length=255)
    smtp_port: int | None = Field(default=None, ge=1, le=65535)
    smtp_encryption: SmtpEncryption | None = None
    smtp_user: str | None = Field(default=None, max_length=255)
    smtp_password: str | None = Field(default=None, max_length=255)
    smtp_from_email: str | None = Field(default=None, max_length=320)
    smtp_reply_to_email: str | None = Field(default=None, max_length=320)

    @field_validator("currency_symbol", mode="before")
    @classmethod
    def _strip_currency_symbol(cls, value: str | None) -> str | None:
        return value.strip() if isinstance(value, str) else value

    @field_validator("smtp_host", "smtp_user", mode="before")
    @classmethod
    def _strip_optional_text(cls, value: object) -> object:
        if isinstance(value, str):
            limpio = value.strip()
            return limpio or None
        return value

    @field_validator("smtp_from_email", "smtp_reply_to_email", mode="before")
    @classmethod
    def _email(cls, value: object) -> object:
        if value is None:
            return None
        if isinstance(value, str):
            return clean_email(value)
        return value
