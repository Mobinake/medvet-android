"""Agregados financieros del servidor en Decimal (#145).

Los importes se derivan de la regla de dominio de `Service.paid` (servicios
cobrados vs. impagos) y de las filas `Payment` para los cobros por método de
pago. Toda la aritmética se hace en servidor con `Decimal` cuantizado a centavos.
"""

import csv
import io
from collections import defaultdict
from datetime import date, timedelta
from decimal import Decimal

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.core import billing
from app.core.clinical import today_local
from app.core.csv_cells import csv_cell
from app.core.errors import InvalidCsvReportError
from app.models.animal import Animal
from app.models.client import Client
from app.models.payment import Payment, PaymentMethod, PaymentRegister
from app.models.service import Service

ZERO = Decimal("0.00")
TOP_DEBTORS_LIMIT = 5
CSV_REPORTS = frozenset({"income", "payment-methods", "debtors"})


def _money(value: Decimal | int | str) -> str:
    return f"{billing.money(value):.2f}"


def _month_bounds(year: int, month: int) -> tuple[date, date]:
    start = date(year, month, 1)
    if month == 12:
        end = date(year, 12, 31)
    else:
        end = date(year, month + 1, 1) - timedelta(days=1)
    return start, end


def _paid_flags(db: Session, services: list[Service]) -> dict[int, bool]:
    """Estado pagado por servicio replicando `Service.paid` sin N+1."""
    register_ids = {service.payment_id for service in services if service.payment_id is not None}
    fully_paid: dict[int, bool] = {}
    if register_ids:
        rows = db.execute(
            select(PaymentRegister.id, PaymentRegister.installment, func.count(Payment.id))
            .outerjoin(Payment, Payment.payment_register_id == PaymentRegister.id)
            .where(PaymentRegister.id.in_(register_ids))
            .group_by(PaymentRegister.id, PaymentRegister.installment)
        ).all()
        fully_paid = {
            register_id: count >= installment
            for register_id, installment, count in rows
        }

    flags: dict[int, bool] = {}
    for service in services:
        if service.payment_id is not None:
            paid = fully_paid.get(service.payment_id, False)
        elif service.invoice_id is not None:
            paid = True
        elif service.service_cost is None:
            paid = False
        else:
            paid = Decimal(str(service.service_cost)) == ZERO
        flags[service.id] = paid
    return flags


def _service_totals(
    db: Session, services: list[Service]
) -> tuple[Decimal, Decimal, Decimal, int]:
    if not services:
        return ZERO, ZERO, ZERO, 0

    costs = billing.service_costs(db, services)
    paid = _paid_flags(db, services)
    billed = ZERO
    collected = ZERO
    pending = ZERO
    for service in services:
        cost = costs.get(service.id, ZERO)
        billed += cost
        if paid[service.id]:
            collected += cost
        else:
            pending += cost
    return (
        billing.money(billed),
        billing.money(collected),
        billing.money(pending),
        len(services),
    )


def _debtors_portfolio(db: Session, *, as_of: date) -> list[dict]:
    """Cartera impaga agrupada por cliente, ordenada por monto y antigüedad."""
    services = list(db.scalars(Service.unpaid_qs()).all())
    if not services:
        return []

    costs = billing.service_costs(db, services)
    relevant = [service for service in services if costs.get(service.id, ZERO) > ZERO]
    if not relevant:
        return []

    animal_ids = {service.animal_id for service in relevant}
    owner_by_animal = dict(
        db.execute(
            select(Animal.id, Animal.owner_id).where(Animal.id.in_(animal_ids))
        ).all()
    )
    client_ids = set(owner_by_animal.values())
    clients = {
        row.id: row
        for row in db.execute(
            select(
                Client.id,
                Client.name,
                Client.cedula,
                Client.phone,
                Client.cellphone,
            ).where(Client.id.in_(client_ids))
        ).all()
    }

    totals: dict[int, Decimal] = defaultdict(lambda: ZERO)
    oldest: dict[int, date] = {}
    counts: dict[int, int] = defaultdict(int)
    for service in relevant:
        client_id = owner_by_animal.get(service.animal_id)
        if client_id is None:
            continue
        totals[client_id] += costs[service.id]
        counts[client_id] += 1
        previous = oldest.get(client_id)
        if previous is None or service.date < previous:
            oldest[client_id] = service.date

    rows = []
    for client_id, total in totals.items():
        client = clients.get(client_id)
        oldest_date = oldest[client_id]
        rows.append(
            {
                "client_id": client_id,
                "client_name": client.name if client is not None else "",
                "client_cedula": client.cedula if client is not None else "",
                "client_phone": client.phone if client is not None else "",
                "client_cellphone": client.cellphone if client is not None else "",
                "total_debt": billing.money(total),
                "oldest_date": oldest_date,
                "days_owed": max((as_of - oldest_date).days, 0),
                "unpaid_count": counts[client_id],
            }
        )
    rows.sort(key=lambda row: row["client_id"])
    rows.sort(key=lambda row: row["oldest_date"])
    rows.sort(key=lambda row: row["total_debt"], reverse=True)
    return rows


