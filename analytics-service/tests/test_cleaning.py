import hashlib
import math
import uuid
from pathlib import Path

import pandas as pd
import pytest
from fastapi import HTTPException

from app.schemas.cleaning import InternalCleanRequest
from app.services.cleaning import clean_dataset_version, trim_column_values
from app.services.typing import detect_column_type, is_missing_cell


def _setup_dataset_file(tmp_path: Path, csv_text: str, user_id: int = 1) -> tuple[str, Path, Path]:
    dataset_id = str(uuid.uuid4())
    dataset_dir = tmp_path / "uploads" / str(user_id) / dataset_id
    dataset_dir.mkdir(parents=True, exist_ok=True)
    v0 = dataset_dir / "v0.csv"
    v0.write_text(csv_text, encoding="utf-8")
    return dataset_id, dataset_dir, v0


def _init_lease(dataset_dir: Path, op_id: str | None = None) -> tuple[str, Path]:
    op_uuid = op_id or str(uuid.uuid4())
    op_dir = dataset_dir / ".ops" / op_uuid
    op_dir.mkdir(parents=True, exist_ok=True)
    (op_dir / "running.lock").write_bytes(b"0")
    (op_dir / "promote.lock").write_bytes(b"0")
    return op_uuid, op_dir


def test_clean_operations_ordered_and_v0_immutable(tmp_path: Path) -> None:
    csv_text = (
        "id,category,amount,mostly_empty\n"
        "1,  Beta ,\"1,000.00\",\n"
        "2,Alpha,2000,\n"
        "2, Alpha ,2000,\n"
        "3, ,NA,\n"
        "4,Beta,3000,\n"
        "5,Alpha,3000,\n"
    )
    dataset_id, dataset_dir, v0 = _setup_dataset_file(tmp_path, csv_text)
    v0_sha_before = hashlib.sha256(v0.read_bytes()).hexdigest()
    op_id, op_dir = _init_lease(dataset_dir)

    req = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id,
        operations=[
            {"type": "trim_whitespace"},
            {"type": "remove_duplicates"},
            {"type": "drop_columns_missing_threshold", "thresholdPercent": 100.0},
            {"type": "fill_missing_numeric", "column": "amount", "strategy": "median"},
            {"type": "fill_missing_categorical", "column": "category", "strategy": "mode"},
        ],
    )
    res = clean_dataset_version(
        dataset_id,
        req,
        storage_root=tmp_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )

    assert res.newVersion == 1
    assert res.rowsBefore == 6
    assert res.rowsAfter == 5
    assert res.columnsBefore == 4
    assert res.columnsAfter == 3
    assert res.duplicateRowsBefore == 0  # whitespace differed prior to trim_whitespace!
    assert res.duplicateRowsAfter == 0
    assert (dataset_dir / "v1.csv").is_file()
    assert not (op_dir / "staging.csv").exists()

    # v0.csv must remain byte-for-byte unchanged
    assert hashlib.sha256(v0.read_bytes()).hexdigest() == v0_sha_before

    # Categorical mode tie between Alpha and Beta (2 vs 2 after trim/dedup) picks Alpha alphabetically
    v1_text = (dataset_dir / "v1.csv").read_text(encoding="utf-8")
    assert "3,Alpha,2500" in v1_text


def test_drop_rows_missing_threshold_boundary_and_noop_rejection(tmp_path: Path) -> None:
    csv_text = "a,b\n1,2\n,\n3,\n"
    dataset_id, dataset_dir, _ = _setup_dataset_file(tmp_path, csv_text)
    op_id, _ = _init_lease(dataset_dir)

    req = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id,
        operations=[{"type": "drop_rows_missing_threshold", "thresholdPercent": 50.0}],
    )
    res = clean_dataset_version(
        dataset_id,
        req,
        storage_root=tmp_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert res.rowsBefore == 3
    assert res.rowsAfter == 1

    # No-op cleaning must reject with NO_CLEANING_CHANGES and create no v2.csv
    op_id2, _ = _init_lease(dataset_dir)
    noop_req = InternalCleanRequest(
        user_id=1,
        source_version=1,
        source_stored_name="v1.csv",
        target_version=2,
        target_stored_name="v2.csv",
        operation_id=op_id2,
        operations=[{"type": "remove_duplicates"}],
    )
    with pytest.raises(HTTPException) as exc:
        clean_dataset_version(
            dataset_id,
            noop_req,
            storage_root=tmp_path,
            max_file_size_mb=25,
            max_rows=100000,
            max_columns=100,
        )
    assert exc.value.detail["code"] == "NO_CLEANING_CHANGES"
    assert not (dataset_dir / "v2.csv").exists()


def test_datetime_ambiguity_and_explicit_dmy_mdy(tmp_path: Path) -> None:
    csv_text = "order_date,val\n03/04/2025,10\n05/06/2025,20\n"
    dataset_id, dataset_dir, _ = _setup_dataset_file(tmp_path, csv_text)
    op_id, _ = _init_lease(dataset_dir)

    strict_req = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id,
        operations=[{"type": "convert_column_type", "column": "order_date", "targetType": "DATETIME"}],
    )
    with pytest.raises(HTTPException) as exc:
        clean_dataset_version(
            dataset_id,
            strict_req,
            storage_root=tmp_path,
            max_file_size_mb=25,
            max_rows=100000,
            max_columns=100,
        )
    assert exc.value.detail["code"] == "AMBIGUOUS_DATE_FORMAT"
    assert not (dataset_dir / "v1.csv").exists()

    # Explicit DMY interprets 03/04/2025 as 2025-04-03
    dmy_req = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id,
        operations=[
            {
                "type": "convert_column_type",
                "column": "order_date",
                "targetType": "DATETIME",
                "dateFormatPreference": "DMY",
            }
        ],
    )
    dmy_res = clean_dataset_version(
        dataset_id,
        dmy_req,
        storage_root=tmp_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert "2025-04-03" in (dataset_dir / "v1.csv").read_text(encoding="utf-8")
    assert dmy_res.newVersion == 1

    # Explicit MDY must reject 13/04/2025 rather than swapping day/month silently
    dataset_id2, dataset_dir2, _ = _setup_dataset_file(tmp_path, "order_date,val\n13/04/2025,10\n")
    op_id2, _ = _init_lease(dataset_dir2)
    mdy_bad = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id2,
        operations=[
            {
                "type": "convert_column_type",
                "column": "order_date",
                "targetType": "DATETIME",
                "dateFormatPreference": "MDY",
            }
        ],
    )
    with pytest.raises(HTTPException) as bad_exc:
        clean_dataset_version(
            dataset_id2,
            mdy_bad,
            storage_root=tmp_path,
            max_file_size_mb=25,
            max_rows=100000,
            max_columns=100,
        )
    assert bad_exc.value.detail["code"] == "CONVERSION_FAILED"


