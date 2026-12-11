"""Regresiones del gate de release de la fase 4 (hallazgos de CodeRabbit)."""

from datetime import date, timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core.billing import installment_value, installment_values
from app.models.invoicing import Invoice, InvoiceSerie, next_invoice_number
from app.models.user import User

API = "/api/v1"


def _serie(db: Session, *, timbrado: str, serie: str, current: int = 1) -> InvoiceSerie:
    row = InvoiceSerie(
        timbrado=timbrado,
        serie=serie,
        name=f"Serie {timbrado}",
        start_number=current,
        current_number=current,
        valid_from=date.today() - timedelta(days=1),
        valid_until=date.today() + timedelta(days=365),
        active=True,
    )
    db.add(row)
    db.commit()
    db.refresh(row)
    return row


def test_cuotas_nunca_negativas_con_total_chico() -> None:
    values = installment_values(Decimal("0.03"), 6)
    assert all(value >= 0 for value in values), values
    assert sum(values) == Decimal("0.03")


def test_cuota_regular_mantiene_redondeo_normal() -> None:
    assert installment_value(Decimal("200.00"), 3) == Decimal("66.67")


def test_fecha_de_factura_es_el_dia_de_facturacion_de_la_clinica(
    db_session: Session,
) -> None:
    """El número se reserva para el día con el que se eligió la serie, no el del server."""
    serie = _serie(db_session, timbrado="80000003", serie="001-003")
    dia_clinica = date.today() + timedelta(days=1)

    factura = next_invoice_number(db_session, serie.id, dia_clinica)

    assert factura.date == dia_clinica
    assert factura.date != date.today()
    assert factura.number == "001-003-0000001"


def test_numero_de_factura_es_unico_por_serie(db_session: Session) -> None:
    primera = _serie(db_session, timbrado="80000001", serie="001-001")
    renovada = _serie(db_session, timbrado="80000002", serie="001-001")

    numero = "001-001-0000001"
    db_session.add(Invoice(serie_id=primera.id, number=numero, date=date.today(),
                           total_amount=Decimal("10.00")))
    db_session.add(Invoice(serie_id=renovada.id, number=numero, date=date.today(),
                           total_amount=Decimal("20.00")))
    db_session.commit()

    repetido = Invoice(serie_id=primera.id, number=numero, date=date.today(),
                       total_amount=Decimal("30.00"))
    db_session.add(repetido)
    with pytest.raises(IntegrityError):
        db_session.commit()
    db_session.rollback()


def test_productos_acepta_limit_y_offset(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers,
) -> None:
    from app.models.inventory import InventoryCategory, InventoryUnit, Product

    categoria = InventoryCategory(name="Farmacia")
    unidad = InventoryUnit(name="Caja")
    db_session.add_all([categoria, unidad])
    db_session.commit()
    for nombre in ("A", "B", "C"):
        db_session.add(
            Product(
                name=nombre,
                category_id=categoria.id,
                unit_id=unidad.id,
                cost_price=Decimal("1.00"),
                sale_price=Decimal("2.00"),
                stock_quantity=Decimal("0.00"),
                min_stock=Decimal("0.00"),
            )
        )
    db_session.commit()

    headers = auth_headers(admin_user.username, admin_password)
    pagina = client.get(f"{API}/inventory/products?limit=1&offset=1", headers=headers)
    assert pagina.status_code == 200, pagina.text
    assert [row["name"] for row in pagina.json()] == ["B"]
