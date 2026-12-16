from collections.abc import Callable

from fastapi.testclient import TestClient

from app.core.permissions import ALL_PERMISSIONS, has_permission, permissions_for_role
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
    for codename in (
        "animal.add_specie",
        "animal.change_specie",
        "animal.delete_specie",
        "animal.add_breed",
        "animal.add_color",
    ):
        assert codename not in permissions
    assert "services.add_consultationtype" in permissions
    assert "services.add_vaccinetype" in permissions
    assert "services.add_examcategory" in permissions
    assert "services.add_examname" in permissions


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
    for codename in (
        "animal.add_specie",
        "animal.change_specie",
        "animal.delete_specie",
        "animal.add_breed",
        "animal.add_color",
    ):
        assert codename not in permissions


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


def test_recepcion_no_escribe_servicios_clinicos(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    recepcion_user: User,
    recepcion_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(recepcion_user.username, recepcion_password)
    permissions = set(client.get("/api/v1/auth/me", headers=headers).json()["permissions"])

    assert "services.view_consultation" in permissions
    assert "services.view_vaccine" in permissions
    assert not {p for p in permissions if p.startswith(("services.add_", "services.change_"))}
    assert not {p for p in permissions if p.startswith("services.delete_")}
    # Agenda y cobros siguen habilitados.
    assert {"appointment.add_appointment", "payment.add_payment"} <= permissions

    alta = client.post(
        "/api/v1/animals",
        json={
            "owner_id": sample_client["id"],
            "specie_id": catalog_refs["specie_id"],
            "breed_id": catalog_refs["breed_id"],
            "color_id": catalog_refs["color_id"],
            "name": "Animal Recepcion",
        },
        headers=headers,
    )
    assert alta.status_code == 201, alta.text
    consulta = client.post(
        f"/api/v1/animals/{alta.json()['id']}/consultations",
        json={"consultation_type_id": 1},
        headers=headers,
    )
    assert consulta.status_code == 403
    assert "services.add_consultation" in consulta.json()["detail"]


def test_veterinario_tiene_clientes_coherente_con_matriz(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    permissions = set(client.get("/api/v1/auth/me", headers=headers).json()["permissions"])

    assert {"client.view_client", "client.add_client", "client.change_client"} <= permissions
    assert "services.view_consultation" in permissions
    assert "services.add_consultation" in permissions


def test_codenames_publicos_usan_el_app_label_services() -> None:
    for role in ("admin", "administracion", "veterinario", "recepcion"):
        permisos = permissions_for_role(role)
        assert [p for p in permisos if p.startswith("service.")] == []
        assert "services.view_service" in permisos


def test_alias_legado_service_singular_sigue_resolviendo() -> None:
    # Compatibilidad documentada: los decoradores y /auth/me usan `services.*`.
    assert has_permission("veterinario", "service.view_consultation") is True
    assert has_permission("veterinario", "services.view_consultation") is True
