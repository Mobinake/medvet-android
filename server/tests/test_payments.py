from collections.abc import Callable
from datetime import date, timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.v1 import payments as payments_api
from app.core import idempotency
from app.core.clinical import today_local
from app.models.animal import Animal
from app.models.client import Client
from app.models.invoicing import Invoice, InvoiceSerie
from app.models.payment import Payment, PaymentMethod, PaymentRegister
from app.models.service import (
    ConsultationType,
    Exam,
    ExamCategory,
    ExamName,
    Vaccine,
    VaccineType,
)
from app.schemas.payments import PaymentIn

API = "/api/v1"


def _cliente(db: Session, nombre: str = "Ana Pérez", cedula: str = "") -> Client:
    cliente = Client(name=nombre, cedula=cedula, street="Av. Siempre 123", city="Asunción")
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    return cliente


def _animal(
    db: Session, owner_id: int, catalog_refs: dict[str, int], nombre: str = "Bidu"
) -> Animal:
    animal = Animal(
        owner_id=owner_id,
        specie_id=catalog_refs["specie_id"],
        breed_id=catalog_refs["breed_id"],
        color_id=catalog_refs["color_id"],
        name=nombre,
    )
    db.add(animal)
    db.commit()
    db.refresh(animal)
    return animal


def _tipo_vacuna(db: Session, precio: str = "100.00") -> VaccineType:
    tipo = VaccineType(name="Antirrábica", price=Decimal(precio), booster_frequency="1y")
    db.add(tipo)
    db.commit()
    db.refresh(tipo)
    return tipo


def _vacuna(
    db: Session,
    animal_id: int,
    tipo_id: int,
    *,
    fecha: date | None = None,
    costo: str | None = None,
) -> Vaccine:
    vacuna = Vaccine(
        animal_id=animal_id,
        vaccine_type_id=tipo_id,
        date=fecha or today_local(),
        service_cost=Decimal(costo) if costo is not None else None,
    )
    db.add(vacuna)
    db.commit()
    db.refresh(vacuna)
    return vacuna


def _examen(
    db: Session,
    animal_id: int,
    precios: tuple[str, ...] = ("80.00", "20.00"),
    *,
    fecha: date | None = None,
) -> Exam:
    categoria = ExamCategory(name="Laboratorio")
    db.add(categoria)
    db.commit()
    db.refresh(categoria)
    nombres = []
    for indice, precio in enumerate(precios, start=1):
        nombre = ExamName(
            name=f"Examen {indice} {precio}", price=Decimal(precio), category_id=categoria.id
        )
        db.add(nombre)
        db.commit()
        db.refresh(nombre)
        nombres.append(nombre)
    examen = Exam(
        animal_id=animal_id,
        date=fecha or today_local(),
        exam_type="collect",
        service_cost=None,
    )
    examen.exam_names = nombres
    db.add(examen)
    db.commit()
    db.refresh(examen)
    return examen


def _consulta(db: Session, animal_id: int, precio: str = "150.00") -> ConsultationType:
    tipo = ConsultationType(name=f"Consulta {precio}", price=Decimal(precio))
    db.add(tipo)
    db.commit()
    db.refresh(tipo)
    return tipo


def _metodo(db: Session, nombre: str = "Efectivo") -> PaymentMethod:
    metodo = PaymentMethod(name=nombre)
    db.add(metodo)
    db.commit()
    db.refresh(metodo)
    return metodo


def _serie(
    db: Session,
    *,
    timbrado: str = "12345678",
    serie: str = "001-001",
    nombre: str = "Principal",
    inicio: int = 1,
    desde: date | None = None,
    hasta: date | None = None,
    activa: bool = True,
) -> InvoiceSerie:
    hoy = today_local()
    fila = InvoiceSerie(
        timbrado=timbrado,
        serie=serie,
        name=nombre,
        start_number=inicio,
        current_number=inicio,
        valid_from=desde or hoy - timedelta(days=30),
        valid_until=hasta or hoy + timedelta(days=30),
        active=activa,
    )
    db.add(fila)
    db.commit()
    db.refresh(fila)
    return fila


