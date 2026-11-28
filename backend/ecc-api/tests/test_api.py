from fastapi.testclient import TestClient
from app.main import app

client = TestClient(app)


def test_health():
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json()["status"] == "ok"


def test_plan_returns_explicit_rules_fallback(monkeypatch):
    monkeypatch.delenv("ECC_MODEL_API_KEY", raising=False)
    response = client.post("/api/v1/tasks/plan", json={"prompt": "Planifica una revisión de Kotlin"})
    assert response.status_code == 200
    assert response.json()["kind"] == "plan"
    assert response.json()["result"]["model_enabled"] is False


def test_review_never_applies_and_detects_secret():
    response = client.post("/api/v1/reviews/security", json={"diff": "+ api_key = \"ABCD1234567890\""})
    assert response.status_code == 200
    body = response.json()
    assert body["applied"] is False
    assert body["status"] == "review_only"
    assert body["findings"]


def test_video_engines_are_planned():
    response = client.get("/api/v1/video/engines")
    assert response.status_code == 200
    assert {item["id"] for item in response.json()["engines"]} == {
        "moneyprinterturbo", "hyperframes", "openmontage"
    }
