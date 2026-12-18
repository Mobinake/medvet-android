from collections.abc import Callable

from fastapi.testclient import TestClient

from app.models.user import User

API = "/api/v1/config/clinic"

PERFIL_DEFAULT = {
    "commercial_name": "",
    "legal_name": "",
    "tax_id": "",
    "address": "",
    "phone": "",
    "whatsapp": "",
    "contact_email": "",
    "bank_name": "",
    "bank_account_name": "",
    "bank_account_number": "",
    "bank_iban": "",
    "bank_alias": "",
}


def test_defaults_y_patch(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    inicial = client.get(API, headers=headers)
    assert inicial.status_code == 200
    assert inicial.json() == {
        "clinic_name": "",
        "currency_symbol": "₲",
        "pagination": 10,
        "document_footer": "",
        "logo_url": None,
        **PERFIL_DEFAULT,
        "smtp_host": None,
        "smtp_port": None,
        "smtp_encryption": "none",
        "smtp_user": None,
        "smtp_password_configured": False,
        "smtp_from_email": None,
        "smtp_reply_to_email": None,
    }

    patch = client.patch(
        API,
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

    actualizado = client.get(API, headers=headers).json()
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
    client.patch(API, json={"pagination": 30}, headers=headers)

    respuesta = client.patch(API, json={"currency_symbol": "Gs"}, headers=headers)
    assert respuesta.status_code == 200
    assert respuesta.json()["pagination"] == 30


def test_validacion_de_paginacion(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    respuesta = client.patch(API, json={"pagination": 0}, headers=headers)
    assert respuesta.status_code == 422


def test_perfil_institucional_fiscal_contacto_y_bancario(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    payload = {
        "commercial_name": "  MedVet Centro  ",
        "legal_name": "MedVet Servicios Veterinarios S.A.",
        "tax_id": "80012345-6",
        "address": "Avda. España 1234, Asunción",
        "phone": "+595 21 123 456",
        "whatsapp": "+595 981 123 456",
        "contact_email": "  Contacto@MedVet.local ",
        "bank_name": "Banco Itaú",
        "bank_account_name": "MedVet S.A.",
        "bank_account_number": "1234567890",
        "bank_iban": "PY00ITAUBANK0001",
        "bank_alias": "MEDVET.CENTRO",
    }

    patch = client.patch(API, json=payload, headers=headers)
    assert patch.status_code == 200, patch.text
    body = patch.json()
    assert body["commercial_name"] == "MedVet Centro"
    assert body["legal_name"] == payload["legal_name"]
    assert body["tax_id"] == payload["tax_id"]
    assert body["address"] == payload["address"]
    assert body["phone"] == payload["phone"]
    assert body["whatsapp"] == payload["whatsapp"]
    assert body["contact_email"] == "contacto@medvet.local"
    assert body["bank_name"] == payload["bank_name"]
    assert body["bank_account_name"] == payload["bank_account_name"]
    assert body["bank_account_number"] == payload["bank_account_number"]
    assert body["bank_iban"] == payload["bank_iban"]
    assert body["bank_alias"] == payload["bank_alias"]

    actualizado = client.get(API, headers=headers).json()
    assert actualizado["commercial_name"] == "MedVet Centro"
    assert actualizado["bank_alias"] == "MEDVET.CENTRO"

    limpiado = client.patch(API, json={"bank_alias": ""}, headers=headers)
    assert limpiado.status_code == 200
    assert limpiado.json()["bank_alias"] == ""
    assert limpiado.json()["commercial_name"] == "MedVet Centro"


def test_validacion_email_de_contacto(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    invalido = client.patch(API, json={"contact_email": "no-es-un-email"}, headers=headers)
    assert invalido.status_code == 422

    vacio = client.patch(API, json={"contact_email": ""}, headers=headers)
    assert vacio.status_code == 200
    assert vacio.json()["contact_email"] == ""


def test_config_sigue_siendo_editable_por_administracion(
    client: TestClient,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(oficina_user.username, oficina_password)
    respuesta = client.patch(
        API,
        json={"commercial_name": "MedVet Oficina"},
        headers=headers,
    )
    assert respuesta.status_code == 200
    assert respuesta.json()["commercial_name"] == "MedVet Oficina"
