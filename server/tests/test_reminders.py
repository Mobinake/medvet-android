from collections.abc import Callable
from datetime import date, datetime, time, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.datetimes import naive_utc
from app.core.whatsapp import normalize_phone
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.client import Client, ClientContact
from app.models.clinic_config import ClinicConfig
from app.models.invoicing import InvoiceSerie
from app.models.payment import PaymentMethod
from app.models.service import Consultation, ConsultationType, Vaccine, VaccineType
from app.models.user import User

API = "/api/v1/reminders/whatsapp"


def _hoy() -> date:
    return datetime.now(ZoneInfo(get_settings().timezone)).date()


def _crear_cliente(
    db: Session,
    nombre: str,
    *,
    cellphone: str = "",
    phone: str = "",
) -> Client:
    cliente = Client(name=nombre, cedula="", cellphone=cellphone, phone=phone)
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    return cliente


def _crear_animal(
    db: Session,
    owner_id: int,
    catalog_refs: dict[str, int],
    nombre: str,
    *,
    fallecido: bool = False,
) -> Animal:
    animal = Animal(
        owner_id=owner_id,
        specie_id=catalog_refs["specie_id"],
        breed_id=catalog_refs["breed_id"],
        color_id=catalog_refs["color_id"],
        name=nombre,
        is_deceased=fallecido,
    )
    db.add(animal)
    db.commit()
    db.refresh(animal)
    return animal


def _crear_cita(
    db: Session,
    animal_id: int,
    dia: date,
    hora: int,
    tipo: str,
    *,
    status: str = "pending",
    professional_id: int | None = None,
) -> Appointment:
    inicio = datetime.combine(dia, time(hour=hora), tzinfo=ZoneInfo(get_settings().timezone))
    cita = Appointment(
        animal_id=animal_id,
        professional_id=professional_id,
        consultation_type_name=tipo,
        start_at=naive_utc(inicio),
        end_at=naive_utc(inicio + timedelta(minutes=30)),
        status=status,
    )
    db.add(cita)
    db.commit()
    db.refresh(cita)
    return cita


def _tipo_vacuna(db: Session, nombre: str = "Antirrábica") -> VaccineType:
    tipo = db.query(VaccineType).filter_by(name=nombre).one_or_none()
    if tipo is None:
        tipo = VaccineType(name=nombre, price=Decimal("150.00"))
        db.add(tipo)
        db.commit()
        db.refresh(tipo)
    return tipo


def _tipo_consulta(db: Session) -> ConsultationType:
    tipo = db.query(ConsultationType).first()
    if tipo is None:
        tipo = ConsultationType(name="Consulta general", price=Decimal("100.00"))
        db.add(tipo)
        db.commit()
        db.refresh(tipo)
    return tipo


def _crear_vacuna(
    db: Session,
    animal_id: int,
    *,
    booster: date,
    tipo: VaccineType | None = None,
) -> Vaccine:
    vacuna = Vaccine(
        animal_id=animal_id,
        date=booster - timedelta(days=365),
        # Cobrada: el refuerzo se prueba por `booster`, no por impago.
        service_cost=Decimal("0"),
        vaccine_type_id=(tipo or _tipo_vacuna(db)).id,
        booster=booster,
        booster_frequency="1y",
    )
    db.add(vacuna)
    db.commit()
    db.refresh(vacuna)
    return vacuna


def _crear_impago(
    db: Session,
    animal_id: int,
    *,
    dia: date,
    costo: str = "100.00",
) -> Consultation:
    consulta = Consultation(
        animal_id=animal_id,
        date=dia,
        service_cost=Decimal(costo),
        consultation_type_id=_tipo_consulta(db).id,
    )
    db.add(consulta)
    db.commit()
    db.refresh(consulta)
    return consulta


@pytest.mark.parametrize(
    ("raw", "esperado"),
    [
        ("+595 981 111 111", "595981111111"),
        ("595981111111", "595981111111"),
        ("0981 111-111", "595981111111"),
        ("(0981) 111-111", "595981111111"),
        ("00981 111-111", "595981111111"),
        ("00595 981 111 111", "595981111111"),
        ("981 111-111", "981111111"),
        ("", ""),
        ("sin numero", ""),
    ],
)
def test_normalizacion_telefonica(raw: str, esperado: str) -> None:
    assert normalize_phone(raw) == esperado