@pytest.fixture()
def escenario(db_session: Session, catalog_refs: dict[str, int]) -> dict[str, int]:
    """Cliente, animal, tipo de vacuna, método y serie vigente listos para cobrar."""
    cliente = _cliente(db_session, cedula="1234567")
    animal = _animal(db_session, cliente.id, catalog_refs)
    tipo = _tipo_vacuna(db_session)
    metodo = _metodo(db_session)
    serie = _serie(db_session)
    return {
        "client_id": cliente.id,
        "animal_id": animal.id,
        "vaccine_type_id": tipo.id,
        "method_id": metodo.id,
        "serie_id": serie.id,
    }


def _headers(auth_headers: Callable[[str, str], dict[str, str]], usuario: str, password: str):
    return auth_headers(usuario, password)


def _post_pago(
    client: TestClient,
    headers: dict[str, str],
    service_ids: list[int],
    *,
    installment: int = 1,
    discount: str | None = None,
    note: str = "",
    payments: list[dict] | None = None,
    key: str | None = None,
):
    body: dict = {"service_ids": service_ids, "installment": installment, "note": note}
    if discount is not None:
        body["discount_or_increase"] = discount
    if payments:
        body["payments"] = payments
    extra = {"Idempotency-Key": key} if key else None
    return client.post(f"{API}/payments", json=body, headers={**headers, **(extra or {})})


def test_unpaid_lista_costo_de_catalogo_y_excluye_pagados(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    examen = _examen(db_session, escenario["animal_id"])
    gratis = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="0.00"
    )
    facturado = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="50.00"
    )
    factura = Invoice(
        serie_id=escenario["serie_id"],
        number="001-001-0000099",
        date=today_local(),
        client_id=escenario["client_id"],
        client_name="Ana Pérez",
        total_amount=Decimal("50.00"),
    )
    db_session.add(factura)
    db_session.commit()
    facturado.invoice_id = factura.id
    db_session.commit()

    response = client.get(f"{API}/payments/unpaid", headers=headers)

    assert response.status_code == 200, response.text
    ids = {fila["service_id"] for fila in response.json()}
    assert ids == {vacuna.id, examen.id}
    assert gratis.id not in ids
    assert facturado.id not in ids
    costos = {fila["service_id"]: fila["service_cost"] for fila in response.json()}
    assert costos[vacuna.id] == "100.00"
    # why: el examen collect no tiene costo congelado, se calcula del catálogo — #13.
    assert costos[examen.id] == "100.00"


def test_unpaid_incluye_cobro_parcial_y_excluye_cobro_completo(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    parcial = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="200.00"
    )
    completo = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    registro_parcial = PaymentRegister(
        installment=2, total=Decimal("200.00"), installment_value=Decimal("100.00")
    )
    registro_completo = PaymentRegister(
        installment=1, total=Decimal("100.00"), installment_value=Decimal("100.00")
    )
    db_session.add_all([registro_parcial, registro_completo])
    db_session.commit()
    db_session.add(
        Payment(
            payment_register_id=registro_parcial.id,
            payment_method_id=escenario["method_id"],
            date=today_local(),
        )
    )
    db_session.add(
        Payment(
            payment_register_id=registro_completo.id,
            payment_method_id=escenario["method_id"],
            date=today_local(),
        )
    )
    parcial.payment_id = registro_parcial.id
    completo.payment_id = registro_completo.id
    db_session.commit()

    response = client.get(f"{API}/payments/unpaid", headers=headers)

    assert response.status_code == 200, response.text
    filas = {fila["service_id"]: fila for fila in response.json()}
    assert set(filas) == {parcial.id}
    assert filas[parcial.id]["installment"] == 2
    assert filas[parcial.id]["paid_installments"] == 1


