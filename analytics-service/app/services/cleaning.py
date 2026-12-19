import csv
import math
import os
import tempfile
import time
from collections import Counter
from pathlib import Path
from uuid import UUID

import pandas as pd
from fastapi import HTTPException, status

from app.schemas.cleaning import (
    CleanResponseSchema,
    ColumnChangeSchema,
    InternalCleanRequest,
    OperationLogSchema,
)
from app.services.datetime_utils import parse_datetime_column_strict
from app.services.parsing import parse_and_validate_csv
from app.services.profiling import profile_dataset
from app.services.typing import (
    detect_column_type,
    is_missing_cell,
    parse_boolean_value,
    parse_numeric_value,
)
from app.utils.file_lock import ExclusiveFileLock, LeaseLockError
from app.utils.path_resolver import (
    resolve_cleaning_lease_paths,
    resolve_dataset_version_path,
    validate_stored_version_name,
)
from app.utils.remote_file import download_signed_csv, upload_signed_csv, validate_signed_url


def _error(code: str, message: str, http_status: int = status.HTTP_400_BAD_REQUEST) -> HTTPException:
    return HTTPException(
        status_code=http_status,
        detail={"code": code, "message": message, "details": []},
    )


def _check_budget(started_at: float, budget_seconds: int) -> None:
    if (time.monotonic() - started_at) > budget_seconds:
        raise _error(
            "ANALYTICS_TIMEOUT",
            f"Cleaning exceeded execution budget of {budget_seconds}s and aborted safely.",
            http_status=status.HTTP_504_GATEWAY_TIMEOUT,
        )


def _format_clean_number(value: float) -> str:
    if math.isfinite(value) and value.is_integer() and abs(value) < 1e15:
        return str(int(value))
    return f"{value:.10g}"


def _count_missing_total(df: pd.DataFrame) -> int:
    total = 0
    for col in df.columns:
        total += int(df[col].map(is_missing_cell).sum())
    return total


def trim_column_values(values: list[object]) -> tuple[list[object], int]:
    """Trim whitespace on actual string values while preserving None/NaN/pd.NA and missing tokens."""
    new_vals: list[object] = []
    changed = 0
    for val in values:
        if val is None:
            new_vals.append(None)
            continue
        if isinstance(val, str):
            if is_missing_cell(val):
                trimmed = "" if val.strip() == "" else val.strip()
            else:
                trimmed = val.strip()
            if trimmed != val:
                changed += 1
            new_vals.append(trimmed)
            continue
        try:
            if pd.isna(val):
                new_vals.append(val)
                continue
        except (TypeError, ValueError):
            pass
        new_vals.append(val)
    return new_vals, changed


def _build_clean_response(
    dataset_id: str,
    payload: InternalCleanRequest,
    *,
    target_size: int,
    new_profile,
    before_col_info: dict[str, tuple[str, int]],
    rows_before: int,
    cols_before: int,
    duplicates_before: int,
    missing_before: int,
    operation_logs: list[OperationLogSchema],
) -> CleanResponseSchema:
    after_col_map = {c.name: c for c in new_profile.columns}
    column_changes: list[ColumnChangeSchema] = []
    for col_name, (type_before, miss_before) in before_col_info.items():
        after_col = after_col_map.get(col_name)
        if after_col is None:
            column_changes.append(
                ColumnChangeSchema(
                    name=col_name,
                    status="dropped",
                    typeBefore=type_before,
                    typeAfter=None,
                    missingBefore=miss_before,
                    missingAfter=None,
                )
            )
        else:
            col_status = "converted" if after_col.detectedType != type_before else "retained"
            column_changes.append(
                ColumnChangeSchema(
                    name=col_name,
                    status=col_status,
                    typeBefore=type_before,
                    typeAfter=after_col.detectedType,
                    missingBefore=miss_before,
                    missingAfter=after_col.missingCount,
                )
            )

    missing_after = sum(c.missingCount for c in new_profile.columns)
    return CleanResponseSchema(
        datasetId=dataset_id,
        sourceVersion=payload.source_version,
        newVersion=payload.target_version,
        storedName=payload.target_stored_name,
        sizeBytes=target_size,
        rowsBefore=rows_before,
        rowsAfter=new_profile.rowCount,
        columnsBefore=cols_before,
        columnsAfter=new_profile.columnCount,
        missingCellsBefore=missing_before,
        missingCellsAfter=missing_after,
        duplicateRowsBefore=duplicates_before,
        duplicateRowsAfter=new_profile.duplicateCount,
        operationLogs=operation_logs,
        columnChanges=column_changes,
        operationsApplied=[op.model_dump() for op in payload.operations],
        profile=new_profile,
    )


