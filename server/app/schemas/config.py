from pydantic import BaseModel, ConfigDict, Field, field_validator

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
