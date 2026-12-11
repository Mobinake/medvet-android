"""Inventario: catálogos, productos, movimientos y lotes (paridad con Django `inventory`)."""

from datetime import UTC, date, datetime
from decimal import Decimal

from sqlalchemy import (
    Boolean,
    CheckConstraint,
    Date,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    Numeric,
    String,
    Text,
    UniqueConstraint,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.clinical import today_local
from app.core.database import Base
from app.models.base import TimestampMixin

MOVEMENT_TYPES: tuple[str, ...] = ("entry", "sale", "adjustment", "loss")

# why: lote sintético que conserva el stock previo (cargado sin lote) cuando el
# producto adopta trazabilidad por lotes; FIFO lo consume al final — #15.
INICIAL_LOT = "INICIAL-SIN-LOTE"


class InventoryCategory(TimestampMixin, Base):
    __tablename__ = "inventory_categories"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)
    description: Mapped[str | None] = mapped_column(Text, nullable=True)

    products = relationship("Product", back_populates="category")


class InventoryUnit(TimestampMixin, Base):
    __tablename__ = "inventory_units"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(50), nullable=False, index=True)

    products = relationship("Product", back_populates="unit")


class Product(TimestampMixin, Base):
    __tablename__ = "products"
    __table_args__ = (
        # why: backstop a nivel DB, el stock nunca puede quedar negativo ni
        # siquiera desde un camino de código que omita la validación — #15.
        CheckConstraint("stock_quantity >= 0", name="product_stock_non_negative"),
        # why: solo compite el barcode de productos activos; dar de baja uno
        # libera el código sin borrar su historial de movimientos — #15.
        Index(
            "ux_products_barcode_active",
            "barcode",
            unique=True,
            sqlite_where=text("active = 1 AND barcode IS NOT NULL AND barcode <> ''"),
            postgresql_where=text("active AND barcode IS NOT NULL AND barcode <> ''"),
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(200), nullable=False, index=True)
    category_id: Mapped[int] = mapped_column(
        ForeignKey("inventory_categories.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    unit_id: Mapped[int] = mapped_column(
        ForeignKey("inventory_units.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    description: Mapped[str | None] = mapped_column(Text, nullable=True)
    cost_price: Mapped[Decimal] = mapped_column(
        Numeric(10, 2), default=Decimal("0"), nullable=False
    )
    sale_price: Mapped[Decimal] = mapped_column(
        Numeric(10, 2), default=Decimal("0"), nullable=False
    )
    stock_quantity: Mapped[Decimal] = mapped_column(
        Numeric(10, 2), default=Decimal("0"), nullable=False
    )
    min_stock: Mapped[Decimal] = mapped_column(
        Numeric(10, 2), default=Decimal("0"), nullable=False
    )
    barcode: Mapped[str | None] = mapped_column(String(100), nullable=True)
    is_medication: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    active: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)

    category = relationship("InventoryCategory", back_populates="products")
    unit = relationship("InventoryUnit", back_populates="products")
    batches = relationship("StockBatch", back_populates="product")
    movements = relationship("StockMovement", back_populates="product")

    @property
    def category_name(self) -> str:
        return self.category.name

    @property
    def unit_name(self) -> str:
        return self.unit.name


class StockMovement(TimestampMixin, Base):
    __tablename__ = "stock_movements"
    __table_args__ = (
        # why: el listado de movimientos de un producto siempre se pide por
        # fecha descendente; el índice compuesto evita ordenar en memoria — #15.
        Index("ix_stock_movements_product_date", "product_id", "date"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    product_id: Mapped[int] = mapped_column(
        ForeignKey("products.id", ondelete="CASCADE"), nullable=False, index=True
    )
    # why: positivo para entrada/ajuste al alza, negativo para salida — #15.
    quantity: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    movement_type: Mapped[str] = mapped_column(String(20), nullable=False, index=True)
    reference: Mapped[str | None] = mapped_column(String(100), nullable=True)
    note: Mapped[str | None] = mapped_column(Text, nullable=True)
    date: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(UTC), nullable=False, index=True
    )
    user_id: Mapped[int | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL"), nullable=True, index=True
    )

    product = relationship("Product", back_populates="movements")
    user = relationship("User")


class StockBatch(TimestampMixin, Base):
    __tablename__ = "stock_batches"
    __table_args__ = (
        UniqueConstraint("product_id", "lot_number", name="uq_stock_batches_product_lot"),
        # why: backstop a nivel DB, un lote jamás puede quedar negativo — #15.
        CheckConstraint("quantity >= 0", name="batch_quantity_non_negative"),
        # why: alertas de vencimiento y descuento FIFO filtran producto+fecha — #15.
        Index("ix_stock_batches_product_expiry", "product_id", "expiry_date"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    product_id: Mapped[int] = mapped_column(
        ForeignKey("products.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    lot_number: Mapped[str] = mapped_column(String(100), nullable=False)
    expiry_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    quantity: Mapped[Decimal] = mapped_column(
        Numeric(10, 2), default=Decimal("0"), nullable=False
    )

    product = relationship("Product", back_populates="batches")

    @property
    def is_expired(self) -> bool:
        """Vencido: tiene fecha de vencimiento y ya pasó."""
        return self.expiry_date is not None and self.expiry_date < today_local()