def clean_dataset_version(
    dataset_id: str,
    payload: InternalCleanRequest,
    *,
    storage_root: Path | None = None,
    storage_mode: str = "local",
    allowed_signed_url_hosts: tuple[str, ...] = (),
    allow_insecure_local_urls: bool = False,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
) -> CleanResponseSchema:
    started_at = time.monotonic()

    if storage_mode == "url":
        try:
            UUID(str(dataset_id))
        except ValueError as exc:
            raise _error("VALIDATION_ERROR", "dataset_id must be a valid UUID.") from exc
        validate_stored_version_name(payload.source_version, payload.source_stored_name)
        validate_stored_version_name(payload.target_version, payload.target_stored_name)
        validate_signed_url(
            payload.target_upload_url,
            allowed_hosts=allowed_signed_url_hosts,
            allow_insecure_local=allow_insecure_local_urls,
        )

        source_tmp = download_signed_csv(
            payload.source_url or "",
            max_file_size_mb=max_file_size_mb,
            allowed_hosts=allowed_signed_url_hosts,
            allow_insecure_local=allow_insecure_local_urls,
        )
        fd, staging_name = tempfile.mkstemp(prefix="if_clean_", suffix=".csv")
        os.close(fd)
        staging_tmp = Path(staging_name)
        try:
            staging_size, new_profile, before_col_info, rows_before, cols_before, duplicates_before, missing_before, operation_logs = _execute_transform_and_stage(
                dataset_id,
                payload,
                source_tmp,
                staging_tmp,
                started_at=started_at,
                max_file_size_mb=max_file_size_mb,
                max_rows=max_rows,
                max_columns=max_columns,
            )
            _check_budget(started_at, payload.execution_budget_seconds)
            upload_signed_csv(
                payload.target_upload_url or "",
                staging_tmp,
                allowed_hosts=allowed_signed_url_hosts,
                allow_insecure_local=allow_insecure_local_urls,
            )
            return _build_clean_response(
                dataset_id,
                payload,
                target_size=staging_size,
                new_profile=new_profile,
                before_col_info=before_col_info,
                rows_before=rows_before,
                cols_before=cols_before,
                duplicates_before=duplicates_before,
                missing_before=missing_before,
                operation_logs=operation_logs,
            )
        finally:
            source_tmp.unlink(missing_ok=True)
            staging_tmp.unlink(missing_ok=True)

    assert storage_root is not None
    source_path = resolve_dataset_version_path(
        storage_root,
        payload.user_id,
        dataset_id,
        payload.source_version,
        stored_name=payload.source_stored_name,
        must_exist=True,
    )
    lease = resolve_cleaning_lease_paths(
        storage_root,
        payload.user_id,
        dataset_id,
        payload.operation_id,
        payload.target_version,
        payload.target_stored_name,
    )
    if lease.target_file.exists():
        raise _error(
            "VERSION_CONFLICT",
            f"Target version file '{payload.target_stored_name}' already exists.",
            http_status=status.HTTP_409_CONFLICT,
        )

    with ExclusiveFileLock(lease.running_lock, timeout_ms=0, busy_code="OPERATION_BUSY"):
        if lease.revoked_marker.exists():
            raise LeaseLockError("OPERATION_REVOKED", "Cleaning operation was revoked before execution.")

        try:
            _, new_profile, before_col_info, rows_before, cols_before, duplicates_before, missing_before, operation_logs = _execute_transform_and_stage(
                dataset_id,
                payload,
                source_path,
                lease.staging_file,
                started_at=started_at,
                max_file_size_mb=max_file_size_mb,
                max_rows=max_rows,
                max_columns=max_columns,
            )
            _check_budget(started_at, payload.execution_budget_seconds)
            with ExclusiveFileLock(lease.promote_lock, timeout_ms=2000, busy_code="OPERATION_BUSY"):
                if lease.revoked_marker.exists():
                    raise LeaseLockError(
                        "OPERATION_REVOKED",
                        "Cleaning operation was revoked prior to promotion; staged file discarded.",
                    )
                try:
                    os.link(lease.staging_file, lease.target_file)
                except FileExistsError as exc:
                    raise _error(
                        "VERSION_CONFLICT",
                        f"Target version file '{payload.target_stored_name}' already exists.",
                        http_status=status.HTTP_409_CONFLICT,
                    ) from exc
                lease.staging_file.unlink(missing_ok=True)

            target_size = lease.target_file.stat().st_size
            return _build_clean_response(
                dataset_id,
                payload,
                target_size=target_size,
                new_profile=new_profile,
                before_col_info=before_col_info,
                rows_before=rows_before,
                cols_before=cols_before,
                duplicates_before=duplicates_before,
                missing_before=missing_before,
                operation_logs=operation_logs,
            )
        finally:
            lease.staging_file.unlink(missing_ok=True)