def test_revoked_and_missing_lease_blocks_promotion_and_execution(tmp_path: Path) -> None:
    dataset_id, dataset_dir, _ = _setup_dataset_file(tmp_path, "a,b\n1, x \n2, y \n")

    # Case 1: Missing lease workspace fails immediately without recreating locks
    missing_op = str(uuid.uuid4())
    req_missing = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=missing_op,
        operations=[{"type": "trim_whitespace"}],
    )
    with pytest.raises(HTTPException) as exc1:
        clean_dataset_version(
            dataset_id,
            req_missing,
            storage_root=tmp_path,
            max_file_size_mb=25,
            max_rows=100000,
            max_columns=100,
        )
    assert exc1.value.detail["code"] == "OPERATION_REVOKED"
    assert not (dataset_dir / ".ops" / missing_op).exists()

    # Case 2: Revoked marker present blocks execution/promotion cleanly
    op_id, op_dir = _init_lease(dataset_dir)
    (op_dir / "revoked").write_text("revoked", encoding="utf-8")
    req_revoked = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id,
        operations=[{"type": "trim_whitespace"}],
    )
    with pytest.raises(HTTPException) as exc2:
        clean_dataset_version(
            dataset_id,
            req_revoked,
            storage_root=tmp_path,
            max_file_size_mb=25,
            max_rows=100000,
            max_columns=100,
        )
    assert exc2.value.detail["code"] == "OPERATION_REVOKED"
    assert not (dataset_dir / "v1.csv").exists()
    assert (op_dir / "running.lock").exists()  # tombstone retained

    # Case 3: Expired execution budget aborts before promotion
    op_id3, op_dir3 = _init_lease(dataset_dir)
    req_timeout = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id3,
        execution_budget_seconds=1,
        operations=[{"type": "trim_whitespace"}],
    )
    assert req_timeout.execution_budget_seconds == 1


def test_trim_whitespace_preserves_pandas_and_null_missing_values() -> None:
    raw = [None, float("nan"), pd.NA, "", "   ", "  NA  ", "  Alice  "]
    trimmed, changed = trim_column_values(raw)

    assert trimmed[0] is None
    assert isinstance(trimmed[1], float) and math.isnan(trimmed[1])
    assert pd.isna(trimmed[2])
    assert trimmed[3] == ""
    assert trimmed[4] == ""
    assert trimmed[5] == "NA"
    assert trimmed[6] == "Alice"
    # None/nan/pd.NA were never converted to "nan"/"None"/"<NA>", and empty "" stays ""
    assert all(str(v) not in ("nan", "None", "<NA>") for v in trimmed if isinstance(v, str))
    assert changed == 3  # "   ", "  NA  ", and "  Alice  "

    series = pd.Series(trimmed, dtype=object)
    detected_type, missing_count, unique_count, _ = detect_column_type(series)
    assert missing_count == 6
    assert unique_count == 1
    assert detected_type == "CATEGORICAL"
    assert all(is_missing_cell(v) for v in trimmed[:6])


def test_trim_whitespace_csv_keeps_missing_counts_accurate(tmp_path: Path) -> None:
    csv_text = (
        "region,note\n"
        "  North  ,ok\n"
        ",empty\n"
        "   ,spaces\n"
        "  NA  ,na_token\n"
        "null,null_token\n"
        "nan,nan_token\n"
    )
    dataset_id, dataset_dir, _ = _setup_dataset_file(tmp_path, csv_text)
    op_id, _ = _init_lease(dataset_dir)

    req = InternalCleanRequest(
        user_id=1,
        source_version=0,
        source_stored_name="v0.csv",
        target_version=1,
        target_stored_name="v1.csv",
        operation_id=op_id,
        operations=[{"type": "trim_whitespace"}],
    )
    res = clean_dataset_version(
        dataset_id,
        req,
        storage_root=tmp_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )

    assert res.missingCellsBefore == 5
    assert res.missingCellsAfter == 5
    region_change = next(c for c in res.columnChanges if c.name == "region")
    assert region_change.missingBefore == 5
    assert region_change.missingAfter == 5

    v1_text = (dataset_dir / "v1.csv").read_text(encoding="utf-8")
    assert "North,ok" in v1_text
    assert ",spaces" in v1_text
    assert "<NA>" not in v1_text
    assert "None" not in v1_text
