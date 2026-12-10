from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.models.appointment import Appointment
from app.models.service import Consultation, ConsultationType
from app.models.user import User

API = "/api/v1/appointments"


def _animal(
    client: TestClient,
    headers: dict[str, str],
    catalog_refs: dict[str, int],
    owner_id: int,
) -> int:
    payload = {
        "owner_id": owner_id,
        "specie_id": catalog_refs["specie_id"],
        "breed_id": catalog_refs["breed_id"],
        "color_id": catalog_refs["color_id"],
        "name": "Firulais",
    }
    response = client.post("/api/v1/animals", json=payload, headers=headers)
    assert response.status_code == 201, response.text
    return response.json()["id"]


def _consulta(db_session: Session, animal_id: int) -> int:
    tipo = db_session.scalar(select(ConsultationType))
    if tipo is None:
        tipo = ConsultationType(name="Consulta general", price=Decimal("100.00"))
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
    return consulta.id


def _slot(hours_from_now: int, minutes: int = 30) -> tuple[str, str]:
    start = (datetime.now(UTC) + timedelta(hours=hours_from_now)).replace(
        minute=0,
        second=0,
        microsecond=0,
    )
    end = start + timedelta(minutes=minutes)
    return start.isoformat(), end.isoformat()


def _payload(animal_id: int, start: str, end: str, **overrides) -> dict:
    base = {
        "animal_id": animal_id,
        "professional_id": None,
        "consultation_type_name": "Consulta general",
        "start_at": start,
        "end_at": end,
        "notes": "",
    }
    base.update(overrides)
    return base


