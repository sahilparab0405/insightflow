from fastapi.testclient import TestClient

from app.main import create_app

DEFAULT_INTERNAL_KEY = "change-me-local-internal-key-min-32-chars"


def test_health_requires_internal_key(monkeypatch) -> None:
    monkeypatch.setenv("INTERNAL_API_KEY", DEFAULT_INTERNAL_KEY)
    client = TestClient(create_app())

    missing_res = client.get("/internal/v1/health")
    assert missing_res.status_code == 401
    assert missing_res.json()["detail"]["code"] == "UNAUTHORIZED_INTERNAL_CALL"

    wrong_res = client.get("/internal/v1/health", headers={"X-Internal-Key": "wrong-key"})
    assert wrong_res.status_code == 401


def test_health_succeeds_with_valid_internal_key(monkeypatch) -> None:
    monkeypatch.setenv("INTERNAL_API_KEY", DEFAULT_INTERNAL_KEY)
    client = TestClient(create_app())

    res = client.get("/internal/v1/health", headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY})
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "UP"
    assert body["service"] == "analytics-service"
    assert body["limits"]["maxFileSizeMb"] == 25
