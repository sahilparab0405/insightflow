from typing import Literal

import pandas as pd

from app.schemas.eda import CorrelationMatrixSchema, ExcludedCorrelationColumnSchema
from app.services.typing import parse_numeric_series
from app.utils.json_sanitize import sanitize_json_value


def compute_correlation_matrix(
    df: pd.DataFrame,
    column_meta: list[tuple[str, str, bool]],
    *,
    method: Literal["pearson", "spearman"] = "pearson",
    max_columns: int = 25,
) -> CorrelationMatrixSchema:
    """
    Compute pairwise Pearson or rank-based Spearman correlation using pure pandas/numpy.
    column_meta items are (name, detected_type, is_id_like) ordered by CSV header position.
    """
    excluded: list[ExcludedCorrelationColumnSchema] = []
    eligible_cols: list[str] = []
    numeric_series_map: dict[str, pd.Series] = {}

    if len(df) == 0:
        return CorrelationMatrixSchema(
            method=method,
            columns=[],
            matrix=[],
            truncated=False,
            excludedColumns=[],
        )

    for col_name, detected_type, is_id_like in column_meta:
        if detected_type != "NUMERIC":
            continue
        if is_id_like:
            excluded.append(ExcludedCorrelationColumnSchema(column=col_name, reason="ID-like column"))
            continue

        num_series = parse_numeric_series(df[col_name])
        valid = num_series.dropna()
        if len(valid) < 2:
            excluded.append(ExcludedCorrelationColumnSchema(column=col_name, reason="Fewer than 2 numeric values"))
            continue
        std_val = float(valid.std(ddof=1))
        if std_val == 0.0:
            excluded.append(ExcludedCorrelationColumnSchema(column=col_name, reason="Constant column"))
            continue

        if len(eligible_cols) >= max_columns:
            excluded.append(
                ExcludedCorrelationColumnSchema(
                    column=col_name,
                    reason=f"Exceeds {max_columns}-column limit",
                )
            )
            continue

        eligible_cols.append(col_name)
        numeric_series_map[col_name] = num_series

    truncated = any(item.reason == f"Exceeds {max_columns}-column limit" for item in excluded)

    if len(eligible_cols) < 2:
        return CorrelationMatrixSchema(
            method=method,
            columns=eligible_cols,
            matrix=[],
            truncated=truncated,
            excludedColumns=excluded,
        )

    numeric_df = pd.DataFrame({col: numeric_series_map[col] for col in eligible_cols})
    if method == "spearman":
        # Average-rank Pearson reproduces tied Spearman rank correlation with zero scipy dependency
        corr_df = numeric_df.rank(method="average").corr(method="pearson", min_periods=2)
    else:
        corr_df = numeric_df.corr(method="pearson", min_periods=2)

    matrix: list[list[float | None]] = []
    for r_col in eligible_cols:
        row_vals: list[float | None] = []
        for c_col in eligible_cols:
            raw_val = corr_df.loc[r_col, c_col]
            clean_val = sanitize_json_value(raw_val)
            row_vals.append(round(float(clean_val), 4) if clean_val is not None else None)
        matrix.append(row_vals)

    return CorrelationMatrixSchema(
        method=method,
        columns=eligible_cols,
        matrix=matrix,
        truncated=truncated,
        excludedColumns=excluded,
    )
