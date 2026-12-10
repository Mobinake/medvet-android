import secrets
from collections.abc import Callable
from typing import Any

from fastapi.testclient import TestClient

from app.models.user import User

API = "/api/v1/users"

CLAVE_ALTA = secrets.token_urlsafe(16)
CLAVE_RESET = secrets.token_urlsafe(16)


def _payload(**overrides: Any) -> dict[str, Any]:
    base: dict[str, Any] = {
        "username": "nuevo.vet",
        "password": CLAVE_ALTA,
        "email": "Nuevo@MedVet.local",
        "full_name": "Nuevo Vet",
        "role": "veterinario",
    }
    base.update(overrides)
    return base


def test_alta_listado_y_duplicados(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    created = client.post(API, json=_payload(), headers=headers)
    assert created.status_code == 201, created.text
    body = created.json()
    assert body["email"] == "nuevo@medvet.local"
    assert body["role"] == "veterinario"
    assert body["is_active"] is True

    listed = client.get(API, params={"q": "nuevo"}, headers=headers)
    assert listed.status_code == 200
    assert listed.json()["total"] == 1

    duplicado_username = client.post(API, json=_payload(email="otro@medvet.local"), headers=headers)
    assert duplicado_username.status_code == 409

    duplicado_email = client.post(API, json=_payload(username="otro.vet"), headers=headers)
    assert duplicado_email.status_code == 409

    email_invalido = client.post(
        API,
        json=_payload(username="sin.email", email="sin-arroba"),
        headers=headers,
    )
    assert email_invalido.status_code == 422


def test_soft_delete_reserva_email_y_reactivacion(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    created = client.post(
        API,
        json=_payload(username="temporal", email="temporal@medvet.local", role="recepcion"),
        headers=headers,
    )
    user_id = created.json()["id"]

    assert client.delete(f"{API}/{user_id}", headers=headers).status_code == 204

    detail = client.get(f"{API}/{user_id}", headers=headers).json()
    assert detail["is_active"] is False
    assert detail["inactive_username"] == "temporal"
    assert detail["username"].startswith(f"inactivo_{user_id}_")

    activos = client.get(API, headers=headers).json()
    assert all(item["id"] != user_id for item in activos["items"])

    inactivos = client.get(API, params={"inactivos": 1}, headers=headers).json()
    assert any(item["id"] == user_id for item in inactivos["items"])

    reuso = client.post(
        API,
        json=_payload(username="temporal.dos", email="temporal@medvet.local"),
        headers=headers,
    )
    assert reuso.status_code == 409

    restored = client.post(f"{API}/{user_id}/activate", headers=headers)
    assert restored.status_code == 200
    assert restored.json()["username"] == "temporal"
    assert restored.json()["inactive_username"] == ""
    assert restored.json()["is_active"] is True

    assert client.post(f"{API}/{user_id}/activate", headers=headers).status_code == 409


def test_no_podes_desactivarte_a_vos_mismo(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    response = client.delete(f"{API}/{admin_user.id}", headers=headers)
    assert response.status_code == 409


def test_administracion_no_toca_cuentas_privilegiadas(
    client: TestClient,
    admin_user: User,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(oficina_user.username, oficina_password)

    patch = client.patch(
        f"{API}/{admin_user.id}",
        json={"full_name": "Intento ajeno"},
        headers=headers,
    )
    assert patch.status_code == 403

    borrar = client.delete(f"{API}/{admin_user.id}", headers=headers)
    assert borrar.status_code == 403

    propio = client.patch(
        f"{API}/{oficina_user.id}",
        json={"full_name": "Oficina MedVet"},
        headers=headers,
    )
    assert propio.status_code == 200
    assert propio.json()["full_name"] == "Oficina MedVet"


def test_admin_cambia_clave_y_revoca_sesiones(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    reset = client.post(
        f"{API}/{vet_user.id}/password",
        json={"new_password": CLAVE_RESET},
        headers=headers,
    )
    assert reset.status_code == 204

    viejo = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": vet_password},
    )
    assert viejo.status_code == 401

    nuevo = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": CLAVE_RESET},
    )
    assert nuevo.status_code == 200


def test_no_podes_quitarte_el_rol_admin(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    response = client.patch(f"{API}/{admin_user.id}", json={"role": "veterinario"}, headers=headers)
    assert response.status_code == 409
