from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from decimal import Decimal

from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.models.appointment import Appointment
from app.models.catalog import Breed, Specie
from app.models.service import Consultation, ConsultationType
from app.models.user import User

API = "/api/v1/animals"


def _payload(catalog_refs: dict[str, int], owner_id: int, **overrides) -> dict:
    base = {
        "owner_id": owner_id,
        "specie_id": catalog_refs["specie_id"],
        "breed_id": catalog_refs["breed_id"],
        "color_id": catalog_refs["color_id"],
        "name": "Firulais",
        "sex": "male",
        "fur": "short",
        "birthdate": "2020-05-01",
        "spay_neuter": False,
        "microchip": "",
        "note": "",
    }
    base.update(overrides)
    return base


def test_alta_y_filtros(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    creado = client.post(API, json=_payload(catalog_refs, sample_client["id"]), headers=headers)
    assert creado.status_code == 201, creado.text
    body = creado.json()
    assert body["specie_name"] == "Canino"
    assert body["breed_name"]
    assert body["color_name"]

    por_nombre = client.get(API, params={"q": "firu"}, headers=headers).json()
    assert por_nombre["total"] == 1
    por_owner = client.get(API, params={"owner_id": sample_client["id"]}, headers=headers).json()
    assert por_owner["total"] == 1


def test_raza_o_color_de_otra_especie(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    felino = db_session.scalar(select(Specie).where(Specie.name == "Felino"))
    assert felino is not None
    raza_felina = db_session.scalar(select(Breed).where(Breed.specie_id == felino.id))

    respuesta = client.post(
        API,
        json=_payload(catalog_refs, sample_client["id"], breed_id=raza_felina.id),
        headers=headers,
    )
    assert respuesta.status_code == 422


def test_fecha_de_nacimiento_futura(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    futura = (datetime.now(UTC).date() + timedelta(days=1)).isoformat()
    respuesta = client.post(
        API,
        json=_payload(catalog_refs, sample_client["id"], birthdate=futura),
        headers=headers,
    )
    assert respuesta.status_code == 422


def test_microchip_unico_parcial(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    assert (
        client.post(
            API,
            json=_payload(catalog_refs, sample_client["id"], microchip="ABC123"),
            headers=headers,
        ).status_code
        == 201
    )
    assert (
        client.post(
            API,
            json=_payload(catalog_refs, sample_client["id"], name="Otro", microchip="ABC123"),
            headers=headers,
        ).status_code
        == 409
    )
    assert (
        client.post(
            API,
            json=_payload(catalog_refs, sample_client["id"], name="Sin chip 1", microchip=""),
            headers=headers,
        ).status_code
        == 201
    )


def test_veterinario_no_puede_borrar(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    animal = client.post(API, json=_payload(catalog_refs, sample_client["id"]), headers=headers)
    assert animal.status_code == 201

    borrado = client.delete(f"{API}/{animal.json()['id']}", headers=headers)
    assert borrado.status_code == 403


def test_borrado_con_citas_bloqueado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = client.post(
        API,
        json=_payload(catalog_refs, sample_client["id"]),
        headers=headers,
    ).json()["id"]

    ahora = datetime.now(UTC)
    db_session.add(
        Appointment(
            animal_id=animal_id,
            consultation_type_name="Consulta",
            start_at=ahora,
            end_at=ahora + timedelta(minutes=30),
            status="pending",
        ),
    )
    db_session.commit()

    check = client.get(f"{API}/{animal_id}/delete-check", headers=headers)
    assert check.json() == {"citas": 1, "servicios": 0, "total": 1}
    assert client.delete(f"{API}/{animal_id}", headers=headers).status_code == 409


def test_borrado_con_servicios_clinicos_bloqueado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = client.post(
        API,
        json=_payload(catalog_refs, sample_client["id"]),
        headers=headers,
    ).json()["id"]

    tipo = ConsultationType(name="Consulta general", price=Decimal("150.00"))
    db_session.add(tipo)
    db_session.commit()
    db_session.refresh(tipo)
    consulta = Consultation(
        animal_id=animal_id,
        date=datetime.now(UTC).date(),
        service_cost=tipo.price,
        consultation_type_id=tipo.id,
    )
    db_session.add(consulta)
    db_session.commit()
    db_session.refresh(consulta)

    check = client.get(f"{API}/{animal_id}/delete-check", headers=headers)
    assert check.status_code == 200
    assert check.json() == {"citas": 0, "servicios": 1, "total": 1}

    borrado = client.delete(f"{API}/{animal_id}", headers=headers)
    assert borrado.status_code == 409
    assert "servicio" in borrado.json()["detail"]
    assert client.get(f"{API}/{animal_id}", headers=headers).status_code == 200
    assert db_session.get(Consultation, consulta.id) is not None


def test_idempotencia_en_alta_de_animal(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = {
        **auth_headers(admin_user.username, admin_password),
        "Idempotency-Key": "animal-abc-1",
    }
    primero = client.post(API, json=_payload(catalog_refs, sample_client["id"]), headers=headers)
    segundo = client.post(API, json=_payload(catalog_refs, sample_client["id"]), headers=headers)

    assert primero.status_code == 201
    assert segundo.status_code == 201
    assert primero.json()["id"] == segundo.json()["id"]

    listado = client.get(API, headers={"Authorization": headers["Authorization"]}).json()
    assert listado["total"] == 1
