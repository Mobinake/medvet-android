from fastapi.testclient import TestClient


def test_health_ok(client: TestClient) -> None:
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok", "database": "ok"}


def test_api_info(client: TestClient) -> None:
    response = client.get("/api/v1/info")
    assert response.status_code == 200
    data = response.json()
    assert data["service"] == "medvet-android-api"
    assert data["timezone"] == "America/Asuncion"
    assert data["currency_symbol"] == "₲"
    assert data["modules"]["health"] == "ready"
    assert data["modules"]["auth"] == "ready"
