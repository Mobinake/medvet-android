"""Inventario: CRUD, movimientos atómicos y FIFO por lotes (#15)."""

from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core import idempotency
from app.core.clinical import today_local
from app.core.inventory import _clave_fifo
from app.models.inventory import (
    INICIAL_LOT,
    InventoryCategory,
    InventoryUnit,
    Product,
    StockBatch,
    StockMovement,
)
from app.models.user import User

API = "/api/v1/inventory"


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
    min_stock: str = "0",
    active: bool = True,
    barcode: str | None = None,
) -> Product:
    producto = Product(
        name=name,
        category_id=category_id,
        unit_id=unit_id,
        stock_quantity=Decimal(stock),
        min_stock=Decimal(min_stock),
        active=active,
        barcode=barcode,
    )
    db.add(producto)
    db.commit()
    db.refresh(producto)
    return producto


def _headers(
    auth_headers: Callable[[str, str], dict[str, str]], username: str, password: str
) -> dict[str, str]:
    return auth_headers(username, password)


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
    return client.post(f"{API}/movements", json=payload, headers=headers)


def _lotes(db: Session, product_id: int) -> dict[str, Decimal]:
    rows = db.scalars(select(StockBatch).where(StockBatch.product_id == product_id)).all()
    return {row.lot_number: Decimal(row.quantity) for row in rows}


@pytest.fixture()
def admin(
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user: User,
    admin_password: str,
) -> dict[str, str]:
    return _headers(auth_headers, admin_user.username, admin_password)




def test_catalogo_categorias_y_unidades_crud(client: TestClient, admin: dict[str, str]) -> None:
    r = client.post(f"{API}/categories", json={"name": "Medicamentos"}, headers=admin)
    assert r.status_code == 201, r.text
    categoria = r.json()
    assert categoria["name"] == "Medicamentos"

    r = client.post(f"{API}/units", json={"name": "Caja"}, headers=admin)
    assert r.status_code == 201, r.text
    unidad = r.json()

    assert [c["name"] for c in client.get(f"{API}/categories", headers=admin).json()] == [
        "Medicamentos"
    ]
    assert [u["name"] for u in client.get(f"{API}/units", headers=admin).json()] == ["Caja"]

    r = client.patch(
        f"{API}/categories/{categoria['id']}",
        json={"name": "Farmacia", "description": "Insumos"},
        headers=admin,
    )
    assert r.status_code == 200 and r.json()["name"] == "Farmacia"

    r = client.post(
        f"{API}/products",
        json={"name": "Ibuprofeno", "category_id": categoria["id"], "unit_id": unidad["id"]},
        headers=admin,
    )
    assert r.status_code == 201, r.text

    # why: borrar un catálogo en uso dejaría productos huérfanos — #15.
    assert client.delete(f"{API}/categories/{categoria['id']}", headers=admin).status_code == 409
    assert client.delete(f"{API}/units/{unidad['id']}", headers=admin).status_code == 409

    r = client.delete(f"{API}/products/{r.json()['id']}", headers=admin)
    assert r.status_code == 204
    assert client.delete(f"{API}/categories/{categoria['id']}", headers=admin).status_code == 204
    assert client.delete(f"{API}/units/{unidad['id']}", headers=admin).status_code == 204


