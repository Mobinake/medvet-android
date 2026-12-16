from datetime import date
from decimal import Decimal

from sqlalchemy import (
    Date,
    ForeignKey,
    Index,
    Integer,
    Numeric,
    String,
    Text,
    UniqueConstraint,
    select,
)
from sqlalchemy.orm import Mapped, Session, mapped_column, relationship

from app.core.clinical import today_local
from app.core.database import Base
from app.core.errors import InvoiceSerieMissingError
from app.models.base import TimestampMixin

# why: el timbrado sembrado en una instalación limpia no es una autorización SET
# real: habilita el cobro pero nunca emite factura — #13 (paridad `invoicing/models.py`).
TIMBRADO_PLACEHOLDER = "00000000"

PAYMENT_METHODS: tuple[str, ...] = ("cash", "credit", "debit", "transfer", "other")

# why: el CSV de facturas muestra el medio de pago con la etiqueta humana del
# original y no con el código interno — #13.
PAYMENT_METHOD_LABELS: dict[str, str] = {
    "cash": "Efectivo",
    "credit": "Tarjeta de crédito",
    "debit": "Tarjeta de débito",
    "transfer": "Transferencia",
    "other": "Otro",
}


class InvoiceSerie(TimestampMixin, Base):
    __tablename__ = "invoice_series"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    timbrado: Mapped[str] = mapped_column(String(50), nullable=False, unique=True)
    serie: Mapped[str] = mapped_column(String(20), nullable=False)
    name: Mapped[str] = mapped_column(String(100), nullable=False)
    start_number: Mapped[int] = mapped_column(Integer, nullable=False)
    current_number: Mapped[int] = mapped_column(Integer, nullable=False)
    valid_from: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    valid_until: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    active: Mapped[bool] = mapped_column(default=True, nullable=False, index=True)
    created_by_id: Mapped[int | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL"), nullable=True, index=True
    )

    invoices = relationship("Invoice", back_populates="serie")

    @property
    def is_placeholder(self) -> bool:
        return self.timbrado == TIMBRADO_PLACEHOLDER

    @property
    def vigente(self) -> bool:
        # why: la vigencia se evalúa con el día de la clínica; `date.today()` en
        # el server UTC adelanta un día pasada la medianoche local — #79
        hoy = today_local()
        return self.active and self.valid_from <= hoy <= self.valid_until


Index("ix_invoice_series_serie", InvoiceSerie.serie)


class Invoice(TimestampMixin, Base):
    __tablename__ = "invoices"
    # why: dos series pueden compartir el prefijo `serie` (renovación de timbrado)
    # y ambas emiten 001-001-0000001; el número es único DENTRO de la serie, no
    # global — #13
    __table_args__ = (UniqueConstraint("serie_id", "number", name="uq_invoices_serie_number"),)

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    serie_id: Mapped[int] = mapped_column(
        ForeignKey("invoice_series.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    number: Mapped[str] = mapped_column(String(50), nullable=False)
    date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    client_id: Mapped[int | None] = mapped_column(
        ForeignKey("clients.id", ondelete="RESTRICT"), nullable=True, index=True
    )
    client_name: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    client_cedula: Mapped[str] = mapped_column(String(15), default="", nullable=False)
    client_address: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    total_amount: Mapped[Decimal] = mapped_column(Numeric(12, 2), nullable=False)
    tax_amount: Mapped[Decimal] = mapped_column(
        Numeric(12, 2), default=Decimal("0.00"), nullable=False
    )
    exempt_amount: Mapped[Decimal] = mapped_column(
        Numeric(12, 2), default=Decimal("0.00"), nullable=False
    )
    payment_method: Mapped[str] = mapped_column(String(20), default="cash", nullable=False)
    notes: Mapped[str] = mapped_column(Text, default="", nullable=False)

    serie = relationship("InvoiceSerie", back_populates="invoices")
    client = relationship("Client")
    lines = relationship(
        "InvoiceLine",
        back_populates="invoice",
        cascade="all, delete-orphan",
        order_by="InvoiceLine.id",
    )
    payment_registers = relationship("PaymentRegister", back_populates="invoice")


class InvoiceLine(TimestampMixin, Base):
    __tablename__ = "invoice_lines"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    invoice_id: Mapped[int] = mapped_column(
        ForeignKey("invoices.id", ondelete="CASCADE"), nullable=False, index=True
    )
    description: Mapped[str] = mapped_column(String(255), nullable=False)
    quantity: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    unit_price: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    total_price: Mapped[Decimal] = mapped_column(Numeric(12, 2), nullable=False)

    invoice = relationship("Invoice", back_populates="lines")


def next_invoice_number(db: Session, serie_id: int, day: date) -> Invoice:
    """Reserva el próximo número de `serie_id` bajo SELECT FOR UPDATE.

    Paridad `invoicing/models.py::next_invoice_number`: se bloquea la fila de la
    serie y se incrementa `current_number` en la misma transacción, así dos
    cobros concurrentes nunca obtienen el mismo número y el número sólo queda
    consumido si el caller confirma.

    `day` es el día de facturación de la clínica (el mismo con el que el caller
    eligió la serie vigente): la factura no puede quedar fechada fuera de la
    vigencia por un desfase entre el reloj del server y el de la clínica.
    """
    # why: `populate_existing` refresca la fila con el valor confirmado por la otra
    # transacción después de adquirir el lock; sin eso, una sesión que ya tenía la
    # serie cacheada reutiliza un `current_number` viejo y repite número — #13
    serie = (
        db.execute(
            select(InvoiceSerie)
            .where(InvoiceSerie.id == serie_id)
            .with_for_update()
            .execution_options(populate_existing=True)
        )
        .scalars()
        .first()
    )
    if serie is None:
        raise LookupError(f"Serie de facturación inexistente: {serie_id}.")
    # why: entre `select_serie` y este lock otra transacción pudo desactivar la
    # serie, cambiar su vigencia o volverla placeholder; `populate_existing`
    # relee el estado confirmado y acá se revalidan las reglas bajo el lock — #109
    if not serie.active:
        raise InvoiceSerieMissingError(
            "La serie de facturación fue desactivada antes de emitir la factura."
        )
    if not serie.valid_from <= day <= serie.valid_until:
        raise InvoiceSerieMissingError(
            "La serie de facturación no está vigente a la fecha de facturación."
        )
    if serie.is_placeholder:
        raise InvoiceSerieMissingError(
            "La serie de facturación tiene timbrado placeholder: no puede emitir facturas."
        )
    invoice = Invoice(
        serie_id=serie.id,
        number=f"{serie.serie}-{serie.current_number:07d}",
        # why: la fecha de la factura es el día con el que se eligió la serie,
        # no el reloj del server: si difieren, la factura quedaría fuera de la
        # vigencia del timbrado — #13
        date=day,
    )
    serie.current_number += 1
    db.flush()
    return invoice
