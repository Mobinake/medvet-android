from datetime import date
from decimal import Decimal

from sqlalchemy import Date, ForeignKey, Integer, Numeric, String, Text
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base
from app.models.base import TimestampMixin

# why: conserva el formato '1x'..'6x' que ve el usuario desde que `installment`
# era CharField en el original — #13 (paridad `payment/models.py`).
INSTALLMENT_CHOICES: tuple[int, ...] = (1, 2, 3, 4, 5, 6)


class PaymentMethod(TimestampMixin, Base):
    __tablename__ = "payment_methods"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)


class PaymentRegister(TimestampMixin, Base):
    __tablename__ = "payment_registers"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    installment: Mapped[int] = mapped_column(Integer, default=1, nullable=False)
    # why: positivo = recargo, negativo = descuento; se guarda con signo porque
    # la factura emite una línea con ese importe — #13.
    discount_or_increase: Mapped[Decimal | None] = mapped_column(
        Numeric(10, 2), nullable=True
    )
    total: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    installment_value: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    note: Mapped[str] = mapped_column(Text, default="", nullable=False)
    # why: el cobro puede quedar sin factura cuando sólo hay timbrado placeholder
    # — no se emite un documento fiscal falso — #13.
    invoice_id: Mapped[int | None] = mapped_column(
        ForeignKey("invoices.id", ondelete="RESTRICT"), nullable=True, index=True
    )

    invoice = relationship("Invoice", back_populates="payment_registers")
    payments = relationship(
        "Payment",
        back_populates="payment_register",
        cascade="all, delete-orphan",
        order_by="Payment.id",
    )
    services = relationship("Service", back_populates="payment")

    @property
    def fully_paid(self) -> bool:
        """True si las filas `Payment` registradas cubren las cuotas del cobro."""
        return len(self.payments) >= self.installment

    @property
    def installment_values(self) -> list[Decimal]:
        """Cuotas que suman exactamente `total`: el residuo va a la última.

        `installment_value` es la cuota regular ya cuantizada; repetirla
        `installment` veces se queda corto cuando el total no es divisible
        (100 / 3 deja 99,99). Paridad `payment/models.py` — #13.
        """
        if not self.installment or self.total is None:
            return []
        regular = self.installment_value or Decimal("0.00")
        values = [regular] * (self.installment - 1)
        values.append(Decimal(self.total) - sum(values))
        return values


class Payment(TimestampMixin, Base):
    __tablename__ = "payments"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    payment_register_id: Mapped[int] = mapped_column(
        ForeignKey("payment_registers.id", ondelete="CASCADE"), nullable=False, index=True
    )
    payment_method_id: Mapped[int] = mapped_column(
        ForeignKey("payment_methods.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    date: Mapped[date] = mapped_column(Date, nullable=False, index=True)

    payment_register = relationship("PaymentRegister", back_populates="payments")
    payment_method = relationship("PaymentMethod")
