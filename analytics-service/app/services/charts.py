import math
from pathlib import Path
from typing import Any

import numpy as np
import pandas as pd
from fastapi import HTTPException, status

from app.schemas.charts import (
    BoxSummarySchema,
    ChartAggregation,
    ChartResponseSchema,
    InternalChartRequest,
)
from app.services.datetime_utils import parse_lenient_datetime_series
from app.services.filtering import apply_filters
from app.services.parsing import ParsedCsv, parse_and_validate_csv
from app.services.typing import detect_column_type, is_missing_cell, parse_numeric_series
from app.utils.json_sanitize import sanitize_json_value


def _chart_error(message: str) -> HTTPException:
    return HTTPException(
        status_code=status.HTTP_400_BAD_REQUEST,
        detail={"code": "VALIDATION_ERROR", "message": message, "details": []},
    )


def _aggregate_values(series: pd.Series, agg: ChartAggregation) -> float:
    if agg == "count":
        return float(len(series))
    if agg == "sum":
        return float(series.sum())
    if agg == "mean":
        return float(series.mean())
    if agg == "min":
        return float(series.min())
    return float(series.max())


def _combine_group_metrics(rows_subset: pd.DataFrame, y_col: str | None, agg: ChartAggregation) -> float:
    if agg == "count":
        return float(len(rows_subset))
    return _aggregate_values(rows_subset["_y_num"], agg)


def _format_num_label(val: float) -> str:
    if float(val).is_integer() and abs(val) < 1e12:
        return str(int(val))
    return f"{val:.2f}"


def _box_summary_for_values(group_label: str, valid: pd.Series) -> BoxSummarySchema:
    q1 = float(valid.quantile(0.25, interpolation="linear"))
    med = float(valid.quantile(0.50, interpolation="linear"))
    q3 = float(valid.quantile(0.75, interpolation="linear"))
    iqr = q3 - q1
    lower = q1 - 1.5 * iqr
    upper = q3 + 1.5 * iqr
    outliers = [round(float(v), 4) for v in valid[(valid < lower) | (valid > upper)].tolist()][:10]
    return BoxSummarySchema(
        group=group_label,
        count=int(len(valid)),
        min=round(float(valid.min()), 4),
        q1=round(q1, 4),
        median=round(med, 4),
        q3=round(q3, 4),
        max=round(float(valid.max()), 4),
        iqr=round(iqr, 4),
        outlierCount=int(len(valid[(valid < lower) | (valid > upper)])),
        outliers=outliers,
    )


