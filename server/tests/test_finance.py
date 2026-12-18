import csv
import io
from collections.abc import Callable
from datetime import date
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.core import billing
from app.core.clinical import today_local
from app.models.animal import Animal
from app.models.client import Client
from app.models.invoicing import Invoice, InvoiceSerie
from app.models.payment import Payment, PaymentMethod, PaymentRegister
from app.models.service import Vaccine, VaccineType

API = "/api/v1"
FINANCE = f"{API}/finance"


def _cliente(
    db: Session,
    nombre: str,
    *,
    cedula: str = "",
    telefono: str = "",
    celular: str = "",
) -> Client:
    cliente = Client(
        name=nombre,
        cedula=cedula,
        phone=telefono,
        cellphone=celular,
        city="Asunción",
    )
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    return cliente


def _animal(
    db: Session,
    owner_id: int,
    catalog_refs: dict[str, int],
    nombre: str = "Bidu",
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


def _tipo_vacuna(db: Session, precio: str = "100.00", nombre: str = "Antirrábica") -> VaccineType:
    tipo = VaccineType(name=nombre, price=Decimal(precio), booster_frequency="1y")
    db.add(tipo)
    db.commit()
    db.refresh(tipo)
    return tipo


def _servicio(
    db: Session,
    animal_id: int,
    tipo_id: int,
    *,
    fecha: date,
    costo: str | None = None,
) -> Vaccine:
    servicio = Vaccine(
        animal_id=animal_id,
        vaccine_type_id=tipo_id,
        date=fecha,
        service_cost=Decimal(costo) if costo is not None else None,
    )
    db.add(servicio)
    db.commit()
    db.refresh(servicio)
    return servicio


def _metodo(db: Session, nombre: str) -> PaymentMethod:
    metodo = PaymentMethod(name=nombre)
    db.add(metodo)
    db.commit()
    db.refresh(metodo)
    return metodo


def _registro(
    db: Session,
    *,
    total: str,
    installment: int = 1,
) -> PaymentRegister:
    monto = Decimal(total)
    registro = PaymentRegister(
        installment=installment,
        total=monto,
        installment_value=billing.installment_value(monto, installment),
    )
    db.add(registro)
    db.commit()
    db.refresh(registro)
    return registro


def _pago(
    db: Session,
    registro: PaymentRegister,
    metodo: PaymentMethod,
    fecha: date,
) -> Payment:
    pago = Payment(
        payment_register_id=registro.id,
        payment_method_id=metodo.id,
        date=fecha,
    )
    db.add(pago)
    db.commit()
    db.refresh(pago)
    return pago


def _cobrar_completo(
    db: Session,
    servicio: Vaccine,
    metodo: PaymentMethod,
    fecha: date,
) -> PaymentRegister:
    registro = _registro(db, total=str(servicio.service_cost))
    _pago(db, registro, metodo, fecha)
    servicio.payment_id = registro.id
    db.commit()
    return registro


def _headers(auth_headers: Callable[[str, str], dict[str, str]], usuario: str, password: str):
    return auth_headers(usuario, password)


def test_summary_periodo_y_top_deudores_en_decimal(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    hoy = today_local()
    metodo = _metodo(db_session, "Efectivo")
    tipo = _tipo_vacuna(db_session)

    periodo = _cliente(db_session, "Periodo")
    animal_periodo = _animal(db_session, periodo.id, catalog_refs, "Periodo")
    pagado = _servicio(
        db_session,
        animal_periodo.id,
        tipo.id,
        fecha=hoy,
        costo="200.00",
    )
    _cobrar_completo(db_session, pagado, metodo, hoy)
    _servicio(
        db_session,
        animal_periodo.id,
        tipo.id,
        fecha=hoy,
        costo="100.00",
    )

    viejo = hoy.year - 1
    deudores = [
        ("Ana", date(viejo, 1, 15), "300.00"),
        ("Carla", date(viejo, 2, 10), "150.00"),
        ("Beto", date(viejo, 3, 10), "150.00"),
        ("Dario", date(viejo, 4, 10), "50.00"),
        ("Extra", date(viejo, 5, 10), "10.00"),
    ]
    ids: dict[str, int] = {}
    for indice, (nombre, fecha, monto) in enumerate(deudores):
        cliente = _cliente(db_session, nombre)
        animal = _animal(db_session, cliente.id, catalog_refs, f"Animal {indice}")
        _servicio(db_session, animal.id, tipo.id, fecha=fecha, costo=monto)
        ids[nombre] = cliente.id

    response = client.get(
        f"{FINANCE}/summary",
        params={"year": hoy.year, "month": hoy.month},
        headers=headers,
    )

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["period"] == {"year": hoy.year, "month": hoy.month}
    assert body["billed"] == "300.00"
    assert body["collected"] == "200.00"
    assert body["pending"] == "100.00"
    assert body["services_count"] == 2

    top = body["top_debtors"]
    assert [item["client_name"] for item in top] == ["Ana", "Carla", "Beto", "Periodo", "Dario"]
    assert len(top) == 5
    assert ids["Extra"] not in {item["client_id"] for item in top}
    assert top[0]["total_debt"] == "300.00"
    assert top[0]["oldest_date"] == f"{viejo}-01-15"
    assert top[0]["days_owed"] == (hoy - date(viejo, 1, 15)).days
    assert top[0]["unpaid_count"] == 1
    assert top[1]["total_debt"] == "150.00"
    assert top[2]["total_debt"] == "150.00"
    assert top[1]["oldest_date"] < top[2]["oldest_date"]
    assert top[3]["client_name"] == "Periodo"
    assert top[3]["total_debt"] == "100.00"


def test_summary_default_usa_periodo_actual(
    client: TestClient,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    hoy = today_local()

    response = client.get(f"{FINANCE}/summary", headers=headers)

    assert response.status_code == 200, response.text
    assert response.json()["period"] == {"year": hoy.year, "month": hoy.month}
    assert response.json()["billed"] == "0.00"
    assert response.json()["collected"] == "0.00"
    assert response.json()["pending"] == "0.00"
    assert response.json()["top_debtors"] == []


def test_activity_anual_agrupa_por_mes_y_respeta_paid(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    year = today_local().year
    cliente = _cliente(db_session, "Ana")
    animal = _animal(db_session, cliente.id, catalog_refs)
    tipo = _tipo_vacuna(db_session, precio="80.00")
    metodo = _metodo(db_session, "Efectivo")

    pagado = _servicio(
        db_session, animal.id, tipo.id, fecha=date(year, 1, 10), costo="100.00"
    )
    _cobrar_completo(db_session, pagado, metodo, date(year, 1, 10))
    _servicio(db_session, animal.id, tipo.id, fecha=date(year, 1, 11), costo="50.00")
    _servicio(db_session, animal.id, tipo.id, fecha=date(year, 1, 12), costo=None)
    _servicio(db_session, animal.id, tipo.id, fecha=date(year, 1, 13), costo="0.00")

    parcial = _servicio(
        db_session, animal.id, tipo.id, fecha=date(year, 1, 14), costo="60.00"
    )
    registro_parcial = _registro(db_session, total="60.00", installment=2)
    _pago(db_session, registro_parcial, metodo, date(year, 1, 14))
    parcial.payment_id = registro_parcial.id
    db_session.commit()

    serie = InvoiceSerie(
        timbrado="12345678",
        serie="001-001",
        name="Principal",
        start_number=1,
        current_number=1,
        valid_from=date(year, 1, 1),
        valid_until=date(year, 12, 31),
        active=True,
    )
    db_session.add(serie)
    db_session.commit()
    db_session.refresh(serie)
    factura = Invoice(
        serie_id=serie.id,
        number="001-001-0000001",
        date=date(year, 2, 5),
        client_id=cliente.id,
        client_name=cliente.name,
        total_amount=Decimal("40.00"),
    )
    db_session.add(factura)
    db_session.commit()
    db_session.refresh(factura)
    facturado = _servicio(
        db_session, animal.id, tipo.id, fecha=date(year, 2, 5), costo="40.00"
    )
    facturado.invoice_id = factura.id
    db_session.commit()

    response = client.get(f"{FINANCE}/activity/{year}", headers=headers)

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["year"] == year
    assert [month["month"] for month in body["months"]] == list(range(1, 13))
    enero = body["months"][0]
    assert enero == {
        "month": 1,
        "billed": "290.00",
        "collected": "100.00",
        "pending": "190.00",
        "services_count": 5,
    }
    febrero = body["months"][1]
    assert febrero == {
        "month": 2,
        "billed": "40.00",
        "collected": "40.00",
        "pending": "0.00",
        "services_count": 1,
    }
    assert body["months"][2] == {
        "month": 3,
        "billed": "0.00",
        "collected": "0.00",
        "pending": "0.00",
        "services_count": 0,
    }


def _parse_csv(response) -> tuple[str, list[list[str]]]:
    text = response.content.decode("utf-8-sig")
    rows = list(csv.reader(io.StringIO(text, newline="")))
    return text, rows


def test_csv_income_y_cobros_por_metodo(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    year = today_local().year
    cliente = _cliente(db_session, "Ana")
    animal = _animal(db_session, cliente.id, catalog_refs)
    tipo = _tipo_vacuna(db_session)
    efectivo = _metodo(db_session, "Efectivo")
    transferencia = _metodo(db_session, "Transferencia")
    debito = _metodo(db_session, "Débito")

    servicio = _servicio(
        db_session, animal.id, tipo.id, fecha=date(year, 1, 5), costo="300.00"
    )
    registro = _registro(db_session, total="300.00", installment=3)
    _pago(db_session, registro, efectivo, date(year, 1, 10))
    _pago(db_session, registro, transferencia, date(year, 1, 15))
    _pago(db_session, registro, transferencia, date(year, 2, 5))
    servicio.payment_id = registro.id
    db_session.commit()

    directo = _servicio(
        db_session, animal.id, tipo.id, fecha=date(year, 1, 6), costo="100.00"
    )
    _cobrar_completo(db_session, directo, efectivo, date(year, 1, 20))
    _servicio(db_session, animal.id, tipo.id, fecha=date(year, 1, 7), costo="50.00")

    arrastre = _servicio(
        db_session, animal.id, tipo.id, fecha=date(year - 1, 12, 20), costo="100.01"
    )
    registro_arrastre = _registro(db_session, total="100.01", installment=2)
    _pago(db_session, registro_arrastre, debito, date(year - 1, 12, 31))
    _pago(db_session, registro_arrastre, debito, date(year, 1, 2))
    arrastre.payment_id = registro_arrastre.id
    db_session.commit()

    income = client.get(f"{FINANCE}/csv/income/{year}", headers=headers)
    assert income.status_code == 200, income.text
    assert income.content.startswith(b"\xef\xbb\xbf")
    assert income.headers["content-type"].startswith("text/csv")
    assert income.headers["content-disposition"] == (
        f'attachment; filename="finance-income-{year}.csv"'
    )
    _, income_rows = _parse_csv(income)
    assert income_rows[0] == ["mes", "facturado", "cobrado", "pendiente", "atenciones"]
    assert len(income_rows) == 13
    assert income_rows[1] == ["1", "450.00", "400.00", "50.00", "3"]
    assert income_rows[2] == ["2", "0.00", "0.00", "0.00", "0"]

    methods = client.get(f"{FINANCE}/csv/payment-methods/{year}", headers=headers)
    assert methods.status_code == 200, methods.text
    assert methods.content.startswith(b"\xef\xbb\xbf")
    assert methods.headers["content-disposition"] == (
        f'attachment; filename="finance-payment-methods-{year}.csv"'
    )
    _, method_rows = _parse_csv(methods)
    assert method_rows[0] == ["mes", "metodo_pago", "cantidad_cobros", "total"]
    por_mes_metodo = {(row[0], row[1]): row[2:] for row in method_rows[1:]}
    assert por_mes_metodo == {
        ("1", "Débito"): ["1", "50.00"],
        ("1", "Efectivo"): ["2", "200.00"],
        ("1", "Transferencia"): ["1", "100.00"],
        ("2", "Transferencia"): ["1", "100.00"],
    }


def test_csv_cartera_morosos_sanitiza_formulas(
    client: TestClient,
    db_session: Session,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    catalog_refs: dict[str, int],
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    hoy = today_local()
    year = hoy.year
    tipo = _tipo_vacuna(db_session)

    formula = _cliente(
        db_session,
        '=HYPERLINK("http://malicio.so")',
        cedula="+595****0000",
        telefono="@cmd",
        celular="-100",
    )
    animal_formula = _animal(db_session, formula.id, catalog_refs, "Formula")
    fecha_vieja = date(year - 1, 6, 15)
    _servicio(db_session, animal_formula.id, tipo.id, fecha=fecha_vieja, costo="120.00")
    _servicio(db_session, animal_formula.id, tipo.id, fecha=date(year - 1, 7, 15), costo="80.00")

    normal = _cliente(db_session, "María González")
    animal_normal = _animal(db_session, normal.id, catalog_refs, "Normal")
    _servicio(db_session, animal_normal.id, tipo.id, fecha=date(year - 1, 8, 15), costo="50.00")
    _servicio(db_session, animal_normal.id, tipo.id, fecha=date(year - 1, 9, 15), costo="0.00")
    facturado = _servicio(
        db_session, animal_normal.id, tipo.id, fecha=date(year - 1, 10, 15), costo="30.00"
    )
    serie = InvoiceSerie(
        timbrado="87654321",
        serie="002-001",
        name="Secundaria",
        start_number=1,
        current_number=1,
        valid_from=date(year - 1, 1, 1),
        valid_until=date(year, 12, 31),
        active=True,
    )
    db_session.add(serie)
    db_session.commit()
    db_session.refresh(serie)
    factura = Invoice(
        serie_id=serie.id,
        number="002-001-0000001",
        date=date(year - 1, 10, 15),
        client_id=normal.id,
        client_name=normal.name,
        total_amount=Decimal("30.00"),
    )
    db_session.add(factura)
    db_session.commit()
    db_session.refresh(factura)
    facturado.invoice_id = factura.id
    db_session.commit()

    response = client.get(f"{FINANCE}/csv/debtors/{year}", headers=headers)

    assert response.status_code == 200, response.text
    assert response.content.startswith(b"\xef\xbb\xbf")
    assert response.headers["content-disposition"] == (
        f'attachment; filename="finance-debtors-{year}.csv"'
    )
    _, rows = _parse_csv(response)
    assert rows[0] == [
        "cliente_id",
        "cliente",
        "cedula",
        "telefono",
        "celular",
        "total_adeudado",
        "fecha_mas_antigua",
        "dias_antiguedad",
        "servicios_impagos",
    ]
    assert len(rows) == 3
    por_nombre = {row[1]: row for row in rows[1:]}
    fila_formula = por_nombre['\'=HYPERLINK("http://malicio.so")']
    assert fila_formula[2] == "'+595****0000"
    assert fila_formula[3] == "'@cmd"
    assert fila_formula[4] == "'-100"
    assert fila_formula[5] == "200.00"
    assert fila_formula[6] == fecha_vieja.isoformat()
    assert fila_formula[7] == str((hoy - fecha_vieja).days)
    assert fila_formula[8] == "2"
    assert "María González" in por_nombre
    assert por_nombre["María González"][5] == "50.00"
    assert len(rows) - 1 == 2


def test_finance_rbac_validaciones_e_info(
    client: TestClient,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    oficina_user,
    oficina_password: str,
    vet_user,
    vet_password: str,
    recepcion_user,
    recepcion_password: str,
) -> None:
    year = today_local().year
    urls = (
        f"{FINANCE}/summary",
        f"{FINANCE}/activity/{year}",
        f"{FINANCE}/csv/income/{year}",
        f"{FINANCE}/csv/payment-methods/{year}",
        f"{FINANCE}/csv/debtors/{year}",
    )
    for url in urls:
        assert client.get(url).status_code == 401, url

    vet = _headers(auth_headers, vet_user.username, vet_password)
    recepcion = _headers(auth_headers, recepcion_user.username, recepcion_password)
    for url in urls:
        assert client.get(url, headers=vet).status_code == 403, url
        assert client.get(url, headers=recepcion).status_code == 403, url

    oficina = _headers(auth_headers, oficina_user.username, oficina_password)
    admin = _headers(auth_headers, admin_user.username, admin_password)
    for headers in (oficina, admin):
        for url in urls:
            response = client.get(url, headers=headers)
            assert response.status_code == 200, (url, response.text)

    invalido = client.get(f"{FINANCE}/csv/unknown/{year}", headers=oficina)
    assert invalido.status_code == 400, invalido.text
    assert invalido.json()["code"] == "INVALID_CSV_REPORT"

    for url in (
        "/api/v1/finance/activity/1999",
        "/api/v1/finance/activity/2101",
        "/api/v1/finance/activity/abc",
        "/api/v1/finance/csv/income/1999",
        "/api/v1/finance/csv/income/2101",
    ):
        assert client.get(url, headers=oficina).status_code == 422, url

    for params in (
        {"year": 1999},
        {"year": 2101},
        {"month": 0},
        {"month": 13},
    ):
        response = client.get(f"{FINANCE}/summary", params=params, headers=oficina)
        assert response.status_code == 422, params

    info = client.get(f"{API}/info")
    assert info.status_code == 200
    assert info.json()["modules"]["finance"] == "ready"


@pytest.mark.parametrize("report", ["income", "payment-methods", "debtors"])
def test_csv_vacio_tiene_bom_y_encabezado(
    client: TestClient,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user,
    admin_password: str,
    report: str,
) -> None:
    headers = _headers(auth_headers, admin_user.username, admin_password)
    response = client.get(f"{FINANCE}/csv/{report}/{today_local().year}", headers=headers)
    assert response.status_code == 200, response.text
    assert response.content.startswith(b"\xef\xbb\xbf")
    _, rows = _parse_csv(response)
    assert len(rows) == (13 if report == "income" else 1)
