from datetime import date
from decimal import Decimal

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    field_serializer,
    field_validator,
    model_validator,
)

from app.schemas.services import money


class InvoiceLineOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    description: str
    quantity: Decimal
    unit_price: Decimal
    total_price: Decimal

    @field_serializer("quantity", "unit_price", "total_price")
    def _money(self, value: Decimal) -> str:
        return money(value) or "0.00"


class InvoiceOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    serie_id: int
    number: str
    date: date
    client_id: int | None
    client_name: str
    client_cedula: str
    client_address: str
    total_amount: Decimal
    tax_amount: Decimal
    exempt_amount: Decimal
    payment_method: str
    notes: str
    lines: list[InvoiceLineOut] = Field(default_factory=list)

    @field_serializer("total_amount", "tax_amount", "exempt_amount")
    def _money(self, value: Decimal) -> str:
        return money(value) or "0.00"


class InvoiceSerieIn(BaseModel):
    timbrado: str = Field(min_length=1, max_length=50)
    serie: str = Field(min_length=1, max_length=20)
    name: str = Field(min_length=1, max_length=100)
    start_number: int = Field(ge=0)
    current_number: int | None = Field(default=None, ge=0)
    valid_from: date
    valid_until: date
    active: bool = True

    @field_validator("timbrado", "serie", "name", mode="before")
    @classmethod
    def _strip(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value

    @model_validator(mode="after")
    def _coherente(self) -> "InvoiceSerieIn":
        if self.valid_from > self.valid_until:
            raise ValueError("La vigencia debe terminar después de empezar.")
        if self.current_number is not None and self.current_number < self.start_number:
            raise ValueError("El número actual no puede ser menor que el inicial.")
        return self


class InvoiceSeriePatch(BaseModel):
    model_config = ConfigDict(extra="forbid")

    timbrado: str | None = Field(default=None, min_length=1, max_length=50)
    serie: str | None = Field(default=None, min_length=1, max_length=20)
    name: str | None = Field(default=None, min_length=1, max_length=100)
    start_number: int | None = Field(default=None, ge=0)
    current_number: int | None = Field(default=None, ge=0)
    valid_from: date | None = None
    valid_until: date | None = None
    active: bool | None = None

    @field_validator("timbrado", "serie", "name", mode="before")
    @classmethod
    def _strip(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class InvoiceSerieOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    timbrado: str
    serie: str
    name: str
    start_number: int
    current_number: int
    valid_from: date
    valid_until: date
    active: bool
    is_placeholder: bool
    created_by_id: int | None


class InvoiceFilters(BaseModel):
    """Filtros compartidos por el listado y la exportación CSV de facturas."""

    client_id: int | None = None
    serie_id: int | None = None
    date_from: date | None = None
    date_to: date | None = None
    search: str | None = Field(default=None, max_length=100)

    @model_validator(mode="after")
    def _rango(self) -> "InvoiceFilters":
        if self.date_from and self.date_to and self.date_from > self.date_to:
            raise ValueError("date_from no puede ser posterior a date_to.")
        return self
