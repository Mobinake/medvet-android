import logging
import secrets
import threading
from collections.abc import Callable, Generator
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, delete, func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, sessionmaker

import app.main as main_module
from app.api.v1.auth import LOCKOUT_FAILURE_LIMIT, LOCKOUT_WINDOW, _register_failure
from app.core.config import get_settings
from app.core.database import get_db
from app.core.security import hash_password
from app.main import _bootstrap_admin_if_configured, create_app
from app.models.security import LoginAttempt, RefreshToken
from app.models.user import User
from tests.conftest import POSTGRES_URL

API_USERS = "/api/v1/users"
API_AUTH = "/api/v1/auth"
requires_postgres = pytest.mark.skipif(
    POSTGRES_URL is None,
    reason="La concurrencia transaccional real se verifica con PostgreSQL (#105).",
)


def _login(client: TestClient, username: str, password: str) -> dict[str, Any]:
    response = client.post(
        f"{API_AUTH}/login",
        json={"username": username, "password": password},
    )
    assert response.status_code == 200, response.text
    return response.json()


def test_lockout_reintenta_al_insertar_fila_concurrente(db_session: Session) -> None:
    username = f"lockout.retry.{secrets.token_hex(4)}"
    ip_address = "10.0.0.9"
    now = datetime.now(UTC)
    db_session.add(
        LoginAttempt(
            username=username,
            ip_address=ip_address,
            failures=2,
            window_started_at=now,
            last_failure_at=now,
        )
    )
    db_session.commit()

    attempt = _register_failure(db_session, None, username, ip_address, now)

    assert attempt.failures == 3
    stored = db_session.scalar(
        select(LoginAttempt).where(
            LoginAttempt.username == username,
            LoginAttempt.ip_address == ip_address,
        )
    )
    assert stored is not None
    assert stored.failures == 3


def test_lockout_reintento_respeta_ventana_expirada(db_session: Session) -> None:
    username = f"lockout.window.{secrets.token_hex(4)}"
    ip_address = "10.0.0.10"
    now = datetime.now(UTC)
    db_session.add(
        LoginAttempt(
            username=username,
            ip_address=ip_address,
            failures=4,
            window_started_at=now - LOCKOUT_WINDOW - timedelta(minutes=1),
            last_failure_at=now - LOCKOUT_WINDOW,
        )
    )
    db_session.commit()

    attempt = _register_failure(db_session, None, username, ip_address, now)

    assert attempt.failures == 1
    assert attempt.window_started_at.replace(tzinfo=UTC) == now


