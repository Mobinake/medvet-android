from collections.abc import Callable

from fastapi.testclient import TestClient

from app.models.user import User


def test_defaults_y_patch(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    inicial = client.get("/api/v1/config/clinic", headers=headers)
    assert inicial.status_code == 200
    assert inicial.json() == {
        "currency_symbol": "₲",
        "pagination": 10,
        "document_footer": "",
        "logo_url": None,
        "smtp_host": None,
        "smtp_port": None,
        "smtp_encryption": "none",
        "smtp_user": None,
        "smtp_password_configured": False,
        "smtp_from_email": None,
        "smtp_reply_to_email": None,
    }

    patch = client.patch(
        "/api/v1/config/clinic",
        json={
            "currency_symbol": "USD",
            "pagination": 25,
            "document_footer": "MedVet — Av. Siempre Viva 742",
            "logo_url": "https://cdn.medvet.local/logo.png",
        },
        headers=headers,
    )
    assert patch.status_code == 200
    assert patch.json()["pagination"] == 25

    actualizado = client.get("/api/v1/config/clinic", headers=headers).json()
    assert actualizado["currency_symbol"] == "USD"
    assert actualizado["document_footer"] == "MedVet — Av. Siempre Viva 742"
    assert actualizado["logo_url"] == "https://cdn.medvet.local/logo.png"


def test_patch_parcial_conserva_el_resto(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    client.patch("/api/v1/config/clinic", json={"pagination": 30}, headers=headers)

    respuesta = client.patch(
        "/api/v1/config/clinic",
        json={"currency_symbol": "Gs"},
        headers=headers,
    )
    assert respuesta.status_code == 200
    assert respuesta.json()["pagination"] == 30


def test_validacion_de_paginacion(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    respuesta = client.patch("/api/v1/config/clinic", json={"pagination": 0}, headers=headers)
    assert respuesta.status_code == 422
