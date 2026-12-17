from collections import Counter
from pathlib import Path

import numpy as np
import pandas as pd

from app import insights_config as cfg
from app.schemas.insights import (
    InsightItemSchema,
    InsightsResponseSchema,
    InternalInsightsRequest,
)
from app.services.datetime_utils import parse_lenient_datetime_series
from app.services.filtering import apply_filters
from app.services.parsing import ParsedCsv, parse_and_validate_csv
from app.services.typing import detect_column_type, is_missing_cell, parse_numeric_series
from app.utils.json_sanitize import sanitize_json_value

_SEVERITY_RANK = {"CRITICAL": 0, "WARNING": 1, "INFO": 2}


def _clean_float(val: float | None, digits: int = 4) -> float | None:
    sanitized = sanitize_json_value(val)
    if sanitized is None:
        return None
    return round(float(sanitized), digits)


def _format_num(val: float | None) -> str:
    if val is None:
        return "0"
    if float(val).is_integer() and abs(val) < 1e12:
        return str(int(val))
    return f"{val:.2f}"


def generate_insights(
    dataset_id: str,
    payload: InternalInsightsRequest,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int = 20,
    parsed_csv: ParsedCsv | None = None,
    column_meta: list[tuple[str, str, bool]] | None = None,
    filtered_df: pd.DataFrame | None = None,
) -> InsightsResponseSchema:
    parsed = parsed_csv or parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    raw_df = parsed.dataframe
    total_before = len(raw_df)

    # Detect types & ID-like flags from baseline schema so identifier exclusion stays consistent across filters
    if column_meta is None:
        resolved_meta: list[tuple[str, str, bool]] = []
        excluded_id_columns: list[str] = []
        for col_name in parsed.columns:
            detected_type, _, _, is_id_like = detect_column_type(raw_df[col_name])
            resolved_meta.append((col_name, detected_type, is_id_like))
            if is_id_like:
                excluded_id_columns.append(col_name)
    else:
        resolved_meta = column_meta
        excluded_id_columns = [col_name for col_name, _, is_id in resolved_meta if is_id]

    if filtered_df is None:
        type_map = {col_name: dtype for col_name, dtype, _ in resolved_meta}
        active_filtered_df = apply_filters(raw_df, payload.filters, max_filters=max_filters, type_cache=type_map)
    else:
        active_filtered_df = filtered_df
    filtered_df = active_filtered_df
    column_meta = resolved_meta
    total_rows = len(filtered_df)
    if total_rows == 0:
        return InsightsResponseSchema(
            datasetId=dataset_id,
            datasetVersion=payload.dataset_version,
            totalRowsBeforeFilter=total_before,
            filteredRowCount=0,
            excludedIdColumns=excluded_id_columns,
            insights=[],
        )

    analytical_cols = [(name, dtype) for name, dtype, is_id in column_meta if not is_id]
    insights: list[InsightItemSchema] = []
    numeric_cache: dict[str, pd.Series] = {}

    # 1. Duplicate rows rule (beyond first occurrence)
    duplicate_count = int(filtered_df.duplicated(keep="first").sum())
    duplicate_pct = round((duplicate_count / total_rows) * 100.0, 2)
    if duplicate_pct > cfg.DUPLICATE_WARNING_PERCENT:
        insights.append(
            InsightItemSchema(
                type="DUPLICATES",
                severity="WARNING",
                title="High duplicate row rate",
                description=(
                    f"Found {duplicate_count} duplicate row(s) ({duplicate_pct}% of {total_rows} rows), "
                    f"exceeding {cfg.DUPLICATE_WARNING_PERCENT}%."
                ),
                columns=[],
                evidence={
                    "duplicateCount": duplicate_count,
                    "totalRows": total_rows,
                    "duplicatePercent": duplicate_pct,
                },
                suggestion="Consider removing duplicate rows in the Cleaning tab to prevent skewed averages and counts.",
            )
        )
    elif duplicate_count > 0:
        insights.append(
            InsightItemSchema(
                type="DUPLICATES",
                severity="INFO",
                title="Duplicate rows detected",
                description=f"Found {duplicate_count} duplicate row(s) ({duplicate_pct}% of {total_rows} rows).",
                columns=[],
                evidence={
                    "duplicateCount": duplicate_count,
                    "totalRows": total_rows,
                    "duplicatePercent": duplicate_pct,
                },
                suggestion="Review whether repeated records are expected events or should be deduplicated.",
            )
        )

    # Per-column rules (excluding ID-like columns)
    for col_name, dtype in analytical_cols:
        series = filtered_df[col_name]
        missing_mask = series.map(is_missing_cell)
        missing_count = int(missing_mask.sum())
        missing_pct = round((missing_count / total_rows) * 100.0, 2)

        # 2. Missing data rule (CRITICAL >30% takes precedence over WARNING >5%)
        if missing_pct > cfg.MISSING_CRITICAL_PERCENT:
            insights.append(
                InsightItemSchema(
                    type="MISSING_DATA",
                    severity="CRITICAL",
                    title=f"Critical missing values in {col_name}",
                    description=f"Column '{col_name}' has {missing_count} missing values ({missing_pct}% of rows).",
                    columns=[col_name],
                    evidence={
                        "column": col_name,
                        "missingCount": missing_count,
                        "totalRows": total_rows,
                        "missingPercent": missing_pct,
                    },
                    suggestion="Consider dropping this column or investigating why over 30% of values are absent.",
                )
            )
        elif missing_pct > cfg.MISSING_WARNING_PERCENT:
            insights.append(
                InsightItemSchema(
                    type="MISSING_DATA",
                    severity="WARNING",
                    title=f"Missing values in {col_name}",
                    description=f"Column '{col_name}' has {missing_count} missing values ({missing_pct}% of rows).",
                    columns=[col_name],
                    evidence={
                        "column": col_name,
                        "missingCount": missing_count,
                        "totalRows": total_rows,
                        "missingPercent": missing_pct,
                    },
                    suggestion="Consider filling missing values (median/mode) or dropping incomplete rows.",
                )
            )

        if dtype == "NUMERIC":
            num_series = parse_numeric_series(series)
            numeric_cache[col_name] = num_series
            valid = num_series.dropna()
            effective_valid_count = int(len(valid))
            effective_unique_count = int(valid.nunique())
            non_missing_strs: list[str] = []
        else:
            non_missing_strs = [str(v).strip() for v in series.loc[~missing_mask].tolist()]
            effective_valid_count = len(non_missing_strs)
            effective_unique_count = len(set(non_missing_strs))

        # 3. Low variance (constant single value -> WARNING) & CV check (numeric)
        is_constant_col = effective_valid_count >= cfg.LOW_VARIANCE_MIN_COUNT and effective_unique_count <= 1
        if is_constant_col:
            insights.append(
                InsightItemSchema(
                    type="LOW_VARIANCE",
                    severity="WARNING",
                    title=f"Constant values in {col_name}",
                    description=f"Column '{col_name}' contains only {effective_unique_count} unique non-missing value across {effective_valid_count} valid rows.",
                    columns=[col_name],
                    evidence={
                        "column": col_name,
                        "validCount": effective_valid_count,
                        "uniqueCount": effective_unique_count,
                        "stdDev": 0.0 if dtype == "NUMERIC" else None,
                        "coefficientOfVariation": None,
                    },
                    suggestion="This column adds zero discriminatory signal; consider removing it unless needed for metadata.",
                )
            )

        if dtype == "NUMERIC":
            valid_count = effective_valid_count

            if valid_count == 0:
                continue

            mean_val = float(valid.mean())
            median_val = float(valid.median())
            std_val = float(valid.std(ddof=1)) if valid_count >= 2 else None
            cv_val: float | None = None
            if std_val is not None and mean_val != 0.0:
                cv_val = _clean_float(std_val / abs(mean_val), digits=8)

            # Near-zero CV check only when not already constant, mean != 0, and >= 2 values
            if (
                not is_constant_col
                and valid_count >= cfg.LOW_VARIANCE_MIN_COUNT
                and cv_val is not None
                and cv_val < cfg.NEAR_ZERO_CV_THRESHOLD
            ):
                insights.append(
                    InsightItemSchema(
                        type="LOW_VARIANCE",
                        severity="INFO",
                        title=f"Near-zero variance in {col_name}",
                        description=f"Column '{col_name}' varies very little around its mean ({_format_num(mean_val)}).",
                        columns=[col_name],
                        evidence={
                            "column": col_name,
                            "validCount": valid_count,
                            "uniqueCount": int(valid.nunique()),
                            "stdDev": _clean_float(std_val, digits=6),
                            "coefficientOfVariation": cv_val,
                        },
                        suggestion="Verify whether near-constant measurements are expected before modeling.",
                    )
                )

            # 4. IQR Outlier rule (no arbitrary count>=4 restriction; linear quartiles matching statistics.py)
            q1 = float(valid.quantile(0.25, interpolation="linear"))
            q3 = float(valid.quantile(0.75, interpolation="linear"))
            iqr = q3 - q1
            lower_fence = q1 - cfg.IQR_MULTIPLIER * iqr
            upper_fence = q3 + cfg.IQR_MULTIPLIER * iqr
            outliers = valid[(valid < lower_fence) | (valid > upper_fence)]
            outlier_count = int(len(outliers))
            if outlier_count > 0:
                outlier_pct = round((outlier_count / valid_count) * 100.0, 2)
                zscore_count: int | None = None
                if std_val is not None and std_val > 0.0:
                    zscore_count = int((((valid - mean_val).abs() / std_val) > cfg.ZSCORE_THRESHOLD).sum())
                extreme_samples = sorted(
                    [float(x) for x in outliers.tolist()],
                    key=lambda x: (-max(lower_fence - x, x - upper_fence), x),
                )[: cfg.MAX_EXTREME_SAMPLES]
                extreme_samples = [round(x, 4) for x in extreme_samples]
                severity = "WARNING" if outlier_pct >= cfg.OUTLIER_WARNING_PERCENT else "INFO"

                insights.append(
                    InsightItemSchema(
                        type="OUTLIERS",
                        severity=severity,
                        title=f"Outliers detected in {col_name}",
                        description=(
                            f"Column '{col_name}' has {outlier_count} IQR outlier(s) ({outlier_pct}% of {valid_count} numeric rows) "
                            f"outside [{_format_num(lower_fence)}, {_format_num(upper_fence)}]."
                        ),
                        columns=[col_name],
                        evidence=sanitize_json_value(
                            {
                                "column": col_name,
                                "validCount": valid_count,
                                "outlierCount": outlier_count,
                                "outlierPercent": outlier_pct,
                                "lowerFence": _clean_float(lower_fence),
                                "upperFence": _clean_float(upper_fence),
                                "extremeSamples": extreme_samples,
                                "zscoreOutlierCount": zscore_count,
                            }
                        ),
                        suggestion="Inspect extreme values in the Box Summary or Histogram chart to confirm valid spikes vs. data entry errors.",
                    )
                )

            # 5. Skewness rule
            if valid_count >= cfg.SKEWNESS_MIN_COUNT and std_val is not None and std_val > 0.0:
                raw_skew = sanitize_json_value(valid.skew())
                if raw_skew is not None and abs(float(raw_skew)) > cfg.SKEWNESS_ABS_THRESHOLD:
                    skew_f = float(raw_skew)
                    direction = "right (positively)" if skew_f > 0 else "left (negatively)"
                    insights.append(
                        InsightItemSchema(
                            type="SKEWNESS",
                            severity="INFO",
                            title=f"Strong skewness in {col_name}",
                            description=(
                                f"Column '{col_name}' is {direction} skewed (skewness = {_clean_float(skew_f, 2)}), "
                                f"shifting mean ({_format_num(mean_val)}) away from median ({_format_num(median_val)})."
                            ),
                            columns=[col_name],
                            evidence=sanitize_json_value(
                                {
                                    "column": col_name,
                                    "skewness": _clean_float(skew_f),
                                    "direction": "positive" if skew_f > 0 else "negative",
                                    "mean": _clean_float(mean_val),
                                    "median": _clean_float(median_val),
                                    "meanMedianDifference": _clean_float(mean_val - median_val),
                                }
                            ),
                            suggestion="Prefer median over mean when summarizing or imputing this skewed distribution.",
                        )
                    )

        # 6. Category dominance rule (non-ID categorical/boolean with >=2 unique categories, denominator = totalValid)
        elif dtype in ("CATEGORICAL", "BOOLEAN") and effective_valid_count >= 1 and effective_unique_count >= 2:
            counts = Counter(non_missing_strs)
            top_cat, top_count = min(counts.items(), key=lambda item: (-item[1], item[0]))
            share_pct = round((top_count / effective_valid_count) * 100.0, 2)
            if share_pct > cfg.CATEGORY_HIGH_DOMINANCE_PERCENT:
                severity = "WARNING"
            elif share_pct > cfg.CATEGORY_DOMINANCE_PERCENT:
                severity = "INFO"
            else:
                severity = None

            if severity is not None:
                insights.append(
                    InsightItemSchema(
                        type="CATEGORY_DOMINANCE",
                        severity=severity,
                        title=f"Dominant category in {col_name}",
                        description=(
                            f"Value '{top_cat}' accounts for {top_count} of {effective_valid_count} valid rows ({share_pct}%) "
                            f"in '{col_name}'."
                        ),
                        columns=[col_name],
                        evidence={
                            "column": col_name,
                            "topCategory": top_cat,
                            "count": top_count,
                            "totalValid": effective_valid_count,
                            "sharePercent": share_pct,
                        },
                        suggestion="Be cautious when comparing minority categories that have sparse sample counts.",
                    )
                )

    # 7. Pairwise correlation rules (non-ID, non-constant numeric pairs with validPairs >= 30)
    num_col_names = [name for name, dtype in analytical_cols if dtype == "NUMERIC" and name in numeric_cache]
    corr_candidates: list[tuple[float, str, str, int]] = []
    for i in range(len(num_col_names)):
        for j in range(i + 1, len(num_col_names)):
            col_a, col_b = num_col_names[i], num_col_names[j]
            pair_df = pd.DataFrame({"a": numeric_cache[col_a], "b": numeric_cache[col_b]}).dropna()
            valid_pairs = int(len(pair_df))
            if valid_pairs < cfg.CORR_MIN_PAIRS:
                continue
            if float(pair_df["a"].std(ddof=1)) == 0.0 or float(pair_df["b"].std(ddof=1)) == 0.0:
                continue
            raw_r = sanitize_json_value(pair_df["a"].corr(pair_df["b"]))
            if raw_r is None:
                continue
            r_val = float(raw_r)
            if abs(r_val) >= cfg.CORR_MODERATE_ABS:
                corr_candidates.append((r_val, col_a, col_b, valid_pairs))

    corr_candidates.sort(key=lambda item: (-abs(item[0]), item[1], item[2]))
    for r_val, col_a, col_b, valid_pairs in corr_candidates:
        abs_r = abs(r_val)
        rounded_r = round(r_val, 4)
        direction_word = "positive" if r_val > 0 else "negative"
        if abs_r >= cfg.CORR_REDUNDANT_ABS:
            severity = "WARNING"
            strength_label = "very strong (possibly redundant)"
            suggestion = (
                f"Pearson r near ±1 ({rounded_r}) may indicate redundant columns; consider keeping only one of '{col_a}' or '{col_b}'."
            )
        elif abs_r >= cfg.CORR_STRONG_ABS:
            severity = "INFO"
            strength_label = "strong"
            suggestion = f"Plot '{col_a}' vs '{col_b}' in a scatter chart to inspect their relationship."
        else:
            severity = "INFO"
            strength_label = "moderate"
            suggestion = f"Explore '{col_a}' vs '{col_b}' together while checking for confounding factors."

        insights.append(
            InsightItemSchema(
                type="CORRELATION",
                severity=severity,
                title=f"{strength_label.capitalize()} {direction_word} correlation: {col_a} & {col_b}",
                description=(
                    f"'{col_a}' and '{col_b}' show a {strength_label} {direction_word} correlation "
                    f"(r = {rounded_r} across {valid_pairs} valid pairs). Correlation measures association only and does not imply causation."
                ),
                columns=[col_a, col_b],
                evidence={
                    "columnA": col_a,
                    "columnB": col_b,
                    "pearsonR": rounded_r,
                    "validPairs": valid_pairs,
                    "strength": strength_label,
                },
                suggestion=suggestion,
            )
        )

    # 8. Time-series linear trend rules ((DATETIME non-ID, NUMERIC non-ID) pairs)
    dt_cols = [name for name, dtype in analytical_cols if dtype == "DATETIME"]
    for date_col in dt_cols:
        dt_series = parse_lenient_datetime_series(filtered_df[date_col])
        for val_col in num_col_names:
            num_series = numeric_cache[val_col]
            valid_mask = dt_series.notna() & num_series.notna()
            valid_trend_rows = int(valid_mask.sum())
            if valid_trend_rows < cfg.TREND_MIN_PERIODS:
                continue

            trend_df = pd.DataFrame(
                {"_dt": dt_series.loc[valid_mask], "_val": num_series.loc[valid_mask]}
            )
            chosen_granularity: str | None = None
            grouped_df: pd.DataFrame | None = None

            for gran_name, fmt_str in (("day", "%Y-%m-%d"), ("month", "%Y-%m"), ("year", "%Y")):
                periods_series = trend_df["_dt"].dt.strftime(fmt_str)
                period_df = (
                    trend_df.assign(_period=periods_series)
                    .groupby("_period", as_index=False)
                    .agg(_mean=("_val", "mean"), _min_dt=("_dt", "min"))
                    .sort_values(by=["_min_dt", "_period"], kind="mergesort")
                    .reset_index(drop=True)
                )
                period_count = len(period_df)
                if cfg.TREND_MIN_PERIODS <= period_count <= cfg.TREND_MAX_BUCKETS:
                    chosen_granularity = gran_name
                    grouped_df = period_df
                    break

            if chosen_granularity is None or grouped_df is None:
                continue

            y = grouped_df["_mean"].to_numpy(dtype="float64")
            periods_count = len(y)
            ss_tot = float(np.sum((y - y.mean()) ** 2))
            if ss_tot <= 0.0:
                continue

            x = np.arange(periods_count, dtype="float64")
            slope, intercept = np.polyfit(x, y, 1)
            y_pred = slope * x + intercept
            ss_res = float(np.sum((y - y_pred) ** 2))
            r_squared = 1.0 - (ss_res / ss_tot)
            clean_r2 = sanitize_json_value(r_squared)
            if clean_r2 is None or float(clean_r2) < cfg.TREND_MIN_R_SQUARED:
                continue

            first_val = float(y[0])
            last_val = float(y[-1])
            pct_change = round((last_val - first_val) * 100.0 / abs(first_val), 2) if first_val != 0.0 else None
            direction = "upward" if float(slope) > 0 else "downward"
            pct_text = (
                f", changing {pct_change:+}% from first to last {chosen_granularity}"
                if pct_change is not None
                else f", moving from {_format_num(first_val)} to {_format_num(last_val)}"
            )

            insights.append(
                InsightItemSchema(
                    type="TREND",
                    severity="INFO",
                    title=f"{direction.capitalize()} {chosen_granularity}ly trend in {val_col}",
                    description=(
                        f"Across {periods_count} non-empty {chosen_granularity}(s), average '{val_col}' over '{date_col}' shows "
                        f"an {direction} linear trend (R² = {round(float(clean_r2), 4)}){pct_text}."
                    ),
                    columns=[date_col, val_col],
                    evidence=sanitize_json_value(
                        {
                            "dateColumn": date_col,
                            "valueColumn": val_col,
                            "granularity": chosen_granularity,
                            "periods": periods_count,
                            "validRowsUsed": valid_trend_rows,
                            "direction": direction,
                            "rSquared": round(float(clean_r2), 4),
                            "slope": _clean_float(float(slope)),
                            "firstValue": _clean_float(first_val),
                            "lastValue": _clean_float(last_val),
                            "percentChange": pct_change,
                            "periodMetric": "mean",
                        }
                    ),
                    suggestion=f"Visualize '{val_col}' by '{date_col}' as a Line Chart to inspect seasonal spikes or shifts.",
                )
            )

    insights.sort(key=lambda item: (_SEVERITY_RANK[item.severity], item.type, item.columns, item.title))
    return InsightsResponseSchema(
        datasetId=dataset_id,
        datasetVersion=payload.dataset_version,
        totalRowsBeforeFilter=total_before,
        filteredRowCount=total_rows,
        excludedIdColumns=excluded_id_columns,
        insights=insights,
    )
