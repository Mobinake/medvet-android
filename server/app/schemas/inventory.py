"""Contratos de inventario: catálogos, productos, movimientos y alertas (#15)."""

from datetime import date, datetime
from decimal import Decimal
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_serializer, field_validator

from app.core.datetimes import iso_utc

MovementType = Literal["entry", "sale", "adjustment", "loss"]

_DECIMAL_FIELDS = (
    "cost_price",
    "sale_price",
    "stock_quantity",
    "min_stock",
    "quantity",
    "stock_after",
)


class DecimalOut(BaseModel):
    """Decimales como string con dos decimales: evita drift de float en JSON."""

    @field_serializer(*_DECIMAL_FIELDS, when_used="always", check_fields=False)
    def _serialize_decimal(self, value: Decimal | None) -> str | None:
        return None if value is None else f"{Decimal(value):.2f}"


class CategoryIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    description: str | None = None

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class CategoryOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    description: str | None = None


class UnitIn(BaseModel):
    name: str = Field(min_length=1, max_length=50)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class UnitOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str


def _limpio(value: object) -> object:
    """Normaliza un texto opcional sin romper la validación de tipos.

    why: el validador corre con `mode="before"`, antes de que Pydantic sepa el
    tipo declarado. Un no-str (123, false) debe pasar intacto para que el
    schema lo rechace en vez de convertirlo en None o reventar con
    AttributeError — #15
    """
    if not isinstance(value, str):
        return value
    limpio = value.strip()
    return limpio or None


class ProductIn(BaseModel):
    name: str = Field(min_length=1, max_length=200)
    category_id: int = Field(ge=1)
    unit_id: int = Field(ge=1)
    description: str | None = None
    cost_price: Decimal = Field(default=Decimal("0"), ge=0, max_digits=10, decimal_places=2)
    sale_price: Decimal = Field(default=Decimal("0"), ge=0, max_digits=10, decimal_places=2)
    # why: el stock inicial se carga con el alta; luego solo cambia por
    # movimientos (PATCH rechaza stock_quantity) — #15.
    stock_quantity: Decimal = Field(
        default=Decimal("0"), ge=0, max_digits=10, decimal_places=2
    )
    min_stock: Decimal = Field(default=Decimal("0"), ge=0, max_digits=10, decimal_places=2)
    barcode: str | None = Field(default=None, max_length=100)
    is_medication: bool = False
    active: bool = True

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value

    @field_validator("barcode", mode="before")
    @classmethod
    def _strip_barcode(cls, value: object) -> object:
        return _limpio(value)


class ProductUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=200)
    category_id: int | None = Field(default=None, ge=1)
    unit_id: int | None = Field(default=None, ge=1)
    description: str | None = None
    cost_price: Decimal | None = Field(default=None, ge=0, max_digits=10, decimal_places=2)
    sale_price: Decimal | None = Field(default=None, ge=0, max_digits=10, decimal_places=2)
    # why: se declara solo para poder rechazarlo con un mensaje claro; el stock
    # se modifica exclusivamente vía /inventory/movements — #15.
    stock_quantity: Decimal | None = Field(
        default=None, ge=0, max_digits=10, decimal_places=2
    )
    min_stock: Decimal | None = Field(default=None, ge=0, max_digits=10, decimal_places=2)
    barcode: str | None = Field(default=None, max_length=100)
    is_medication: bool | None = None
    active: bool | None = None

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str | None) -> str | None:
        return value.strip() if isinstance(value, str) else value

    @field_validator("barcode", mode="before")
    @classmethod
    def _strip_barcode(cls, value: object) -> object:
        return _limpio(value)


class ProductOut(DecimalOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    category_id: int
    category_name: str
    unit_id: int
    unit_name: str
    description: str | None = None
    cost_price: Decimal
    sale_price: Decimal
    stock_quantity: Decimal
    min_stock: Decimal
    barcode: str | None = None
    is_medication: bool
    active: bool
    created_at: datetime
    updated_at: datetime

    @field_serializer("created_at", "updated_at")
    def _serialize_timestamp(self, value: datetime) -> str:
        # why: el delta sync y Room comparan strings ISO; sin sufijo `Z` un
        # timestamp de PostgreSQL y uno de SQLite no se ordenan igual — #79
        return iso_utc(value)


class BatchOut(DecimalOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    product_id: int
    lot_number: str
    expiry_date: date | None = None
    quantity: Decimal
    created_at: datetime
    is_expired: bool

    @field_serializer("created_at")
    def _serialize_timestamp(self, value: datetime) -> str:
        return iso_utc(value)


class MovementIn(BaseModel):
    product_id: int = Field(ge=1)
    quantity: Decimal = Field(max_digits=10, decimal_places=2)
    movement_type: MovementType
    reference: str | None = Field(default=None, max_length=100)
    note: str | None = None
    lot_number: str | None = Field(default=None, max_length=100)
    expiry_date: date | None = None

    @field_validator("lot_number", mode="before")
    @classmethod
    def _strip_lot(cls, value: object) -> object:
        return _limpio(value)


class MovementOut(DecimalOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    product_id: int
    quantity: Decimal
    movement_type: str
    reference: str | None = None
    note: str | None = None
    date: datetime
    user_id: int | None = None
    stock_after: Decimal | None = None

    @field_serializer("date")
    def _serialize_timestamp(self, value: datetime) -> str:
        return iso_utc(value)


class ProductDetailOut(BaseModel):
    product: ProductOut
    batches: list[BatchOut]
    movements: list[MovementOut]


class LowStockOut(DecimalOut):
    product_id: int
    name: str
    unit_name: str
    stock_quantity: Decimal
    min_stock: Decimal


class ExpiringBatchOut(DecimalOut):
    batch_id: int
    product_id: int
    product_name: str
    lot_number: str
    expiry_date: date
    quantity: Decimal
    days_remaining: int
    expired_days: int


class AlertsOut(BaseModel):
    low_stock: list[LowStockOut]
    expiring_batches: list[ExpiringBatchOut]
