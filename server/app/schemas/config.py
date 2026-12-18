from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.schemas.users import clean_email

SmtpEncryption = Literal["none", "starttls", "tls"]

_TEXT_FIELDS = (
    "currency_symbol",
    "document_footer",
    "commercial_name",
    "legal_name",
    "tax_id",
    "address",
    "phone",
    "whatsapp",
    "bank_name",
    "bank_account_name",
    "bank_account_number",
    "bank_iban",
    "bank_alias",
)


class ClinicConfigOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    clinic_name: str
    currency_symbol: str
    pagination: int
    document_footer: str
    logo_url: str | None
    commercial_name: str
    legal_name: str
    tax_id: str
    address: str
    phone: str
    whatsapp: str
    contact_email: str
    bank_name: str
    bank_account_name: str
    bank_account_number: str
    bank_iban: str
    bank_alias: str
    smtp_host: str | None
    smtp_port: int | None
    smtp_encryption: SmtpEncryption
    smtp_user: str | None
    smtp_password_configured: bool
    smtp_from_email: str | None
    smtp_reply_to_email: str | None


class ClinicConfigUpdate(BaseModel):
    clinic_name: str | None = Field(default=None, min_length=1, max_length=150)
    currency_symbol: str | None = Field(default=None, min_length=1, max_length=8)
    pagination: int | None = Field(default=None, ge=1, le=100)
    document_footer: str | None = Field(default=None, max_length=2000)
    logo_url: str | None = Field(default=None, max_length=500)
    commercial_name: str | None = Field(default=None, max_length=150)
    legal_name: str | None = Field(default=None, max_length=180)
    tax_id: str | None = Field(default=None, max_length=40)
    address: str | None = Field(default=None, max_length=255)
    phone: str | None = Field(default=None, max_length=40)
    whatsapp: str | None = Field(default=None, max_length=40)
    contact_email: str | None = Field(default=None, max_length=254)
    bank_name: str | None = Field(default=None, max_length=180)
    bank_account_name: str | None = Field(default=None, max_length=180)
    bank_account_number: str | None = Field(default=None, max_length=60)
    bank_iban: str | None = Field(default=None, max_length=40)
    bank_alias: str | None = Field(default=None, max_length=100)
    smtp_host: str | None = Field(default=None, max_length=255)
    smtp_port: int | None = Field(default=None, ge=1, le=65535)
    smtp_encryption: SmtpEncryption | None = None
    smtp_user: str | None = Field(default=None, max_length=255)
    smtp_password: str | None = Field(default=None, max_length=255)
    smtp_from_email: str | None = Field(default=None, max_length=320)
    smtp_reply_to_email: str | None = Field(default=None, max_length=320)

    @field_validator(*_TEXT_FIELDS, "clinic_name", mode="before")
    @classmethod
    def _strip_text(cls, value: str | None) -> str | None:
        return value.strip() if isinstance(value, str) else value

    @field_validator("contact_email")
    @classmethod
    def _contact_email(cls, value: str | None) -> str | None:
        if value is None:
            return None
        clean = value.strip().lower()
        if not clean:
            return ""
        local, _, domain = clean.partition("@")
        if not local or "." not in domain:
            raise ValueError("Email de contacto inválido.")
        return clean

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
