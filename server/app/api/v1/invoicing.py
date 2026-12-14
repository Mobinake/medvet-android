import csv
import io
from datetime import date
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_permission
from app.core.csv_cells import csv_cell
from app.core.database import get_db
from app.core.errors import InvoiceSerieInUseError, InvoiceSerieNumberRegressionError
from app.models.client import Client
from app.models.invoicing import PAYMENT_METHOD_LABELS, Invoice, InvoiceSerie
from app.models.user import User
from app.schemas.invoicing import (
    InvoiceFilters,
    InvoiceOut,
    InvoiceSerieIn,
    InvoiceSerieOut,
    InvoiceSeriePatch,
)

router = APIRouter(prefix="/invoicing", tags=["invoicing"])

READ_SERIE = "invoicing.view_invoiceserie"
ADD_SERIE = "invoicing.add_invoiceserie"
CHANGE_SERIE = "invoicing.change_invoiceserie"
DELETE_SERIE = "invoicing.delete_invoiceserie"
READ_INVOICE = "invoicing.view_invoice"

MAX_PAGE = 500
MAX_EXPORT = 10000
CSV_HEADERS = (
    "Serie",
    "Número",
    "Fecha",
    "Cliente",
    "Cédula",
    "Total",
    "IVA",
    "Exento",
    "Método de pago",
    "Notas",
)

# why: todas las columnas editables de InvoiceSerie son `nullable=False`; un null
# explícito no significa "vaciar el campo" sino un error del cliente que antes
# terminaba en un 500 por TypeError o en un 409 de timbrado duplicado — #73
SERIE_NO_NULLABLES = frozenset(
    {
        "timbrado",
        "serie",
        "name",
        "start_number",
        "current_number",
        "valid_from",
        "valid_until",
        "active",
    }
)


def _invalid(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


def _get_serie(db: Session, serie_id: int, *, lock: bool = False) -> InvoiceSerie:
    if lock:
        # why: el PATCH valida `current_number` contra el número confirmado y
        # next_invoice_number lo incrementa en paralelo; sin el lock las dos
        # transacciones leen el mismo valor y el PATCH pisa el avance con un
        # número ya emitido. `populate_existing` descarta la copia cacheada en
        # la sesión — #73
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
    else:
        serie = db.get(InvoiceSerie, serie_id)
    if serie is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND, detail="Serie de facturación inexistente."
        )
    return serie


def _commit(db: Session, detail: str) -> None:
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=detail) from exc


def _invoice_conditions(filters: InvoiceFilters) -> list:
    condiciones = []
    if filters.client_id is not None:
        condiciones.append(Invoice.client_id == filters.client_id)
    if filters.serie_id is not None:
        condiciones.append(Invoice.serie_id == filters.serie_id)
    if filters.date_from is not None:
        condiciones.append(Invoice.date >= filters.date_from)
    if filters.date_to is not None:
        condiciones.append(Invoice.date <= filters.date_to)
    if filters.search:
        patron = f"%{filters.search.strip()}%"
        condiciones.append(
            or_(
                Invoice.number.ilike(patron),
                Invoice.client_name.ilike(patron),
                Invoice.client_cedula.ilike(patron),
                Invoice.client.has(Client.name.ilike(patron)),
            )
        )
    return condiciones


def _invoice_stmt(filters: InvoiceFilters):
    stmt = select(Invoice).options(
        selectinload(Invoice.lines), selectinload(Invoice.serie)
    )
    for condicion in _invoice_conditions(filters):
        stmt = stmt.where(condicion)
    return stmt.order_by(Invoice.date.desc(), Invoice.id.desc())


@router.get("/series", response_model=list[InvoiceSerieOut])
def list_series(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_SERIE))],
) -> list[InvoiceSerie]:
    return list(
        db.scalars(
            select(InvoiceSerie).order_by(InvoiceSerie.valid_from.desc(), InvoiceSerie.id.desc())
        ).all()
    )


@router.post("/series", response_model=InvoiceSerieOut, status_code=status.HTTP_201_CREATED)
def create_serie(
    payload: InvoiceSerieIn,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_SERIE))],
) -> InvoiceSerie:
    serie = InvoiceSerie(
        timbrado=payload.timbrado,
        serie=payload.serie,
        name=payload.name,
        start_number=payload.start_number,
        current_number=(
            payload.start_number if payload.current_number is None else payload.current_number
        ),
        valid_from=payload.valid_from,
        valid_until=payload.valid_until,
        active=payload.active,
        created_by_id=user.id,
    )
    db.add(serie)
    _commit(db, "Ya existe una serie con ese timbrado.")
    db.refresh(serie)
    return serie


@router.get("/series/{serie_id}", response_model=InvoiceSerieOut)
def get_serie(
    serie_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_SERIE))],
) -> InvoiceSerie:
    return _get_serie(db, serie_id)