def test_prefijo_telefonico_es_configurable(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("PHONE_COUNTRY_CODE", "598")
    get_settings.cache_clear()
    try:
        assert normalize_phone("0981 111 111") == "598981111111"
    finally:
        get_settings.cache_clear()


def test_cliente_sin_telefono_no_genera_enlace(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Sin Telefono")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Mascota Sin Telefono")
    _crear_vacuna(db_session, animal.id, booster=_hoy())

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["without_phone"] == 1
    assert cuerpo["with_phone"] == 0
    assert cuerpo["items"][0]["phone"] == ""
    assert cuerpo["items"][0]["link"] == ""


def test_prioridad_del_telefono_y_enlace_wa(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    con_contacto = _crear_cliente(
        db_session, "Con Contacto", cellphone="0981 000-000", phone="0333 100-100"
    )
    db_session.add(
        ClientContact(client_id=con_contacto.id, cellphone="(0982) 222-222")
    )
    solo_celular = _crear_cliente(
        db_session, "Solo Celular", cellphone="0981 111-111", phone="0333 200-200"
    )
    solo_fijo = _crear_cliente(db_session, "Solo Fijo", phone="0333 444-444")
    for indice, owner in enumerate((con_contacto, solo_celular, solo_fijo)):
        animal = _crear_animal(db_session, owner.id, catalog_refs, f"Mascota {indice}")
        _crear_vacuna(db_session, animal.id, booster=_hoy())
    db_session.commit()

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    por_owner = {item["owner_name"]: item for item in respuesta.json()["items"]}
    assert por_owner["Con Contacto"]["phone"] == "595982222222"
    assert por_owner["Solo Celular"]["phone"] == "595981111111"
    assert por_owner["Solo Fijo"]["phone"] == "595333444444"
    enlace = por_owner["Con Contacto"]["link"]
    assert enlace.startswith("https://wa.me/595982222222?text=")
    assert "Hola, Con" in por_owner["Con Contacto"]["message"]


def test_agrupacion_y_orden_por_total_y_nombre(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    dias = {"Zoe": (40, 41, 42), "Ana": (40, 41, 42), "Mario": (40,)}
    for nombre, offsets in dias.items():
        owner = _crear_cliente(db_session, nombre, cellphone="0981 111 111")
        animal = _crear_animal(db_session, owner.id, catalog_refs, f"Mascota {nombre}")
        for offset in offsets:
            _crear_impago(db_session, animal.id, dia=_hoy() - timedelta(days=offset))

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    items = respuesta.json()["items"]
    assert [(item["owner_name"], item["total"]) for item in items] == [
        ("Ana", 3),
        ("Zoe", 3),
        ("Mario", 1),
    ]
    assert all(len(item["lines"]) == item["total"] for item in items)
    assert respuesta.json()["clients"] == 3


def test_mensaje_menciona_refuerzos_e_impagos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Avisos", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Bidu")
    hoy = _hoy()
    _crear_vacuna(db_session, animal.id, booster=hoy)
    _crear_impago(db_session, animal.id, dia=hoy - timedelta(days=40))
    # Sin costo: el servicio no se cobra, así que no es un impago.
    _crear_impago(db_session, animal.id, dia=hoy - timedelta(days=40), costo="0")
    # Reciente: todavía no entró en la ventana de impagos.
    _crear_impago(db_session, animal.id, dia=hoy - timedelta(days=2))

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["boosters"] == 1
    assert cuerpo["unpaid"] == 1
    assert cuerpo["with_phone"] == 1
    assert cuerpo["without_phone"] == 0
    item = cuerpo["items"][0]
    assert item["total"] == 2
    assert item["boosters"] == 1
    assert item["unpaid"] == 1
    assert "1 refuerzo" in item["message"]
    assert "1 servicio impago" in item["message"]
    assert any("Refuerzo de Antirrábica de Bidu" in linea for linea in item["lines"])
    assert any("sigue impago" in linea for linea in item["lines"])
    assert item["link"].startswith("https://wa.me/595981111111?text=")


def test_ventanas_de_dias_afectan_los_contadores(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Ventanas", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Mascota Ventanas")
    hoy = _hoy()
    _crear_vacuna(db_session, animal.id, booster=hoy + timedelta(days=3))
    _crear_impago(db_session, animal.id, dia=hoy - timedelta(days=10))
    _crear_impago(db_session, animal.id, dia=hoy - timedelta(days=40))

    sin_ventana = client.get(
        API, params={"booster_days": 0, "unpaid_days": 20}, headers=headers
    )
    con_ventana = client.get(
        API, params={"booster_days": 7, "unpaid_days": 5}, headers=headers
    )

    assert sin_ventana.status_code == 200 and con_ventana.status_code == 200
    assert sin_ventana.json()["boosters"] == 0
    assert sin_ventana.json()["unpaid"] == 1
    assert con_ventana.json()["boosters"] == 1
    assert con_ventana.json()["unpaid"] == 2


def test_refuerzo_vencido_sigue_generando_aviso(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Vencido", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Toby")
    _crear_vacuna(db_session, animal.id, booster=_hoy() - timedelta(days=45))

    respuesta = client.get(API, params={"booster_days": 0}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    assert respuesta.json()["boosters"] == 1


def test_animales_fallecidos_no_generan_recordatorios(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Doliente", cellphone="0981 111 111")
    fallecido = _crear_animal(
        db_session, owner.id, catalog_refs, "QEPD", fallecido=True
    )
    _crear_vacuna(db_session, fallecido.id, booster=_hoy() - timedelta(days=45))
    _crear_impago(db_session, fallecido.id, dia=_hoy() - timedelta(days=90))

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["items"] == []
    assert cuerpo["boosters"] == 0
    assert cuerpo["unpaid"] == 0
    assert cuerpo["clients"] == 0


def test_mensaje_incluye_firma_de_la_clinica_configurada(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    db_session.add(
        ClinicConfig(
            id=1,
            commercial_name="MedVet Centro",
            phone="021 123 456",
            whatsapp="0981 123 456",
        )
    )
    db_session.commit()
    owner = _crear_cliente(db_session, "Dueno Firma", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Firulais")
    _crear_vacuna(db_session, animal.id, booster=_hoy())

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    mensaje = respuesta.json()["items"][0]["message"]
    assert mensaje.endswith(
        "MedVet Centro\nTel: 021 123 456 · WhatsApp: 0981 123 456"
    )
    assert "MedVet%20Centro" in respuesta.json()["items"][0]["link"]


def test_citas_solas_no_generan_recordatorios(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    """Ni el nombre del tipo de consulta ni la antigüedad de la cita son señal."""
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Citas", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Sin Servicios")
    _crear_cita(db_session, animal.id, _hoy(), 9, "Vacuna antirrábica")
    _crear_cita(db_session, animal.id, _hoy() - timedelta(days=40), 10, "Consulta general")

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    assert respuesta.json()["items"] == []


def test_veterinario_ve_recordatorios_segun_matriz(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    # La matriz §2 le da al veterinario ver/crear/editar clientes (#47).
    headers = auth_headers(vet_user.username, vet_password)

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text


def test_recordatorios_requieren_permiso(
    client: TestClient,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(invitado_user.username, invitado_password)

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 403


def test_impago_cubre_cualquier_servicio_clinico_sin_cobrar(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    """El impago sale de `Service`, así que también alcanza a vacunas y exámenes."""
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Vacuna Impaga", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Luna")
    vacuna = _crear_vacuna(
        db_session, animal.id, booster=_hoy() + timedelta(days=200)
    )
    vacuna.service_cost = Decimal("150.00")
    db_session.commit()

    respuesta = client.get(API, params={"booster_days": 0}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["boosters"] == 0
    assert cuerpo["unpaid"] == 1


def test_servicio_cobrado_y_facturado_deja_de_ser_impago(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    """Regresión #75: cobrar y facturar saca el servicio de los recordatorios."""
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Cobrado", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Firulais")
    consulta = _crear_impago(db_session, animal.id, dia=_hoy() - timedelta(days=35))
    metodo = PaymentMethod(name="Efectivo")
    serie = InvoiceSerie(
        timbrado="12345678",
        serie="001-001",
        name="Principal",
        start_number=1,
        current_number=1,
        valid_from=_hoy() - timedelta(days=30),
        valid_until=_hoy() + timedelta(days=30),
        active=True,
    )
    db_session.add_all([metodo, serie])
    db_session.commit()

    cobro = client.post(
        "/api/v1/payments",
        json={
            "service_ids": [consulta.id],
            "installment": 1,
            "payments": [
                {"payment_method_id": metodo.id, "date": _hoy().isoformat()}
            ],
        },
        headers=headers,
    )
    assert cobro.status_code == 201, cobro.text
    assert cobro.json()["fully_paid"] is True
    db_session.refresh(consulta)
    assert consulta.paid is True

    respuesta = client.get(
        API, params={"booster_days": 0, "unpaid_days": 30}, headers=headers
    )

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["unpaid"] == 0
    assert cuerpo["items"] == []
