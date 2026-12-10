from collections.abc import Callable
from datetime import UTC, date, datetime, time, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.datetimes import naive_utc
from app.core.whatsapp import normalize_phone, wa_link
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.client import Client
from app.models.service import Consultation
from app.models.user import User

REMINDERS = "/api/v1/reminders/whatsapp"
APPOINTMENTS = "/api/v1/appointments"
SEARCH = "/api/v1/search"
DASHBOARD = "/api/v1/dashboard/summary"

TZ_NAME = "America/Asuncion"


def _tz() -> ZoneInfo:
    return ZoneInfo(get_settings().timezone)


def _hoy() -> date:
    return datetime.now(_tz()).date()


def _local(dia: date, hora: int, minuto: int = 0) -> datetime:
    return datetime.combine(dia, time(hour=hora, minute=minuto), tzinfo=_tz())


def _crear_cliente(db: Session, nombre: str, *, cellphone: str = "") -> Client:
    cliente = Client(name=nombre, cedula="", cellphone=cellphone)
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
    inicio: datetime,
    tipo: str,
    *,
    status: str = "pending",
    professional_id: int | None = None,
    minutos: int = 30,
) -> Appointment:
    cita = Appointment(
        animal_id=animal_id,
        professional_id=professional_id,
        consultation_type_name=tipo,
        start_at=naive_utc(inicio),
        end_at=naive_utc(inicio + timedelta(minutes=minutos)),
        status=status,
    )
    db.add(cita)
    db.commit()
    db.refresh(cita)
    return cita


