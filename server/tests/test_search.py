from collections.abc import Callable
from datetime import UTC, datetime, timedelta

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.api.v1 import search
from app.core.datetimes import naive_utc
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.client import Client
from app.models.user import User

API = "/api/v1/search"


def _crear_cliente(db: Session, nombre: str, cedula: str = "") -> Client:
    cliente = Client(name=nombre, cedula=cedula, cellphone="0981111111")
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    return cliente


def _crear_animal(
    db: Session,
    owner_id: int,
    catalog_refs: dict[str, int],
    nombre: str,
    microchip: str = "",
) -> Animal:
    animal = Animal(
        owner_id=owner_id,
        specie_id=catalog_refs["specie_id"],
        breed_id=catalog_refs["breed_id"],
        color_id=catalog_refs["color_id"],
        name=nombre,
        microchip=microchip,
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
    professional_id: int | None = None,
) -> Appointment:
    cita = Appointment(
        animal_id=animal_id,
        professional_id=professional_id,
        consultation_type_name=tipo,
        start_at=naive_utc(inicio),
        end_at=naive_utc(inicio + timedelta(minutes=30)),
        status="pending",
    )
    db.add(cita)
    db.commit()
    db.refresh(cita)
    return cita


def test_buscador_con_q_vacia_devuelve_listas_vacias(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    respuesta = client.get(API, params={"q": "   "}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["q"] == ""
    assert cuerpo["clients"] == []
    assert cuerpo["animals"] == []
    assert cuerpo["appointments"] == []


def test_buscador_sin_resultados_devuelve_200_vacio(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    respuesta = client.get(API, params={"q": "noexiste123"}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    assert all(respuesta.json()[clave] == [] for clave in ("clients", "animals", "appointments"))


def test_buscador_devuelve_id_etiqueta_subtitulo_y_tipo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    dueno = _crear_cliente(db_session, "Fulano Distintivo", "1234567")
    mascota = _crear_animal(
        db_session, dueno.id, catalog_refs, "Mascota Distintiva", "CHIP987"
    )
    inicio = datetime.now(UTC) + timedelta(days=2)
    _crear_cita(db_session, mascota.id, inicio, "Consulta Distintiva")

    respuesta = client.get(API, params={"q": "Distintiv"}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert {item["type"] for item in cuerpo["clients"]} == {"client"}
    assert {item["type"] for item in cuerpo["animals"]} == {"animal"}
    assert {item["type"] for item in cuerpo["appointments"]} == {"appointment"}
    cliente = cuerpo["clients"][0]
    animal = cuerpo["animals"][0]
    cita = cuerpo["appointments"][0]
    assert set(cliente) == {"id", "type", "label", "subtitle"}
    assert cliente["id"] == dueno.id
    assert cliente["label"] == "Fulano Distintivo"
    assert "1234567" in cliente["subtitle"]
    assert animal["id"] == mascota.id
    assert "Fulano Distintivo" in animal["subtitle"]
    assert cita["type"] == "appointment"
    assert "Mascota Distintiva" in cita["subtitle"]


def test_buscador_limita_a_20_resultados_por_tipo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    dueno = _crear_cliente(db_session, "Dueno Limitado")
    base = datetime.now(UTC) + timedelta(days=3)
    for indice in range(25):
        cliente = _crear_cliente(db_session, f"Limitado {indice:02d}")
        animal = _crear_animal(
            db_session, cliente.id, catalog_refs, f"Limitado {indice:02d}"
        )
        _crear_cita(
            db_session,
            animal.id,
            base + timedelta(hours=indice),
            "Consulta Limitada",
        )
    _crear_animal(db_session, dueno.id, catalog_refs, "Limitado extra")

    respuesta = client.get(API, params={"q": "Limitado"}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert len(cuerpo["clients"]) == 20
    assert len(cuerpo["animals"]) == 20
    assert len(cuerpo["appointments"]) == 20


def test_buscador_por_tipo_de_servicio(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    owner = _crear_cliente(db_session, "Dueno Tipo")
    animal = _crear_animal(db_session, owner.id, catalog_refs, "Mascota Tipo")
    _crear_cita(
        db_session,
        animal.id,
        datetime.now(UTC) + timedelta(days=4),
        "Vacuna antirrábica",
    )

    respuesta = client.get(API, params={"q": "vacuna"}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    citas = respuesta.json()["appointments"]
    assert len(citas) == 1
    assert citas[0]["label"] == "Vacuna antirrábica"


def test_buscador_oculta_bloques_sin_permiso(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    dueno = _crear_cliente(db_session, "Cliente Veterinario")
    _crear_animal(db_session, dueno.id, catalog_refs, "Animal Veterinario")
    # El rol interno que no tenga `client.*` no ve el bloque de clientes; hoy los
    # tres roles de la matriz lo tienen, así que se simula el permiso faltante.
    monkeypatch.setattr(
        search,
        "has_permission",
        lambda _role, codename: codename != "client.view_client",
    )

    respuesta = client.get(API, params={"q": "Veterinario"}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["clients"] == []
    assert len(cuerpo["animals"]) == 1


def test_buscador_requiere_permiso(
    client: TestClient,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(invitado_user.username, invitado_password)

    respuesta = client.get(API, params={"q": "algo"}, headers=headers)

    assert respuesta.status_code == 403


def test_buscador_veterinario_no_ve_citas_de_otros(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    dueno = _crear_cliente(db_session, "Dueno Filtro Vet")
    animal = _crear_animal(db_session, dueno.id, catalog_refs, "Mascota Filtro Vet")
    base = datetime.now(UTC) + timedelta(days=5)
    propia = _crear_cita(
        db_session,
        animal.id,
        base,
        "Filtro Propia",
        professional_id=vet_user.id,
    )
    ajena = _crear_cita(
        db_session,
        animal.id,
        base + timedelta(hours=1),
        "Filtro Ajena",
        professional_id=admin_user.id,
    )
    sin_profesional = _crear_cita(
        db_session,
        animal.id,
        base + timedelta(hours=2),
        "Filtro Libre",
    )

    respuesta = client.get(API, params={"q": "Filtro"}, headers=headers)

    assert respuesta.status_code == 200, respuesta.text
    ids = {item["id"] for item in respuesta.json()["appointments"]}
    assert propia.id in ids
    assert sin_profesional.id in ids
    assert ajena.id not in ids
