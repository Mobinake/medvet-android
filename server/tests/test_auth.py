import secrets

from fastapi.testclient import TestClient

from app.models.user import User

CLAVE_NUEVA = secrets.token_urlsafe(16)


def test_login_refresh_and_protected_endpoints(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    # Sin token debe rechazar
    unauth = client.get("/api/v1/clients")
    assert unauth.status_code == 401

    # Login válido
    login = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": vet_password},
    )
    assert login.status_code == 200
    tokens = login.json()
    assert tokens["token_type"] == "bearer"
    assert tokens["user"]["username"] == "dr.lopez"
    assert tokens["user"]["role"] == "veterinario"

    headers = {"Authorization": f"Bearer {tokens['access_token']}"}
    me = client.get("/api/v1/auth/me", headers=headers)
    assert me.status_code == 200
    assert me.json()["username"] == "dr.lopez"

    # Endpoints de dominio autenticados: el veterinario ve clientes (matriz §2)
    assert client.get("/api/v1/clients", headers=headers).status_code == 200
    assert client.get("/api/v1/animals", headers=headers).json()["items"] == []
    assert client.get("/api/v1/appointments", headers=headers).json()["items"] == []
    # Pero no administra usuarios.
    assert client.get("/api/v1/users", headers=headers).status_code == 403

    # Refresh token válido
    refreshed = client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert refreshed.status_code == 200
    assert refreshed.json()["access_token"]


def test_login_invalid_credentials_returns_401(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    response = client.post(
        "/api/v1/auth/login",
        json={"username": vet_user.username, "password": f"invalid-{vet_password}"},
    )
    assert response.status_code == 401


def _login(client: TestClient, username: str, password: str) -> dict:
    response = client.post("/api/v1/auth/login", json={"username": username, "password": password})
    assert response.status_code == 200, response.text
    return response.json()


def test_refresh_rota_y_revoca_el_anterior(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    tokens = _login(client, vet_user.username, vet_password)

    primero = client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert primero.status_code == 200
    nuevo_refresh = primero.json()["refresh_token"]
    assert nuevo_refresh != tokens["refresh_token"]

    reuso = client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert reuso.status_code == 401


def test_logout_revoca_el_refresh_token(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    tokens = _login(client, vet_user.username, vet_password)
    headers = {"Authorization": f"Bearer {tokens['access_token']}"}

    logout = client.post(
        "/api/v1/auth/logout",
        json={"refresh_token": tokens["refresh_token"]},
        headers=headers,
    )
    assert logout.status_code == 204

    reintento = client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert reintento.status_code == 401


def test_change_password_valida_actual_y_revoca_sesiones(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    tokens = _login(client, vet_user.username, vet_password)
    headers = {"Authorization": f"Bearer {tokens['access_token']}"}

    incorrecta = client.post(
        "/api/v1/auth/change-password",
        json={"current_password": secrets.token_urlsafe(16), "new_password": CLAVE_NUEVA},
        headers=headers,
    )
    assert incorrecta.status_code == 400

    igual = client.post(
        "/api/v1/auth/change-password",
        json={"current_password": vet_password, "new_password": vet_password},
        headers=headers,
    )
    assert igual.status_code == 400

    ok = client.post(
        "/api/v1/auth/change-password",
        json={"current_password": vet_password, "new_password": CLAVE_NUEVA},
        headers=headers,
    )
    assert ok.status_code == 204

    revocado = client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert revocado.status_code == 401

    assert (
        client.post(
            "/api/v1/auth/login",
            json={"username": vet_user.username, "password": vet_password},
        ).status_code
        == 401
    )
    assert (
        client.post(
            "/api/v1/auth/login",
            json={"username": vet_user.username, "password": CLAVE_NUEVA},
        ).status_code
        == 200
    )


def test_me_devuelve_permisos(
    client: TestClient,
    vet_user: User,
    vet_password: str,
) -> None:
    tokens = _login(client, vet_user.username, vet_password)
    headers = {"Authorization": f"Bearer {tokens['access_token']}"}
    me = client.get("/api/v1/auth/me", headers=headers)
    assert me.status_code == 200
    assert "animal.view_animal" in me.json()["permissions"]
    assert "animal.delete_animal" not in me.json()["permissions"]
