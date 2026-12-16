"""Regresiones del issue #109: serie revalidada bajo lock, inventario y adjuntos."""

from collections.abc import Callable
from datetime import date, timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import event, select, update
from sqlalchemy.orm import Session

from app.api.v1 import payments as payments_api
from app.api.v1.payments import lock_services
from app.core import billing
from app.core.clinical import safe_attachment_name, today_local
from app.models.animal import Animal
from app.models.client import Client
from app.models.inventory import (
    InventoryCategory,
    InventoryUnit,
    Product,
    StockBatch,
    StockMovement,
)
from app.models.invoicing import Invoice, InvoiceSerie
from app.models.payment import PaymentMethod, PaymentRegister
from app.models.service import Vaccine, VaccineType
from app.models.user import User

API = "/api/v1"
INV = "/api/v1/inventory"


def _catalogo(db: Session) -> tuple[int, int]:
    categoria = InventoryCategory(name="Medicamentos")
    unidad = InventoryUnit(name="Unidad")
    db.add_all([categoria, unidad])
    db.commit()
    db.refresh(categoria)
    db.refresh(unidad)
    return categoria.id, unidad.id


def _producto(
    db: Session,
    category_id: int,
    unit_id: int,
    *,
    name: str = "Amoxicilina",
    stock: str = "0",
    active: bool = True,
) -> Product:
    producto = Product(
        name=name,
        category_id=category_id,
        unit_id=unit_id,
        stock_quantity=Decimal(stock),
        active=active,
    )
    db.add(producto)
    db.commit()
    db.refresh(producto)
    return producto


def _movimiento(
    client: TestClient,
    headers: dict[str, str],
    product_id: int,
    quantity: str,
    movement_type: str = "entry",
    **extra,
):
    payload = {
        "product_id": product_id,
        "quantity": quantity,
        "movement_type": movement_type,
    }
    payload.update(extra)
    return client.post(f"{INV}/movements", json=payload, headers=headers)


def _lotes(db: Session, product_id: int) -> dict[str, Decimal]:
    rows = db.scalars(select(StockBatch).where(StockBatch.product_id == product_id)).all()
    return {row.lot_number: Decimal(row.quantity) for row in rows}


@pytest.fixture()
def admin(
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user: User,
    admin_password: str,
) -> dict[str, str]:
    return auth_headers(admin_user.username, admin_password)


# ---------------------------------------------------------------------------
# 1) Facturación: lock ordenado y revalidación de la serie bajo lock
# ---------------------------------------------------------------------------


def test_lock_services_bloquea_en_orden_de_id(db_session: Session) -> None:
    """Dos cobros con el mismo conjunto en orden distinto se bloquean en el mismo orden."""
    sentencias: list = []

    @event.listens_for(Session, "do_orm_execute")
    def _capturar(state) -> None:
        sentencias.append(state.statement)

    try:
        lock_services(db_session, [3, 1, 2])
    finally:
        event.remove(Session, "do_orm_execute", _capturar)

    assert sentencias, "lock_services debe emitir un SELECT"
    sentencia = sentencias[0]
    assert getattr(sentencia, "_for_update_arg", None) is not None
    sql = str(sentencia).lower()
    assert "order by services.id" in sql


def _escenario_cobro(db: Session, catalog_refs: dict[str, int]) -> dict[str, int]:
    cliente = Client(name="Ana Pérez", cedula="1234567", street="Av. Siempre 123")
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    animal = Animal(
        owner_id=cliente.id,
        specie_id=catalog_refs["specie_id"],
        breed_id=catalog_refs["breed_id"],
        color_id=catalog_refs["color_id"],
        name="Bidu",
    )
    db.add(animal)
    db.commit()
    db.refresh(animal)
    tipo = VaccineType(name="Antirrábica", price=Decimal("100.00"), booster_frequency="1y")
    metodo = PaymentMethod(name="Efectivo")
    db.add_all([tipo, metodo])
    db.commit()
    db.refresh(tipo)
    db.refresh(metodo)
    hoy = today_local()
    serie = InvoiceSerie(
        timbrado="12345678",
        serie="001-001",
        name="Principal",
        start_number=1,
        current_number=1,
        valid_from=hoy - timedelta(days=30),
        valid_until=hoy + timedelta(days=30),
        active=True,
    )
    db.add(serie)
    db.commit()
    db.refresh(serie)
    vacuna = Vaccine(
        animal_id=animal.id,
        vaccine_type_id=tipo.id,
        date=hoy,
        service_cost=Decimal("100.00"),
    )
    db.add(vacuna)
    db.commit()
    db.refresh(vacuna)
    return {"method_id": metodo.id, "serie_id": serie.id, "vaccine_id": vacuna.id}