def build_chart_data(
    dataset_id: str,
    payload: InternalChartRequest,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int = 20,
    max_scatter_points: int = 2000,
    max_line_points: int = 500,
    max_bar_categories: int = 15,
    max_pie_categories: int = 8,
    parsed_csv: ParsedCsv | None = None,
    column_types: dict[str, str] | None = None,
    filtered_df: pd.DataFrame | None = None,
) -> ChartResponseSchema:
    parsed = parsed_csv or parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    raw_df = parsed.dataframe
    total_before = len(raw_df)

    if payload.x_column not in raw_df.columns:
        raise _chart_error(f"Selected X column '{payload.x_column}' does not exist.")
    if payload.y_column is not None and payload.y_column not in raw_df.columns:
        raise _chart_error(f"Selected Y column '{payload.y_column}' does not exist.")

    x_type = (
        column_types[payload.x_column]
        if column_types and payload.x_column in column_types
        else detect_column_type(raw_df[payload.x_column])[0]
    )
    y_type: str | None = None
    if payload.y_column is not None:
        y_type = (
            column_types[payload.y_column]
            if column_types and payload.y_column in column_types
            else detect_column_type(raw_df[payload.y_column])[0]
        )

    if payload.aggregation != "count":
        if payload.y_column is None:
            raise _chart_error(f"Aggregation '{payload.aggregation}' requires selecting a numeric Y column.")
        if y_type != "NUMERIC":
            raise _chart_error(
                f"Aggregation '{payload.aggregation}' requires a NUMERIC Y column; '{payload.y_column}' is {y_type}."
            )

    if filtered_df is None:
        filtered_df = apply_filters(raw_df, payload.filters, max_filters=max_filters, type_cache=column_types)
    filtered_count = len(filtered_df)

    if filtered_count == 0:
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=payload.chart_type,
            xColumn=payload.x_column,
            yColumn=payload.y_column,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=0,
            returnedPoints=0,
            data=[],
        )

    chart_type = payload.chart_type
    x_col = payload.x_column
    y_col = payload.y_column

    if chart_type == "histogram":
        if x_type != "NUMERIC":
            raise _chart_error(f"Histogram requires a NUMERIC X column; '{x_col}' is {x_type}.")
        num_x = parse_numeric_series(filtered_df[x_col])
        valid = num_x.dropna()
        excluded = filtered_count - len(valid)
        if len(valid) == 0:
            return ChartResponseSchema(
                datasetId=dataset_id,
                datasetVersion=payload.dataset_version,
                chartType=chart_type,
                xColumn=x_col,
                yColumn=y_col,
                aggregation="count",
                totalRowsBeforeFilter=total_before,
                filteredRowCount=filtered_count,
                excludedMissingCount=excluded,
                returnedPoints=0,
                data=[],
            )
        arr = valid.to_numpy(dtype="float64")
        vmin, vmax = float(arr.min()), float(arr.max())
        if vmin == vmax:
            data = [{"label": _format_num_label(vmin), "binStart": round(vmin, 4), "binEnd": round(vmax, 4), "value": int(len(valid))}]
        else:
            counts, edges = np.histogram(arr, bins=payload.bins)
            data = [
                {
                    "label": f"{_format_num_label(float(edges[i]))} - {_format_num_label(float(edges[i + 1]))}",
                    "binStart": round(float(edges[i]), 4),
                    "binEnd": round(float(edges[i + 1]), 4),
                    "value": int(cnt),
                }
                for i, cnt in enumerate(counts)
            ]
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=None,
            aggregation="count",
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            returnedPoints=len(data),
            data=data,
        )

    if chart_type == "scatter":
        if y_col is None:
            raise _chart_error("Scatter plot requires both X and Y numeric columns.")
        if x_type != "NUMERIC" or y_type != "NUMERIC":
            raise _chart_error("Scatter plot requires both X and Y columns to be NUMERIC.")
        num_x = parse_numeric_series(filtered_df[x_col])
        num_y = parse_numeric_series(filtered_df[y_col])
        valid_mask = num_x.notna() & num_y.notna()
        excluded = int((~valid_mask).sum())
        pair_df = pd.DataFrame({"x": num_x[valid_mask], "y": num_y[valid_mask]})
        total_matching = len(pair_df)
        if total_matching == 0:
            return ChartResponseSchema(
                datasetId=dataset_id,
                datasetVersion=payload.dataset_version,
                chartType=chart_type,
                xColumn=x_col,
                yColumn=y_col,
                aggregation=payload.aggregation,
                totalRowsBeforeFilter=total_before,
                filteredRowCount=filtered_count,
                excludedMissingCount=excluded,
                sampled=False,
                totalMatchingPoints=0,
                returnedPoints=0,
                data=[],
            )
        sampled = total_matching > max_scatter_points
        if sampled:
            indices = np.linspace(0, total_matching - 1, max_scatter_points, dtype=int)
            pair_df = pair_df.iloc[indices]
        data = [
            {"x": round(float(row.x), 4), "y": round(float(row.y), 4)}
            for row in pair_df.itertuples(index=False)
        ]
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=y_col,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            sampled=sampled,
            totalMatchingPoints=total_matching,
            returnedPoints=len(data),
            data=data,
        )

    if chart_type == "box":
        if y_col is not None:
            if y_type != "NUMERIC":
                raise _chart_error(f"Box summary Y column '{y_col}' must be NUMERIC.")
            x_missing = filtered_df[x_col].map(is_missing_cell)
            num_y = parse_numeric_series(filtered_df[y_col])
            valid_mask = (~x_missing) & num_y.notna()
            excluded = int((~valid_mask).sum())
            work = pd.DataFrame(
                {
                    "group": filtered_df.loc[valid_mask, x_col].astype(str).map(lambda s: s.strip()),
                    "val": num_y[valid_mask],
                }
            )
            if len(work) == 0:
                return ChartResponseSchema(
                    datasetId=dataset_id,
                    datasetVersion=payload.dataset_version,
                    chartType=chart_type,
                    xColumn=x_col,
                    yColumn=y_col,
                    aggregation=payload.aggregation,
                    totalRowsBeforeFilter=total_before,
                    filteredRowCount=filtered_count,
                    excludedMissingCount=excluded,
                    returnedPoints=0,
                )
            top_groups = [
                g
                for g, _ in sorted(
                    work.groupby("group").size().items(),
                    key=lambda item: (-int(item[1]), str(item[0])),
                )[:10]
            ]
            summaries = [
                _box_summary_for_values(grp, work.loc[work["group"] == grp, "val"])
                for grp in top_groups
            ]
        else:
            if x_type != "NUMERIC":
                raise _chart_error(f"Ungrouped Box summary requires NUMERIC '{x_col}' (or select a numeric Y column).")
            num_x = parse_numeric_series(filtered_df[x_col])
            valid = num_x.dropna()
            excluded = filtered_count - len(valid)
            summaries = [_box_summary_for_values(x_col, valid)] if len(valid) > 0 else []

        data = [
            {
                "label": s.group,
                "min": s.min,
                "q1": s.q1,
                "median": s.median,
                "q3": s.q3,
                "max": s.max,
                "outlierCount": s.outlierCount,
            }
            for s in summaries
        ]
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=y_col,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            returnedPoints=len(summaries),
            data=data,
            boxSummaries=summaries,
        )

    # Prepare aligned non-missing rows for bar / pie / donut / line
    x_missing = filtered_df[x_col].map(is_missing_cell)
    if y_col is not None:
        if y_type == "NUMERIC":
            y_num = parse_numeric_series(filtered_df[y_col])
            valid_mask = (~x_missing) & y_num.notna()
        else:
            y_missing = filtered_df[y_col].map(is_missing_cell)
            valid_mask = (~x_missing) & (~y_missing)
            y_num = pd.Series(np.nan, index=filtered_df.index, dtype="float64")
    else:
        valid_mask = ~x_missing
        y_num = pd.Series(np.nan, index=filtered_df.index, dtype="float64")

    excluded = int((~valid_mask).sum())
    work = pd.DataFrame(
        {
            "_x_raw": filtered_df.loc[valid_mask, x_col].astype(str).map(lambda s: s.strip()),
            "_y_num": y_num[valid_mask],
        }
    )

    if len(work) == 0:
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=y_col,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            returnedPoints=0,
            data=[],
        )

    if chart_type in ("bar", "pie", "donut"):
        cap = max_pie_categories if chart_type in ("pie", "donut") else max_bar_categories
        grouped_items: list[tuple[str, float]] = []
        for label_val, grp_df in work.groupby("_x_raw", sort=False):
            metric = _combine_group_metrics(grp_df, y_col, payload.aggregation)
            clean_metric = sanitize_json_value(metric)
            if clean_metric is not None:
                grouped_items.append((str(label_val), float(clean_metric)))

        grouped_items.sort(key=lambda item: (-item[1], item[0]))
        top_items = grouped_items[:cap]
        if len(grouped_items) > cap and payload.aggregation in ("count", "sum"):
            other_total = sum(v for _, v in grouped_items[cap:])
            top_items.append(("Other", other_total))

        data = [{"label": lbl, "value": round(float(val), 4)} for lbl, val in top_items]
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=y_col,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            returnedPoints=len(data),
            data=data,
        )

    # Line chart with deterministic contiguous bucketing <= max_line_points (500)
    if x_type == "DATETIME":
        dt_series = parse_lenient_datetime_series(work["_x_raw"])
        dt_valid = dt_series.notna()
        excluded += int((~dt_valid).sum())
        work = work.loc[dt_valid].copy()
        work["_dt"] = dt_series.loc[dt_valid]
        if len(work) == 0:
            return ChartResponseSchema(
                datasetId=dataset_id,
                datasetVersion=payload.dataset_version,
                chartType=chart_type,
                xColumn=x_col,
                yColumn=y_col,
                aggregation=payload.aggregation,
                totalRowsBeforeFilter=total_before,
                filteredRowCount=filtered_count,
                excludedMissingCount=excluded,
                returnedPoints=0,
                data=[],
            )
        has_time = bool(((work["_dt"].dt.hour != 0) | (work["_dt"].dt.minute != 0) | (work["_dt"].dt.second != 0)).any())
        exact_labels = work["_dt"].dt.strftime("%Y-%m-%d %H:%M:%S" if has_time else "%Y-%m-%d")
        distinct_count = int(exact_labels.nunique())

        granularity = "exact"
        work["_bucket"] = exact_labels
        if distinct_count > max_line_points:
            candidates = [
                ("day", work["_dt"].dt.strftime("%Y-%m-%d")),
                ("week", work["_dt"].dt.to_period("W-SUN").astype(str)),
                ("month", work["_dt"].dt.strftime("%Y-%m")),
                ("quarter", work["_dt"].dt.to_period("Q").astype(str)),
                ("year", work["_dt"].dt.strftime("%Y")),
            ]
            chosen = False
            for name, series_b in candidates:
                if int(series_b.nunique()) <= max_line_points:
                    granularity = name
                    work["_bucket"] = series_b
                    chosen = True
                    break
            if not chosen:
                # Contiguous numeric timestamp bins as last-resort fallback
                granularity = "numeric_bin"
                ts_vals = work["_dt"].astype("int64").to_numpy()
                work["_bucket"] = pd.cut(ts_vals, bins=max_line_points, include_lowest=True).astype(str)

        order_map = work.groupby("_bucket")["_dt"].min().to_dict()
        buckets_sorted = sorted(order_map.keys(), key=lambda b: (order_map[b], b))
        data = [
            {
                "label": str(b),
                "value": round(float(_combine_group_metrics(work.loc[work["_bucket"] == b], y_col, payload.aggregation)), 4),
            }
            for b in buckets_sorted
        ]
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=y_col,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            bucketGranularity=granularity,
            originalDistinctPoints=distinct_count,
            returnedPoints=len(data),
            data=data,
        )

    if x_type == "NUMERIC":
        x_num = parse_numeric_series(work["_x_raw"])
        valid_num = x_num.notna()
        excluded += int((~valid_num).sum())
        work = work.loc[valid_num].copy()
        if len(work) == 0:
            return ChartResponseSchema(
                datasetId=dataset_id,
                datasetVersion=payload.dataset_version,
                chartType=chart_type,
                xColumn=x_col,
                yColumn=y_col,
                aggregation=payload.aggregation,
                totalRowsBeforeFilter=total_before,
                filteredRowCount=filtered_count,
                excludedMissingCount=excluded,
                returnedPoints=0,
                data=[],
            )
        work["_x_num"] = x_num.loc[valid_num]
        distinct_count = int(work["_x_num"].nunique())

        if distinct_count <= max_line_points:
            granularity = "exact"
            xs_sorted = sorted(work["_x_num"].unique().tolist())
            data = [
                {
                    "label": _format_num_label(float(xv)),
                    "value": round(float(_combine_group_metrics(work.loc[work["_x_num"] == xv], y_col, payload.aggregation)), 4),
                }
                for xv in xs_sorted
            ]
        else:
            granularity = "numeric_bin"
            arr = work["_x_num"].to_numpy(dtype="float64")
            _, edges = np.histogram(arr, bins=max_line_points)
            work["_bin_idx"] = np.clip(np.searchsorted(edges, arr, side="right") - 1, 0, len(edges) - 2)
            data = []
            for bin_idx, grp_df in work.groupby("_bin_idx", sort=True):
                mid = (float(edges[bin_idx]) + float(edges[bin_idx + 1])) / 2.0
                data.append(
                    {
                        "label": f"{_format_num_label(float(edges[bin_idx]))} - {_format_num_label(float(edges[bin_idx + 1]))}",
                        "midpoint": round(mid, 4),
                        "value": round(float(_combine_group_metrics(grp_df, y_col, payload.aggregation)), 4),
                    }
                )
        return ChartResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            chartType=chart_type,
            xColumn=x_col,
            yColumn=y_col,
            aggregation=payload.aggregation,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=filtered_count,
            excludedMissingCount=excluded,
            bucketGranularity=granularity,
            originalDistinctPoints=distinct_count,
            returnedPoints=len(data),
            data=data,
        )

    # Categorical / boolean line chart capped cleanly
    distinct_count = int(work["_x_raw"].nunique())
    if distinct_count > max_line_points:
        raise _chart_error(
            f"Line charts on categorical/text column '{x_col}' support at most {max_line_points} distinct values "
            f"(found {distinct_count}); use a bar chart instead."
        )
    grouped = [
        (str(lbl), round(float(_combine_group_metrics(grp_df, y_col, payload.aggregation)), 4))
        for lbl, grp_df in work.groupby("_x_raw", sort=True)
    ]
    data = [{"label": lbl, "value": val} for lbl, val in grouped]
    return ChartResponseSchema(
        datasetId=dataset_id,
        datasetVersion=payload.dataset_version,
        chartType=chart_type,
        xColumn=x_col,
        yColumn=y_col,
        aggregation=payload.aggregation,
        totalRowsBeforeFilter=total_before,
        filteredRowCount=filtered_count,
        excludedMissingCount=excluded,
        bucketGranularity="exact",
        originalDistinctPoints=distinct_count,
        returnedPoints=len(data),
        data=data,
    )
