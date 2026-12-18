import secrets
from collections.abc import Callable
from datetime import timedelta

from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.core.clinical import today_local
from app.models.invoicing import InvoiceSerie
from app.models.user import User, UserRole
from tests.conftest import make_user

API = "/api/v1/todos"
CONFIG_API = "/api/v1/config/clinic"


def _todos(client: TestClient, headers: dict[str, str]) -> dict[str, dict]:
    response = client.get(API, headers=headers)
    assert response.status_code == 200, response.text
    return {item["key"]: item for item in response.json()["items"]}


def _perfil_completo(client: TestClient, headers: dict[str, str]) -> None:
    response = client.patch(
        CONFIG_API,
        json={
            "commercial_name": "MedVet Centro",
            "tax_id": "80012345-6",
            "address": "Avda. España 1234",
            "phone": "+595 21 123 456",
            "contact_email": "contacto@medvet.local",
        },
        headers=headers,
    )
    assert response.status_code == 200, response.text


def test_todos_iniciales_admin(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    todos = _todos(client, headers)

    assert set(todos) == {"clinic_profile", "catalogs", "invoice_series", "professionals"}
    assert all(todo["completed"] is False for todo in todos.values())
    assert all(todo["blocked"] is False for todo in todos.values())
    assert all(todo["optional"] is False for todo in todos.values())
    assert all(todo["label"] for todo in todos.values())


def test_todos_permisos(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    oficina_user: User,
    oficina_password: str,
    vet_user: User,
    vet_password: str,
    recepcion_user: User,
    recepcion_password: str,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    assert client.get(API).status_code == 401
    assert (
        client.get(API, headers=auth_headers(admin_user.username, admin_password)).status_code
        == 200
    )
    assert (
        client.get(
            API, headers=auth_headers(oficina_user.username, oficina_password)
        ).status_code
        == 200
    )
    for username, password in (
        (vet_user.username, vet_password),
        (recepcion_user.username, recepcion_password),
        (invitado_user.username, invitado_password),
    ):
        assert client.get(API, headers=auth_headers(username, password)).status_code == 403


def test_todos_perfil_clinica_completo(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    assert _todos(client, headers)["clinic_profile"]["completed"] is False
    client.patch(CONFIG_API, json={"commercial_name": "MedVet"}, headers=headers)
    assert _todos(client, headers)["clinic_profile"]["completed"] is False
    _perfil_completo(client, headers)
    assert _todos(client, headers)["clinic_profile"]["completed"] is True

    sin_email = client.patch(CONFIG_API, json={"contact_email": ""}, headers=headers)
    assert sin_email.status_code == 200
    assert _todos(client, headers)["clinic_profile"]["completed"] is False


def test_todos_catalogos_minimos(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    especie = client.post(
        "/api/v1/catalogs/species", json={"name": "Canino"}, headers=headers
    )
    assert especie.status_code == 201
    specie_id = especie.json()["id"]
    assert _todos(client, headers)["catalogs"]["completed"] is False

    for path, payload in (
        ("/api/v1/catalogs/breeds", {"name": "Mestizo", "specie_id": specie_id}),
        ("/api/v1/catalogs/colors", {"name": "Negro", "specie_id": specie_id}),
        (
            "/api/v1/catalogs/consultation-types",
            {"name": "Consulta general", "price": "100.00"},
        ),
        (
            "/api/v1/catalogs/vaccine-types",
            {"name": "Antirrábica", "price": "150.00"},
        ),
        ("/api/v1/catalogs/exam-categories", {"name": "Laboratorio"}),
    ):
        response = client.post(path, json=payload, headers=headers)
        assert response.status_code == 201, response.text
    assert _todos(client, headers)["catalogs"]["completed"] is False

    categoria_id = client.get("/api/v1/catalogs/exam-categories", headers=headers).json()[0]["id"]
    examen = client.post(
        "/api/v1/catalogs/exam-names",
        json={"name": "Hemograma", "price": "90.00", "category_id": categoria_id},
        headers=headers,
    )
    assert examen.status_code == 201
    assert _todos(client, headers)["catalogs"]["completed"] is True


def test_todos_serie_facturacion_activa_no_placeholder(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    hoy = today_local()

    db_session.add(
        InvoiceSerie(
            timbrado="00000000",
            serie="001-001",
            name="Placeholder",
            start_number=1,
            current_number=1,
            valid_from=hoy - timedelta(days=1),
            valid_until=hoy + timedelta(days=30),
            active=True,
        )
    )
    db_session.commit()
    assert _todos(client, headers)["invoice_series"]["completed"] is False

    db_session.add(
        InvoiceSerie(
            timbrado="11111111",
            serie="001-002",
            name="Vencida",
            start_number=1,
            current_number=1,
            valid_from=hoy - timedelta(days=30),
            valid_until=hoy - timedelta(days=1),
            active=True,
        )
    )
    db_session.commit()
    assert _todos(client, headers)["invoice_series"]["completed"] is False

    db_session.add(
        InvoiceSerie(
            timbrado="22222222",
            serie="001-003",
            name="Vigente",
            start_number=1,
            current_number=1,
            valid_from=hoy - timedelta(days=1),
            valid_until=hoy + timedelta(days=30),
            active=True,
        )
    )
    db_session.commit()
    assert _todos(client, headers)["invoice_series"]["completed"] is True


def test_todos_profesionales_registrados(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    assert _todos(client, headers)["professionals"]["completed"] is False

    inactivo = make_user(
        db_session,
        username="vet.inactivo",
        password=secrets.token_urlsafe(16),
        role=UserRole.VETERINARIO,
    )
    inactivo.is_active = False
    db_session.commit()
    assert _todos(client, headers)["professionals"]["completed"] is False

    make_user(
        db_session,
        username="dra.activa",
        password=secrets.token_urlsafe(16),
        role=UserRole.VETERINARIO,
    )
    assert _todos(client, headers)["professionals"]["completed"] is True