@pytest.mark.parametrize(
    ("caso", "cambios"),
    (
        ("desactivada", {"active": False}),
        ("fuera_de_vigencia", {"valid_from": today_local() + timedelta(days=1)}),
        ("placeholder", {"timbrado": "00000000"}),
    ),
)
def test_cobro_revalida_la_serie_bajo_lock(
    caso: str,
    cambios: dict,
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Si la serie cambia entre `select_serie` y el lock, no se emite factura."""
    escenario = _escenario_cobro(db_session, catalog_refs)
    real = billing.select_serie

    def _carrera(db: Session, day: date):
        serie, sin_timbrado = real(db, day)
        assert serie is not None
        # Otra transacción (PATCH /invoicing/series/{id}) gana la carrera entre
        # la selección y next_invoice_number.
        db.execute(
            update(InvoiceSerie).where(InvoiceSerie.id == serie.id).values(**cambios)
        )
        return serie, sin_timbrado

    monkeypatch.setattr(payments_api.billing, "select_serie", _carrera)

    response = client.post(
        f"{API}/payments",
        json={
            "service_ids": [escenario["vaccine_id"]],
            "installment": 1,
            "note": "",
            "payments": [
                {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
            ],
        },
        headers=admin,
    )

    assert response.status_code == 409, (caso, response.text)
    assert response.json()["code"] == "INVOICING_NO_SERIE"

    db_session.rollback()
    assert db_session.scalars(select(PaymentRegister)).all() == []
    assert db_session.scalars(select(Invoice)).all() == []
    serie = db_session.get(InvoiceSerie, escenario["serie_id"])
    assert serie is not None and serie.current_number == 1
    vacuna = db_session.get(Vaccine, escenario["vaccine_id"])
    assert vacuna is not None
    assert vacuna.payment_id is None and vacuna.invoice_id is None


# ---------------------------------------------------------------------------
# 2) Inventario: producto inactivo, lot_number en salidas, listado y búsqueda
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("quantity", "movement_type"),
    (("3", "entry"), ("-1", "sale"), ("-1", "loss"), ("-2", "adjustment")),
)
def test_movimiento_en_producto_inactivo_se_rechaza(
    quantity: str,
    movement_type: str,
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="5", active=False)

    response = _movimiento(client, admin, producto.id, quantity, movement_type)

    assert response.status_code == 422, response.text
    assert response.json()["code"] == "INVALID_STOCK_MOVEMENT"
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("5")
    assert db_session.scalars(select(StockMovement)).all() == []


def test_lot_number_dirige_perdida_y_ajuste_a_un_lote_especifico(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
) -> None:
    """En `loss`/`adjustment` negativos el lote indicado manda sobre el FIFO global."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    hoy = today_local()

    for lote, dias, cantidad in (("LOTE-A", 60, "4"), ("LOTE-B", 10, "5")):
        response = _movimiento(
            client,
            admin,
            producto.id,
            cantidad,
            "entry",
            lot_number=lote,
            expiry_date=(hoy + timedelta(days=dias)).isoformat(),
        )
        assert response.status_code == 201, response.text

    # El FIFO global consumiría LOTE-B (vence antes); el ajuste pide LOTE-A.
    response = _movimiento(
        client, admin, producto.id, "-2", "adjustment", lot_number="LOTE-A"
    )
    assert response.status_code == 201, response.text
    assert response.json()["stock_after"] == "7.00"
    assert _lotes(db_session, producto.id) == {
        "LOTE-A": Decimal("2"),
        "LOTE-B": Decimal("5"),
    }

    # La pérdida pide el lote que vence después: descuenta ese y no el primero.
    response = _movimiento(client, admin, producto.id, "-3", "loss", lot_number="LOTE-B")
    assert response.status_code == 201, response.text
    assert _lotes(db_session, producto.id) == {
        "LOTE-A": Decimal("2"),
        "LOTE-B": Decimal("2"),
    }

    # Lote inexistente: 422 y sin tocar stock.
    response = _movimiento(client, admin, producto.id, "-1", "loss", lot_number="NO-EXISTE")
    assert response.status_code == 422, response.text
    assert response.json()["code"] == "INVALID_STOCK_MOVEMENT"

    # Lote existente sin stock suficiente: 409 y sin descontar del otro lote.
    response = _movimiento(client, admin, producto.id, "-3", "loss", lot_number="LOTE-A")
    assert response.status_code == 409, response.text
    assert response.json()["code"] == "INSUFFICIENT_STOCK"
    assert _lotes(db_session, producto.id) == {
        "LOTE-A": Decimal("2"),
        "LOTE-B": Decimal("2"),
    }

    # La venta sin lote sigue consumiendo FIFO (LOTE-B vence antes).
    response = _movimiento(client, admin, producto.id, "-1", "sale")
    assert response.status_code == 201, response.text
    assert _lotes(db_session, producto.id) == {
        "LOTE-A": Decimal("2"),
        "LOTE-B": Decimal("1"),
    }


def test_lot_number_en_sale_se_rechaza_por_fifo_obligatorio(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    for lote in ("LOTE-A", "LOTE-B"):
        r = _movimiento(client, admin, producto.id, "3", "entry", lot_number=lote)
        assert r.status_code == 201, r.text

    response = _movimiento(client, admin, producto.id, "-1", "sale", lot_number="LOTE-B")

    assert response.status_code == 422, response.text
    assert response.json()["code"] == "INVALID_STOCK_MOVEMENT"
    assert _lotes(db_session, producto.id) == {
        "LOTE-A": Decimal("3"),
        "LOTE-B": Decimal("3"),
    }
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("6")
    assert len(db_session.scalars(select(StockMovement)).all()) == 2

    # Sobre un producto sin lotes, una venta con lote tampoco pasa el contrato.
    otro = _producto(db_session, category_id, unit_id, name="Sin lotes", stock="2")
    response = _movimiento(client, admin, otro.id, "-1", "sale", lot_number="X")
    assert response.status_code == 422, response.text
    assert response.json()["code"] == "INVALID_STOCK_MOVEMENT"


def test_lot_number_en_salida_sobre_producto_sin_lotes_se_rechaza(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="5")

    response = _movimiento(client, admin, producto.id, "-1", "loss", lot_number="LOTE-X")

    assert response.status_code == 422, response.text
    assert response.json()["code"] == "INVALID_STOCK_MOVEMENT"
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("5")


def test_list_products_tiene_limite_por_defecto_y_pagina(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
) -> None:
    category_id, unit_id = _catalogo(db_session)
    db_session.add_all(
        [
            Product(
                name=f"Producto {indice:03d}",
                category_id=category_id,
                unit_id=unit_id,
                stock_quantity=Decimal("1"),
            )
            for indice in range(1, 106)
        ]
    )
    db_session.commit()

    response = client.get(f"{INV}/products", headers=admin)
    assert response.status_code == 200, response.text
    assert len(response.json()) == 100
    assert response.json()[0]["name"] == "Producto 001"

    pagina = client.get(f"{INV}/products", params={"limit": 5, "offset": 100}, headers=admin)
    assert pagina.status_code == 200, pagina.text
    assert [row["name"] for row in pagina.json()] == [
        "Producto 101",
        "Producto 102",
        "Producto 103",
        "Producto 104",
        "Producto 105",
    ]

    excedido = client.get(f"{INV}/products", params={"limit": 501}, headers=admin)
    assert excedido.status_code == 422


@pytest.mark.parametrize(
    ("query", "esperado"),
    (("100%", ["Vacuna 100%"]), ("A_B", ["Suero A_B"]), ("%", ["Vacuna 100%"])),
)
def test_busqueda_de_productos_escapa_comodines_like(
    query: str,
    esperado: list[str],
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
) -> None:
    category_id, unit_id = _catalogo(db_session)
    for nombre in ("Vacuna 100%", "Vacuna 100X", "Suero A_B", "Suero AXB"):
        _producto(db_session, category_id, unit_id, name=nombre)

    response = client.get(f"{INV}/products", params={"q": query}, headers=admin)

    assert response.status_code == 200, response.text
    assert [row["name"] for row in response.json()] == esperado


# ---------------------------------------------------------------------------
# 3) Adjuntos: nombre seguro que preserva la extensión
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("original", "esperado"),
    (
        (".pdf", "archivo.pdf"),
        ("..pdf", "archivo.pdf"),
        ("informe final.pdf", "informe_final.pdf"),
        ("foto.JPG", "foto.jpg"),
        ("sin_extension", "sin_extension"),
        ("", "adjunto"),
    ),
)
def test_safe_attachment_name_preserva_la_extension(
    original: str, esperado: str
) -> None:
    assert safe_attachment_name(original) == esperado


def test_safe_attachment_name_trunca_sin_perder_la_extension() -> None:
    nombre = safe_attachment_name("a" * 200 + ".pdf")

    assert len(nombre) == 120
    assert nombre.endswith(".pdf")
