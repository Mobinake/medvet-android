from datetime import UTC, datetime, timedelta
from typing import Any

from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.v1.auth import LOCKOUT_WINDOW
from app.core.config import get_settings
from app.models.security import LoginAttempt
from app.models.user import User


def _login(
    client: TestClient,
    username: str,
    password: str,
    ip: str | None = None,
) -> Any:
    headers = {"X-Forwarded-For": ip} if ip else {}
    return client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": password},
        headers=headers,
    )


def test_cinco_fallos_bloquean_la_cuenta(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    for _ in range(4):
        assert _login(client, vet_user.username, "clave-incorrecta").status_code == 401

    quinto = _login(client, vet_user.username, "clave-incorrecta")
    assert quinto.status_code == 429
    assert int(quinto.headers["retry-after"]) > 0

    assert _login(client, vet_user.username, vet_password).status_code == 429


def test_bloqueo_es_por_username_mas_ip(
    client: TestClient,
    vet_user: User,
    vet_password: str,
    monkeypatch: Any,
) -> None:
    monkeypatch.setattr(get_settings(), "trusted_proxies", "testclient")

    for _ in range(5):
        assert _login(client, vet_user.username, "clave-incorrecta", ip="10.0.0.1").status_code in (
            401,
            429,
        )

    assert _login(client, vet_user.username, "clave-incorrecta", ip="10.0.0.1").status_code == 429
    assert _login(client, vet_user.username, "clave-incorrecta", ip="10.0.0.2").status_code == 401
    assert _login(client, vet_user.username, vet_password, ip="10.0.0.2").status_code == 200


def test_ventana_expirada_libera_el_bloqueo(
    client: TestClient,
    db_session: Session,
    vet_user: User,
    vet_password: str,
) -> None:
    for _ in range(5):
        _login(client, vet_user.username, "clave-incorrecta")
    assert _login(client, vet_user.username, vet_password).status_code == 429

    attempt = db_session.scalar(select(LoginAttempt))
    assert attempt is not None
    attempt.window_started_at = datetime.now(UTC) - LOCKOUT_WINDOW - timedelta(minutes=1)
    db_session.commit()

    assert _login(client, vet_user.username, vet_password).status_code == 200
    assert db_session.scalar(select(LoginAttempt)) is None


def test_login_exitoso_resetea_el_contador(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    _login(client, vet_user.username, "clave-incorrecta")
    _login(client, vet_user.username, "clave-incorrecta")
    assert _login(client, vet_user.username, vet_password).status_code == 200

    for _ in range(4):
        assert _login(client, vet_user.username, "clave-incorrecta").status_code == 401
