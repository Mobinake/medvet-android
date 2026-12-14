"""Regresiones del issue #73: null explícito en el PATCH de serie y carrera de numeración."""

from collections.abc import Callable

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import event, text
from sqlalchemy.orm import Session

from app.models.invoicing import InvoiceSerie
from app.models.user import User

API = "/api/v1"

# Columnas de InvoiceSerie con `nullable=False`: ninguna admite null explícito.
CAMPOS_NO_NULABLES = (
    "timbrado",
    "serie",
    "name",
    "start_number",
    "current_number",
    "valid_from",
    "valid_until",
    "active",
)


def _alta_serie(
    client: TestClient,
    headers: dict[str, str],
    *,
    timbrado: str = "90000001",
    serie: str = "001-001",
    start_number: int = 1,
) -> dict:
    hoy = "2026-01-01"
    respuesta = client.post(
        f"{API}/invoicing/series",
        json={
            "timbrado": timbrado,
            "serie": serie,
            "name": "Serie de prueba",
            "start_number": start_number,
            "valid_from": hoy,
            "valid_until": "2026-12-31",
        },
        headers=headers,
    )
    assert respuesta.status_code == 201, respuesta.text
    return respuesta.json()


@pytest.mark.parametrize("campo", CAMPOS_NO_NULABLES)
def test_patch_serie_rechaza_null_explicito(
    campo: str,
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    serie = _alta_serie(client, headers)

    respuesta = client.patch(
        f"{API}/invoicing/series/{serie['id']}", json={campo: None}, headers=headers
    )

    assert respuesta.status_code == 422, respuesta.text
    assert campo in respuesta.json()["detail"]
    actual = client.get(f"{API}/invoicing/series/{serie['id']}", headers=headers).json()
    assert actual["current_number"] == serie["current_number"]
    assert actual["timbrado"] == serie["timbrado"]
    assert actual["start_number"] == serie["start_number"]


def test_patch_serie_con_el_cuerpo_de_android_y_numero_vacio_no_es_500(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    """El cliente manda el cuerpo completo y deja current_number en null (#73)."""
    headers = auth_headers(admin_user.username, admin_password)
    serie = _alta_serie(client, headers, timbrado="90000002", serie="001-002")

    respuesta = client.patch(
        f"{API}/invoicing/series/{serie['id']}",
        json={
            "timbrado": serie["timbrado"],
            "serie": serie["serie"],
            "name": "Serie renombrada",
            "start_number": serie["start_number"],
            "current_number": None,
            "valid_from": serie["valid_from"],
            "valid_until": serie["valid_until"],
            "active": True,
        },
        headers=headers,
    )

    assert respuesta.status_code == 422, respuesta.text
    assert "current_number" in respuesta.json()["detail"]
    actual = client.get(f"{API}/invoicing/series/{serie['id']}", headers=headers).json()
    assert actual["name"] == serie["name"]
    assert actual["current_number"] == serie["current_number"]


def test_patch_serie_lee_la_fila_con_for_update_antes_de_validar(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    """Sin FOR UPDATE dos transacciones leen el mismo current_number y una pisa a la otra."""
    headers = auth_headers(admin_user.username, admin_password)
    serie = _alta_serie(client, headers, timbrado="90000003", serie="001-003")
    fila = db_session.get(InvoiceSerie, serie["id"])
    assert fila is not None
    fila.current_number = 5
    db_session.commit()

    sentencias: list = []

    @event.listens_for(Session, "do_orm_execute")
    def _capturar(state) -> None:
        sentencias.append(state.statement)

    try:
        respuesta = client.patch(
            f"{API}/invoicing/series/{serie['id']}", json={"current_number": 2}, headers=headers
        )
    finally:
        event.remove(Session, "do_orm_execute", _capturar)

    assert respuesta.status_code == 422, respuesta.text
    assert respuesta.json()["code"] == "INVOICING_NUMBER_REGRESSION"
    bloqueadas = [
        sentencia
        for sentencia in sentencias
        if getattr(sentencia, "_for_update_arg", None) is not None
        and "invoice_series" in str(sentencia).lower()
    ]
    assert bloqueadas, "el PATCH debe leer invoice_series con FOR UPDATE"


def test_patch_serie_relee_la_fila_que_ya_avanzo_otra_transaccion(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    """La copia cacheada en la sesión no puede decidir la regresión: se relee bloqueada."""
    headers = auth_headers(admin_user.username, admin_password)
    serie = _alta_serie(client, headers, timbrado="90000004", serie="001-004")
    cacheada = db_session.get(InvoiceSerie, serie["id"])
    assert cacheada is not None
    assert cacheada.current_number == 1

    # Otra transacción dejó la serie en 3 después de que esta sesión la cacheara.
    db_session.execute(
        text("UPDATE invoice_series SET current_number = 3 WHERE id = :id"), {"id": serie["id"]}
    )

    respuesta = client.patch(
        f"{API}/invoicing/series/{serie['id']}", json={"current_number": 2}, headers=headers
    )

    assert respuesta.status_code == 422, respuesta.text
    assert respuesta.json()["code"] == "INVOICING_NUMBER_REGRESSION"
    assert cacheada.current_number == 3