def test_cambio_de_rol_revoca_refresh_tokens_previos(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    vet_user: User,
    vet_password: str,
) -> None:
    tokens = _login(client, vet_user.username, vet_password)
    admin_tokens = _login(client, admin_user.username, admin_password)
    admin_headers = {"Authorization": f"Bearer {admin_tokens['access_token']}"}

    changed = client.patch(
        f"{API_USERS}/{vet_user.id}",
        json={"role": "recepcion"},
        headers=admin_headers,
    )
    assert changed.status_code == 200, changed.text

    reused = client.post(
        f"{API_AUTH}/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert reused.status_code == 401

    db_session.refresh(vet_user)
    assert vet_user.token_version == 1


def test_desactivar_y_reactivar_invalida_access_token_previo(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    vet_user: User,
    vet_password: str,
) -> None:
    tokens = _login(client, vet_user.username, vet_password)
    old_headers = {"Authorization": f"Bearer {tokens['access_token']}"}
    assert client.get(f"{API_AUTH}/me", headers=old_headers).status_code == 200

    admin_tokens = _login(client, admin_user.username, admin_password)
    admin_headers = {"Authorization": f"Bearer {admin_tokens['access_token']}"}

    assert client.delete(f"{API_USERS}/{vet_user.id}", headers=admin_headers).status_code == 204
    activated = client.post(f"{API_USERS}/{vet_user.id}/activate", headers=admin_headers)
    assert activated.status_code == 200

    revoked = client.get(f"{API_AUTH}/me", headers=old_headers)
    assert revoked.status_code == 401
    assert (
        client.post(
            f"{API_AUTH}/refresh",
            json={"refresh_token": tokens["refresh_token"]},
        ).status_code
        == 401
    )

    db_session.refresh(vet_user)
    assert vet_user.token_version == 1


class _SharedSessionFactory:
    def __init__(self, session: Session) -> None:
        self._session = session

    def __call__(self) -> "_SharedSessionFactory":
        return self

    def __enter__(self) -> Session:
        return self._session

    def __exit__(self, *exc: object) -> bool:
        return False


def _patch_bootstrap(monkeypatch: pytest.MonkeyPatch, db_session: Session) -> None:
    monkeypatch.setattr(main_module, "SessionLocal", _SharedSessionFactory(db_session))


def test_bootstrap_normaliza_username_y_es_idempotente(
    monkeypatch: pytest.MonkeyPatch,
    db_session: Session,
) -> None:
    settings = get_settings()
    monkeypatch.setattr(settings, "medvet_admin_user", "  admin.inicial  ")
    monkeypatch.setattr(settings, "medvet_admin_password", secrets.token_urlsafe(16))
    monkeypatch.setattr(settings, "medvet_admin_email", "Admin@MedVet.local")
    _patch_bootstrap(monkeypatch, db_session)

    _bootstrap_admin_if_configured()
    _bootstrap_admin_if_configured()

    admins = db_session.scalars(select(User).where(User.username == "admin.inicial")).all()
    assert len(admins) == 1
    assert admins[0].role == "admin"
    assert admins[0].email == "admin@medvet.local"
    assert admins[0].is_active is True


def test_bootstrap_falla_explicitamente_ante_colision_de_email(
    monkeypatch: pytest.MonkeyPatch,
    db_session: Session,
    vet_user: User,
    caplog: pytest.LogCaptureFixture,
) -> None:
    settings = get_settings()
    monkeypatch.setattr(settings, "medvet_admin_user", "admin.colision")
    monkeypatch.setattr(settings, "medvet_admin_password", secrets.token_urlsafe(16))
    monkeypatch.setattr(settings, "medvet_admin_email", vet_user.email)
    _patch_bootstrap(monkeypatch, db_session)

    with caplog.at_level(logging.ERROR), pytest.raises(IntegrityError):
        _bootstrap_admin_if_configured()

    assert "colisión de email" in caplog.text
    assert db_session.scalar(select(User).where(User.username == "admin.colision")) is None


def test_bootstrap_no_duplica_admin_desactivado(
    monkeypatch: pytest.MonkeyPatch,
    db_session: Session,
) -> None:
    disabled = User(
        username="admin.viejo",
        email="admin.viejo@medvet.local",
        full_name="Administrador MedVet",
        hashed_password=hash_password(secrets.token_urlsafe(16)),
        role="admin",
        is_active=False,
    )
    db_session.add(disabled)
    db_session.flush()
    disabled.inactive_username = "admin.viejo"
    disabled.username = f"inactivo_{disabled.id}_admin.viejo"
    db_session.commit()

    settings = get_settings()
    monkeypatch.setattr(settings, "medvet_admin_user", "  admin.viejo  ")
    monkeypatch.setattr(settings, "medvet_admin_password", secrets.token_urlsafe(16))
    monkeypatch.setattr(settings, "medvet_admin_email", "admin.viejo@medvet.local")
    _patch_bootstrap(monkeypatch, db_session)

    _bootstrap_admin_if_configured()

    total = db_session.scalar(select(func.count()).select_from(User))
    assert total == 1
    assert db_session.scalar(select(User).where(User.username == "admin.viejo")) is None


@pytest.fixture()
def pg_race_env() -> Generator[tuple[Any, sessionmaker[Session]], None, None]:
    if POSTGRES_URL is None:
        pytest.skip("Requiere PostgreSQL (#105).")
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


def _run_concurrent(callables: list[Callable[[], int]]) -> list[Any]:
    barrier = threading.Barrier(len(callables))
    results: list[Any] = [None] * len(callables)

    def _run(index: int, call: Callable[[], int]) -> None:
        barrier.wait()
        try:
            results[index] = call()
        except Exception as exc:  # pragma: no cover - se reporta en el assert
            results[index] = exc

    threads = [
        threading.Thread(target=_run, args=(index, call), daemon=True)
        for index, call in enumerate(callables)
    ]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(timeout=30)
    assert all(not thread.is_alive() for thread in threads)
    return results


def _cleanup_user(session_factory: sessionmaker[Session], user_id: int, username: str) -> None:
    with session_factory() as db:
        db.execute(delete(RefreshToken).where(RefreshToken.user_id == user_id))
        db.execute(delete(LoginAttempt).where(LoginAttempt.username == username))
        db.execute(delete(User).where(User.id == user_id))
        db.commit()


@requires_postgres
def test_refresh_concurrente_devuelve_200_y_401_sin_500(
    pg_race_env: tuple[Any, sessionmaker[Session]],
) -> None:
    app, session_factory = pg_race_env
    username = f"race.refresh.{secrets.token_hex(4)}"
    password = secrets.token_urlsafe(16)
    with session_factory() as db:
        user = User(
            username=username,
            email=f"{username}@medvet.local",
            full_name="Race Refresh",
            hashed_password=hash_password(password),
            role="veterinario",
            is_active=True,
        )
        db.add(user)
        db.commit()
        user_id = user.id

    try:
        login = TestClient(app).post(
            f"{API_AUTH}/login",
            json={"username": username, "password": password},
        )
        assert login.status_code == 200, login.text
        refresh_token = login.json()["refresh_token"]

        def _refresh() -> int:
            response = TestClient(app).post(
                f"{API_AUTH}/refresh",
                json={"refresh_token": refresh_token},
            )
            return response.status_code

        results = _run_concurrent([_refresh, _refresh])
        assert not any(isinstance(item, Exception) for item in results)
        assert sorted(results) == [200, 401]
    finally:
        _cleanup_user(session_factory, user_id, username)


@requires_postgres
def test_lockout_concurrente_no_supera_el_limite(
    pg_race_env: tuple[Any, sessionmaker[Session]],
) -> None:
    app, session_factory = pg_race_env
    username = f"race.lockout.{secrets.token_hex(4)}"
    network_order = 8

    def _attempt() -> int:
        response = TestClient(app).post(
            f"{API_AUTH}/login",
            json={"username": username, "password": "clave-incorrecta"},
        )
        return response.status_code

    try:
        results = _run_concurrent([_attempt for _ in range(network_order)])
        assert not any(isinstance(item, Exception) for item in results)
        assert results.count(401) == LOCKOUT_FAILURE_LIMIT - 1
        assert results.count(429) == network_order - (LOCKOUT_FAILURE_LIMIT - 1)
        assert 500 not in results

        with session_factory() as db:
            stored = db.scalar(select(LoginAttempt).where(LoginAttempt.username == username))
            assert stored is not None
            assert stored.failures == LOCKOUT_FAILURE_LIMIT
    finally:
        with session_factory() as db:
            db.execute(delete(LoginAttempt).where(LoginAttempt.username == username))
            db.commit()
