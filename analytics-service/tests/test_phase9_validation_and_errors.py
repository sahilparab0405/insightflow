import uuid
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

from app.config import Settings, get_settings
from app.main import create_app
from app.schemas.eda import InternalEdaRequest
from app.schemas.filters import FilterRuleSchema
from app.schemas.reports import InternalExportSummaryRequest, InternalReportRequest
from app.services import exports as exports_svc
from app.services import reporting as reporting_svc
from app.services.parsing import parse_and_validate_csv
from app.services.profiling import profile_dataset
from app.services.statistics import compute_eda

DEFAULT_INTERNAL_KEY = "change-me-local-internal-key-min-32-chars"


def _make_client(tmp_path: Path, *, raise_server_exceptions: bool = True) -> tuple[TestClient, Path]:
    storage_root = tmp_path / "storage"
    storage_root.mkdir(parents=True, exist_ok=True)
    app = create_app()
    test_settings = Settings(
        storage_root=storage_root,
        internal_api_key=DEFAULT_INTERNAL_KEY,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    app.dependency_overrides[get_settings] = lambda: test_settings
    return TestClient(app, raise_server_exceptions=raise_server_exceptions), storage_root


def test_fastapi_validation_and_unexpected_errors_follow_envelope(tmp_path: Path) -> None:
    client, _ = _make_client(tmp_path, raise_server_exceptions=False)
    ds_id = str(uuid.uuid4())
    hdrs = {"X-Internal-Key": DEFAULT_INTERNAL_KEY}

    # 422 RequestValidationError on invalid schema payload
    bad_res = client.post(
        f"/internal/v1/datasets/{ds_id}/export/summary",
        headers=hdrs,
        json={"user_id": -1, "dataset_version": -5, "format": "xlsx"},
    )
    assert bad_res.status_code == 422
    body = bad_res.json()
    assert set(body.keys()) == {"timestamp", "status", "code", "message", "details"}
    assert body["status"] == 422
    assert body["code"] == "VALIDATION_ERROR"
    assert isinstance(body["details"], list) and len(body["details"]) >= 1

    # 500 Unexpected RuntimeError never leaks stack trace
    with patch("app.routers.datasets.profile_dataset", side_effect=RuntimeError("Secret internal failure")):
        ds_dir = tmp_path / "storage" / "uploads" / "1" / ds_id
        ds_dir.mkdir(parents=True, exist_ok=True)
        (ds_dir / "v0.csv").write_text("a,b\n1,2\n", encoding="utf-8")

        err_res = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=hdrs,
            json={"user_id": 1, "dataset_version": 0, "stored_name": "v0.csv"},
        )
    assert err_res.status_code == 500
    err_body = err_res.json()
    assert err_body["status"] == 500
    assert err_body["code"] == "INTERNAL_ERROR"
    assert "Secret internal failure" not in err_res.text


def test_exports_and_pdf_parse_csv_only_once_per_request(tmp_path: Path) -> None:
    ds_id = str(uuid.uuid4())
    csv_path = tmp_path / "v0.csv"
    csv_path.write_text(
        "region,revenue\nNorth,100\nSouth,200\nNorth,150\nSouth,250\nEast,300\n",
        encoding="utf-8",
    )

    real_parse = parse_and_validate_csv
    export_calls = 0

    def _counting_parse_exports(*args, **kwargs):
        nonlocal export_calls
        export_calls += 1
        return real_parse(*args, **kwargs)

    with patch("app.services.exports.parse_and_validate_csv", side_effect=_counting_parse_exports):
        exports_svc.build_summary_export(
            ds_id,
            InternalExportSummaryRequest(
                user_id=1, dataset_version=0, stored_name="v0.csv", dataset_name="single", format="csv"
            ),
            csv_path,
            max_file_size_mb=25,
            max_rows=100_000,
            max_columns=100,
        )
    assert export_calls == 1

    report_calls = 0

    def _counting_parse_reports(*args, **kwargs):
        nonlocal report_calls
        report_calls += 1
        return real_parse(*args, **kwargs)

    with patch("app.services.reporting.parse_and_validate_csv", side_effect=_counting_parse_reports):
        pdf = reporting_svc.build_pdf_report(
            ds_id,
            InternalReportRequest(
                user_id=1, dataset_version=0, stored_name="v0.csv", dataset_name="single", charts=[]
            ),
            csv_path,
            max_file_size_mb=25,
            max_rows=100_000,
            max_columns=100,
        )
    assert report_calls == 1
    assert pdf.startswith(b"%PDF-")


