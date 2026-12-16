from collections.abc import Callable
from datetime import date, timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.models.animal import Animal
from app.models.invoicing import Invoice, InvoiceSerie
from app.models.user import User

API = "/api/v1/clients"


def _payload(**overrides) -> dict:
    base = {
        "name": "María González",
        "cedula": "4512345",
        "email": "maria@example.com",
        "phone": "021-555-123",
        "cellphone": "+595981111222",
        "city": "Asunción",
        "street": "Av. Mcal. López",
        "number": 1234,
        "district": "Villa Morra",
        "state": "Central",
        "country": "PY",
        "note": "Cliente de prueba",
        "contacts": [
            {"name": "Hijo", "phone": "021-555-999", "cellphone": ""},
        ],
    }
    base.update(overrides)
    return base


def test_alta_con_contactos_y_busqueda(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    creado = client.post(API, json=_payload(), headers=headers)
    assert creado.status_code == 201, creado.text
    body = creado.json()
    assert body["cedula"] == "4512345"
    assert len(body["contacts"]) == 1
    assert body["warnings"] == []

    por_cedula = client.get(API, params={"q": "4512345"}, headers=headers).json()
    assert por_cedula["total"] == 1
    por_email = client.get(API, params={"q": "maria@"}, headers=headers).json()
    assert por_email["total"] == 1


def test_cedula_unica_parcial(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    assert client.post(API, json=_payload(), headers=headers).status_code == 201
    duplicada = client.post(API, json=_payload(name="Otra Persona"), headers=headers)
    assert duplicada.status_code == 409

    sin_cedula_1 = client.post(API, json=_payload(name="Sin Cédula 1", cedula=""), headers=headers)
    sin_cedula_2 = client.post(API, json=_payload(name="Sin Cédula 2", cedula=""), headers=headers)
    assert sin_cedula_1.status_code == 201
    assert sin_cedula_2.status_code == 201


def test_validaciones_de_cedula_y_telefono(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    assert client.post(API, json=_payload(cedula="12"), headers=headers).status_code == 422
    assert client.post(API, json=_payload(cedula="abcdefg"), headers=headers).status_code == 422
    assert client.post(API, json=_payload(phone="021-ABC"), headers=headers).status_code == 422


def test_aviso_de_nombre_duplicado(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    assert client.post(API, json=_payload(), headers=headers).status_code == 201
    segundo = client.post(API, json=_payload(cedula="7654321"), headers=headers)
    assert segundo.status_code == 201
    assert segundo.json()["warnings"] == ["duplicate_name"]


def test_patch_reemplaza_contactos(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client_id = client.post(API, json=_payload(), headers=headers).json()["id"]

    actualizado = client.patch(
        f"{API}/{client_id}",
        json={
            "city": "Encarnación",
            "contacts": [{"name": "Veterinaria", "phone": "", "cellphone": "+595971234567"}],
        },
        headers=headers,
    )
    assert actualizado.status_code == 200
    body = actualizado.json()
    assert body["city"] == "Encarnación"
    assert [c["name"] for c in body["contacts"]] == ["Veterinaria"]


def test_borrado_bloqueado_por_animales(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client_id = client.post(API, json=_payload(), headers=headers).json()["id"]
    db_session.add(
        Animal(
            owner_id=client_id,
            specie_id=catalog_refs["specie_id"],
            breed_id=catalog_refs["breed_id"],
            color_id=catalog_refs["color_id"],
            name="Michi",
        ),
    )
    db_session.commit()

    check = client.get(f"{API}/{client_id}/delete-check", headers=headers)
    assert check.json()["animales"] == 1

    borrado = client.delete(f"{API}/{client_id}", headers=headers)
    assert borrado.status_code == 409


def test_borrado_cliente_con_factura_devuelve_409(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client_id = client.post(API, json=_payload(), headers=headers).json()["id"]

    hoy = date.today()
    serie = InvoiceSerie(
        timbrado="99999999",
        serie="001-002",
        name="Serie de prueba",
        start_number=1,
        current_number=2,
        valid_from=hoy,
        valid_until=hoy + timedelta(days=30),
        active=True,
    )
    db_session.add(serie)
    db_session.commit()
    db_session.refresh(serie)
    factura = Invoice(
        serie_id=serie.id,
        number="001-002-00000001",
        date=hoy,
        client_id=client_id,
        client_name="María González",
        total_amount=Decimal("50000.00"),
    )
    db_session.add(factura)
    db_session.commit()
    db_session.refresh(factura)

    borrado = client.delete(f"{API}/{client_id}", headers=headers)
    assert borrado.status_code == 409
    assert client.get(f"{API}/{client_id}", headers=headers).status_code == 200
    assert db_session.get(Invoice, factura.id) is not None


def test_borrado_cliente_con_animal_concurrente_devuelve_409(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client_id = client.post(API, json=_payload(), headers=headers).json()["id"]

    def _commit_en_colision(*_args, **_kwargs):
        raise IntegrityError(
            "DELETE FROM clients",
            {},
            Exception("insert or update on table animals violates foreign key constraint"),
        )

    monkeypatch.setattr(Session, "commit", _commit_en_colision)
    borrado = client.delete(f"{API}/{client_id}", headers=headers)
    monkeypatch.undo()

    assert borrado.status_code == 409
    assert client.get(f"{API}/{client_id}", headers=headers).status_code == 200


def test_borrado_y_export_csv(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client_id = client.post(API, json=_payload(), headers=headers).json()["id"]

    export = client.get(f"{API}/export.csv", headers=headers)
    assert export.status_code == 200
    assert export.headers["content-type"].startswith("text/csv")
    assert "María González" in export.text
    assert export.text.startswith("\ufeff")
    assert export.text.lstrip("\ufeff").splitlines()[0].startswith("id,nombre,cedula")

    assert client.delete(f"{API}/{client_id}", headers=headers).status_code == 204
    assert client.get(f"{API}/{client_id}", headers=headers).status_code == 404


def test_delta_sync_updated_since(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client.post(API, json=_payload(), headers=headers)

    futuro = "2099-01-01T00:00:00Z"
    assert client.get(API, params={"updated_since": futuro}, headers=headers).json()["total"] == 0

    pasado = "2000-01-01T00:00:00Z"
    assert client.get(API, params={"updated_since": pasado}, headers=headers).json()["total"] == 1


def test_idempotencia_en_alta_de_cliente(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = {**auth_headers(admin_user.username, admin_password), "Idempotency-Key": "cli-abc-1"}

    primero = client.post(API, json=_payload(), headers=headers)
    segundo = client.post(API, json=_payload(), headers=headers)

    assert primero.status_code == 201
    assert segundo.status_code == 201
    assert primero.json()["id"] == segundo.json()["id"]

    listado = client.get(API, headers={"Authorization": headers["Authorization"]}).json()
    assert listado["total"] == 1
