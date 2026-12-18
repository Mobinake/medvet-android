import secrets
import threading
from collections.abc import Generator
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, delete, func, select
from sqlalchemy.orm import Session, sessionmaker

from app.core.config import get_settings
from app.core.database import get_db
from app.core.permissions import permissions_for_role
from app.core.security import hash_password
from app.main import create_app
from app.models.clinic_config import ClinicConfig
from app.models.security import RefreshToken
from app.models.user import User
from tests.conftest import POSTGRES_URL

API_AUTH = "/api/v1/auth"
API_CONFIG = "/api/v1/config/clinic"
requires_postgres = pytest.mark.skipif(
    POSTGRES_URL is None,
    reason="La concurrencia transaccional real se verifica con PostgreSQL (#149).",
)


def _signup_payload(**overrides: Any) -> dict[str, Any]:
    suffix = secrets.token_hex(4)
    payload: dict[str, Any] = {
        "username": f"admin.{suffix}",
        "password": secrets.token_urlsafe(16),
        "email": f"admin.{suffix}@medvet.local",
        "full_name": "Administrador Inicial",
        "clinic_name": f"Clínica {suffix}",
    }
    payload.update(overrides)
    return payload


def _bearer(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def test_signup_abierto_crea_admin_y_sesion(
    client: TestClient,
    db_session: Session,
) -> None:
    assert client.get(f"{API_AUTH}/signup/status").json() == {"signup_open": True}

    payload = _signup_payload()
    response = client.post(f"{API_AUTH}/signup", json=payload)

    assert response.status_code == 201, response.text
    body = response.json()
    assert body["token_type"] == "bearer"
    assert body["expires_in"] == get_settings().access_token_expire_minutes * 60
    assert body["access_token"]
    assert body["refresh_token"]
    assert body["user"]["username"] == payload["username"]
    assert body["user"]["email"] == payload["email"]
    assert body["user"]["full_name"] == payload["full_name"]
    assert body["user"]["role"] == "admin"
    assert body["user"]["is_active"] is True

    me = client.get(f"{API_AUTH}/me", headers=_bearer(body["access_token"]))
    assert me.status_code == 200
    assert me.json()["role"] == "admin"
    assert set(me.json()["permissions"]) == set(permissions_for_role("admin"))

    config = client.get(API_CONFIG, headers=_bearer(body["access_token"]))
    assert config.status_code == 200
    assert config.json()["clinic_name"] == payload["clinic_name"]

    users = db_session.scalar(select(func.count()).select_from(User))
    assert users == 1

    assert client.get(f"{API_AUTH}/signup/status").json() == {"signup_open": False}

    refreshed = client.post(
        f"{API_AUTH}/refresh",
        json={"refresh_token": body["refresh_token"]},
    )
    assert refreshed.status_code == 200


def test_signup_cerrado_cuando_ya_existe_cualquier_usuario(
    client: TestClient,
    db_session: Session,
) -> None:
    inactivo = User(
        username="admin.viejo",
        email="admin.viejo@medvet.local",
        full_name="Admin Inactivo",
        hashed_password=hash_password(secrets.token_urlsafe(16)),
        role="admin",
        is_active=False,
    )
    db_session.add(inactivo)
    db_session.commit()

    assert client.get(f"{API_AUTH}/signup/status").json() == {"signup_open": False}

    response = client.post(f"{API_AUTH}/signup", json=_signup_payload())

    assert response.status_code == 403
    assert response.json()["code"] == "SIGNUP_CLOSED"
    assert db_session.scalar(select(func.count()).select_from(User)) == 1


def test_segundo_signup_se_rechaza_tras_el_primero(
    client: TestClient,
) -> None:
    primero = client.post(f"{API_AUTH}/signup", json=_signup_payload())
    assert primero.status_code == 201, primero.text

    segundo = client.post(f"{API_AUTH}/signup", json=_signup_payload())

    assert segundo.status_code == 403
    assert segundo.json()["code"] == "SIGNUP_CLOSED"
    assert client.get(f"{API_AUTH}/signup/status").json() == {"signup_open": False}


def test_signup_normaliza_campos_y_conserva_config_existente(
    client: TestClient,
    db_session: Session,
) -> None:
    db_session.add(
        ClinicConfig(
            id=1,
            clinic_name="Nombre Anterior",
            pagination=25,
            document_footer="Pie previo",
        )
    )
    db_session.commit()

    payload = _signup_payload(
        username="  admin.inicial  ",
        email="  Admin@MedVet.Local  ",
        full_name="  Administradora  ",
        clinic_name="  Clínica Central  ",
    )
    response = client.post(f"{API_AUTH}/signup", json=payload)

    assert response.status_code == 201, response.text
    body = response.json()
    assert body["user"]["username"] == "admin.inicial"
    assert body["user"]["email"] == "admin@medvet.local"
    assert body["user"]["full_name"] == "Administradora"

    config = db_session.get(ClinicConfig, 1)
    assert config is not None
    assert config.clinic_name == "Clínica Central"
    assert config.pagination == 25
    assert config.document_footer == "Pie previo"


@pytest.mark.parametrize(
    "overrides",
    [
        {"clinic_name": "   "},
        {"username": "   "},
        {"password": secrets.token_hex(2)},
        {"email": "sin-arroba"},
        {"clinic_name": "x" * 151},
    ],
)
def test_signup_rechaza_payload_invalido_sin_abrir_usuarios(
    client: TestClient,
    db_session: Session,
    overrides: dict[str, str],
) -> None:
    response = client.post(f"{API_AUTH}/signup", json=_signup_payload(**overrides))

    assert response.status_code == 422
    assert db_session.scalar(select(func.count()).select_from(User)) == 0
    assert client.get(f"{API_AUTH}/signup/status").json() == {"signup_open": True}


def test_signup_permite_editar_clinic_name_en_config(
    client: TestClient,
) -> None:
    signup = client.post(f"{API_AUTH}/signup", json=_signup_payload())
    assert signup.status_code == 201, signup.text
    token = signup.json()["access_token"]

    actualizado = client.patch(
        API_CONFIG,
        json={"clinic_name": "  Clínica Renombrada  "},
        headers=_bearer(token),
    )
    assert actualizado.status_code == 200, actualizado.text
    assert actualizado.json()["clinic_name"] == "Clínica Renombrada"

    vacio = client.patch(
        API_CONFIG,
        json={"clinic_name": "   "},
        headers=_bearer(token),
    )
    assert vacio.status_code == 422


@pytest.fixture()
def pg_signup_env() -> Generator[tuple[Any, sessionmaker[Session]], None, None]:
    if POSTGRES_URL is None:
        pytest.skip("Requiere PostgreSQL (#149).")
    engine = create_engine(POSTGRES_URL, pool_pre_ping=True)
    session_factory = sessionmaker(
        bind=engine,
        autoflush=False,
        autocommit=False,
        expire_on_commit=False,
    )
    app = create_app()

    def _override_get_db() -> Generator[Session, None, None]:
        db = session_factory()
        try:
            yield db
        finally:
            db.close()

    app.dependency_overrides[get_db] = _override_get_db
    try:
        yield app, session_factory
    finally:
        app.dependency_overrides.clear()
        engine.dispose()


def _limpiar_signup(session_factory: sessionmaker[Session]) -> None:
    with session_factory() as db:
        db.execute(delete(RefreshToken))
        db.execute(delete(User))
        db.execute(delete(ClinicConfig))
        db.commit()


@requires_postgres
def test_signup_concurrente_crea_un_solo_admin_y_cierra(
    pg_signup_env: tuple[Any, sessionmaker[Session]],
) -> None:
    app, session_factory = pg_signup_env
    _limpiar_signup(session_factory)
    payloads = [_signup_payload(), _signup_payload()]
    sesion = [{"payload": payloads[index]} for index in range(2)]
    barrier = threading.Barrier(2)
    results: list[Any] = [None, None]

    def _run(index: int) -> None:
        barrier.wait()
        try:
            response = TestClient(app).post(f"{API_AUTH}/signup", json=sesion[index]["payload"])
            results[index] = (response.status_code, response.json())
        except Exception as exc:  # pragma: no cover - se reporta en el assert
            results[index] = exc

    threads = [threading.Thread(target=_run, args=(index,), daemon=True) for index in range(2)]
    try:
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(timeout=30)
        assert all(not thread.is_alive() for thread in threads)
        assert not any(isinstance(item, Exception) for item in results)

        statuses = sorted(item[0] for item in results)
        assert statuses == [201, 403]
        loser = next(item for item in results if item[0] == 403)
        assert loser[1]["code"] == "SIGNUP_CLOSED"

        with session_factory() as db:
            total = db.scalar(select(func.count()).select_from(User))
            assert total == 1
            admin = db.scalar(select(User))
            assert admin is not None
            assert admin.role == "admin"
            config = db.get(ClinicConfig, 1)
            assert config is not None
            winner_index = next(index for index, item in enumerate(results) if item[0] == 201)
            assert admin.username == payloads[winner_index]["username"]
            assert config.clinic_name == payloads[winner_index]["clinic_name"]
    finally:
        _limpiar_signup(session_factory)
