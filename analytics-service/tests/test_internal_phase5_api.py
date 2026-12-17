import uuid
from pathlib import Path

from fastapi.testclient import TestClient

from app.main import create_app

DEFAULT_INTERNAL_KEY = "change-me-local-internal-key-min-32-chars"


def test_health_includes_instance_id(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setenv("INTERNAL_API_KEY", DEFAULT_INTERNAL_KEY)
    monkeypatch.setenv("STORAGE_ROOT", str(tmp_path))
    client = TestClient(create_app())

    res = client.get("/internal/v1/health", headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY})
    assert res.status_code == 200
    assert res.json().get("instanceId")


def test_internal_endpoints_validate_stored_name_and_compute_results(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setenv("INTERNAL_API_KEY", DEFAULT_INTERNAL_KEY)
    monkeypatch.setenv("STORAGE_ROOT", str(tmp_path))
    client = TestClient(create_app())

    dataset_id = str(uuid.uuid4())
    dataset_dir = tmp_path / "uploads" / "1" / dataset_id
    dataset_dir.mkdir(parents=True, exist_ok=True)
    (dataset_dir / "v0.csv").write_text("x,y,cat\n10,20,A\n20,40,B\n30,60,A\n", encoding="utf-8")

    # Reject invalid stored_name traversal/mismatch
    bad_req = client.post(
        f"/internal/v1/datasets/{dataset_id}/eda",
        headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY},
        json={"user_id": 1, "dataset_version": 0, "stored_name": "../v0.csv"},
    )
    assert bad_req.status_code == 400

    mismatch_req = client.post(
        f"/internal/v1/datasets/{dataset_id}/eda",
        headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY},
        json={"user_id": 1, "dataset_version": 0, "stored_name": "v1.csv"},
    )
    assert mismatch_req.status_code == 400

    # Valid EDA request
    eda_res = client.post(
        f"/internal/v1/datasets/{dataset_id}/eda",
        headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY},
        json={"user_id": 1, "dataset_version": 0, "stored_name": "v0.csv"},
    )
    assert eda_res.status_code == 200
    assert eda_res.json()["filteredRowCount"] == 3

    # Valid Chart request
    chart_res = client.post(
        f"/internal/v1/datasets/{dataset_id}/chart",
        headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY},
        json={
            "user_id": 1,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "chart_type": "bar",
            "x_column": "cat",
            "y_column": "x",
            "aggregation": "sum",
        },
    )
    assert chart_res.status_code == 200
    assert chart_res.json()["data"][0] == {"label": "A", "value": 40.0}