def test_100_vs_101_columns_and_filter_edge_cases(tmp_path: Path) -> None:
    client, storage_root = _make_client(tmp_path)
    ds_id = str(uuid.uuid4())
    hdrs = {"X-Internal-Key": DEFAULT_INTERNAL_KEY}

    # Exact 100 columns succeeds
    cols_100 = ",".join(f"c{i}" for i in range(100))
    vals_100 = ",".join(str(i) for i in range(100))
    p100 = tmp_path / "100cols.csv"
    p100.write_text(f"{cols_100}\n{vals_100}\n", encoding="utf-8")
    prof = profile_dataset(ds_id, 0, p100, max_file_size_mb=25, max_rows=100_000, max_columns=100)
    assert prof.columnCount == 100

    # 101 columns fails via HTTP API with 400 INVALID_CSV
    cols_101 = ",".join(f"c{i}" for i in range(101))
    vals_101 = ",".join(str(i) for i in range(101))
    ds_dir = storage_root / "uploads" / "1" / ds_id
    ds_dir.mkdir(parents=True, exist_ok=True)
    (ds_dir / "v0.csv").write_text(f"{cols_101}\n{vals_101}\n", encoding="utf-8")
    over_res = client.post(
        f"/internal/v1/datasets/{ds_id}/profile",
        headers=hdrs,
        json={"user_id": 1, "dataset_version": 0, "stored_name": "v0.csv"},
    )
    assert over_res.status_code == 400
    assert over_res.json()["detail"]["code"] == "INVALID_CSV"

    # Filter edge cases on valid dataset
    ds2_id = str(uuid.uuid4())
    ds2_dir = storage_root / "uploads" / "1" / ds2_id
    ds2_dir.mkdir(parents=True, exist_ok=True)
    (ds2_dir / "v0.csv").write_text(
        "order_date,region,amount\n"
        "2026-01-01,North,10\n"
        "2026-01-05,South,25\n"
        "2026-01-10,East,40\n",
        encoding="utf-8",
    )

    # date_range with valueTo works
    dr_res = client.post(
        f"/internal/v1/datasets/{ds2_id}/eda",
        headers=hdrs,
        json={
            "user_id": 1,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "filters": [{"column": "order_date", "operator": "date_range", "value": "2026-01-02", "valueTo": "2026-01-08"}],
        },
    )
    assert dr_res.status_code == 200
    assert dr_res.json()["filteredRowCount"] == 1

    # Reversed between bounds rejected (400)
    rev_res = client.post(
        f"/internal/v1/datasets/{ds2_id}/eda",
        headers=hdrs,
        json={
            "user_id": 1,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "filters": [{"column": "amount", "operator": "between", "value": "50", "valueTo": "10"}],
        },
    )
    assert rev_res.status_code == 400
    assert rev_res.json()["detail"]["code"] == "VALIDATION_ERROR"

    # Unknown filter column rejected (400)
    unk_res = client.post(
        f"/internal/v1/datasets/{ds2_id}/eda",
        headers=hdrs,
        json={
            "user_id": 1,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "filters": [{"column": "nonexistent_col", "operator": "equals", "value": "North"}],
        },
    )
    assert unk_res.status_code == 400
    assert unk_res.json()["detail"]["code"] == "VALIDATION_ERROR"

    # Direct compute_eda with in_list commas
    eda = compute_eda(
        ds2_id,
        InternalEdaRequest(
            user_id=1,
            dataset_version=0,
            filters=[FilterRuleSchema(column="region", operator="in_list", value="North, East")],
        ),
        ds2_dir / "v0.csv",
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    assert eda.filteredRowCount == 2