def test_unpaid_filtra_por_cliente_y_fecha(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    viejo = today_local() - timedelta(days=40)
    _vacuna(db_session, escenario["animal_id"], escenario["vaccine_type_id"], fecha=viejo)

    otro_cliente = _cliente(db_session, "Otro Dueño")
    otro_animal = _animal(db_session, otro_cliente.id, catalog_refs, nombre="Michi")
    ajeno = _vacuna(
        db_session, otro_animal.id, escenario["vaccine_type_id"], fecha=today_local()
    )

    por_cliente = client.get(
        f"{API}/payments/unpaid", params={"client_id": otro_cliente.id}, headers=headers
    )
    assert por_cliente.status_code == 200, por_cliente.text
    assert [fila["service_id"] for fila in por_cliente.json()] == [ajeno.id]

    por_fecha = client.get(
        f"{API}/payments/unpaid",
        params={"date_from": (today_local() - timedelta(days=1)).isoformat()},
        headers=headers,
    )
    assert por_fecha.status_code == 200, por_fecha.text
    assert ajeno.id in {fila["service_id"] for fila in por_fecha.json()}
    desde = (today_local() - timedelta(days=1)).isoformat()
    assert all(fila["date"] >= desde for fila in por_fecha.json())


def test_crear_cobro_emite_factura_lineas_y_servicios_marcados(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    examen = _examen(db_session, escenario["animal_id"])

    response = _post_pago(
        client,
        headers,
        [vacuna.id, examen.id],
        installment=3,
        payments=[
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    )

    assert response.status_code == 201, response.text
    cuerpo = response.json()
    assert cuerpo["total"] == "200.00"
    assert cuerpo["installment_value"] == "66.67"
    assert sum(Decimal(valor) for valor in cuerpo["installment_values"]) == Decimal("200.00")
    assert cuerpo["invoice_pending_timbrado"] is False
    assert cuerpo["fully_paid"] is False
    assert cuerpo["client_id"] == escenario["client_id"]

    factura = cuerpo["invoice"]
    assert factura["number"] == "001-001-0000001"
    assert factura["total_amount"] == "200.00"
    assert factura["payment_method"] == "cash"
    assert len(factura["lines"]) == 2
    assert sum(Decimal(linea["total_price"]) for linea in factura["lines"]) == Decimal("200.00")

    serie = db_session.get(InvoiceSerie, escenario["serie_id"])
    assert serie.current_number == 2

    db_session.refresh(vacuna)
    db_session.refresh(examen)
    assert vacuna.payment_id == cuerpo["id"]
    assert vacuna.invoice_id == factura["id"]
    assert examen.invoice_id == factura["id"]
    assert vacuna.paid is False

    detalle = client.get(f"{API}/payments/{cuerpo['id']}", headers=headers)
    assert detalle.status_code == 200, detalle.text
    assert detalle.json()["invoice"]["number"] == factura["number"]


def test_factura_usa_el_dia_de_facturacion_de_la_clinica(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Con el reloj del server atrasado, la factura no se sale de la vigencia."""
    headers = _headers(auth_headers, admin_user.username, admin_password)
    dia_clinica = today_local() + timedelta(days=1)
    serie = db_session.get(InvoiceSerie, escenario["serie_id"])
    assert serie is not None
    # why: la serie elegida rige desde el día de la clínica; si la factura se
    # fechara con el reloj del server quedaría fuera de la vigencia — #13
    serie.valid_from = dia_clinica
    db_session.commit()
    monkeypatch.setattr(payments_api, "today_local", lambda: dia_clinica)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    response = _post_pago(
        client,
        headers,
        [vacuna.id],
        payments=[
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    )

    assert response.status_code == 201, response.text
    factura = response.json()["invoice"]
    assert factura["date"] == dia_clinica.isoformat()
    guardada = db_session.scalar(select(Invoice).where(Invoice.id == factura["id"]))
    assert guardada is not None and guardada.date == dia_clinica


def test_cuotas_con_residuo_en_la_ultima(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    response = _post_pago(client, headers, [vacuna.id], installment=3)

    assert response.status_code == 201, response.text
    assert response.json()["installment_values"] == ["33.33", "33.33", "33.34"]
    assert response.json()["installment_value"] == "33.33"


def test_cobro_con_descuento_emite_linea_negativa(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    response = _post_pago(client, headers, [vacuna.id], discount="-10.00")

    assert response.status_code == 201, response.text
    cuerpo = response.json()
    assert cuerpo["total"] == "90.00"
    assert cuerpo["discount_or_increase"] == "-10.00"
    lineas = {linea["description"]: linea for linea in cuerpo["invoice"]["lines"]}
    assert lineas["Descuento/Recargo"]["total_price"] == "-10.00"
    assert cuerpo["invoice"]["total_amount"] == "90.00"


def test_cobro_rechaza_descuento_mayor_al_total(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    response = _post_pago(client, headers, [vacuna.id], discount="-100.01")

    assert response.status_code == 422, response.text
    assert response.json()["code"] == "PAYMENT_INVALID"
    assert db_session.scalar(select(PaymentRegister).where(PaymentRegister.total > 0)) is None


def test_cobro_rechaza_servicios_de_clientes_distintos(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    propio = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    otro_cliente = _cliente(db_session, "Otro Dueño")
    otro_animal = _animal(db_session, otro_cliente.id, catalog_refs, nombre="Michi")
    ajeno = _vacuna(db_session, otro_animal.id, escenario["vaccine_type_id"], costo="100.00")

    response = _post_pago(client, headers, [propio.id, ajeno.id])

    assert response.status_code == 422, response.text
    assert "mismo cliente" in response.json()["detail"]
    assert db_session.scalar(select(PaymentRegister)) is None


def test_cobro_rechaza_servicio_ya_cobrado(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    primero = _post_pago(client, headers, [vacuna.id])
    assert primero.status_code == 201, primero.text

    segundo = _post_pago(client, headers, [vacuna.id])

    assert segundo.status_code == 409, segundo.text
    assert segundo.json()["code"] == "PAYMENT_ALREADY_SETTLED"
    assert len(db_session.scalars(select(PaymentRegister)).all()) == 1


def test_cobro_sin_serie_vigente_no_registra_nada(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    cliente = _cliente(db_session)
    animal = _animal(db_session, cliente.id, catalog_refs)
    tipo = _tipo_vacuna(db_session)
    _serie(db_session, desde=today_local() + timedelta(days=5))
    vacuna = _vacuna(db_session, animal.id, tipo.id, costo="100.00")

    response = _post_pago(client, headers, [vacuna.id])

    assert response.status_code == 409, response.text
    assert response.json()["code"] == "INVOICING_NO_SERIE"
    assert db_session.scalar(select(PaymentRegister)) is None
    db_session.refresh(vacuna)
    assert vacuna.payment_id is None
    assert vacuna.invoice_id is None


def test_cobro_con_timbrado_placeholder_registra_sin_factura(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    cliente = _cliente(db_session)
    animal = _animal(db_session, cliente.id, catalog_refs)
    tipo = _tipo_vacuna(db_session)
    _serie(db_session, timbrado="00000000", nombre="Placeholder")
    vacuna = _vacuna(db_session, animal.id, tipo.id, costo="100.00")

    response = _post_pago(client, headers, [vacuna.id])

    assert response.status_code == 201, response.text
    cuerpo = response.json()
    assert cuerpo["invoice"] is None
    assert cuerpo["invoice_pending_timbrado"] is True
    assert db_session.scalar(select(Invoice)) is None
    db_session.refresh(vacuna)
    assert vacuna.payment_id == cuerpo["id"]
    assert vacuna.invoice_id is None


def test_patch_registra_cuotas_pendientes_y_bloquea_importes(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    creado = _post_pago(
        client,
        headers,
        [vacuna.id],
        installment=2,
        payments=[
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    )
    assert creado.status_code == 201, creado.text
    registro_id = creado.json()["id"]
    assert creado.json()["fully_paid"] is False

    alterado = client.patch(
        f"{API}/payments/{registro_id}", json={"total": "1.00"}, headers=headers
    )
    assert alterado.status_code == 422, alterado.text

    segunda = client.patch(
        f"{API}/payments/{registro_id}",
        json={
            "note": "Segunda cuota cobrada",
            "payments": [
                {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
            ],
        },
        headers=headers,
    )
    assert segunda.status_code == 200, segunda.text
    assert segunda.json()["fully_paid"] is True
    assert segunda.json()["note"] == "Segunda cuota cobrada"

    exceso = client.patch(
        f"{API}/payments/{registro_id}",
        json={
            "payments": [
                {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
            ]
        },
        headers=headers,
    )
    assert exceso.status_code == 422, exceso.text
    assert exceso.json()["code"] == "PAYMENT_INVALID"

    db_session.refresh(vacuna)
    assert vacuna.paid is True


def test_patch_de_cuotas_es_reintentable_con_idempotency_key(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    """Un PATCH de cuotas reintentado con la misma clave no agrega otra fila."""
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    creado = _post_pago(
        client,
        headers,
        [vacuna.id],
        installment=3,
        payments=[
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    )
    assert creado.status_code == 201, creado.text
    registro_id = creado.json()["id"]

    cuota = {
        "note": "Segunda cuota",
        "payments": [
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    }
    clave = {**headers, "Idempotency-Key": "cuota-2-idempotente"}

    primera = client.patch(f"{API}/payments/{registro_id}", json=cuota, headers=clave)
    reintento = client.patch(f"{API}/payments/{registro_id}", json=cuota, headers=clave)

    assert primera.status_code == 200, primera.text
    assert reintento.status_code == 200, reintento.text
    assert reintento.json() == primera.json()
    filas = db_session.scalars(
        select(Payment).where(Payment.payment_register_id == registro_id)
    ).all()
    assert len(filas) == 2  # la inicial + una sola copia de la segunda
    assert primera.json()["fully_paid"] is False

    # Una cuota genuinamente nueva usa otra clave y sí se registra.
    tercera = client.patch(
        f"{API}/payments/{registro_id}",
        json={
            "payments": [
                {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
            ]
        },
        headers={**headers, "Idempotency-Key": "cuota-3-idempotente"},
    )
    assert tercera.status_code == 200, tercera.text
    assert tercera.json()["fully_paid"] is True


def test_idempotencia_no_duplica_cobro_ni_consume_numero(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    clave = "cobro-idempotente-1"

    primero = _post_pago(client, headers, [vacuna.id], key=clave)
    segundo = _post_pago(client, headers, [vacuna.id], key=clave)

    assert primero.status_code == 201, primero.text
    assert segundo.status_code == 201, segundo.text
    assert segundo.json()["id"] == primero.json()["id"]
    assert len(db_session.scalars(select(PaymentRegister)).all()) == 1
    serie = db_session.scalar(
        select(InvoiceSerie).where(InvoiceSerie.id == escenario["serie_id"])
    )
    assert serie.current_number == 2


def test_series_crud_y_numeracion_monotonica(
    client: TestClient,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    hoy = today_local()
    alta = client.post(
        f"{API}/invoicing/series",
        json={
            "timbrado": "87654321",
            "serie": "002-001",
            "name": "Sucursal",
            "start_number": 5,
            "valid_from": (hoy - timedelta(days=1)).isoformat(),
            "valid_until": (hoy + timedelta(days=1)).isoformat(),
        },
        headers=headers,
    )
    assert alta.status_code == 201, alta.text
    serie = alta.json()
    assert serie["current_number"] == 5
    assert serie["is_placeholder"] is False

    duplicada = client.post(
        f"{API}/invoicing/series",
        json={
            "timbrado": "87654321",
            "serie": "002-002",
            "name": "Otra",
            "start_number": 1,
            "valid_from": hoy.isoformat(),
            "valid_until": (hoy + timedelta(days=1)).isoformat(),
        },
        headers=headers,
    )
    assert duplicada.status_code == 409, duplicada.text

    vigencia = client.post(
        f"{API}/invoicing/series",
        json={
            "timbrado": "11112222",
            "serie": "003-001",
            "name": "Rota",
            "start_number": 1,
            "valid_from": hoy.isoformat(),
            "valid_until": (hoy - timedelta(days=1)).isoformat(),
        },
        headers=headers,
    )
    assert vigencia.status_code == 422, vigencia.text

    retroceso = client.patch(
        f"{API}/invoicing/series/{serie['id']}", json={"current_number": 4}, headers=headers
    )
    assert retroceso.status_code == 422, retroceso.text
    assert retroceso.json()["code"] == "INVOICING_NUMBER_REGRESSION"

    avance = client.patch(
        f"{API}/invoicing/series/{serie['id']}", json={"current_number": 9}, headers=headers
    )
    assert avance.status_code == 200, avance.text
    assert avance.json()["current_number"] == 9

    listado = client.get(f"{API}/invoicing/series", headers=headers)
    assert listado.status_code == 200, listado.text
    assert [fila["id"] for fila in listado.json()] == [serie["id"]]

    detalle = client.get(f"{API}/invoicing/series/{serie['id']}", headers=headers)
    assert detalle.status_code == 200, detalle.text


def test_serie_con_facturas_no_se_borra(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    assert _post_pago(client, headers, [vacuna.id]).status_code == 201

    en_uso = client.delete(f"{API}/invoicing/series/{escenario['serie_id']}", headers=headers)
    assert en_uso.status_code == 409, en_uso.text
    assert en_uso.json()["code"] == "INVOICING_SERIE_IN_USE"

    hoy = today_local()
    libre = client.post(
        f"{API}/invoicing/series",
        json={
            "timbrado": "55556666",
            "serie": "004-001",
            "name": "Sin uso",
            "start_number": 1,
            "valid_from": hoy.isoformat(),
            "valid_until": (hoy + timedelta(days=10)).isoformat(),
        },
        headers=headers,
    )
    assert libre.status_code == 201, libre.text
    borrada = client.delete(f"{API}/invoicing/series/{libre.json()['id']}", headers=headers)
    assert borrada.status_code == 204, borrada.text


def test_invoices_listado_filtros_y_export_csv(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    creado = _post_pago(
        client,
        headers,
        [vacuna.id],
        payments=[
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    )
    assert creado.status_code == 201, creado.text
    numero = creado.json()["invoice"]["number"]

    listado = client.get(f"{API}/invoicing/invoices", headers=headers)
    assert listado.status_code == 200, listado.text
    assert [fila["number"] for fila in listado.json()] == [numero]
    assert listado.json()[0]["lines"][0]["total_price"] == "100.00"

    por_cliente = client.get(
        f"{API}/invoicing/invoices", params={"client_id": escenario["client_id"]}, headers=headers
    )
    assert por_cliente.status_code == 200
    assert len(por_cliente.json()) == 1

    ajeno = client.get(
        f"{API}/invoicing/invoices",
        params={"client_id": escenario["client_id"] + 999},
        headers=headers,
    )
    assert ajeno.status_code == 200
    assert ajeno.json() == []

    busqueda = client.get(f"{API}/invoicing/invoices", params={"search": "Ana"}, headers=headers)
    assert busqueda.status_code == 200
    assert len(busqueda.json()) == 1

    export = client.get(f"{API}/invoicing/invoices/export", headers=headers)
    assert export.status_code == 200, export.text
    assert export.headers["content-type"].startswith("text/csv")
    assert "facturas.csv" in export.headers["content-disposition"]
    texto = export.content.decode("utf-8-sig")
    assert texto.splitlines()[0].startswith("Serie,Número,Fecha")
    assert numero in texto
    assert "Efectivo" in texto

    factura_id = creado.json()["invoice"]["id"]
    detalle = client.get(f"{API}/invoicing/invoices/{factura_id}", headers=headers)
    assert detalle.status_code == 200, detalle.text
    assert detalle.json()["number"] == numero


def test_rbac_pagos_y_facturacion(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    recepcion_user,
    recepcion_password: str,
    vet_user,
    vet_password: str,
    escenario: dict[str, int],
) -> None:
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    hoy = today_local()
    serie_payload = {
        "timbrado": "99998888",
        "serie": "005-001",
        "name": "Nueva",
        "start_number": 1,
        "valid_from": hoy.isoformat(),
        "valid_until": (hoy + timedelta(days=10)).isoformat(),
    }

    vet = _headers(auth_headers, vet_user.username, vet_password)
    recepcion = _headers(auth_headers, recepcion_user.username, recepcion_password)

    assert client.get(f"{API}/payments/unpaid", headers=vet).status_code == 403
    assert _post_pago(client, vet, [vacuna.id]).status_code == 403
    alta_serie = client.post(f"{API}/invoicing/series", json=serie_payload, headers=vet)
    assert alta_serie.status_code == 403

    alta_recepcion = client.post(
        f"{API}/invoicing/series", json=serie_payload, headers=recepcion
    )
    assert alta_recepcion.status_code == 403
    creado = _post_pago(client, recepcion, [vacuna.id])
    assert creado.status_code == 201, creado.text
    assert client.get(f"{API}/payments/unpaid", headers=recepcion).status_code == 200


def test_payment_methods_listado_y_alta(
    client: TestClient,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    alta = client.post(f"{API}/payment-methods", json={"name": "Transferencia"}, headers=headers)
    assert alta.status_code == 201, alta.text
    assert alta.json()["name"] == "Transferencia"

    listado = client.get(f"{API}/payment-methods", headers=headers)
    assert listado.status_code == 200, listado.text
    assert [fila["name"] for fila in listado.json()] == ["Transferencia"]

    vacio = client.post(f"{API}/payment-methods", json={"name": "   "}, headers=headers)
    assert vacio.status_code == 422, vacio.text


def test_created_at_del_cobro_sale_en_iso_utc(
    client: TestClient,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
    db_session: Session,
) -> None:
    """Un timestamp sin `Z` se mezcla con los de PostgreSQL al sincronizar (#79)."""
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )

    r = _post_pago(client, headers, [vacuna.id])
    assert r.status_code == 201, r.text

    # why: al releerlo de la base el timestamp de SQLite vuelve naive; sin
    # serializer no lleva `Z` y Room lo ordena distinto que el de PostgreSQL — #79.
    detalle = client.get(f"{API}/payments/{r.json()['id']}", headers=headers)
    assert detalle.status_code == 200, detalle.text
    assert detalle.json()["created_at"].endswith("Z")
    assert "+00:00" not in detalle.json()["created_at"]


def test_patch_con_campo_extra_devuelve_payment_invalid(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    """El 422 de esquema no trae `code`; el cliente necesita distinguirlo (#79)."""
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    creado = _post_pago(client, headers, [vacuna.id])
    assert creado.status_code == 201, creado.text

    r = client.patch(
        f"{API}/payments/{creado.json()['id']}",
        json={"total": "1.00", "installment": 6},
        headers=headers,
    )
    assert r.status_code == 422, r.text
    assert r.json()["code"] == "PAYMENT_INVALID"
    assert "total" in r.json()["detail"] and "installment" in r.json()["detail"]

    # why: el rechazo no puede haber tocado el cobro — #79.
    detalle = client.get(f"{API}/payments/{creado.json()['id']}", headers=headers)
    assert detalle.status_code == 200, detalle.text
    assert detalle.json()["total"] == "100.00"
    assert detalle.json()["installment"] == 1


def test_export_de_facturas_neutraliza_formulas(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
) -> None:
    """Nombre, cédula y notas son texto libre: Excel no debe ejecutarlos (#79)."""
    headers = _headers(auth_headers, admin_user.username, admin_password)
    factura = Invoice(
        serie_id=escenario["serie_id"],
        number="=001-001-0000001",
        date=today_local(),
        client_id=escenario["client_id"],
        client_name="=HYPERLINK(\"http://malicio.so\")",
        client_cedula="+595981000000",
        total_amount=Decimal("10.00"),
        tax_amount=Decimal("0.00"),
        exempt_amount=Decimal("10.00"),
        notes="@SUM(1+1)",
    )
    db_session.add(factura)
    db_session.commit()

    export = client.get(f"{API}/invoicing/invoices/export", headers=headers)
    assert export.status_code == 200, export.text
    texto = export.content.decode("utf-8-sig")

    assert "'=001-001-0000001" in texto
    assert "'=HYPERLINK" in texto
    assert "'+595981000000" in texto
    assert "'@SUM(1+1)" in texto


def test_serie_vigente_usa_el_dia_de_la_clinica(monkeypatch: pytest.MonkeyPatch) -> None:
    """`date.today()` en el server UTC adelanta un día pasada la medianoche local (#79)."""
    serie = InvoiceSerie(
        timbrado="99999999",
        serie="001-009",
        name="Vigencia",
        start_number=1,
        current_number=1,
        valid_from=date(2026, 12, 13),
        valid_until=date(2026, 12, 13),
        active=True,
    )

    monkeypatch.setattr("app.models.invoicing.today_local", lambda: date(2026, 12, 13))
    assert serie.vigente is True

    monkeypatch.setattr("app.models.invoicing.today_local", lambda: date(2026, 12, 14))
    assert serie.vigente is False


def test_cobro_con_la_clave_confirmada_por_otro_hilo_devuelve_el_201_original(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
    replay_ciego: Callable[[int], None],
) -> None:
    """Carrera de la #74: el hilo que pierde repite un cobro que ya se confirmó.

    El replay previo al lock todavía no ve la clave del otro hilo; sin la
    re-evaluación posterior al `FOR UPDATE` el reintento validaba los servicios
    contra el estado anterior al commit y respondía 409 PAYMENT_ALREADY_SETTLED.
    """
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    clave = "cobro-carrera-1"

    primero = _post_pago(client, headers, [vacuna.id], key=clave)
    assert primero.status_code == 201, primero.text

    replay_ciego(1)
    reintento = _post_pago(client, headers, [vacuna.id], key=clave)

    assert reintento.status_code == 201, reintento.text
    assert reintento.json() == primero.json()
    assert len(db_session.scalars(select(PaymentRegister)).all()) == 1
    serie = db_session.scalar(
        select(InvoiceSerie).where(InvoiceSerie.id == escenario["serie_id"])
    )
    assert serie.current_number == 2  # sólo el cobro original consumió número


def test_cuota_con_la_clave_confirmada_por_otro_hilo_devuelve_el_200_original(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
    replay_ciego: Callable[[int], None],
) -> None:
    """Carrera de la #74: el reintento del PATCH no revalida el conteo de cuotas.

    Sin el replay posterior al lock de `_get_register`, el hilo que pierde veía
    las cuotas del otro hilo ya sumadas y respondía 422 PAYMENT_INVALID.
    """
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    creado = _post_pago(
        client,
        headers,
        [vacuna.id],
        installment=2,
        payments=[
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    )
    assert creado.status_code == 201, creado.text
    registro_id = creado.json()["id"]

    cuota = {
        "note": "Segunda cuota",
        "payments": [
            {"payment_method_id": escenario["method_id"], "date": today_local().isoformat()}
        ],
    }
    clave = {**headers, "Idempotency-Key": "cuota-carrera-1"}

    primera = client.patch(f"{API}/payments/{registro_id}", json=cuota, headers=clave)
    assert primera.status_code == 200, primera.text

    replay_ciego(1)
    reintento = client.patch(f"{API}/payments/{registro_id}", json=cuota, headers=clave)

    assert reintento.status_code == 200, reintento.text
    assert reintento.json() == primera.json()
    filas = db_session.scalars(
        select(Payment).where(Payment.payment_register_id == registro_id)
    ).all()
    assert len(filas) == 2  # la inicial + una sola copia de la segunda


def test_cobro_que_choca_con_la_clave_en_el_commit_hace_replay(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    escenario: dict[str, int],
    replay_ciego: Callable[[int], None],
) -> None:
    """Si la clave aparece entre el último replay y el commit, gana el replay.

    Se siembra la clave tal como la dejó la corrida ganadora y se dejan ciegas
    las dos lecturas del request (previa y posterior al lock): el `commit()`
    choca contra el UNIQUE de `idempotency_keys` y el endpoint debe devolver el
    201 guardado en vez del 409 genérico.
    """
    headers = _headers(auth_headers, admin_user.username, admin_password)
    vacuna = _vacuna(
        db_session, escenario["animal_id"], escenario["vaccine_type_id"], costo="100.00"
    )
    payload = PaymentIn(service_ids=[vacuna.id])
    clave = "cobro-colision-1"
    cuerpo_original = {"id": 4242, "note": "cobro de la corrida ganadora"}

    idempotency.remember(
        db_session,
        key=clave,
        user_id=admin_user.id,
        method="POST",
        path=f"{API}/payments",
        request_hash=idempotency.fingerprint(payload.model_dump(mode="json")),
        status_code=201,
        body=cuerpo_original,
    )

    replay_ciego(2)
    respuesta = _post_pago(client, headers, [vacuna.id], key=clave)

    assert respuesta.status_code == 201, respuesta.text
    assert respuesta.json() == cuerpo_original
    assert db_session.scalars(select(PaymentRegister)).all() == []
    db_session.refresh(vacuna)
    assert vacuna.payment_id is None
