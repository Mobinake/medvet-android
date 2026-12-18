from pydantic import BaseModel, ConfigDict, Field, field_validator


class ClinicConfigOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    clinic_name: str
    currency_symbol: str
    pagination: int
    document_footer: str
    logo_url: str | None


class ClinicConfigUpdate(BaseModel):
    clinic_name: str | None = Field(default=None, min_length=1, max_length=150)
    currency_symbol: str | None = Field(default=None, min_length=1, max_length=8)
    pagination: int | None = Field(default=None, ge=1, le=100)
    document_footer: str | None = Field(default=None, max_length=2000)
    logo_url: str | None = Field(default=None, max_length=500)

    @field_validator("clinic_name", "currency_symbol", mode="before")
    @classmethod
    def _strip_text(cls, value: str | None) -> str | None:
        return value.strip() if isinstance(value, str) else value
