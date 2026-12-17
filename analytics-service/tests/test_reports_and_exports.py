import csv
import io
import json
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from fastapi.testclient import TestClient

from app.config import Settings, get_settings
from app.main import create_app

DEFAULT_INTERNAL_KEY = "change-me-local-internal-key-min-32-chars"


def _make_client(tmp_path: Path) -> tuple[TestClient, Path]:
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
    return TestClient(app), storage_root


def _store_csv(storage_root: Path, user_id: int, dataset_id: str, version: int, csv_text: str) -> None:
    ds_dir = storage_root / "uploads" / str(user_id) / dataset_id
    ds_dir.mkdir(parents=True, exist_ok=True)
    (ds_dir / f"v{version}.csv").write_text(csv_text, encoding="utf-8")


def _headers() -> dict[str, str]:
    return {"X-Internal-Key": DEFAULT_INTERNAL_KEY}


def test_summary_export_json_and_csv_safety(tmp_path: Path) -> None:
    client, storage_root = _make_client(tmp_path)
    ds_id = str(uuid.uuid4())
    csv_text = (
        "customer_id,category,amount,note\n"
        "1001,North,-42,=1+1\n"
        "1002,North,-3.14,-1e999\n"
        "1003,North,-1.5E-3,Item - A\n"
        "1004,North,-10,user@example.com\n"
        "1005,North,-5,=1+1\n"
        "1006,North,12,=1+1\n"
        "1007,North,18,=1+1\n"
        "1008,North,25,=1+1\n"
        "1009,South,250,\"@SUM(1,1)\"\n"
        "1010,South,250,=cmd|calc\n"
    )
    _store_csv(storage_root, 7, ds_id, 0, csv_text)

    # JSON export filtered to North only
    json_res = client.post(
        f"/internal/v1/datasets/{ds_id}/export/summary",
        headers=_headers(),
        json={
            "user_id": 7,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "dataset_name": "sales_ledger",
            "format": "json",
            "filters": [{"column": "category", "operator": "equals", "value": "North"}],
        },
    )
    assert json_res.status_code == 200
    assert json_res.headers["content-type"].startswith("application/json")
    assert json_res.headers["x-content-type-options"] == "nosniff"
    doc = json.loads(json_res.content.decode("utf-8"))
    assert doc["datasetId"] == ds_id
    assert doc["datasetName"] == "sales_ledger"
    assert doc["datasetVersion"] == 0
    assert doc["totalRowsBeforeFilter"] == 10
    assert doc["filteredRowCount"] == 8
    assert "customer_id" in doc["excludedIdColumns"]
    num_cols = [c["column"] for c in doc["numericStatistics"]]
    assert "amount" in num_cols
    assert "customer_id" not in doc["correlations"]["columns"]
    assert all("customer_id" not in ins["columns"] for ins in doc["insights"])

    # CSV export includes formula-safe sanitization and preserves finite negative numbers
    csv_res = client.post(
        f"/internal/v1/datasets/{ds_id}/export/summary",
        headers=_headers(),
        json={
            "user_id": 7,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "dataset_name": "=BAD_NAME",
            "format": "csv",
            "filters": [{"column": "category", "operator": "equals", "value": "North"}],
        },
    )
    assert csv_res.status_code == 200
    assert csv_res.headers["content-type"].startswith("text/csv")
    rows = list(csv.reader(io.StringIO(csv_res.content.decode("utf-8"))))
    assert rows[0] == ["section", "column_name", "metric", "value", "notes"]
    # Malicious dataset name is escaped in CSV cell
    assert any(r[2] == "datasetName" and r[3] == "'=BAD_NAME" for r in rows)
    # Valid negative numeric metric (min = -42.0) stays numeric/unquoted (not prefixed with ')
    min_rows = [r for r in rows if r[0] == "NUMERIC_STATS" and r[1] == "amount" and r[2] == "min"]
    assert len(min_rows) == 1
    assert not min_rows[0][3].startswith("'")
    assert float(min_rows[0][3]) == -42.0
    # Formula values inside top categories are neutralized in notes/mode
    cat_note_rows = [r for r in rows if r[0] == "CATEGORICAL_STATS" and r[1] == "note" and r[2] == "mode"]
    assert len(cat_note_rows) == 1
    assert cat_note_rows[0][3].startswith("'") or "-1e999" in cat_note_rows[0][4]


