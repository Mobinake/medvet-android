from pydantic import BaseModel, ConfigDict, Field, field_validator


class ClinicConfigOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    currency_symbol: str
    pagination: int
    document_footer: str
    logo_url: str | None


class ClinicConfigUpdate(BaseModel):
    currency_symbol: str | None = Field(default=None, min_length=1, max_length=8)
    pagination: int | None = Field(default=None, ge=1, le=100)
    document_footer: str | None = Field(default=None, max_length=2000)
    logo_url: str | None = Field(default=None, max_length=500)

    @field_validator("currency_symbol", mode="before")
    @classmethod
    def _strip_currency_symbol(cls, value: str | None) -> str | None:
        return value.strip() if isinstance(value, str) else value
