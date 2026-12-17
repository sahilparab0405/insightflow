from pathlib import Path
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from app.main import create_app
from app.services.parsing import CsvValidationError, parse_and_validate_csv
from app.utils.json_sanitize import sanitize_json_value

INTERNAL_KEY = "test-internal-key-min-32-characters-123"


def _write_csv(storage_root: Path, user_id: int, dataset_id: str, version: int, content: bytes) -> Path:
    target = storage_root / "uploads" / str(user_id) / dataset_id / f"v{version}.csv"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(content)
    return target


def test_profile_and_preview_with_quoted_thousands_dates_booleans_and_id_like(tmp_path, monkeypatch) -> None:
    monkeypatch.setenv("STORAGE_ROOT", str(tmp_path))
    monkeypatch.setenv("INTERNAL_API_KEY", INTERNAL_KEY)

    dataset_id = str(uuid4())
    csv_text = (
        "id,order_date,region,amount,returned\n"
        '1,2026-01-01,North,"1,234.56",false\n'
        "2,2026-01-02,South,-42.50,true\n"
        "3,2026-01-03,North,100.00,false\n"
        "4,2026-01-04,East,NA,false\n"
        "5,2026-01-05,West,50.25,false\n"
        "6,2026-01-06,North,75.00,false\n"
        "7,2026-01-07,South,80.00,true\n"
        "8,2026-01-08,East,90.00,false\n"
        "9,2026-01-09,West,110.00,false\n"
        "10,2026-01-10,North,120.00,false\n"
        "10,2026-01-10,North,120.00,false\n"
    )
    _write_csv(tmp_path, 1, dataset_id, 0, csv_text.encode("utf-8"))

    client = TestClient(create_app())
    headers = {"X-Internal-Key": INTERNAL_KEY}

    prof_res = client.post(
        f"/internal/v1/datasets/{dataset_id}/profile",
        json={"user_id": 1, "dataset_version": 0},
        headers=headers,
    )
    assert prof_res.status_code == 200
    body = prof_res.json()
    assert body["rowCount"] == 11
    assert body["columnCount"] == 5
    assert body["duplicateCount"] == 1
    assert body["delimiter"] == ","

    cols = {c["name"]: c for c in body["columns"]}
    assert cols["id"]["detectedType"] == "NUMERIC"
    assert cols["order_date"]["detectedType"] == "DATETIME"
    assert cols["region"]["detectedType"] == "CATEGORICAL"
    assert cols["amount"]["detectedType"] == "NUMERIC"
    assert cols["amount"]["missingCount"] == 1
    assert cols["returned"]["detectedType"] == "BOOLEAN"

    # Paged preview
    prev_res = client.post(
        f"/internal/v1/datasets/{dataset_id}/preview",
        json={"user_id": 1, "dataset_version": 0, "page": 1, "size": 5},
        headers=headers,
    )
    assert prev_res.status_code == 200
    prev = prev_res.json()
    assert prev["page"] == 1
    assert prev["totalRows"] == 11
    assert prev["totalPages"] == 3
    assert len(prev["rows"]) == 5


def test_supports_semicolon_tab_utf8_bom_and_latin1(tmp_path, monkeypatch) -> None:
    monkeypatch.setenv("STORAGE_ROOT", str(tmp_path))
    monkeypatch.setenv("INTERNAL_API_KEY", INTERNAL_KEY)
    client = TestClient(create_app())
    headers = {"X-Internal-Key": INTERNAL_KEY}

    # UTF-8 BOM + semicolon
    d1 = str(uuid4())
    _write_csv(
        tmp_path,
        1,
        d1,
        0,
        "name;score\nAlice;95\nBob;88\n".encode("utf-8-sig"),
    )
    res1 = client.post(
        f"/internal/v1/datasets/{d1}/profile",
        json={"user_id": 1, "dataset_version": 0},
        headers=headers,
    )
    assert res1.status_code == 200
    assert res1.json()["delimiter"] == ";"
    assert res1.json()["columns"][0]["name"] == "name"

    # Tab + Latin-1
    d2 = str(uuid4())
    _write_csv(
        tmp_path,
        1,
        d2,
        0,
        "city\tcount\nCafé\t12\nNaïve\t18\n".encode("latin-1"),
    )
    res2 = client.post(
        f"/internal/v1/datasets/{d2}/profile",
        json={"user_id": 1, "dataset_version": 0},
        headers=headers,
    )
    assert res2.status_code == 200
    assert res2.json()["delimiter"] == "\t"
    assert res2.json()["encoding"] == "latin-1"


def test_rejects_empty_header_only_malformed_and_row_column_limits(tmp_path) -> None:
    empty_file = tmp_path / "empty.csv"
    empty_file.write_bytes(b"")
    with pytest.raises(CsvValidationError):
        parse_and_validate_csv(empty_file, max_file_size_mb=25, max_rows=100, max_columns=10)

    header_only = tmp_path / "header.csv"
    header_only.write_text("a,b\n", encoding="utf-8")
    with pytest.raises(CsvValidationError):
        parse_and_validate_csv(header_only, max_file_size_mb=25, max_rows=100, max_columns=10)

    malformed = tmp_path / "bad.csv"
    malformed.write_text("a,b\n1,2\n3\n", encoding="utf-8")
    with pytest.raises(CsvValidationError):
        parse_and_validate_csv(malformed, max_file_size_mb=25, max_rows=100, max_columns=10)

    too_many_cols = tmp_path / "cols.csv"
    too_many_cols.write_text("c1,c2,c3,c4\n1,2,3,4\n", encoding="utf-8")
    with pytest.raises(CsvValidationError):
        parse_and_validate_csv(too_many_cols, max_file_size_mb=25, max_rows=100, max_columns=3)

    too_many_rows = tmp_path / "rows.csv"
    too_many_rows.write_text("a\n1\n2\n3\n4\n5\n6\n", encoding="utf-8")
    with pytest.raises(CsvValidationError):
        parse_and_validate_csv(too_many_rows, max_file_size_mb=25, max_rows=5, max_columns=10)


def test_rejects_path_traversal_and_invalid_ids(tmp_path, monkeypatch) -> None:
    monkeypatch.setenv("STORAGE_ROOT", str(tmp_path))
    monkeypatch.setenv("INTERNAL_API_KEY", INTERNAL_KEY)
    client = TestClient(create_app())
    headers = {"X-Internal-Key": INTERNAL_KEY}

    res = client.post(
        "/internal/v1/datasets/not-a-uuid/profile",
        json={"user_id": 1, "dataset_version": 0},
        headers=headers,
    )
    assert res.status_code == 400

    res_unauth = client.post(
        f"/internal/v1/datasets/{uuid4()}/profile",
        json={"user_id": 1, "dataset_version": 0},
    )
    assert res_unauth.status_code == 401


def test_json_sanitizer_converts_nan_and_inf_to_none() -> None:
    assert sanitize_json_value(float("nan")) is None
    assert sanitize_json_value(float("inf")) is None
    assert sanitize_json_value(float("-inf")) is None
    assert sanitize_json_value({"a": 1.5, "b": float("nan")}) == {"a": 1.5, "b": None}
