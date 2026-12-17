import math
from collections import Counter
from pathlib import Path

import numpy as np
import pandas as pd

from app.schemas.eda import (
    CategoricalColumnStatsSchema,
    CategoryCountSchema,
    DistributionItemSchema,
    EdaResponseSchema,
    HistogramBinSchema,
    InternalEdaRequest,
    NumericColumnStatsSchema,
)
from app.services.correlation import compute_correlation_matrix
from app.services.filtering import apply_filters
from app.services.parsing import ParsedCsv, parse_and_validate_csv
from app.services.typing import detect_column_type, is_missing_cell, parse_numeric_series
from app.utils.json_sanitize import sanitize_json_value


def _round_opt(value: float | None, digits: int = 4) -> float | None:
    clean = sanitize_json_value(value)
    if clean is None:
        return None
    return round(float(clean), digits)


def _format_bin_edge(val: float) -> str:
    if float(val).is_integer() and abs(val) < 1e12:
        return str(int(val))
    return f"{val:.2f}"


def _build_numeric_histogram(valid: pd.Series) -> list[HistogramBinSchema]:
    n = len(valid)
    if n == 0:
        return []
    arr = valid.to_numpy(dtype="float64")
    vmin = float(arr.min())
    vmax = float(arr.max())
    if vmin == vmax:
        label = _format_bin_edge(vmin)
        return [HistogramBinSchema(label=label, binStart=round(vmin, 4), binEnd=round(vmax, 4), count=int(n))]

    bin_count = min(max(5, math.ceil(math.sqrt(n))), 20)
    counts, edges = np.histogram(arr, bins=bin_count)
    bins: list[HistogramBinSchema] = []
    for i, cnt in enumerate(counts):
        start_val = float(edges[i])
        end_val = float(edges[i + 1])
        bins.append(
            HistogramBinSchema(
                label=f"{_format_bin_edge(start_val)} - {_format_bin_edge(end_val)}",
                binStart=round(start_val, 4),
                binEnd=round(end_val, 4),
                count=int(cnt),
            )
        )
    return bins


