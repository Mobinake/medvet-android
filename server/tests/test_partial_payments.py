from collections.abc import Callable
from datetime import timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.clinical import today_local
from app.models.animal import Animal
from app.models.client import Client
from app.models.invoicing import Invoice, InvoiceSerie
from app.models.payment import Payment, PaymentAdjustment, PaymentMethod, PaymentRegister
from app.models.service import Vaccine, VaccineType
from app.models.user import User

API = "/api/v1"


def _escenario(db: Session, catalog_refs: dict[str, int]) -> dict[str, int]:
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
    db.add_all([tipo, metodo, serie])
    db.commit()
    db.refresh(tipo)
    db.refresh(metodo)
    db.refresh(serie)
    return {
        "client_id": cliente.id,
        "animal_id": animal.id,
        "vaccine_type_id": tipo.id,
        "method_id": metodo.id,
        "serie_id": serie.id,
    }


def _vacuna(db: Session, escenario: dict[str, int], costo: str = "100.00") -> Vaccine:
    vacuna = Vaccine(
        animal_id=escenario["animal_id"],
        vaccine_type_id=escenario["vaccine_type_id"],
        date=today_local(),
        service_cost=Decimal(costo),
    )
    db.add(vacuna)
    db.commit()
    db.refresh(vacuna)
    return vacuna


def _headers(auth_headers: Callable[[str, str], dict[str, str]], user: User, password: str):
    return auth_headers(user.username, password)


def _pago(escenario: dict[str, int], *, amount: str | None = None, reference: str = ""):
    fila: dict[str, object] = {
        "payment_method_id": escenario["method_id"],
        "date": today_local().isoformat(),
    }
    if amount is not None:
        fila["amount"] = amount
    if reference:
        fila["reference"] = reference
    return fila


def _post(
    client: TestClient,
    headers: dict[str, str],
    service_ids: list[int],
    *,
    installment: int = 1,
    payments: list[dict] | None = None,
    adjustments: list[dict] | None = None,
    key: str | None = None,
):
    body: dict = {"service_ids": service_ids, "installment": installment}
    if payments:
        body["payments"] = payments
    if adjustments is not None:
        body["adjustments"] = adjustments
    extra = {"Idempotency-Key": key} if key else {}
    return client.post(f"{API}/payments", json=body, headers={**headers, **extra})