def summary(db: Session, year: int, month: int) -> dict:
    start, end = _month_bounds(year, month)
    services = list(
        db.scalars(
            select(Service).where(Service.date >= start, Service.date <= end)
        ).all()
    )
    billed, collected, pending, services_count = _service_totals(db, services)
    debtors = _debtors_portfolio(db, as_of=today_local())[:TOP_DEBTORS_LIMIT]
    return {
        "year": year,
        "month": month,
        "billed": _money(billed),
        "collected": _money(collected),
        "pending": _money(pending),
        "services_count": services_count,
        "top_debtors": [
            {
                "client_id": row["client_id"],
                "client_name": row["client_name"],
                "total_debt": _money(row["total_debt"]),
                "oldest_date": row["oldest_date"],
                "days_owed": row["days_owed"],
                "unpaid_count": row["unpaid_count"],
            }
            for row in debtors
        ],
    }


def activity(db: Session, year: int) -> list[dict]:
    start = date(year, 1, 1)
    end = date(year, 12, 31)
    services = list(
        db.scalars(
            select(Service).where(Service.date >= start, Service.date <= end)
        ).all()
    )
    costs = billing.service_costs(db, services) if services else {}
    paid = _paid_flags(db, services) if services else {}

    buckets = {
        month: {"billed": ZERO, "collected": ZERO, "pending": ZERO, "services_count": 0}
        for month in range(1, 13)
    }
    for service in services:
        bucket = buckets[service.date.month]
        cost = costs.get(service.id, ZERO)
        bucket["billed"] += cost
        bucket["services_count"] += 1
        if paid[service.id]:
            bucket["collected"] += cost
        else:
            bucket["pending"] += cost

    return [
        {
            "month": month,
            "billed": _money(bucket["billed"]),
            "collected": _money(bucket["collected"]),
            "pending": _money(bucket["pending"]),
            "services_count": bucket["services_count"],
        }
        for month, bucket in buckets.items()
    ]


def payments_by_method(db: Session, year: int) -> list[dict]:
    """Cobros del año agrupados por mes y método, con el importe de cada cuota."""
    start = date(year, 1, 1)
    end = date(year, 12, 31)
    year_registers = select(Payment.payment_register_id).where(
        Payment.date >= start, Payment.date <= end
    )
    rows = db.execute(
        select(
            Payment.date.label("date"),
            Payment.payment_register_id.label("register_id"),
            PaymentMethod.id.label("method_id"),
            PaymentMethod.name.label("method_name"),
            PaymentRegister.total.label("total"),
            PaymentRegister.installment.label("installment"),
        )
        .join(PaymentMethod, PaymentMethod.id == Payment.payment_method_id)
        .join(PaymentRegister, PaymentRegister.id == Payment.payment_register_id)
        .where(Payment.payment_register_id.in_(year_registers))
        .order_by(Payment.payment_register_id, Payment.id)
    ).all()

    installment_values: dict[int, list[Decimal]] = {}
    indexes: dict[int, int] = defaultdict(int)
    buckets: dict[tuple[int, int], dict] = {}
    for row in rows:
        register_id = row.register_id
        if register_id not in installment_values:
            installment_values[register_id] = billing.installment_values(
                Decimal(row.total), row.installment
            )
        index = indexes[register_id]
        indexes[register_id] = index + 1
        if not (start <= row.date <= end):
            continue
        values = installment_values[register_id]
        amount = values[index] if index < len(values) else ZERO
        key = (row.date.month, row.method_id)
        bucket = buckets.setdefault(
            key,
            {
                "month": row.date.month,
                "payment_method_id": row.method_id,
                "payment_method": row.method_name,
                "count": 0,
                "total": ZERO,
            },
        )
        bucket["count"] += 1
        bucket["total"] += amount

    return sorted(
        buckets.values(),
        key=lambda row: (row["month"], row["payment_method"], row["payment_method_id"]),
    )


def _csv_content(headers: list[str], rows: list[list[object]]) -> str:
    buffer = io.StringIO()
    writer = csv.writer(buffer)
    writer.writerow([csv_cell(header) for header in headers])
    for row in rows:
        writer.writerow([csv_cell(cell) for cell in row])
    # why: el BOM hace que Excel en Windows lea UTF-8 y no rompa los acentos — #145.
    return "\ufeff" + buffer.getvalue()


def render_report(db: Session, report: str, year: int) -> tuple[str, str]:
    if report not in CSV_REPORTS:
        raise InvalidCsvReportError(f"Reporte CSV inválido: {report}.")

    if report == "income":
        months = activity(db, year)
        content = _csv_content(
            ["mes", "facturado", "cobrado", "pendiente", "atenciones"],
            [
                [
                    month["month"],
                    month["billed"],
                    month["collected"],
                    month["pending"],
                    month["services_count"],
                ]
                for month in months
            ],
        )
    elif report == "payment-methods":
        rows = payments_by_method(db, year)
        content = _csv_content(
            ["mes", "metodo_pago", "cantidad_cobros", "total"],
            [
                [
                    row["month"],
                    row["payment_method"],
                    row["count"],
                    _money(row["total"]),
                ]
                for row in rows
            ],
        )
    else:
        debtors = _debtors_portfolio(db, as_of=today_local())
        content = _csv_content(
            [
                "cliente_id",
                "cliente",
                "cedula",
                "telefono",
                "celular",
                "total_adeudado",
                "fecha_mas_antigua",
                "dias_antiguedad",
                "servicios_impagos",
            ],
            [
                [
                    row["client_id"],
                    row["client_name"],
                    row["client_cedula"],
                    row["client_phone"],
                    row["client_cellphone"],
                    _money(row["total_debt"]),
                    row["oldest_date"].isoformat(),
                    row["days_owed"],
                    row["unpaid_count"],
                ]
                for row in debtors
            ],
        )
    return f"finance-{report}-{year}.csv", content
