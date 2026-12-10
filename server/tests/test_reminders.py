from collections.abc import Callable
from datetime import date, datetime, time, timedelta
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
    _crear_cita(db_session, animal.id, _hoy(), 8, "Control general")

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
        animal = _crear_animal(
            db_session, owner.id, catalog_refs, f"Mascota {indice}"
        )
        _crear_cita(db_session, animal.id, _hoy(), 8 + indice, "Control general")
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
    horas = {"Zoe": (8, 9, 10), "Ana": (12, 13, 14), "Mario": (16,)}
    for nombre, lista_horas in horas.items():
        owner = _crear_cliente(db_session, nombre, cellphone="0981 111 111")
        animal = _crear_animal(db_session, owner.id, catalog_refs, f"Mascota {nombre}")
        for hora in lista_horas:
            _crear_cita(db_session, animal.id, _hoy(), hora, "Control general")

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
    _crear_cita(db_session, animal.id, hoy, 10, "Vacuna antirrábica")
    _crear_cita(db_session, animal.id, hoy - timedelta(days=40), 11, "Consulta general")
    _crear_cita(db_session, animal.id, hoy - timedelta(days=2), 12, "Control general")

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["boosters"] == 1
    assert cuerpo["unpaid"] == 1
    assert cuerpo["with_phone"] == 1
    assert cuerpo["without_phone"] == 0
    item = cuerpo["items"][0]
    assert item["total"] == 3
    assert item["boosters"] == 1
    assert item["unpaid"] == 1
    assert "1 refuerzo" in item["message"]
    assert "1 servicio impago" in item["message"]
    assert any("Refuerzo de Vacuna antirrábica de Bidu" in linea for linea in item["lines"])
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
    _crear_cita(db_session, animal.id, hoy - timedelta(days=10), 9, "Control general")
    _crear_cita(db_session, animal.id, hoy - timedelta(days=40), 11, "Consulta general")
    _crear_cita(db_session, animal.id, hoy + timedelta(days=3), 10, "Vacuna antirrábica")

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


def test_veterinario_no_filtra_clientes_ajenos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    candidates = (("Cliente Propio", vet_user.id), ("Cliente Ajeno", admin_user.id))
    for indice, (nombre, profesional_id) in enumerate(candidates):
        owner = _crear_cliente(db_session, nombre, cellphone="0981 111 111")
        animal = _crear_animal(db_session, owner.id, catalog_refs, f"Mascota {indice}")
        _crear_cita(
            db_session,
            animal.id,
            _hoy(),
            9 + indice,
            "Control general",
            professional_id=profesional_id,
        )

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    nombres = {item["owner_name"] for item in respuesta.json()["items"]}
    assert nombres == {"Cliente Propio", "Cliente Ajeno"}


def test_recordatorios_requieren_permiso(
    client: TestClient,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(invitado_user.username, invitado_password)

    respuesta = client.get(API, headers=headers)

    assert respuesta.status_code == 403
