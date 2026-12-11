"""Reglas de cobro y facturación compartidas por `/payments` e `/invoicing`.

Paridad con `payment/views.py::payment_new` e `invoicing/models.py` del original
(#13). Todo importe se recalcula acá: nunca se confía en el cuerpo del request.
"""

import re
import unicodedata
from datetime import date
from decimal import ROUND_DOWN, ROUND_HALF_UP, Decimal

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.models.invoicing import InvoiceSerie
from app.models.service import (
    CONSULTATION,
    EXAM,
    VACCINE,
    Consultation,
    ConsultationType,
    Exam,
    ExamName,
    Service,
    Vaccine,
    VaccineType,
    exam_items,
)

CENT = Decimal("0.01")
ZERO = Decimal("0.00")

# why: el medio de pago de la factura se deriva del método elegido en las cuotas
# (nombre slugificado), igual que `_invoice_payment_method` del original — #13.
_INVOICE_METHODS: dict[str, str] = {
    "efectivo": "cash",
    "tarjeta-de-credito": "credit",
    "tarjeta-de-debito": "debit",
    "transferencia": "transfer",
    "otro": "other",
}


def money(value: Decimal | int | str | None) -> Decimal:
    """Cuantiza a centavos con ROUND_HALF_UP, como el original."""
    if value is None:
        return ZERO
    return Decimal(str(value)).quantize(CENT, rounding=ROUND_HALF_UP)


def installment_value(final_total: Decimal, installment: int) -> Decimal:
    """Cuota regular del cobro: total / cuotas, cuantizada a centavos.

    why: con HALF_UP un total chico (0.03 en 6 cuotas) redondeaba la cuota a 0.01
    y la última quedaba en -0.02; si la cuota redondeada no deja lugar a las
    restantes se trunca, así la última absorbe el residuo y nunca es negativa — #13
    """
    total = Decimal(final_total)
    regular = (total / installment).quantize(CENT, rounding=ROUND_HALF_UP)
    if regular * (installment - 1) > total:
        return (total / installment).quantize(CENT, rounding=ROUND_DOWN)
    return regular


def installment_values(final_total: Decimal, installment: int) -> list[Decimal]:
    """Cuotas 1..N que suman exactamente el total; el residuo va a la última.

    Paridad `PaymentRegister.installment_values`: repetir la cuota regular se
    queda corto cuando el total no es divisible (100 / 3 deja 99,99).
    """
    regular = installment_value(final_total, installment)
    values = [regular] * (installment - 1)
    values.append(Decimal(final_total) - sum(values))
    return values


def service_costs(db: Session, services: list[Service]) -> dict[int, Decimal]:
    """Costo autoritativo por servicio: congelado o, si falta, del catálogo.

    Paridad `Service.cost`: consulta -> precio del tipo, vacuna -> precio del
    tipo, examen -> suma de nombres. Se resuelve en bloque (tres queries) para
    no caer en N+1 con la carga polimórfica.
    """
    costs: dict[int, Decimal] = {}
    pendientes: dict[str, list[int]] = {CONSULTATION: [], VACCINE: [], EXAM: []}
    for service in services:
        if service.service_cost is not None:
            costs[service.id] = money(service.service_cost)
        else:
            pendientes.setdefault(service.service_type, []).append(service.id)

    if pendientes[CONSULTATION]:
        filas = db.execute(
            select(Consultation.id, ConsultationType.price)
            .join(ConsultationType, ConsultationType.id == Consultation.consultation_type_id)
            .where(Consultation.id.in_(pendientes[CONSULTATION]))
        ).all()
        for service_id, price in filas:
            costs[service_id] = money(price)

    if pendientes[VACCINE]:
        filas = db.execute(
            select(Vaccine.id, VaccineType.price)
            .join(VaccineType, VaccineType.id == Vaccine.vaccine_type_id)
            .where(Vaccine.id.in_(pendientes[VACCINE]))
        ).all()
        for service_id, price in filas:
            costs[service_id] = money(price)

    if pendientes[EXAM]:
        filas = db.execute(
            select(Exam.id, func.sum(ExamName.price))
            .join(exam_items, exam_items.c.exam_id == Exam.id)
            .join(ExamName, ExamName.id == exam_items.c.exam_name_id)
            .where(Exam.id.in_(pendientes[EXAM]))
            .group_by(Exam.id)
        ).all()
        for service_id, total in filas:
            costs[service_id] = money(total)

    return {service.id: costs.get(service.id, ZERO) for service in services}


def slugify(value: str) -> str:
    normalizado = (
        unicodedata.normalize("NFKD", value).encode("ascii", "ignore").decode("ascii")
    )
    return re.sub(r"[^a-z0-9]+", "-", normalizado.lower()).strip("-")


def invoice_payment_method(method_name: str | None) -> str:
    """Medio de pago de la factura a partir del nombre del método; `other` si no mapea."""
    if not method_name:
        return "other"
    return _INVOICE_METHODS.get(slugify(method_name), "other")


def vigente_series(db: Session, day: date) -> list[InvoiceSerie]:
    """Series activas y vigentes en `day`, la más reciente primero."""
    return list(
        db.scalars(
            select(InvoiceSerie)
            .where(
                InvoiceSerie.active.is_(True),
                InvoiceSerie.valid_from <= day,
                InvoiceSerie.valid_until >= day,
            )
            .order_by(InvoiceSerie.valid_from.desc(), InvoiceSerie.id.desc())
        ).all()
    )


def select_serie(db: Session, day: date) -> tuple[InvoiceSerie | None, bool]:
    """Serie con timbrado real para emitir, o `(serie, True)` si sólo hay placeholder.

    Paridad `payment_new`: nunca se emite factura con el timbrado placeholder,
    pero el cobro no queda bloqueado mientras la clínica configura el real. Sin
    ninguna serie vigente devuelve `(None, False)` y el caller rechaza el cobro.
    """
    series = vigente_series(db, day)
    for serie in series:
        if not serie.is_placeholder:
            return serie, False
    if series:
        return series[0], True
    return None, False