def test_categoria_inexistente_al_crear_producto(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    _, unit_id = _catalogo(db_session)
    r = client.post(
        f"{API}/products",
        json={"name": "X", "category_id": 9999, "unit_id": unit_id},
        headers=admin,
    )
    assert r.status_code == 404




def test_producto_crud_y_stock_no_editable_por_patch(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    r = client.post(
        f"{API}/products",
        json={
            "name": "Amoxicilina",
            "category_id": category_id,
            "unit_id": unit_id,
            "cost_price": "10.50",
            "sale_price": "25",
            "stock_quantity": "8",
            "min_stock": "3",
            "barcode": "  BC-10  ",
            "is_medication": True,
        },
        headers=admin,
    )
    assert r.status_code == 201, r.text
    producto = r.json()
    assert producto["stock_quantity"] == "8.00"
    assert producto["cost_price"] == "10.50"
    assert producto["barcode"] == "BC-10"
    assert producto["category_name"] == "Medicamentos"
    assert producto["unit_name"] == "Unidad"

    # why: el stock solo cambia por movimientos; PATCH debe rechazarlo — #15.
    r = client.patch(
        f"{API}/products/{producto['id']}",
        json={"stock_quantity": "99"},
        headers=admin,
    )
    assert r.status_code == 422
    assert "movimiento" in r.json()["detail"]

    r = client.patch(
        f"{API}/products/{producto['id']}",
        json={"min_stock": "5", "name": "Amoxicilina 500mg"},
        headers=admin,
    )
    assert r.status_code == 200, r.text
    assert r.json()["min_stock"] == "5.00"
    assert r.json()["name"] == "Amoxicilina 500mg"

    detalle = client.get(f"{API}/products/{producto['id']}", headers=admin).json()
    assert detalle["product"]["id"] == producto["id"]
    assert detalle["batches"] == []
    assert detalle["movements"] == []

    listado = client.get(f"{API}/products", params={"q": "500mg"}, headers=admin).json()
    assert [row["id"] for row in listado] == [producto["id"]]
    listado = client.get(f"{API}/products", params={"q": "zzz"}, headers=admin).json()
    assert listado == []


def test_barcode_unico_solo_entre_activos(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    base = {"name": "Producto", "category_id": category_id, "unit_id": unit_id}

    r = client.post(f"{API}/products", json={**base, "barcode": "BC-1"}, headers=admin)
    assert r.status_code == 201
    primero = r.json()

    r = client.post(
        f"{API}/products", json={**base, "name": "Otro", "barcode": "BC-1"}, headers=admin
    )
    assert r.status_code == 409

    assert (
        client.patch(
            f"{API}/products/{primero['id']}", json={"active": False}, headers=admin
        ).status_code
        == 200
    )
    r = client.post(
        f"{API}/products", json={**base, "name": "Otro", "barcode": "BC-1"}, headers=admin
    )
    assert r.status_code == 201, r.text
    segundo = r.json()

    # why: reactivar el barcode que otro producto activo ya ocupa debe fallar — #15.
    r = client.patch(
        f"{API}/products/{primero['id']}", json={"active": True}, headers=admin
    )
    assert r.status_code == 409
    assert (
        client.patch(
            f"{API}/products/{segundo['id']}", json={"active": False}, headers=admin
        ).status_code
        == 200
    )
    r = client.patch(
        f"{API}/products/{primero['id']}", json={"active": True}, headers=admin
    )
    assert r.status_code == 200, r.text


def test_borrar_producto_con_historial_se_bloquea(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="5")
    r = _movimiento(client, admin, producto.id, "-1", "sale")
    assert r.status_code == 201, r.text

    r = client.delete(f"{API}/products/{producto.id}", headers=admin)
    assert r.status_code == 409
    assert "desactivalo" in r.json()["detail"]




def test_entrada_sin_lote_usa_via_clasica(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="2")

    r = _movimiento(client, admin, producto.id, "5")
    assert r.status_code == 201, r.text
    assert r.json()["stock_after"] == "7.00"
    assert _lotes(db_session, producto.id) == {}

    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("7")


def test_entrada_con_lote_convierte_stock_previo_en_inicial(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="10")
    vencimiento = today_local() + timedelta(days=365)

    r = _movimiento(
        client, admin, producto.id, "5", lot_number="L-1", expiry_date=vencimiento.isoformat()
    )
    assert r.status_code == 201, r.text
    assert r.json()["stock_after"] == "15.00"

    lotes = _lotes(db_session, producto.id)
    assert lotes == {"L-1": Decimal("5"), INICIAL_LOT: Decimal("10")}

    # why: la ficha ordena lotes por vencimiento, igual que el consumo FIFO — #15.
    detalle = client.get(f"{API}/products/{producto.id}", headers=admin).json()
    assert [b["lot_number"] for b in detalle["batches"]] == ["L-1", INICIAL_LOT]
    assert detalle["batches"][0]["expiry_date"] == vencimiento.isoformat()

    # why: con trazabilidad por lotes, una entrada sin lote dejaría stock
    # fuera de los lotes y rompería el invariante — #15.
    r = _movimiento(client, admin, producto.id, "1")
    assert r.status_code == 422
    assert r.json()["code"] == "LOT_REQUIRED"

    # why: el mismo lote acumula cantidad cuando el vencimiento coincide — #15.
    r = _movimiento(
        client,
        admin,
        producto.id,
        "2",
        lot_number="L-1",
        expiry_date=vencimiento.isoformat(),
    )
    assert r.status_code == 201, r.text
    lotes = _lotes(db_session, producto.id)
    assert lotes["L-1"] == Decimal("7")
    assert lotes[INICIAL_LOT] == Decimal("10")
    batch = db_session.scalar(
        select(StockBatch).where(
            StockBatch.product_id == producto.id, StockBatch.lot_number == "L-1"
        )
    )
    assert batch is not None and batch.expiry_date == vencimiento


def test_recibir_en_lote_existente_con_otro_vencimiento_se_rechaza(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    """Pisar el vencimiento de un lote volvería vendibles unidades ya vencidas."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    hoy = today_local()
    vencido = hoy - timedelta(days=10)
    r = _movimiento(
        client,
        admin,
        producto.id,
        "3",
        lot_number="L-VIEJO",
        expiry_date=vencido.isoformat(),
    )
    assert r.status_code == 201, r.text

    r = _movimiento(
        client,
        admin,
        producto.id,
        "5",
        lot_number="L-VIEJO",
        expiry_date=(hoy + timedelta(days=365)).isoformat(),
    )
    assert r.status_code == 422, r.text
    assert r.json()["code"] == "INVALID_STOCK_MOVEMENT"
    assert "L-VIEJO" in r.json()["detail"] and vencido.isoformat() in r.json()["detail"]

    # why: el rechazo no toca el lote ni el stock: ni cantidad ni vencimiento — #15.
    batch = db_session.scalar(
        select(StockBatch).where(
            StockBatch.product_id == producto.id, StockBatch.lot_number == "L-VIEJO"
        )
    )
    assert batch is not None
    assert batch.expiry_date == vencido
    assert Decimal(batch.quantity) == Decimal("3")
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("3")
    movimientos = db_session.scalars(
        select(StockMovement).where(StockMovement.product_id == producto.id)
    ).all()
    assert len(movimientos) == 1

    # why: las unidades vencidas siguen fuera del filtro de venta — #15.
    r = _movimiento(client, admin, producto.id, "-1", "sale")
    assert r.status_code == 409
    assert r.json()["code"] == "INSUFFICIENT_STOCK"


def test_lote_sintetico_se_consume_despues_de_los_lotes_reales(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    """El stock previo sin lote no se adelanta a los lotes reales sin vencimiento."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="5")

    for lote in ("REAL-1", "REAL-2"):
        r = _movimiento(client, admin, producto.id, "2", lot_number=lote)
        assert r.status_code == 201, r.text

    detalle = client.get(f"{API}/products/{producto.id}", headers=admin).json()
    assert [b["lot_number"] for b in detalle["batches"]] == ["REAL-1", "REAL-2", INICIAL_LOT]

    # why: la venta gasta el lote real más viejo antes del sintético — #15.
    r = _movimiento(client, admin, producto.id, "-2", "sale")
    assert r.status_code == 201, r.text
    assert _lotes(db_session, producto.id) == {
        "REAL-1": Decimal("0"),
        "REAL-2": Decimal("2"),
        INICIAL_LOT: Decimal("5"),
    }


@pytest.mark.parametrize("barcode", (123, False, 1.5))
def test_barcode_con_tipo_invalido_es_422_y_no_se_vuelve_null(
    client: TestClient, db_session: Session, admin: dict[str, str], barcode: object
) -> None:
    """`mode="before"` no debe romper ni convertir en null un barcode mal tipado."""
    category_id, unit_id = _catalogo(db_session)
    r = client.post(
        f"{API}/products",
        json={
            "name": "Producto",
            "category_id": category_id,
            "unit_id": unit_id,
            "barcode": barcode,
        },
        headers=admin,
    )

    assert r.status_code == 422, r.text
    assert any("barcode" in str(error["loc"]) for error in r.json()["detail"])


def test_barcode_de_texto_se_limpia_y_vacio_queda_en_null(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    base = {"name": "Producto", "category_id": category_id, "unit_id": unit_id}

    r = client.post(f"{API}/products", json={**base, "barcode": "  abc  "}, headers=admin)
    assert r.status_code == 201, r.text
    assert r.json()["barcode"] == "abc"

    r = client.post(f"{API}/products", json={**base, "barcode": "   "}, headers=admin)
    assert r.status_code == 201, r.text
    assert r.json()["barcode"] is None


def test_entrada_sin_lote_sobre_producto_sin_lotes_no_crea_lotes(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    assert _movimiento(client, admin, producto.id, "3").status_code == 201
    assert _lotes(db_session, producto.id) == {}
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("3")




def test_fifo_multilote_consume_por_vencimiento_y_deja_sin_fecha_al_final(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    hoy = today_local()

    for lote, dias, cantidad in (
        ("VENCE-60", 60, "5"),
        ("VENCE-10", 10, "4"),
        ("SIN-FECHA", None, "3"),
    ):
        extra = {} if dias is None else {"expiry_date": (hoy + timedelta(days=dias)).isoformat()}
        r = _movimiento(client, admin, producto.id, cantidad, lot_number=lote, **extra)
        assert r.status_code == 201, r.text

    r = _movimiento(client, admin, producto.id, "-6", "sale")
    assert r.status_code == 201, r.text
    assert r.json()["stock_after"] == "6.00"
    assert _lotes(db_session, producto.id) == {
        "VENCE-10": Decimal("0"),
        "VENCE-60": Decimal("3"),
        "SIN-FECHA": Decimal("3"),
    }

    # why: sin vencimiento va al final del FIFO; VENCE-60 cubre la venta — #15.
    r = _movimiento(client, admin, producto.id, "-3", "sale")
    assert r.status_code == 201, r.text
    assert _lotes(db_session, producto.id) == {
        "VENCE-10": Decimal("0"),
        "VENCE-60": Decimal("0"),
        "SIN-FECHA": Decimal("3"),
    }
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("3")


def test_venta_excluye_lotes_vencidos_y_perdida_los_consume(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    hoy = today_local()

    r = _movimiento(
        client,
        admin,
        producto.id,
        "3",
        lot_number="VENCIDO",
        expiry_date=(hoy - timedelta(days=10)).isoformat(),
    )
    assert r.status_code == 201, r.text
    r = _movimiento(
        client,
        admin,
        producto.id,
        "5",
        lot_number="FRESCO",
        expiry_date=(hoy + timedelta(days=365)).isoformat(),
    )
    assert r.status_code == 201, r.text

    # why: una venta no despacha vencidos, solo consume el lote fresco — #15.
    r = _movimiento(client, admin, producto.id, "-2", "sale")
    assert r.status_code == 201, r.text
    assert r.json()["stock_after"] == "6.00"
    assert _lotes(db_session, producto.id) == {
        "VENCIDO": Decimal("3"),
        "FRESCO": Decimal("3"),
    }

    # why: hay stock total (6) pero solo 3 frescos; la venta de 4 debe rechazarse — #15.
    r = _movimiento(client, admin, producto.id, "-4", "sale")
    assert r.status_code == 409
    assert r.json()["code"] == "INSUFFICIENT_STOCK"
    assert _lotes(db_session, producto.id) == {
        "VENCIDO": Decimal("3"),
        "FRESCO": Decimal("3"),
    }
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("6")
    movimientos = db_session.scalars(
        select(StockMovement).where(StockMovement.product_id == producto.id)
    ).all()
    assert len(movimientos) == 3

    # why: la pérdida sí puede retirar el lote vencido con el FIFO original — #15.
    r = _movimiento(client, admin, producto.id, "-2", "loss")
    assert r.status_code == 201, r.text
    assert _lotes(db_session, producto.id) == {
        "VENCIDO": Decimal("1"),
        "FRESCO": Decimal("3"),
    }


def test_stock_negativo_rechazado_sin_dejar_rastro(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="3")

    r = _movimiento(client, admin, producto.id, "-4", "sale")
    assert r.status_code == 409
    assert r.json()["code"] == "INSUFFICIENT_STOCK"
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("3")
    assert (
        db_session.scalars(
            select(StockMovement).where(StockMovement.product_id == producto.id)
        ).all()
        == []
    )


def test_check_constraint_de_db_prohibe_stock_negativo(
    db_session: Session,
) -> None:
    """Backstop de la DB: ni un UPDATE directo puede dejar el stock en negativo."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="3")

    with pytest.raises(IntegrityError):
        db_session.execute(
            update(Product)
            .where(Product.id == producto.id)
            .values(stock_quantity=Decimal("-1"))
        )
        db_session.commit()
    db_session.rollback()

    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("3")


@pytest.mark.parametrize(
    ("cantidad", "tipo"),
    (("-1", "entry"), ("1", "sale"), ("1", "loss"), ("0", "adjustment")),
)
def test_signo_invalido_por_tipo(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
    cantidad: str,
    tipo: str,
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="10")
    r = _movimiento(client, admin, producto.id, cantidad, tipo)
    assert r.status_code == 422
    assert r.json()["code"] == "INVALID_STOCK_MOVEMENT"


def test_movimiento_producto_inexistente(client: TestClient, admin: dict[str, str]) -> None:
    r = _movimiento(client, admin, 9999, "1")
    assert r.status_code == 404


def test_idempotencia_de_movimiento(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="0")
    payload = {"product_id": producto.id, "quantity": "4", "movement_type": "entry"}
    headers = {**admin, "Idempotency-Key": "mov-1"}

    primero = client.post(f"{API}/movements", json=payload, headers=headers)
    segundo = client.post(f"{API}/movements", json=payload, headers=headers)
    assert primero.status_code == 201 and segundo.status_code == 201
    assert primero.json()["id"] == segundo.json()["id"]

    movimientos = db_session.scalars(
        select(StockMovement).where(StockMovement.product_id == producto.id)
    ).all()
    assert len(movimientos) == 1
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("4")


def test_movimiento_con_la_clave_confirmada_por_otro_hilo_devuelve_el_201_original(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
    replay_ciego: Callable[[int], None],
) -> None:
    """Carrera de la #74: el hilo que pierde no revalida el stock con datos viejos.

    Sin el replay posterior a `lock_product`, el reintento de una venta de 6
    sobre stock 10 lo validaba contra el stock que el otro hilo todavía no había
    descontado y respondía 409 INSUFFICIENT_STOCK.
    """
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="10")
    headers = {**admin, "Idempotency-Key": "mov-carrera-1"}

    primero = _movimiento(client, headers, producto.id, "-6", "sale")
    assert primero.status_code == 201, primero.text

    replay_ciego(1)
    reintento = _movimiento(client, headers, producto.id, "-6", "sale")

    assert reintento.status_code == 201, reintento.text
    assert reintento.json() == primero.json()
    movimientos = db_session.scalars(
        select(StockMovement).where(StockMovement.product_id == producto.id)
    ).all()
    assert len(movimientos) == 1
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("4")


def test_alta_de_producto_reintentable_con_la_misma_clave(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    payload = {"name": "Producto reintento", "category_id": category_id, "unit_id": unit_id}
    headers = {**admin, "Idempotency-Key": "alta-producto-reintento"}

    primero = client.post(f"{API}/products", json=payload, headers=headers)
    segundo = client.post(f"{API}/products", json=payload, headers=headers)

    assert primero.status_code == 201, primero.text
    assert segundo.status_code == 201, segundo.text
    assert segundo.json()["id"] == primero.json()["id"]
    assert len(db_session.scalars(select(Product)).all()) == 1


def test_alta_de_producto_y_clave_se_confirman_juntas(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Si falla el registro de la clave, el alta no queda confirmada a medias."""
    category_id, unit_id = _catalogo(db_session)
    payload = {"name": "Producto atómico", "category_id": category_id, "unit_id": unit_id}

    def _falla(*args, **kwargs):
        raise RuntimeError("falla simulada al registrar la clave")

    monkeypatch.setattr(idempotency, "remember", _falla)
    with pytest.raises(RuntimeError):
        client.post(
            f"{API}/products",
            json=payload,
            headers={**admin, "Idempotency-Key": "alta-producto-atomica"},
        )

    db_session.rollback()
    assert db_session.scalars(select(Product)).all() == []


def test_movimiento_y_clave_se_confirman_juntos(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Si falla el registro de la clave, el movimiento no se aplicó."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="10")
    payload = {"product_id": producto.id, "quantity": "5", "movement_type": "entry"}

    def _falla(*args, **kwargs):
        raise RuntimeError("falla simulada al registrar la clave")

    monkeypatch.setattr(idempotency, "remember", _falla)
    with pytest.raises(RuntimeError):
        client.post(
            f"{API}/movements",
            json=payload,
            headers={**admin, "Idempotency-Key": "mov-atomico"},
        )

    db_session.rollback()
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("10")
    assert (
        db_session.scalars(
            select(StockMovement).where(StockMovement.product_id == producto.id)
        ).all()
        == []
    )


def test_ficha_devuelve_solo_ultimos_50_movimientos_y_lotes_activos(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="2")
    for _ in range(55):
        db_session.add(
            StockMovement(
                product_id=producto.id,
                quantity=Decimal("1"),
                movement_type="entry",
                date=datetime.now(UTC),
            )
        )
    db_session.add_all(
        [
            StockBatch(product_id=producto.id, lot_number="CON-STOCK", quantity=Decimal("2")),
            StockBatch(product_id=producto.id, lot_number="AGOTADO", quantity=Decimal("0")),
        ]
    )
    db_session.commit()

    detalle = client.get(f"{API}/products/{producto.id}", headers=admin).json()
    assert len(detalle["movements"]) == 50
    ids = [row["id"] for row in detalle["movements"]]
    assert ids == sorted(ids, reverse=True)
    assert [b["lot_number"] for b in detalle["batches"]] == ["CON-STOCK"]


def test_alertas_stock_bajo_y_proximos_a_vencer(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    bajo = _producto(
        db_session, category_id, unit_id, name="Bajo", stock="2", min_stock="5"
    )
    _producto(db_session, category_id, unit_id, name="Ok", stock="10", min_stock="5")
    _producto(
        db_session,
        category_id,
        unit_id,
        name="Inactivo bajo",
        stock="0",
        min_stock="5",
        active=False,
    )

    hoy = today_local()
    r = _movimiento(
        client,
        admin,
        bajo.id,
        "2",
        lot_number="POR-VENCER",
        expiry_date=(hoy + timedelta(days=10)).isoformat(),
    )
    assert r.status_code == 201, r.text
    # why: el lote por vencer vive en otro producto activo sin stock bajo — #15.
    otro = _producto(db_session, category_id, unit_id, name="Otro", stock="10")
    for lote, dias, cantidad in (
        ("VENCIDO", -3, "1"),
        ("LEJOS", 100, "5"),
        ("SIN-FECHA", None, "1"),
    ):
        extra = {} if dias is None else {"expiry_date": (hoy + timedelta(days=dias)).isoformat()}
        r = _movimiento(client, admin, otro.id, cantidad, lot_number=lote, **extra)
        assert r.status_code == 201, r.text

    alertas = client.get(f"{API}/alerts", headers=admin).json()
    assert [row["name"] for row in alertas["low_stock"]] == ["Bajo"]

    lotes_alerta = {row["lot_number"]: row for row in alertas["expiring_batches"]}
    assert set(lotes_alerta) == {"POR-VENCER", "VENCIDO"}
    assert lotes_alerta["VENCIDO"]["expired_days"] == 3
    assert lotes_alerta["VENCIDO"]["days_remaining"] == 0
    assert lotes_alerta["POR-VENCER"]["days_remaining"] == 10
    assert lotes_alerta["POR-VENCER"]["expired_days"] == 0
    assert lotes_alerta["POR-VENCER"]["quantity"] == "2.00"




def test_export_csv_utf8_bom_y_filtros(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    category_id, unit_id = _catalogo(db_session)
    _producto(db_session, category_id, unit_id, name="Amoxicilina")
    _producto(db_session, category_id, unit_id, name="Vitamina C")
    _producto(db_session, category_id, unit_id, name="Inactiva", active=False)

    r = client.get(f"{API}/products/export", headers=admin)
    assert r.status_code == 200
    assert r.content.startswith("\ufeff".encode())
    assert r.headers["content-type"].startswith("text/csv")
    assert "Amoxicilina" in r.text and "Vitamina C" in r.text
    assert "Inactiva" not in r.text

    r = client.get(f"{API}/products/export", params={"q": "Amoxi"}, headers=admin)
    assert "Amoxicilina" in r.text
    assert "Vitamina C" not in r.text

    r = client.get(
        f"{API}/products/export", params={"category_id": category_id}, headers=admin
    )
    assert "Amoxicilina" in r.text and "Vitamina C" in r.text

    r = client.get(
        f"{API}/products/export", params={"active": "false"}, headers=admin
    )
    assert "Inactiva" in r.text
    assert "Amoxicilina" not in r.text




def test_inventario_requiere_permiso(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    vet = _headers(auth_headers, vet_user.username, vet_password)
    oficina = _headers(auth_headers, oficina_user.username, oficina_password)

    assert client.get(f"{API}/products").status_code == 401
    assert client.get(f"{API}/products", headers=vet).status_code == 403
    assert client.get(f"{API}/products", headers=oficina).status_code == 200
    assert client.get(f"{API}/alerts", headers=vet).status_code == 403
    assert client.get(f"{API}/alerts", headers=oficina).status_code == 200


def test_entrada_con_lote_inicial_no_duplica_el_lote_sintetico(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    """El stock previo se suma al lote `INICIAL-SIN-LOTE`, no crea un segundo (#79)."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="10")

    r = _movimiento(client, admin, producto.id, "5", lot_number=INICIAL_LOT)
    assert r.status_code == 201, r.text
    assert r.json()["stock_after"] == "15.00"

    # why: dos filas con el mismo `lot_number` violan
    # uq_stock_batches_product_lot y la entrada terminaba en 409 — #79.
    assert _lotes(db_session, producto.id) == {INICIAL_LOT: Decimal("15")}
    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("15")


def test_lote_inicial_no_acepta_vencimiento(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    """El lote sintético representa stock sin vencimiento: darle fecha lo vencería."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="2")

    r = _movimiento(
        client,
        admin,
        producto.id,
        "1",
        lot_number=INICIAL_LOT,
        expiry_date=(today_local() + timedelta(days=30)).isoformat(),
    )
    assert r.status_code == 422, r.text
    assert r.json()["code"] == "INVALID_STOCK_MOVEMENT"
    assert _lotes(db_session, producto.id) == {}


def test_borrados_devuelven_409_si_el_commit_choca_con_una_fk(
    client: TestClient,
    db_session: Session,
    admin: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Un producto/lote concurrente entre el COUNT y el commit es 409, no 500 (#79)."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id)

    def _choque(_self: Session) -> None:
        raise IntegrityError("DELETE", {}, Exception("FOREIGN KEY constraint failed"))

    monkeypatch.setattr(Session, "commit", _choque)
    try:
        for url in (
            f"{API}/categories/{category_id}",
            f"{API}/units/{unit_id}",
            f"{API}/products/{producto.id}",
        ):
            r = client.delete(url, headers=admin)
            assert r.status_code == 409, r.text
    finally:
        monkeypatch.undo()

    # why: el rollback no puede dejar el catálogo borrado a medias — #79.
    assert db_session.get(InventoryCategory, category_id) is not None
    assert db_session.get(InventoryUnit, unit_id) is not None
    assert db_session.get(Product, producto.id) is not None


def test_stock_por_patch_devuelve_code_invalid_stock_movement(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    """El cliente Android discrimina por `code`, no por el detalle (#79)."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="3")

    r = client.patch(
        f"{API}/products/{producto.id}", json={"stock_quantity": "99"}, headers=admin
    )
    assert r.status_code == 422, r.text
    assert r.json()["code"] == "INVALID_STOCK_MOVEMENT"

    db_session.refresh(producto)
    assert Decimal(producto.stock_quantity) == Decimal("3")


def test_timestamps_de_inventario_salen_en_iso_utc(
    client: TestClient, db_session: Session, admin: dict[str, str]
) -> None:
    """Room ordena por string ISO: sin sufijo `Z` el orden cambia entre motores (#79)."""
    category_id, unit_id = _catalogo(db_session)
    producto = _producto(db_session, category_id, unit_id, stock="4")

    r = _movimiento(client, admin, producto.id, "2", lot_number="L-ISO")
    assert r.status_code == 201, r.text
    assert r.json()["date"].endswith("Z")
    assert "+00:00" not in r.json()["date"]

    detalle = client.get(f"{API}/products/{producto.id}", headers=admin).json()
    for valor in (
        detalle["product"]["created_at"],
        detalle["product"]["updated_at"],
        detalle["batches"][0]["created_at"],
        detalle["movements"][0]["date"],
    ):
        assert valor.endswith("Z"), valor
        assert "+00:00" not in valor


def test_clave_fifo_normaliza_naive_y_aware() -> None:
    """Un lote releído de SQLite (naive) y uno en memoria (aware) deben ordenarse."""
    naive = StockBatch(
        product_id=1,
        lot_number="L-NAIVE",
        quantity=Decimal("1"),
        created_at=datetime(2026, 1, 1, 12, 0),
    )
    aware = StockBatch(
        product_id=1,
        lot_number="L-AWARE",
        quantity=Decimal("1"),
        created_at=datetime(2026, 1, 1, 15, 0, tzinfo=UTC),
    )

    ordenados = sorted([aware, naive], key=_clave_fifo)
    assert [row.lot_number for row in ordenados] == ["L-NAIVE", "L-AWARE"]