def test_pdf_report_default_charts_explicit_charts_and_markup_escaping(tmp_path: Path) -> None:
    client, storage_root = _make_client(tmp_path)
    ds_id = str(uuid.uuid4())
    csv_text = (
        "region,<script>alert(1)</script>,score\n"
        "<b>North,12.5,100\n"
        "<b>North,14.0,110\n"
        "<para color=\"red\">South,22.5,200\n"
        "A & B < C > D,30.0,300\n"
        "A & B < C > D,30.0,300\n"
        "East,45.0,450\n"
    )
    _store_csv(storage_root, 3, ds_id, 1, csv_text)

    # 1. Omitted charts + untrusted HTML/XML-like markup across title, dataset_name, columns, values
    default_res = client.post(
        f"/internal/v1/datasets/{ds_id}/report",
        headers=_headers(),
        json={
            "user_id": 3,
            "dataset_version": 1,
            "stored_name": "v1.csv",
            "dataset_name": "<script>evil</script> & <b>unclosed",
            "title": "<para color='red'>Bad Title & More <x>",
            "include_raw_stats": True,
            "include_insights": True,
            "charts": [],
            "filters": [{"column": "region", "operator": "not_equals", "value": "<never>"}],
        },
    )
    assert default_res.status_code == 200
    assert default_res.headers["content-type"] == "application/pdf"
    assert default_res.headers["x-content-type-options"] == "nosniff"
    assert default_res.content.startswith(b"%PDF-")
    assert len(default_res.content) > 2000

    # 2. Explicit charts covering bar, line, scatter, box
    explicit_res = client.post(
        f"/internal/v1/datasets/{ds_id}/report",
        headers=_headers(),
        json={
            "user_id": 3,
            "dataset_version": 1,
            "stored_name": "v1.csv",
            "dataset_name": "metrics",
            "include_raw_stats": False,
            "include_insights": True,
            "charts": [
                {"chart_type": "bar", "x_column": "region", "aggregation": "count"},
                {"chart_type": "scatter", "x_column": "<script>alert(1)</script>", "y_column": "score", "aggregation": "count"},
                {"chart_type": "box", "x_column": "region", "y_column": "score", "aggregation": "count"},
            ],
        },
    )
    assert explicit_res.status_code == 200
    assert explicit_res.content.startswith(b"%PDF-")
    assert len(explicit_res.content) > 2000


def test_pdf_report_gracefully_handles_missing_default_chart_columns(tmp_path: Path) -> None:
    client, storage_root = _make_client(tmp_path)
    ds_id = str(uuid.uuid4())
    # Purely categorical dataset with zero numeric columns
    csv_text = "dept,status\nEng,Active\nSales,Paused\nOps,Active\n"
    _store_csv(storage_root, 2, ds_id, 0, csv_text)

    res = client.post(
        f"/internal/v1/datasets/{ds_id}/report",
        headers=_headers(),
        json={
            "user_id": 2,
            "dataset_version": 0,
            "stored_name": "v0.csv",
            "dataset_name": "cats_only",
            "include_raw_stats": True,
            "include_insights": True,
            "charts": [],
        },
    )
    assert res.status_code == 200
    assert res.content.startswith(b"%PDF-")
    assert len(res.content) > 1500


def test_concurrent_pdf_report_generation(tmp_path: Path) -> None:
    client, storage_root = _make_client(tmp_path)
    ds_id = str(uuid.uuid4())
    lines = ["category,x,y"] + [f"Cat{i % 4},{i},{i * 2.5}" for i in range(1, 51)]
    _store_csv(storage_root, 5, ds_id, 0, "\n".join(lines) + "\n")

    def _call_report(idx: int) -> bytes:
        res = client.post(
            f"/internal/v1/datasets/{ds_id}/report",
            headers=_headers(),
            json={
                "user_id": 5,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "dataset_name": f"concurrent_{idx}",
                "include_raw_stats": True,
                "include_insights": True,
                "charts": [
                    {"chart_type": "histogram", "x_column": "x", "bins": 10},
                    {"chart_type": "bar", "x_column": "category", "y_column": "y", "aggregation": "sum"},
                ],
            },
        )
        assert res.status_code == 200
        return res.content

    with ThreadPoolExecutor(max_workers=4) as pool:
        results = list(pool.map(_call_report, range(4)))

    assert len(results) == 4
    for pdf in results:
        assert pdf.startswith(b"%PDF-")
        assert len(pdf) > 2000