def _execute_transform_and_stage(
    dataset_id: str,
    payload: InternalCleanRequest,
    source_path: Path,
    staging_file: Path,
    *,
    started_at: float,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
):
            _check_budget(started_at, payload.execution_budget_seconds)
            parsed = parse_and_validate_csv(
                source_path,
                max_file_size_mb=max_file_size_mb,
                max_rows=max_rows,
                max_columns=max_columns,
            )
            df = parsed.dataframe.copy()
            rows_before = parsed.row_count
            cols_before = parsed.column_count
            duplicates_before = int(df.duplicated().sum())

            before_col_info: dict[str, tuple[str, int]] = {}
            for col in parsed.columns:
                detected_type, missing_count, _, _ = detect_column_type(df[col])
                before_col_info[col] = (detected_type, missing_count)
            missing_before = sum(info[1] for info in before_col_info.values())

            operation_logs: list[OperationLogSchema] = []
            type_overrides: dict[str, str] = {}
            total_cells_modified = 0

            for op in payload.operations:
                _check_budget(started_at, payload.execution_budget_seconds)
                op_type = op.type

                if op_type == "remove_duplicates":
                    subset = op.subset
                    if subset:
                        missing_cols = [c for c in subset if c not in df.columns]
                        if missing_cols:
                            raise _error("VALIDATION_ERROR", f"Unknown column(s) in remove_duplicates: {missing_cols}")
                    before_len = len(df)
                    df = df.drop_duplicates(subset=subset if subset else None, keep="first").reset_index(drop=True)
                    removed = before_len - len(df)
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            rowsAffected=removed,
                            message=f"Removed {removed} duplicate row(s).",
                        )
                    )

                elif op_type == "trim_whitespace":
                    target_cols = op.columns if op.columns else list(df.columns)
                    missing_cols = [c for c in target_cols if c not in df.columns]
                    if missing_cols:
                        raise _error("VALIDATION_ERROR", f"Unknown column(s) in trim_whitespace: {missing_cols}")
                    changed_cells = 0
                    touched_cols = 0
                    for col in target_cols:
                        old_vals = df[col].tolist()
                        new_vals, col_changed = trim_column_values(old_vals)
                        if col_changed > 0:
                            touched_cols += 1
                            changed_cells += col_changed
                            df[col] = pd.Series(new_vals, index=df.index, dtype=object)
                    total_cells_modified += changed_cells
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            columnsAffected=touched_cols,
                            cellsModified=changed_cells,
                            message=f"Trimmed whitespace in {changed_cells} cell(s) across {touched_cols} column(s).",
                        )
                    )

                elif op_type == "drop_rows_missing_threshold":
                    col_count_now = len(df.columns)
                    row_missing_counts = df.apply(lambda r: sum(1 for v in r if is_missing_cell(v)), axis=1)
                    drop_mask = (row_missing_counts * 100.0 / col_count_now) >= op.thresholdPercent
                    kept = df.loc[~drop_mask].reset_index(drop=True)
                    if len(kept) == 0:
                        raise _error(
                            "VALIDATION_ERROR",
                            f"Dropping rows with >= {op.thresholdPercent}% missing values leaves zero rows.",
                        )
                    removed = len(df) - len(kept)
                    df = kept
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            rowsAffected=removed,
                            message=f"Dropped {removed} row(s) with >= {op.thresholdPercent}% missing values.",
                        )
                    )

                elif op_type == "drop_columns_missing_threshold":
                    row_count_now = len(df)
                    cols_to_drop = []
                    for col in df.columns:
                        miss = int(df[col].map(is_missing_cell).sum())
                        if (miss * 100.0 / row_count_now) >= op.thresholdPercent:
                            cols_to_drop.append(col)
                    if len(cols_to_drop) == len(df.columns):
                        raise _error(
                            "VALIDATION_ERROR",
                            f"Dropping columns with >= {op.thresholdPercent}% missing values leaves zero columns.",
                        )
                    if cols_to_drop:
                        df = df.drop(columns=cols_to_drop)
                        for dropped_col in cols_to_drop:
                            type_overrides.pop(dropped_col, None)
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            columnsAffected=len(cols_to_drop),
                            message=f"Dropped {len(cols_to_drop)} column(s) with >= {op.thresholdPercent}% missing values.",
                        )
                    )

                elif op_type == "fill_missing_numeric":
                    col = op.column
                    if col not in df.columns:
                        raise _error("VALIDATION_ERROR", f"Column '{col}' does not exist.")
                    raw_vals = df[col].tolist()
                    numeric_vals: list[float] = []
                    missing_indices: list[int] = []
                    bad_rows: list[int] = []
                    for idx, raw in enumerate(raw_vals):
                        if is_missing_cell(raw):
                            missing_indices.append(idx)
                            continue
                        parsed_num = parse_numeric_value(raw)
                        if parsed_num is None:
                            bad_rows.append(idx + 1)
                        else:
                            numeric_vals.append(parsed_num)
                    if bad_rows:
                        raise _error(
                            "VALIDATION_ERROR",
                            f"Column '{col}' contains non-numeric values (e.g. row {bad_rows[0]}); cannot apply numeric fill.",
                        )
                    if op.strategy == "constant":
                        if op.constantValue is None or not math.isfinite(op.constantValue):
                            raise _error("VALIDATION_ERROR", "fill_missing_numeric with 'constant' requires a finite constantValue.")
                        fill_val = float(op.constantValue)
                    else:
                        if not numeric_vals:
                            raise _error("VALIDATION_ERROR", f"Column '{col}' has no non-missing numeric values for '{op.strategy}'.")
                        s = pd.Series(numeric_vals, dtype="float64")
                        fill_val = float(s.mean()) if op.strategy == "mean" else float(s.median())

                    fill_text = _format_clean_number(fill_val)
                    updated = list(raw_vals)
                    for idx in missing_indices:
                        updated[idx] = fill_text
                    df[col] = updated
                    filled_count = len(missing_indices)
                    total_cells_modified += filled_count
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            columnsAffected=1 if filled_count > 0 else 0,
                            cellsModified=filled_count,
                            message=f"Filled {filled_count} missing cell(s) in '{col}' using {op.strategy} ({fill_text}).",
                        )
                    )

                elif op_type == "fill_missing_categorical":
                    col = op.column
                    if col not in df.columns:
                        raise _error("VALIDATION_ERROR", f"Column '{col}' does not exist.")
                    raw_vals = df[col].tolist()
                    non_missing: list[str] = []
                    missing_indices = []
                    for idx, raw in enumerate(raw_vals):
                        if is_missing_cell(raw):
                            missing_indices.append(idx)
                        else:
                            non_missing.append(str(raw).strip())

                    if op.strategy == "constant":
                        if op.constantValue is None or is_missing_cell(op.constantValue):
                            raise _error(
                                "VALIDATION_ERROR",
                                "fill_missing_categorical with 'constant' requires a non-missing constantValue.",
                            )
                        fill_text = op.constantValue.strip()
                    else:
                        if not non_missing:
                            raise _error("VALIDATION_ERROR", f"Column '{col}' has no non-missing values to compute mode.")
                        counts = Counter(non_missing)
                        fill_text = min(counts.items(), key=lambda item: (-item[1], item[0]))[0]

                    updated = list(raw_vals)
                    for idx in missing_indices:
                        updated[idx] = fill_text
                    df[col] = updated
                    filled_count = len(missing_indices)
                    total_cells_modified += filled_count
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            columnsAffected=1 if filled_count > 0 else 0,
                            cellsModified=filled_count,
                            message=f"Filled {filled_count} missing cell(s) in '{col}' using {op.strategy} ('{fill_text}').",
                        )
                    )

                elif op_type == "convert_column_type":
                    col = op.column
                    if col not in df.columns:
                        raise _error("VALIDATION_ERROR", f"Column '{col}' does not exist.")
                    raw_vals = df[col].tolist()
                    target_type = op.targetType
                    converted = list(raw_vals)
                    changed_cells = 0

                    if target_type == "NUMERIC":
                        bad_rows = []
                        for idx, raw in enumerate(raw_vals):
                            if is_missing_cell(raw):
                                converted[idx] = ""
                                if str(raw) != "":
                                    changed_cells += 1
                                continue
                            parsed_num = parse_numeric_value(raw)
                            if parsed_num is None:
                                bad_rows.append(idx + 1)
                            else:
                                norm = _format_clean_number(parsed_num)
                                if norm != str(raw):
                                    changed_cells += 1
                                converted[idx] = norm
                        if bad_rows:
                            sample = ", ".join(str(r) for r in bad_rows[:3])
                            raise _error(
                                "CONVERSION_FAILED",
                                f"Column '{col}' has {len(bad_rows)} value(s) incompatible with NUMERIC (e.g. row(s) {sample}).",
                            )
                        type_overrides.pop(col, None)

                    elif target_type == "BOOLEAN":
                        bad_rows = []
                        for idx, raw in enumerate(raw_vals):
                            if is_missing_cell(raw):
                                converted[idx] = ""
                                if str(raw) != "":
                                    changed_cells += 1
                                continue
                            parsed_bool = parse_boolean_value(raw)
                            if parsed_bool is None:
                                bad_rows.append(idx + 1)
                            else:
                                norm = "true" if parsed_bool else "false"
                                if norm != str(raw):
                                    changed_cells += 1
                                converted[idx] = norm
                        if bad_rows:
                            sample = ", ".join(str(r) for r in bad_rows[:3])
                            raise _error(
                                "CONVERSION_FAILED",
                                f"Column '{col}' has {len(bad_rows)} value(s) incompatible with BOOLEAN (e.g. row(s) {sample}).",
                            )
                        type_overrides.pop(col, None)

                    elif target_type == "DATETIME":
                        parsed_dates, has_time = parse_datetime_column_strict(
                            df[col], col, preference=op.dateFormatPreference
                        )
                        fmt = "%Y-%m-%dT%H:%M:%S" if has_time else "%Y-%m-%d"
                        for idx, (raw, dt) in enumerate(zip(raw_vals, parsed_dates)):
                            if dt is None:
                                converted[idx] = ""
                                if str(raw) != "":
                                    changed_cells += 1
                            else:
                                norm = dt.strftime(fmt)
                                if norm != str(raw):
                                    changed_cells += 1
                                converted[idx] = norm
                        type_overrides.pop(col, None)

                    else:  # CATEGORICAL or TEXT
                        for idx, raw in enumerate(raw_vals):
                            norm = "" if is_missing_cell(raw) else str(raw).strip()
                            if norm != str(raw):
                                changed_cells += 1
                            converted[idx] = norm
                        type_overrides[col] = target_type

                    df[col] = converted
                    total_cells_modified += changed_cells
                    operation_logs.append(
                        OperationLogSchema(
                            operationType=op_type,
                            columnsAffected=1,
                            cellsModified=changed_cells,
                            message=f"Converted column '{col}' to {target_type} ({changed_cells} cell(s) normalized).",
                        )
                    )

            rows_after = len(df)
            cols_after = len(df.columns)
            type_changed = any(
                before_col_info.get(col, ("", 0))[0] != target_t
                for col, target_t in type_overrides.items()
            )
            if rows_after == rows_before and cols_after == cols_before and total_cells_modified == 0 and not type_changed:
                raise _error(
                    "NO_CLEANING_CHANGES",
                    "Selected cleaning operations produced no changes on this dataset version.",
                )

            _check_budget(started_at, payload.execution_budget_seconds)
            df.to_csv(staging_file, index=False, encoding="utf-8", na_rep="", quoting=csv.QUOTE_MINIMAL)

            staging_size = staging_file.stat().st_size
            max_bytes = max_file_size_mb * 1024 * 1024
            if staging_size <= 0 or staging_size > max_bytes:
                raise _error(
                    "FILE_TOO_LARGE",
                    f"Cleaned CSV size ({staging_size} bytes) exceeds limit of {max_file_size_mb} MB.",
                    http_status=status.HTTP_413_CONTENT_TOO_LARGE,
                )

            # Validate & profile staging file strictly BEFORE promoting/uploading
            new_profile = profile_dataset(
                dataset_id,
                payload.target_version,
                staging_file,
                max_file_size_mb=max_file_size_mb,
                max_rows=max_rows,
                max_columns=max_columns,
                type_overrides=type_overrides,
            )
            return (
                staging_size,
                new_profile,
                before_col_info,
                rows_before,
                cols_before,
                duplicates_before,
                missing_before,
                operation_logs,
            )