@router.patch("/series/{serie_id}", response_model=InvoiceSerieOut)
def update_serie(
    serie_id: int,
    payload: InvoiceSeriePatch,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(CHANGE_SERIE))],
) -> InvoiceSerie:
    datos = payload.model_dump(exclude_unset=True)
    for campo, valor in datos.items():
        if valor is None and campo in SERIE_NO_NULLABLES:
            raise _invalid(f"El campo {campo} no puede ser nulo.")

    serie = _get_serie(db, serie_id, lock=True)

    if "current_number" in datos and datos["current_number"] < serie.current_number:
        # why: rebobinar el correlativo reutiliza números de factura ya emitidos
        # (riesgo fiscal y de auditoría) — #13.
        raise InvoiceSerieNumberRegressionError(
            "El número actual no puede retroceder: ya se emitieron "
            "facturas con los números siguientes."
        )

    for campo, valor in datos.items():
        setattr(serie, campo, valor)

    if serie.current_number < serie.start_number:
        raise _invalid("El número actual no puede ser menor que el inicial.")
    if serie.valid_from > serie.valid_until:
        raise _invalid("La vigencia debe terminar después de empezar.")

    _commit(db, "Ya existe una serie con ese timbrado.")
    db.refresh(serie)
    return serie


@router.delete("/series/{serie_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_serie(
    serie_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE_SERIE))],
) -> Response:
    serie = _get_serie(db, serie_id)
    emitidas = db.scalar(
        select(func.count()).select_from(Invoice).where(Invoice.serie_id == serie.id)
    )
    if emitidas:
        raise InvoiceSerieInUseError(
            "La serie ya emitió facturas: desactivala en lugar de borrarla."
        )
    db.delete(serie)
    _commit(db, "No se pudo borrar la serie de facturación.")
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/invoices", response_model=list[InvoiceOut])
def list_invoices(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_INVOICE))],
    client_id: Annotated[int | None, Query(ge=1)] = None,
    serie_id: Annotated[int | None, Query(ge=1)] = None,
    date_from: Annotated[date | None, Query()] = None,
    date_to: Annotated[date | None, Query()] = None,
    search: Annotated[str | None, Query(max_length=100)] = None,
    limit: Annotated[int, Query(ge=1, le=MAX_PAGE)] = 100,
    offset: Annotated[int, Query(ge=0)] = 0,
) -> list[Invoice]:
    filtros = InvoiceFilters(
        client_id=client_id,
        serie_id=serie_id,
        date_from=date_from,
        date_to=date_to,
        search=search,
    )
    return list(db.scalars(_invoice_stmt(filtros).offset(offset).limit(limit)).all())


@router.get("/invoices/export")
def export_invoices(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_INVOICE))],
    client_id: Annotated[int | None, Query(ge=1)] = None,
    serie_id: Annotated[int | None, Query(ge=1)] = None,
    date_from: Annotated[date | None, Query()] = None,
    date_to: Annotated[date | None, Query()] = None,
    search: Annotated[str | None, Query(max_length=100)] = None,
) -> Response:
    """Exportación CSV de facturas (mismas columnas que el original)."""
    filtros = InvoiceFilters(
        client_id=client_id,
        serie_id=serie_id,
        date_from=date_from,
        date_to=date_to,
        search=search,
    )
    facturas = db.scalars(_invoice_stmt(filtros).limit(MAX_EXPORT)).all()

    buffer = io.StringIO()
    writer = csv.writer(buffer)
    writer.writerow(CSV_HEADERS)
    for invoice in facturas:
        writer.writerow(
            [
                csv_cell(invoice.serie.serie if invoice.serie is not None else ""),
                csv_cell(invoice.number),
                invoice.date.strftime("%d/%m/%Y"),
                csv_cell(invoice.client_name),
                csv_cell(invoice.client_cedula or ""),
                f"{invoice.total_amount:.2f}",
                f"{invoice.tax_amount:.2f}",
                f"{invoice.exempt_amount:.2f}",
                csv_cell(
                    PAYMENT_METHOD_LABELS.get(invoice.payment_method, invoice.payment_method)
                ),
                csv_cell(invoice.notes or ""),
            ]
        )

    # why: el BOM hace que Excel en Windows lea UTF-8 y no rompa los acentos — #13.
    contenido = "\ufeff" + buffer.getvalue()
    return Response(
        content=contenido,
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": 'attachment; filename="facturas.csv"'},
    )


@router.get("/invoices/{invoice_id}", response_model=InvoiceOut)
def get_invoice(
    invoice_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_INVOICE))],
) -> Invoice:
    invoice = db.scalar(
        select(Invoice)
        .where(Invoice.id == invoice_id)
        .options(selectinload(Invoice.lines))
    )
    if invoice is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Factura inexistente.")
    return invoice


__all__ = ["router"]