def test_abono_parcial_suma_saldo_y_completa_al_cubrir_total(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    primero = _post(
        client,
        headers,
        [vacuna.id],
        payments=[_pago(escenario, amount="30.50", reference=" TRX-001 ")],
    )
    assert primero.status_code == 201, primero.text
    cuerpo = primero.json()
    assert cuerpo["total"] == "100.00"
    assert cuerpo["paid_amount"] == "30.50"
    assert cuerpo["pending_amount"] == "69.50"
    assert cuerpo["fully_paid"] is False
    assert cuerpo["payments"][0]["amount"] == "30.50"
    assert cuerpo["payments"][0]["reference"] == "TRX-001"
    db_session.refresh(vacuna)
    assert vacuna.paid is False

    segundo = client.patch(
        f"{API}/payments/{cuerpo['id']}",
        json={
            "payments": [_pago(escenario, amount="69.50", reference="TRX-002")],
        },
        headers=headers,
    )
    assert segundo.status_code == 200, segundo.text
    final = segundo.json()
    assert final["paid_amount"] == "100.00"
    assert final["pending_amount"] == "0.00"
    assert final["fully_paid"] is True
    assert [fila["reference"] for fila in final["payments"]] == ["TRX-001", "TRX-002"]
    db_session.refresh(vacuna)
    assert vacuna.paid is True


def test_abono_rechaza_superar_saldo_pendiente_y_monto_invalido(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    exceso = _post(client, headers, [vacuna.id], payments=[_pago(escenario, amount="100.01")])
    assert exceso.status_code == 422, exceso.text
    assert exceso.json()["code"] == "PAYMENT_INVALID"
    assert db_session.scalar(select(PaymentRegister)) is None

    cero = _post(client, headers, [vacuna.id], payments=[_pago(escenario, amount="0.00")])
    assert cero.status_code == 422, cero.text
    assert cero.json()["code"] == "PAYMENT_INVALID"

    negativo = _post(client, headers, [vacuna.id], payments=[_pago(escenario, amount="-5.00")])
    assert negativo.status_code == 422, negativo.text
    assert negativo.json()["code"] == "PAYMENT_INVALID"

    creado = _post(client, headers, [vacuna.id], payments=[_pago(escenario, amount="60.00")])
    assert creado.status_code == 201, creado.text
    registro_id = creado.json()["id"]

    sobre = client.patch(
        f"{API}/payments/{registro_id}",
        json={"payments": [_pago(escenario, amount="40.01")]},
        headers=headers,
    )
    assert sobre.status_code == 422, sobre.text
    assert sobre.json()["code"] == "PAYMENT_INVALID"
    pagos = db_session.scalars(
        select(Payment).where(Payment.payment_register_id == registro_id)
    ).all()
    assert len(pagos) == 1

    detalle = client.get(f"{API}/payments/{registro_id}", headers=headers)
    assert detalle.status_code == 200, detalle.text
    assert detalle.json()["pending_amount"] == "40.00"
    assert detalle.json()["fully_paid"] is False


def test_cuotas_fijas_1x_6x_siguen_asignando_importe_en_servidor(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    creado = _post(
        client,
        headers,
        [vacuna.id],
        installment=3,
        payments=[_pago(escenario)],
    )
    assert creado.status_code == 201, creado.text
    cuerpo = creado.json()
    assert cuerpo["payments"][0]["amount"] == "33.33"
    assert cuerpo["paid_amount"] == "33.33"
    assert cuerpo["pending_amount"] == "66.67"
    assert cuerpo["fully_paid"] is False

    segunda = client.patch(
        f"{API}/payments/{cuerpo['id']}",
        json={"payments": [_pago(escenario), _pago(escenario)]},
        headers=headers,
    )
    assert segunda.status_code == 200, segunda.text
    final = segunda.json()
    assert [pago["amount"] for pago in final["payments"]] == ["33.33", "33.33", "33.34"]
    assert final["paid_amount"] == "100.00"
    assert final["pending_amount"] == "0.00"
    assert final["fully_paid"] is True

    exceso = client.patch(
        f"{API}/payments/{cuerpo['id']}",
        json={"payments": [_pago(escenario)]},
        headers=headers,
    )
    assert exceso.status_code == 422, exceso.text
    assert exceso.json()["code"] == "PAYMENT_INVALID"


def test_ajustes_granulares_se_reflejan_en_desglose_y_factura(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")
    ajustes = [
        {"description": "Descuento convenio", "amount": "-15.50"},
        {"description": "Recargo domicilio", "amount": "5.00"},
        {"description": "Descuento fidelidad", "amount": "-9.50"},
    ]

    response = _post(
        client,
        headers,
        [vacuna.id],
        adjustments=ajustes,
        payments=[_pago(escenario, amount="80.00")],
    )

    assert response.status_code == 201, response.text
    cuerpo = response.json()
    assert cuerpo["total"] == "80.00"
    assert cuerpo["discount_or_increase"] == "-20.00"
    assert cuerpo["adjustments"] == [
        {
            "id": cuerpo["adjustments"][0]["id"],
            "description": "Descuento convenio",
            "amount": "-15.50",
        },
        {
            "id": cuerpo["adjustments"][1]["id"],
            "description": "Recargo domicilio",
            "amount": "5.00",
        },
        {
            "id": cuerpo["adjustments"][2]["id"],
            "description": "Descuento fidelidad",
            "amount": "-9.50",
        },
    ]
    assert cuerpo["fully_paid"] is True
    lineas = {linea["description"]: linea for linea in cuerpo["invoice"]["lines"]}
    assert lineas["Descuento convenio"]["total_price"] == "-15.50"
    assert lineas["Recargo domicilio"]["total_price"] == "5.00"
    assert lineas["Descuento fidelidad"]["total_price"] == "-9.50"
    assert sum(Decimal(linea["total_price"]) for linea in cuerpo["invoice"]["lines"]) == Decimal(
        "80.00"
    )
    guardados = db_session.scalars(select(PaymentAdjustment)).all()
    assert len(guardados) == 3
    factura = db_session.scalar(select(Invoice).where(Invoice.id == cuerpo["invoice"]["id"]))
    assert factura is not None and factura.total_amount == Decimal("80.00")


def test_ajustes_rechazan_importe_cero_y_total_negativo(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    cero = _post(
        client,
        headers,
        [vacuna.id],
        adjustments=[{"description": "Ajuste nulo", "amount": "0.00"}],
    )
    assert cero.status_code == 422, cero.text
    assert cero.json()["code"] == "PAYMENT_INVALID"

    negativo = _post(
        client,
        headers,
        [vacuna.id],
        adjustments=[
            {"description": "Descuento grande", "amount": "-60.00"},
            {"description": "Otro descuento", "amount": "-40.01"},
        ],
    )
    assert negativo.status_code == 422, negativo.text
    assert negativo.json()["code"] == "PAYMENT_INVALID"
    assert db_session.scalar(select(PaymentRegister)) is None


def test_abono_es_idempotente_en_post_y_patch(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    primero = _post(
        client,
        headers,
        [vacuna.id],
        payments=[_pago(escenario, amount="25.00", reference="ABONO-1")],
        key="abono-post-idempotente",
    )
    reintento = _post(
        client,
        headers,
        [vacuna.id],
        payments=[_pago(escenario, amount="25.00", reference="ABONO-1")],
        key="abono-post-idempotente",
    )
    assert primero.status_code == 201, primero.text
    assert reintento.status_code == 201, reintento.text
    assert reintento.json() == primero.json()
    assert len(db_session.scalars(select(PaymentRegister)).all()) == 1
    assert len(db_session.scalars(select(Payment)).all()) == 1

    registro_id = primero.json()["id"]
    body = {"payments": [_pago(escenario, amount="25.00", reference="ABONO-2")]}
    clave = {**headers, "Idempotency-Key": "abono-patch-idempotente"}
    segunda = client.patch(f"{API}/payments/{registro_id}", json=body, headers=clave)
    segunda_reintento = client.patch(f"{API}/payments/{registro_id}", json=body, headers=clave)
    assert segunda.status_code == 200, segunda.text
    assert segunda_reintento.status_code == 200, segunda_reintento.text
    assert segunda_reintento.json() == segunda.json()
    assert segunda.json()["paid_amount"] == "50.00"
    pagos = db_session.scalars(
        select(Payment).where(Payment.payment_register_id == registro_id)
    ).all()
    assert len(pagos) == 2


def test_abono_con_clave_confirmada_por_otro_hilo_devuelve_resultado_original(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
    replay_ciego: Callable[[int], None],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    primero = _post(
        client,
        headers,
        [vacuna.id],
        payments=[_pago(escenario, amount="40.00")],
        key="abono-carrera-post",
    )
    assert primero.status_code == 201, primero.text

    replay_ciego(1)
    reintento = _post(
        client,
        headers,
        [vacuna.id],
        payments=[_pago(escenario, amount="40.00")],
        key="abono-carrera-post",
    )
    assert reintento.status_code == 201, reintento.text
    assert reintento.json() == primero.json()
    assert len(db_session.scalars(select(PaymentRegister)).all()) == 1
    assert len(db_session.scalars(select(Payment)).all()) == 1

    registro_id = primero.json()["id"]
    body = {"payments": [_pago(escenario, amount="30.00")]}
    clave = {**headers, "Idempotency-Key": "abono-carrera-patch"}
    segunda = client.patch(f"{API}/payments/{registro_id}", json=body, headers=clave)
    assert segunda.status_code == 200, segunda.text

    replay_ciego(1)
    reintento_patch = client.patch(f"{API}/payments/{registro_id}", json=body, headers=clave)
    assert reintento_patch.status_code == 200, reintento_patch.text
    assert reintento_patch.json() == segunda.json()
    pagos = db_session.scalars(
        select(Payment).where(Payment.payment_register_id == registro_id)
    ).all()
    assert len(pagos) == 2


def test_unpaid_qs_usa_saldo_real_de_abonos(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    creado = _post(
        client,
        headers,
        [vacuna.id],
        payments=[_pago(escenario, amount="40.00")],
    )
    assert creado.status_code == 201, creado.text
    registro_id = creado.json()["id"]

    pendiente = client.get(f"{API}/payments/unpaid", headers=headers)
    assert pendiente.status_code == 200, pendiente.text
    assert vacuna.id in {fila["service_id"] for fila in pendiente.json()}

    pago = client.patch(
        f"{API}/payments/{registro_id}",
        json={"payments": [_pago(escenario, amount="60.00")]},
        headers=headers,
    )
    assert pago.status_code == 200, pago.text
    assert pago.json()["fully_paid"] is True

    pagado = client.get(f"{API}/payments/unpaid", headers=headers)
    assert pagado.status_code == 200, pagado.text
    assert vacuna.id not in {fila["service_id"] for fila in pagado.json()}


def test_cobro_legado_sin_amount_se_completa_por_patch_y_cuenta_saldo(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")
    registro = PaymentRegister(
        installment=2, total=Decimal("100.00"), installment_value=Decimal("50.00")
    )
    db_session.add(registro)
    db_session.flush()
    db_session.add(
        Payment(
            payment_register_id=registro.id,
            payment_method_id=escenario["method_id"],
            date=today_local(),
        )
    )
    vacuna.payment_id = registro.id
    db_session.commit()

    pendiente = client.get(f"{API}/payments/unpaid", headers=headers)
    assert pendiente.status_code == 200, pendiente.text
    assert vacuna.id in {fila["service_id"] for fila in pendiente.json()}

    segunda = client.patch(
        f"{API}/payments/{registro.id}",
        json={"payments": [_pago(escenario)]},
        headers=headers,
    )
    assert segunda.status_code == 200, segunda.text
    final = segunda.json()
    assert [pago["amount"] for pago in final["payments"]] == ["50.00", "50.00"]
    assert final["paid_amount"] == "100.00"
    assert final["fully_paid"] is True

    pagado = client.get(f"{API}/payments/unpaid", headers=headers)
    assert pagado.status_code == 200, pagado.text
    assert vacuna.id not in {fila["service_id"] for fila in pagado.json()}


@pytest.mark.parametrize("fila", [{"description": "", "amount": "1.00"}])
def test_ajuste_exige_descripcion_no_vacia(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
    fila: dict,
) -> None:
    headers = _headers(auth_headers, admin_user, admin_password)
    escenario = _escenario(db_session, catalog_refs)
    vacuna = _vacuna(db_session, escenario, "100.00")

    response = _post(client, headers, [vacuna.id], adjustments=[fila])
    assert response.status_code == 422, response.text
    assert db_session.scalar(select(PaymentRegister)) is None
