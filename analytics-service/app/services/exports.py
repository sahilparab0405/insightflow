import csv
import io
import json
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from app.schemas.eda import InternalEdaRequest
from app.schemas.insights import InternalInsightsRequest
from app.schemas.reports import InternalExportSummaryRequest
from app.services.filtering import apply_filters
from app.services.insights import generate_insights
from app.services.parsing import parse_and_validate_csv
from app.services.profiling import profile_dataset
from app.services.statistics import compute_eda
from app.utils.csv_safety import sanitize_csv_cell
from app.utils.json_sanitize import sanitize_json_value


def _build_summary_components(
    dataset_id: str,
    payload: InternalExportSummaryRequest,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int,
    max_correlation_columns: int,
) -> tuple[Any, Any, Any]:
    parsed = parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    profile = profile_dataset(
        dataset_id,
        payload.dataset_version,
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
        parsed_csv=parsed,
    )
    column_meta = [(c.name, c.detectedType, c.isIdLike) for c in profile.columns]
    type_map = {c.name: c.detectedType for c in profile.columns}
    filtered_df = apply_filters(
        parsed.dataframe, payload.filters, max_filters=max_filters, type_cache=type_map
    )

    eda = compute_eda(
        dataset_id,
        InternalEdaRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            correlation_method="pearson",
            filters=payload.filters,
        ),
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
        max_filters=max_filters,
        max_correlation_columns=max_correlation_columns,
        parsed_csv=parsed,
        column_meta=column_meta,
        filtered_df=filtered_df,
    )
    insights = generate_insights(
        dataset_id,
        InternalInsightsRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            filters=payload.filters,
        ),
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
        max_filters=max_filters,
        parsed_csv=parsed,
        column_meta=column_meta,
        filtered_df=filtered_df,
    )
    return profile, eda, insights


def _format_filters_applied(payload: InternalExportSummaryRequest) -> list[dict[str, Any]]:
    return [
        {
            "column": f.column,
            "operator": f.operator,
            "value": f.value,
        }
        for f in payload.filters
    ]


def build_summary_export(
    dataset_id: str,
    payload: InternalExportSummaryRequest,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int = 20,
    max_correlation_columns: int = 25,
) -> tuple[bytes, str]:
    """Generate deterministic CSV or JSON analytical summary bytes for the exact version and filters."""
    profile, eda, insights = _build_summary_components(
        dataset_id,
        payload,
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
        max_filters=max_filters,
        max_correlation_columns=max_correlation_columns,
    )

    if payload.format == "json":
        document = {
            "datasetId": dataset_id,
            "datasetName": payload.dataset_name,
            "datasetVersion": payload.dataset_version,
            "exportedAt": datetime.now(timezone.utc).isoformat(),
            "totalRowsBeforeFilter": eda.totalRowsBeforeFilter,
            "filteredRowCount": eda.filteredRowCount,
            "filtersApplied": _format_filters_applied(payload),
            "profile": profile.model_dump(),
            "numericStatistics": [item.model_dump() for item in eda.numericStats],
            "categoricalStatistics": [item.model_dump() for item in eda.categoricalStats],
            "correlations": eda.correlation.model_dump(),
            "excludedIdColumns": eda.excludedIdColumns,
            "insights": [item.model_dump() for item in insights.insights],
        }
        clean_doc = sanitize_json_value(document)
        body = json.dumps(clean_doc, allow_nan=False, indent=2).encode("utf-8")
        return body, "application/json; charset=utf-8"

    rows: list[list[Any]] = [
        ["section", "column_name", "metric", "value", "notes"],
        ["PROFILE", "__dataset__", "datasetName", payload.dataset_name, f"version=v{payload.dataset_version}"],
        ["PROFILE", "__dataset__", "totalRowsBeforeFilter", eda.totalRowsBeforeFilter, ""],
        ["PROFILE", "__dataset__", "filteredRowCount", eda.filteredRowCount, f"filters={len(payload.filters)}"],
        ["PROFILE", "__dataset__", "columnCount", profile.columnCount, ""],
        ["PROFILE", "__dataset__", "duplicateRowCount", eda.duplicateRowCount, "Filtered row duplicates beyond first occurrence"],
    ]

    for col in profile.columns:
        id_note = "Excluded as ID-like column" if col.isIdLike else ""
        rows.append(["PROFILE", col.name, "detectedType", col.detectedType, id_note])
        rows.append(["PROFILE", col.name, "missingCount", col.missingCount, ""])
        rows.append(["PROFILE", col.name, "uniqueCount", col.uniqueCount, ""])

    for num in eda.numericStats:
        note = num.note or ""
        for metric_name, metric_val in (
            ("count", num.count),
            ("missingCount", num.missingCount),
            ("missingPercent", num.missingPercent),
            ("mean", num.mean),
            ("median", num.median),
            ("mode", num.mode),
            ("min", num.min),
            ("max", num.max),
            ("stdDev", num.stdDev),
            ("q1", num.q1),
            ("q3", num.q3),
            ("iqr", num.iqr),
            ("skewness", num.skewness),
            ("outlierCount", num.outlierCount),
            ("outlierPercent", num.outlierPercent),
        ):
            rows.append(["NUMERIC_STATS", num.column, metric_name, metric_val, note])

    for cat in eda.categoricalStats:
        top_summary = ", ".join(f"{c.value} ({c.count}, {c.percent}%)" for c in cat.topCategories)
        rows.append(["CATEGORICAL_STATS", cat.column, "detectedType", cat.detectedType, ""])
        rows.append(["CATEGORICAL_STATS", cat.column, "count", cat.count, ""])
        rows.append(["CATEGORICAL_STATS", cat.column, "missingCount", cat.missingCount, ""])
        rows.append(["CATEGORICAL_STATS", cat.column, "missingPercent", cat.missingPercent, ""])
        rows.append(["CATEGORICAL_STATS", cat.column, "uniqueCount", cat.uniqueCount, ""])
        rows.append(["CATEGORICAL_STATS", cat.column, "mode", cat.mode if cat.mode is not None else "", top_summary])

    corr = eda.correlation
    cols = corr.columns
    for i in range(len(cols)):
        for j in range(i + 1, len(cols)):
            r_val = corr.matrix[i][j]
            rows.append(
                [
                    "CORRELATION",
                    f"{cols[i]} vs {cols[j]}",
                    f"{corr.method}_r",
                    r_val,
                    "Statistical correlation does not establish causation",
                ]
            )

    for ins in insights.insights:
        col_label = ", ".join(ins.columns) if ins.columns else "__dataset__"
        rows.append(
            [
                "INSIGHT",
                col_label,
                f"{ins.severity}:{ins.type}",
                ins.title,
                f"{ins.description} Suggestion: {ins.suggestion}",
            ]
        )

    text_buf = io.StringIO()
    writer = csv.writer(text_buf, lineterminator="\n")
    for row in rows:
        writer.writerow([sanitize_csv_cell(cell) for cell in row])
    return text_buf.getvalue().encode("utf-8"), "text/csv; charset=utf-8"
