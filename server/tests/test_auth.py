from fastapi.testclient import TestClient

from app.models.user import User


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

    # Endpoints skeleton autenticados
    assert client.get("/api/v1/clients", headers=headers).json() == []
    assert client.get("/api/v1/animals", headers=headers).json() == []
    assert client.get("/api/v1/appointments", headers=headers).json() == []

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
