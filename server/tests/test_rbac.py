from collections.abc import Callable

from fastapi.testclient import TestClient

from app.core.permissions import ALL_PERMISSIONS
from app.models.user import User


def test_admin_recibe_matriz_completa(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    response = client.get("/api/v1/auth/me", headers=headers)
    assert response.status_code == 200
    permissions = set(response.json()["permissions"])
    assert permissions == set(ALL_PERMISSIONS)
    assert "animal.delete_animal" in permissions
    assert "custom_user.view_user" in permissions


def test_veterinario_excluye_borrado_de_animal(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    permissions = set(client.get("/api/v1/auth/me", headers=headers).json()["permissions"])
    assert "animal.view_animal" in permissions
    assert "services.view_service" in permissions
    assert "animal.delete_animal" not in permissions
    assert "payment.view_payment" not in permissions


def test_recepcion_ve_pagos_pero_no_inventario(
    client: TestClient,
    recepcion_user: User,
    recepcion_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(recepcion_user.username, recepcion_password)
    permissions = set(client.get("/api/v1/auth/me", headers=headers).json()["permissions"])
    assert "payment.view_payment" in permissions
    assert "client.view_client" in permissions
    assert "inventory.view_product" not in permissions
    assert "custom_user.view_user" not in permissions


def test_users_requiere_permiso_custom_user(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    vet_headers = auth_headers(vet_user.username, vet_password)
    assert client.get("/api/v1/users", headers=vet_headers).status_code == 403

    oficina_headers = auth_headers(oficina_user.username, oficina_password)
    response = client.get("/api/v1/users", headers=oficina_headers)
    assert response.status_code == 200
    assert response.json()["total"] == 2


def test_config_clinic_lectura_abierta_escritura_administrativa(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    assert client.get("/api/v1/config/clinic", headers=headers).status_code == 200
    patch = client.patch("/api/v1/config/clinic", json={"pagination": 20}, headers=headers)
    assert patch.status_code == 403
