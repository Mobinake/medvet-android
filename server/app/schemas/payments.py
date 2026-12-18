from datetime import date, datetime
from decimal import Decimal

from pydantic import BaseModel, ConfigDict, Field, field_serializer, field_validator

from app.core.datetimes import iso_utc
from app.models.payment import INSTALLMENT_CHOICES
from app.schemas.invoicing import InvoiceOut


class PaymentMethodIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)

    @field_validator("name", mode="before")
    @classmethod
    def _strip(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class PaymentMethodOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str


class PaymentRowIn(BaseModel):
    payment_method_id: int = Field(ge=1)
    date: date
    amount: Decimal | None = Field(default=None, max_digits=10, decimal_places=2)
    reference: str = Field(default="", max_length=100)

    @field_validator("reference", mode="before")
    @classmethod
    def _strip_reference(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class PaymentAdjustmentIn(BaseModel):
    description: str = Field(min_length=1, max_length=255)
    amount: Decimal = Field(max_digits=10, decimal_places=2)

    @field_validator("description", mode="before")
    @classmethod
    def _strip_description(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class PaymentIn(BaseModel):
    service_ids: list[int] = Field(min_length=1)
    installment: int = Field(default=1)
    discount_or_increase: Decimal | None = Field(
        default=None, max_digits=10, decimal_places=2
    )
    adjustments: list[PaymentAdjustmentIn] = Field(default_factory=list, max_length=50)
    note: str = Field(default="", max_length=2000)
    payments: list[PaymentRowIn] = Field(default_factory=list)

    @field_validator("installment")
    @classmethod
    def _installment(cls, value: int) -> int:
        if value not in INSTALLMENT_CHOICES:
            raise ValueError(f"Cuotas inválidas: usar {INSTALLMENT_CHOICES}.")
        return value

    @field_validator("service_ids")
    @classmethod
    def _dedupe(cls, value: list[int]) -> list[int]:
        # why: los ids repetidos inflarían el total y el conteo de servicios — #13.
        return list(dict.fromkeys(value))


class PaymentUpdateIn(BaseModel):
    """Sólo nota y cuotas pendientes: importes y cuotas del cobro son inmutables."""

    # why: el endpoint convierte los campos extra en `422 PAYMENT_INVALID` (con
    # `code`), no en el 422 de esquema de Pydantic — #79
    model_config = ConfigDict(extra="allow")

    note: str | None = Field(default=None, max_length=2000)
    payments: list[PaymentRowIn] | None = None


class PaymentOut(BaseModel):
    id: int
    payment_method_id: int
    payment_method_name: str
    date: date
    amount: str
    reference: str


class PaymentAdjustmentOut(BaseModel):
    id: int
    description: str
    amount: str


class PaymentServiceOut(BaseModel):
    id: int
    service_type: str
    date: date
    animal_id: int
    animal_name: str
    service_cost: str


class PaymentRegisterOut(BaseModel):
    id: int
    client_id: int | None
    client_name: str
    installment: int
    discount_or_increase: str | None
    adjustments: list[PaymentAdjustmentOut]
    total: str
    paid_amount: str
    pending_amount: str
    installment_value: str
    installment_values: list[str]
    note: str
    fully_paid: bool
    invoice: InvoiceOut | None
    # why: el cobro se registró sin factura porque la única serie vigente tiene
    # timbrado placeholder — el cliente debe configurar el real — #13.
    invoice_pending_timbrado: bool
    payments: list[PaymentOut]
    services: list[PaymentServiceOut]
    created_at: datetime

    @field_serializer("created_at")
    def _serialize_timestamp(self, value: datetime) -> str:
        return iso_utc(value)


class UnpaidServiceOut(BaseModel):
    service_id: int
    service_type: str
    date: date
    animal_id: int
    animal_name: str
    client_id: int
    client_name: str
    service_cost: str
    payment_id: int | None
    installment: int | None
    paid_installments: int