def test_crear_cita_y_detalle(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, end = _slot(48)

    creada = client.post(API, json=_payload(animal_id, start, end), headers=headers)
    assert creada.status_code == 201, creada.text
    body = creada.json()
    assert body["status"] == "pending"

    detalle = client.get(f"{API}/{body['id']}", headers=headers)
    assert detalle.status_code == 200
    assert detalle.json()["animal_id"] == animal_id


def test_solapamiento_con_profesional(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, end = _slot(72)

    assert (
        client.post(
            API,
            json=_payload(animal_id, start, end, professional_id=admin_user.id),
            headers=headers,
        ).status_code
        == 201
    )

    choque = client.post(
        API,
        json=_payload(animal_id, start, end, professional_id=admin_user.id),
        headers=headers,
    )
    assert choque.status_code == 409
    assert choque.json()["code"] == "CONFLICT_APPOINTMENT_OVERLAP"


def test_solapamiento_sin_profesional_choca_con_todos(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, end = _slot(96)

    assert (
        client.post(
            API,
            json=_payload(animal_id, start, end, professional_id=admin_user.id),
            headers=headers,
        ).status_code
        == 201
    )
    choque = client.post(API, json=_payload(animal_id, start, end), headers=headers)
    assert choque.status_code == 409


def test_citas_contiguas_no_se_solapan(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, end = _slot(120)
    siguiente_inicio = end
    siguiente_fin = (datetime.fromisoformat(end) + timedelta(minutes=30)).isoformat()

    assert (
        client.post(API, json=_payload(animal_id, start, end), headers=headers).status_code == 201
    )
    assert (
        client.post(
            API,
            json=_payload(animal_id, siguiente_inicio, siguiente_fin),
            headers=headers,
        ).status_code
        == 201
    )


def test_duracion_maxima(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, _ = _slot(144)
    fin_largo = (datetime.fromisoformat(start) + timedelta(hours=25)).isoformat()

    respuesta = client.post(API, json=_payload(animal_id, start, fin_largo), headers=headers)
    assert respuesta.status_code == 422


def test_cancelar_libera_el_slot(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, end = _slot(168)

    cita = client.post(API, json=_payload(animal_id, start, end), headers=headers).json()
    cancelada = client.post(
        f"{API}/{cita['id']}/transition", json={"status": "cancelled"}, headers=headers
    )
    assert cancelada.status_code == 200
    assert cancelada.json()["status"] == "cancelled"

    assert (
        client.post(API, json=_payload(animal_id, start, end), headers=headers).status_code == 201
    )


def test_transiciones_prohibidas(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    start, end = _slot(192)
    cita_id = client.post(API, json=_payload(animal_id, start, end), headers=headers).json()["id"]

    sin_consulta = client.post(
        f"{API}/{cita_id}/transition", json={"status": "attended"}, headers=headers
    )
    assert sin_consulta.status_code == 409
    assert sin_consulta.json()["code"] == "APPOINTMENT_REQUIRES_CONSULTATION"

    cita = db_session.get(Appointment, cita_id)
    assert cita is not None
    cita.consultation_id = _consulta(db_session, animal_id)
    db_session.commit()

    atendida = client.post(
        f"{API}/{cita_id}/transition", json={"status": "attended"}, headers=headers
    )
    assert atendida.status_code == 200

    retroceso = client.post(
        f"{API}/{cita_id}/transition", json={"status": "pending"}, headers=headers
    )
    assert retroceso.status_code == 409
    assert retroceso.json()["code"] == "APPOINTMENT_ATTENDED_LOCKED"

    otra_start, otra_end = _slot(216)
    otra_id = client.post(
        API,
        json=_payload(animal_id, otra_start, otra_end),
        headers=headers,
    ).json()["id"]
    assert (
        client.post(
            f"{API}/{otra_id}/transition", json={"status": "cancelled"}, headers=headers
        ).status_code
        == 200
    )
    reactivar = client.post(
        f"{API}/{otra_id}/transition", json={"status": "confirmed"}, headers=headers
    )
    assert reactivar.status_code == 409
    assert reactivar.json()["code"] == "APPOINTMENT_CLOSED"


def test_borrado_conserva_consulta(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_password: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])

    simple_start, simple_end = _slot(240)
    simple_id = client.post(
        API,
        json=_payload(animal_id, simple_start, simple_end),
        headers=headers,
    ).json()["id"]
    borrado_simple = client.delete(f"{API}/{simple_id}", headers=headers)
    assert borrado_simple.status_code == 200
    assert borrado_simple.json() == {"result": "deleted", "appointment": None}

    con_consulta_start, con_consulta_end = _slot(264)
    cita_id = client.post(
        API,
        json=_payload(animal_id, con_consulta_start, con_consulta_end),
        headers=headers,
    ).json()["id"]
    cita = db_session.get(Appointment, cita_id)
    assert cita is not None
    cita.consultation_id = _consulta(db_session, animal_id)
    db_session.commit()

    borrado = client.delete(f"{API}/{cita_id}", headers=headers)
    assert borrado.status_code == 200
    assert borrado.json()["result"] == "cancelled"
    assert borrado.json()["appointment"]["status"] == "cancelled"


def test_pulso_y_dashboard(
    client: TestClient,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    animal_id = _animal(client, headers, catalog_refs, sample_client["id"])
    tz = ZoneInfo(get_settings().timezone)
    hoy_local = datetime.now(tz).replace(hour=12, minute=0, second=0, microsecond=0)
    hoy = hoy_local.astimezone(UTC)
    fin = hoy + timedelta(minutes=30)

    assert (
        client.post(
            API,
            json=_payload(
                animal_id, hoy.isoformat(), fin.isoformat(), professional_id=admin_user.id
            ),
            headers=headers,
        ).status_code
        == 201
    )

    pulso = client.get(f"{API}/pulse", headers=headers)
    assert pulso.status_code == 200
    assert pulso.json()["counts"]["pending"] >= 1

    resumen = client.get("/api/v1/dashboard/summary", headers=headers)
    assert resumen.status_code == 200
    assert resumen.json()["total"] >= 1
    assert resumen.json()["blocking"] >= 1