def compute_eda(
    dataset_id: str,
    payload: InternalEdaRequest,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int = 20,
    max_correlation_columns: int = 25,
    parsed_csv: ParsedCsv | None = None,
    column_meta: list[tuple[str, str, bool]] | None = None,
    filtered_df: pd.DataFrame | None = None,
) -> EdaResponseSchema:
    parsed = parsed_csv or parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    raw_df = parsed.dataframe
    total_before_filter = len(raw_df)

    # Detect baseline types from unfiltered dataset so column schema stays consistent even under strict filtering
    if column_meta is None:
        resolved_meta: list[tuple[str, str, bool]] = []
        excluded_id_cols: list[str] = []
        for col_name in parsed.columns:
            detected_type, _, _, is_id_like = detect_column_type(raw_df[col_name])
            resolved_meta.append((col_name, detected_type, is_id_like))
            if is_id_like:
                excluded_id_cols.append(col_name)
    else:
        resolved_meta = column_meta
        excluded_id_cols = [col_name for col_name, _, is_id in resolved_meta if is_id]

    if filtered_df is None:
        type_map = {col_name: dtype for col_name, dtype, _ in resolved_meta}
        active_filtered_df = apply_filters(raw_df, payload.filters, max_filters=max_filters, type_cache=type_map)
    else:
        active_filtered_df = filtered_df
    filtered_count = len(active_filtered_df)
    duplicate_count = int(active_filtered_df.duplicated().sum()) if filtered_count > 0 else 0

    numeric_stats: list[NumericColumnStatsSchema] = []
    categorical_stats: list[CategoricalColumnStatsSchema] = []
    distributions: list[DistributionItemSchema] = []

    for col_name, detected_type, is_id_like in resolved_meta:
        col_series = active_filtered_df[col_name] if filtered_count > 0 else pd.Series([], dtype=str)
        missing_count = int(col_series.map(is_missing_cell).sum()) if filtered_count > 0 else 0
        missing_pct = round((missing_count * 100.0 / filtered_count), 2) if filtered_count > 0 else 0.0

        if detected_type == "NUMERIC":
            num_series = parse_numeric_series(col_series)
            valid = num_series.dropna()
            valid_count = int(len(valid))

            if valid_count == 0:
                numeric_stats.append(
                    NumericColumnStatsSchema(
                        column=col_name,
                        count=0,
                        missingCount=missing_count,
                        missingPercent=missing_pct,
                        note="No non-missing numeric observations.",
                    )
                )
                continue

            mean_val = float(valid.mean())
            median_val = float(valid.median())
            val_counts = Counter(valid.tolist())
            mode_val = float(min(val_counts.items(), key=lambda item: (-item[1], item[0]))[0])
            min_val = float(valid.min())
            max_val = float(valid.max())
            std_val = float(valid.std(ddof=1)) if valid_count >= 2 else None
            q1 = float(valid.quantile(0.25, interpolation="linear"))
            q2 = float(valid.quantile(0.50, interpolation="linear"))
            q3 = float(valid.quantile(0.75, interpolation="linear"))
            iqr = q3 - q1
            lower_fence = q1 - 1.5 * iqr
            upper_fence = q3 + 1.5 * iqr

            outliers_series = valid[(valid < lower_fence) | (valid > upper_fence)]
            outlier_count = int(len(outliers_series))
            outlier_pct = round((outlier_count * 100.0 / valid_count), 2)
            # Pick up to 5 extreme outliers ordered by distance from nearest quartile fence
            sorted_outliers = sorted(
                [float(x) for x in outliers_series.tolist()],
                key=lambda x: (-max(lower_fence - x, x - upper_fence), x),
            )[:5]

            note = None
            skew_val: float | None = None
            if valid_count < 3:
                note = "Skewness requires at least 3 observations."
            elif std_val is not None and std_val == 0.0:
                note = "Constant column (zero variance)."
            else:
                raw_skew = valid.skew()
                clean_skew = sanitize_json_value(raw_skew)
                skew_val = float(clean_skew) if clean_skew is not None else None

            numeric_stats.append(
                NumericColumnStatsSchema(
                    column=col_name,
                    count=valid_count,
                    missingCount=missing_count,
                    missingPercent=missing_pct,
                    mean=_round_opt(mean_val),
                    median=_round_opt(median_val),
                    mode=_round_opt(mode_val),
                    min=_round_opt(min_val),
                    max=_round_opt(max_val),
                    stdDev=_round_opt(std_val),
                    q1=_round_opt(q1),
                    q2=_round_opt(q2),
                    q3=_round_opt(q3),
                    iqr=_round_opt(iqr),
                    skewness=_round_opt(skew_val),
                    lowerFence=_round_opt(lower_fence),
                    upperFence=_round_opt(upper_fence),
                    outlierCount=outlier_count,
                    outlierPercent=outlier_pct,
                    extremeSamples=[round(x, 4) for x in sorted_outliers],
                    note=note,
                )
            )

            if not is_id_like:
                distributions.append(
                    DistributionItemSchema(
                        column=col_name,
                        detectedType=detected_type,
                        kind="histogram",
                        bins=_build_numeric_histogram(valid),
                    )
                )

        elif detected_type in ("CATEGORICAL", "BOOLEAN"):
            non_missing = [str(v).strip() for v in col_series.tolist() if not is_missing_cell(v)]
            valid_count = len(non_missing)
            counts = Counter(non_missing)
            unique_count = len(counts)
            mode_str = min(counts.items(), key=lambda item: (-item[1], item[0]))[0] if counts else None

            sorted_cats = sorted(counts.items(), key=lambda item: (-item[1], item[0]))
            top_categories = [
                CategoryCountSchema(
                    value=val,
                    count=cnt,
                    percent=round(cnt * 100.0 / valid_count, 2) if valid_count > 0 else 0.0,
                )
                for val, cnt in sorted_cats[:10]
            ]

            categorical_stats.append(
                CategoricalColumnStatsSchema(
                    column=col_name,
                    detectedType=detected_type,
                    count=valid_count,
                    missingCount=missing_count,
                    missingPercent=missing_pct,
                    uniqueCount=unique_count,
                    mode=mode_str,
                    topCategories=top_categories,
                )
            )

            if not is_id_like and valid_count > 0:
                dist_cats = list(top_categories)
                if len(sorted_cats) > 10:
                    other_count = sum(cnt for _, cnt in sorted_cats[10:])
                    dist_cats.append(
                        CategoryCountSchema(
                            value="Other",
                            count=other_count,
                            percent=round(other_count * 100.0 / valid_count, 2),
                        )
                    )
                distributions.append(
                    DistributionItemSchema(
                        column=col_name,
                        detectedType=detected_type,
                        kind="frequency",
                        categories=dist_cats,
                    )
                )

    correlation = compute_correlation_matrix(
        active_filtered_df,
        resolved_meta,
        method=payload.correlation_method,
        max_columns=max_correlation_columns,
    )

    return EdaResponseSchema(
        datasetId=dataset_id,
        datasetVersion=payload.dataset_version,
        totalRowsBeforeFilter=total_before_filter,
        filteredRowCount=filtered_count,
        columnCount=parsed.column_count,
        duplicateRowCount=duplicate_count,
        excludedIdColumns=excluded_id_cols,
        numericStats=numeric_stats,
        categoricalStats=categorical_stats,
        distributions=distributions,
        correlation=correlation,
    )
