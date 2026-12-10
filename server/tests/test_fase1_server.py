import secrets
from collections.abc import Callable
from typing import Any

from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.models.user import User

CLIENTS = "/api/v1/clients"
ANIMALS = "/api/v1/animals"
APPOINTMENTS = "/api/v1/appointments"
USERS = "/api/v1/users"


def _client_payload(**overrides: Any) -> dict[str, Any]:
    base: dict[str, Any] = {
        "name": "María González",
        "cedula": "4512345",
        "email": "maria@example.com",
        "phone": "",
        "cellphone": "",
        "city": "Asunción",
        "country": "PY",
        "contacts": [],
    }
    base.update(overrides)
    return base


def _animal_payload(
    catalog_refs: dict[str, int], owner_id: int, **overrides: Any
) -> dict[str, Any]:
    base: dict[str, Any] = {
        "owner_id": owner_id,
        "specie_id": catalog_refs["specie_id"],
        "breed_id": catalog_refs["breed_id"],
        "color_id": catalog_refs["color_id"],
        "name": "Firulais",
        "microchip": "",
        "note": "",
    }
    base.update(overrides)
    return base


def test_administracion_no_crea_ni_promueve_admin(
    client: TestClient,
    oficina_user: User,
    oficina_password: str,
    vet_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(oficina_user.username, oficina_password)

    crear_admin = client.post(
        USERS,
        json={"username": "root.falso", "password": secrets.token_urlsafe(16), "role": "admin"},
        headers=headers,
    )
    assert crear_admin.status_code == 403

    promover = client.patch(f"{USERS}/{vet_user.id}", json={"role": "admin"}, headers=headers)
    assert promover.status_code == 403

    propio = client.patch(f"{USERS}/{oficina_user.id}", json={"role": "admin"}, headers=headers)
    assert propio.status_code == 403

    crear_vet = client.post(
        USERS,
        json={
            "username": "nuevo.vet",
            "password": secrets.token_urlsafe(16),
            "role": "veterinario",
        },
        headers=headers,
    )
    assert crear_vet.status_code == 201


def test_animales_exige_permiso_de_lectura(
    client: TestClient,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(invitado_user.username, invitado_password)

    assert client.get(ANIMALS, headers=headers).status_code == 403
    assert client.get(f"{ANIMALS}/1", headers=headers).status_code == 403
    assert client.get(f"{ANIMALS}/1/delete-check", headers=headers).status_code == 403


def test_idempotencia_por_ruta_y_cuerpo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    auth = auth_headers(admin_user.username, admin_password)
    headers = {**auth, "Idempotency-Key": "scope-1"}

    creado = client.post(CLIENTS, json=_client_payload(), headers=headers)
    assert creado.status_code == 201, creado.text

    otro_endpoint = client.post(
        ANIMALS,
        json=_animal_payload(catalog_refs, sample_client["id"]),
        headers=headers,
    )
    assert otro_endpoint.status_code == 201, otro_endpoint.text
    assert otro_endpoint.json()["id"] != creado.json()["id"]

    distinto_cuerpo = client.post(
        CLIENTS,
        json=_client_payload(name="Otra Persona", cedula="7654321"),
        headers=headers,
    )
    assert distinto_cuerpo.status_code == 409

    clave_larga = client.post(
        CLIENTS,
        json=_client_payload(cedula="1111111"),
        headers={**auth, "Idempotency-Key": "k" * 80},
    )
    assert clave_larga.status_code == 422


def test_updated_since_tras_patch_solo_de_contactos(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    creado = client.post(CLIENTS, json=_client_payload(), headers=headers)
    client_id = creado.json()["id"]

    actualizado = client.patch(
        f"{CLIENTS}/{client_id}",
        json={"contacts": [{"name": "Hijo", "phone": "", "cellphone": ""}]},
        headers=headers,
    )
    assert actualizado.status_code == 200
    assert actualizado.json()["updated_at"] > creado.json()["updated_at"]

    delta = client.get(
        CLIENTS,
        params={"updated_since": creado.json()["updated_at"]},
        headers=headers,
    ).json()
    assert any(item["id"] == client_id for item in delta["items"])


def test_csv_neutraliza_formulas(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    creado = client.post(
        CLIENTS,
        json=_client_payload(name="=SUM(A1:A2)", cedula="9999999", note="@cmd"),
        headers=headers,
    )
    assert creado.status_code == 201

    export = client.get(f"{CLIENTS}/export.csv", headers=headers)
    assert export.status_code == 200
    assert export.text.startswith("\ufeff")
    assert "'=SUM(A1:A2)" in export.text
    assert "'@cmd" in export.text


def test_access_token_revocado_tras_logout(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    login = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": vet_password},
    ).json()
    headers = {"Authorization": f"Bearer {login['access_token']}"}
    assert client.get("/api/v1/auth/me", headers=headers).status_code == 200

    assert (
        client.post(
            "/api/v1/auth/logout",
            json={"refresh_token": login["refresh_token"]},
            headers=headers,
        ).status_code
        == 204
    )
    assert client.get("/api/v1/auth/me", headers=headers).status_code == 401


def test_logout_con_refresh_invalido_revoca_access(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    login = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": vet_password},
    ).json()
    headers = {"Authorization": f"Bearer {login['access_token']}"}
    assert client.get("/api/v1/auth/me", headers=headers).status_code == 200

    logout = client.post(
        "/api/v1/auth/logout",
        json={"refresh_token": secrets.token_urlsafe(32)},
        headers=headers,
    )
    assert logout.status_code == 204
    assert client.get("/api/v1/auth/me", headers=headers).status_code == 401


def test_currency_symbol_solo_espacios_devuelve_422(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    respuesta = client.patch(
        "/api/v1/config/clinic",
        json={"currency_symbol": "   "},
        headers=headers,
    )
    assert respuesta.status_code == 422


def test_access_token_revocado_tras_cambio_de_clave(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    login = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": vet_password},
    ).json()
    headers = {"Authorization": f"Bearer {login['access_token']}"}
    nueva = secrets.token_urlsafe(16)

    assert (
        client.post(
            "/api/v1/auth/change-password",
            json={"current_password": vet_password, "new_password": nueva},
            headers=headers,
        ).status_code
        == 204
    )
    assert client.get("/api/v1/auth/me", headers=headers).status_code == 401


def test_profesional_inexistente_no_es_solapamiento(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = client.post(
        ANIMALS,
        json=_animal_payload(catalog_refs, sample_client["id"]),
        headers=headers,
    ).json()["id"]

    respuesta = client.post(
        APPOINTMENTS,
        json={
            "animal_id": animal_id,
            "professional_id": 99999,
            "consultation_type_name": "Consulta",
            "start_at": "2030-01-10T10:00:00Z",
            "end_at": "2030-01-10T10:30:00Z",
        },
        headers=headers,
    )
    assert respuesta.status_code == 422
    assert "CONFLICT_APPOINTMENT_OVERLAP" not in respuesta.text


def test_patch_null_devuelve_422_y_color_limpiable(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client_id = client.post(CLIENTS, json=_client_payload(), headers=headers).json()["id"]

    nulo = client.patch(f"{CLIENTS}/{client_id}", json={"city": None}, headers=headers)
    assert nulo.status_code == 422

    animal = client.post(
        ANIMALS,
        json=_animal_payload(catalog_refs, sample_client["id"]),
        headers=headers,
    ).json()
    limpiar = client.patch(
        f"{ANIMALS}/{animal['id']}",
        json={"color_id": None},
        headers=headers,
    )
    assert limpiar.status_code == 200
    assert limpiar.json()["color_id"] is None