@pytest.mark.parametrize("status", ["cancelled", "no_show", "attended"])
def test_recordatorios_ignoran_citas_cerradas_o_atendidas(
    status: str,
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, f"Dueno {status}", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, f"Mascota {status}")
    _crear_cita(
        db_session,
        animal.id,
        _local(_hoy() - timedelta(days=40), 10),
        "Vacuna antirrábica",
        status=status,
    )

    respuesta = client.get(REMINDERS, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["items"] == []
    assert cuerpo["boosters"] == 0
    assert cuerpo["unpaid"] == 0
    assert cuerpo["clients"] == 0


def test_recordatorios_respetan_ventanas_y_no_usan_catch_all(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    hoy = _hoy()

    valido = _crear_cliente(db_session, "Dueno Valido", cellphone="0981 111 111")
    animal_valido = _crear_animal(db_session, valido.id, catalog_refs, "Bidu")
    _crear_cita(
        db_session,
        animal_valido.id,
        _local(hoy - timedelta(days=40), 10),
        "Vacuna antirrábica",
    )
    _crear_cita(db_session, animal_valido.id, _local(hoy, 10), "Control general")

    futuro = _crear_cliente(db_session, "Dueno Futuro", cellphone="0981 222 222")
    animal_futuro = _crear_animal(db_session, futuro.id, catalog_refs, "Futuro")
    _crear_cita(
        db_session,
        animal_futuro.id,
        _local(hoy + timedelta(days=10), 10),
        "Vacuna antirrábica",
    )

    generico = _crear_cliente(db_session, "Dueno Generico", cellphone="0981 333 333")
    animal_generico = _crear_animal(db_session, generico.id, catalog_refs, "Generico")
    _crear_cita(
        db_session,
        animal_generico.id,
        _local(hoy - timedelta(days=10), 10),
        "Consulta general",
    )

    respuesta = client.get(REMINDERS, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert [item["owner_name"] for item in cuerpo["items"]] == ["Dueno Valido"]
    assert cuerpo["boosters"] == 1
    assert cuerpo["unpaid"] == 0
    assert cuerpo["clients"] == 1
    lineas = cuerpo["items"][0]["lines"]
    assert len(lineas) == 1
    assert all("Control general" not in linea for linea in lineas)


def test_recordatorios_sin_avisos_no_devuelven_items(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Sin Avisos", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Tranquilo")
    _crear_cita(db_session, animal.id, _local(_hoy(), 9), "Control general")

    respuesta = client.get(REMINDERS, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["items"] == []
    assert cuerpo["clients"] == 0
    assert cuerpo["with_phone"] == 0
    assert cuerpo["without_phone"] == 0
    assert "0 refuerzos" not in respuesta.text
    assert "0 servicios impagos" not in respuesta.text


def test_refuerzo_impago_viejo_cuenta_una_sola_vez(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Doble", cellphone="0981 111 111")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Doble")
    _crear_cita(
        db_session,
        animal.id,
        _local(_hoy() - timedelta(days=40), 11),
        "Vacuna antirrábica",
    )

    respuesta = client.get(
        REMINDERS,
        params={"booster_days": 0, "unpaid_days": 30},
        headers=headers,
    )

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    item = cuerpo["items"][0]
    assert cuerpo["boosters"] == item["boosters"] == 1
    assert cuerpo["unpaid"] == item["unpaid"] == 0
    assert item["total"] == 1
    assert len(item["lines"]) == 1
    assert "Refuerzo de Vacuna antirrábica" in item["lines"][0]
    assert "1 refuerzo" in item["message"]
    assert "0 servicios impagos" in item["message"]
    assert "sigue impago" not in item["message"]


def test_whatsapp_reminders_exige_permiso_de_clientes(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    recepcion_user: User,
    recepcion_password: str,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    vet_headers = auth_headers(vet_user.username, vet_password)
    negado = client.get(REMINDERS, headers=vet_headers)
    assert negado.status_code == 403
    assert "client.view_client" in negado.json()["detail"]

    for usuario, password in (
        (recepcion_user, recepcion_password),
        (oficina_user, oficina_password),
    ):
        headers = auth_headers(usuario.username, password)
        assert client.get(REMINDERS, headers=headers).status_code == 200


def test_timezone_local_en_busqueda_y_solapamiento(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("TIMEZONE", TZ_NAME)
    get_settings.cache_clear()
    try:
        headers = auth_headers(admin_user.username, admin_password)
        tz = ZoneInfo(TZ_NAME)
        dia_local = datetime.now(tz).date() + timedelta(days=1)
        inicio = datetime.combine(dia_local, time(hour=21, minute=30), tzinfo=tz)
        assert inicio.utcoffset() == timedelta(hours=-3)
        assert inicio.astimezone(UTC).date() == dia_local + timedelta(days=1)

        owner = _crear_cliente(db_session, "Dueno Nocturno")
        animal = _crear_animal(db_session, owner.id, catalog_refs, "Michi Nocturno")
        _crear_cita(db_session, animal.id, inicio, "Consulta Nocturna")

        buscado = client.get(SEARCH, params={"q": "Nocturna"}, headers=headers)
        assert buscado.status_code == 200, buscado.text
        citas = buscado.json()["appointments"]
        assert len(citas) == 1
        subtitulo = citas[0]["subtitle"]
        assert f"{dia_local:%d/%m/%Y}" in subtitulo
        assert f"{dia_local + timedelta(days=1):%d/%m/%Y}" not in subtitulo

        choque = client.post(
            APPOINTMENTS,
            json={
                "animal_id": animal.id,
                "consultation_type_name": "Consulta Nocturna",
                "start_at": inicio.isoformat(),
                "end_at": (inicio + timedelta(minutes=30)).isoformat(),
            },
            headers=headers,
        )
        assert choque.status_code == 409, choque.text
        assert choque.json()["code"] == "CONFLICT_APPOINTMENT_OVERLAP"
        detalle = choque.json()["detail"]
        assert "21:30" in detalle
        assert "22:00" in detalle
        assert "00:30" not in detalle
    finally:
        get_settings.cache_clear()


def test_codigo_pais_configurable_y_alias(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("MEDVET_PHONE_COUNTRY_CODE", raising=False)
    monkeypatch.delenv("PHONE_COUNTRY_CODE", raising=False)
    get_settings.cache_clear()
    try:
        assert normalize_phone("0981 111 111") == "595981111111"

        monkeypatch.setenv("PHONE_COUNTRY_CODE", "598")
        get_settings.cache_clear()
        assert normalize_phone("0981 111 111") == "598981111111"
        assert wa_link("0981 111 111", "Hola").startswith("https://wa.me/598981111111?text=")

        monkeypatch.setenv("MEDVET_PHONE_COUNTRY_CODE", "597")
        get_settings.cache_clear()
        assert normalize_phone("0981 111 111") == "597981111111"
        assert wa_link("0981 111 111", "Hola").startswith("https://wa.me/597981111111?text=")
    finally:
        get_settings.cache_clear()


def test_buscador_escapa_porcentaje_y_guion_bajo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Ana Comodin")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Mascota Comodin")
    _crear_cita(db_session, animal.id, _local(_hoy() + timedelta(days=2), 10), "Consulta")

    for termino in ("%", "_"):
        respuesta = client.get(SEARCH, params={"q": termino}, headers=headers)
        assert respuesta.status_code == 200, respuesta.text
        cuerpo = respuesta.json()
        assert cuerpo["clients"] == []
        assert cuerpo["animals"] == []
        assert cuerpo["appointments"] == []


def test_tipo_de_consulta_solo_espacios_devuelve_422(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Espacios")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Espacios")
    inicio = _local(_hoy() + timedelta(days=2), 15)

    creada = client.post(
        APPOINTMENTS,
        json={
            "animal_id": animal.id,
            "consultation_type_name": "   ",
            "start_at": inicio.isoformat(),
            "end_at": (inicio + timedelta(minutes=30)).isoformat(),
        },
        headers=headers,
    )
    assert creada.status_code == 422, creada.text

    valida = client.post(
        APPOINTMENTS,
        json={
            "animal_id": animal.id,
            "consultation_type_name": "Consulta valida",
            "start_at": inicio.isoformat(),
            "end_at": (inicio + timedelta(minutes=30)).isoformat(),
        },
        headers=headers,
    )
    assert valida.status_code == 201, valida.text

    actualizada = client.patch(
        f"{APPOINTMENTS}/{valida.json()['id']}",
        json={"consultation_type_name": " \t "},
        headers=headers,
    )
    assert actualizada.status_code == 422, actualizada.text


def _consultation_type_id(db_session: Session) -> int:
    from sqlalchemy import select

    from app.models.service import ConsultationType

    tipo = db_session.scalar(select(ConsultationType))
    if tipo is None:
        tipo = ConsultationType(name="Consulta general", price=Decimal("150.00"))
        db_session.add(tipo)
        db_session.commit()
        db_session.refresh(tipo)
    return tipo.id


def test_delete_devuelve_200_con_resultado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Borrado")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Borrado")
    dia = _hoy() + timedelta(days=2)

    simple = _crear_cita(db_session, animal.id, _local(dia, 16), "Consulta simple")
    borrado = client.delete(f"{APPOINTMENTS}/{simple.id}", headers=headers)
    assert borrado.status_code == 200
    assert borrado.status_code != 204
    assert borrado.content
    assert borrado.json()["result"] == "deleted"
    assert borrado.json()["appointment"] is None
    assert db_session.get(Appointment, simple.id) is None

    con_consulta = _crear_cita(db_session, animal.id, _local(dia, 17), "Consulta enlazada")
    consulta = Consultation(
        animal_id=animal.id,
        date=_hoy(),
        service_cost=Decimal("150.00"),
        consultation_type_id=_consultation_type_id(db_session),
    )
    db_session.add(consulta)
    db_session.commit()
    con_consulta.consultation_id = consulta.id
    db_session.commit()
    conservada = client.delete(f"{APPOINTMENTS}/{con_consulta.id}", headers=headers)
    assert conservada.status_code == 200
    assert conservada.status_code != 204
    assert conservada.content
    assert conservada.json()["result"] == "cancelled"
    assert conservada.json()["appointment"]["status"] == "cancelled"
    fila = db_session.get(Appointment, con_consulta.id)
    assert fila is not None
    assert fila.status == "cancelled"
    assert fila.consultation_id == consulta.id


def test_semana_de_agenda_arranca_el_lunes(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    hoy = _hoy()
    lunes = hoy - timedelta(days=hoy.weekday())
    miercoles = lunes + timedelta(days=2)
    domingo = lunes + timedelta(days=6)
    owner = _crear_cliente(db_session, "Dueno Semana")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Semanal")

    en_lunes = _crear_cita(db_session, animal.id, _local(lunes, 9), "Consulta lunes")
    en_domingo = _crear_cita(db_session, animal.id, _local(domingo, 20), "Consulta domingo")
    _crear_cita(db_session, animal.id, _local(lunes - timedelta(days=1), 9), "Consulta previa")
    _crear_cita(db_session, animal.id, _local(lunes + timedelta(days=7), 9), "Consulta siguiente")

    respuesta = client.get(
        APPOINTMENTS,
        params={"date": miercoles.isoformat(), "view": "week"},
        headers=headers,
    )

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["total"] == 2
    assert {item["id"] for item in cuerpo["items"]} == {en_lunes.id, en_domingo.id}


def test_listado_incluye_cita_que_solapa_con_el_dia(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    hoy = _hoy()
    owner = _crear_cliente(db_session, "Dueno Solape")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Solape")

    anoche = _local(hoy - timedelta(days=1), 23)
    cruza = _crear_cita(db_session, animal.id, anoche, "Consulta nocturna", minutos=90)
    _crear_cita(
        db_session,
        animal.id,
        _local(hoy - timedelta(days=1), 10),
        "Consulta de ayer",
    )

    respuesta = client.get(
        APPOINTMENTS,
        params={"date": hoy.isoformat()},
        headers=headers,
    )

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["total"] == 1
    assert [item["id"] for item in cuerpo["items"]] == [cruza.id]


def test_veterinario_scopeado_por_profesional(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    manana = _hoy() + timedelta(days=1)
    owner = _crear_cliente(db_session, "Dueno Scope")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Scope")
    propia = _crear_cita(
        db_session,
        animal.id,
        _local(manana, 10),
        "Consulta propia",
        professional_id=vet_user.id,
    )
    _crear_cita(
        db_session,
        animal.id,
        _local(manana, 11),
        "Consulta ajena",
        professional_id=admin_user.id,
    )

    vet_headers = auth_headers(vet_user.username, vet_password)
    params = {"date": manana.isoformat()}

    pulso = client.get(f"{APPOINTMENTS}/pulse", params=params, headers=vet_headers)
    assert pulso.status_code == 200, pulso.text
    assert sum(pulso.json()["counts"].values()) == 1
    assert [item["id"] for item in pulso.json()["next"]] == [propia.id]

    listado = client.get(APPOINTMENTS, params=params, headers=vet_headers)
    assert listado.status_code == 200, listado.text
    assert listado.json()["total"] == 1
    assert [item["id"] for item in listado.json()["items"]] == [propia.id]

    resumen = client.get(DASHBOARD, params=params, headers=vet_headers)
    assert resumen.status_code == 200, resumen.text
    assert resumen.json()["total"] == 1
    assert resumen.json()["blocking"] == 1

    admin_headers = auth_headers(admin_user.username, admin_password)
    todo = client.get(APPOINTMENTS, params=params, headers=admin_headers)
    assert todo.status_code == 200, todo.text
    assert todo.json()["total"] == 2
