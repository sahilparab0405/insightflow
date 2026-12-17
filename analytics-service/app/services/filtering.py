from datetime import datetime

import pandas as pd
from fastapi import HTTPException, status

from app.schemas.filters import FilterRuleSchema
from app.services.datetime_utils import parse_lenient_datetime_series, parse_single_datetime
from app.services.typing import (
    detect_column_type,
    is_missing_cell,
    parse_numeric_series,
    parse_numeric_value,
)


def _filter_error(message: str) -> HTTPException:
    return HTTPException(
        status_code=status.HTTP_400_BAD_REQUEST,
        detail={"code": "VALIDATION_ERROR", "message": message, "details": []},
    )


def _split_two_bounds(rule: FilterRuleSchema) -> tuple[str, str]:
    if rule.valueTo is not None and rule.valueTo.strip():
        return rule.value.strip(), rule.valueTo.strip()
    parts = [p.strip() for p in rule.value.split(",")]
    if len(parts) != 2 or not parts[0] or not parts[1]:
        raise _filter_error(
            f"Operator '{rule.operator}' requires two bounds formatted as 'min,max' or 'value' + 'valueTo'."
        )
    return parts[0], parts[1]


def _parse_bound_datetime(raw: str) -> datetime:
    text = raw.strip()
    dt, is_ambiguous = parse_single_datetime(text, preference="AUTO_STRICT")
    if is_ambiguous:
        raise _filter_error(
            f"Ambiguous date filter bound '{text}'. Use ISO format YYYY-MM-DD."
        )
    if dt is None:
        raise _filter_error(f"Invalid date filter value '{text}'. Use YYYY-MM-DD.")
    return dt


def apply_filters(
    df: pd.DataFrame,
    filters: list[FilterRuleSchema],
    *,
    max_filters: int = 20,
    type_cache: dict[str, str] | None = None,
) -> pd.DataFrame:
    """Apply whitelisted boolean-mask filters deterministically without eval/query."""
    if not filters:
        return df
    if len(filters) > max_filters:
        raise _filter_error(f"Too many filters ({len(filters)}); maximum allowed is {max_filters}.")

    mask = pd.Series(True, index=df.index, dtype=bool)
    resolved_types: dict[str, str] = dict(type_cache) if type_cache is not None else {}

    for rule in filters:
        if rule.column not in df.columns:
            raise _filter_error(f"Filter column '{rule.column}' does not exist in dataset.")

        col_series = df[rule.column]
        col_type = resolved_types.get(rule.column)
        if col_type is None:
            col_type, _, _, _ = detect_column_type(col_series)
            resolved_types[rule.column] = col_type

        missing_mask = col_series.map(is_missing_cell)
        stripped = col_series.astype(str).map(lambda x: x.strip())
        op = rule.operator

        if op in ("equals", "not_equals"):
            target_text = rule.value.strip()
            target_num = parse_numeric_value(target_text) if col_type == "NUMERIC" else None
            if col_type == "NUMERIC" and target_num is not None:
                num_series = parse_numeric_series(col_series)
                eq_mask = (~missing_mask) & (num_series == target_num)
            else:
                eq_mask = (~missing_mask) & (stripped.str.lower() == target_text.lower())

            step_mask = eq_mask if op == "equals" else (~eq_mask)

        elif op in ("greater", "less"):
            target_num = parse_numeric_value(rule.value)
            if col_type == "DATETIME":
                target_dt = pd.Timestamp(_parse_bound_datetime(rule.value))
                dt_series = parse_lenient_datetime_series(col_series)
                step_mask = (dt_series > target_dt) if op == "greater" else (dt_series < target_dt)
                step_mask = step_mask.fillna(False)
            elif target_num is not None:
                num_series = parse_numeric_series(col_series)
                step_mask = (num_series > target_num) if op == "greater" else (num_series < target_num)
                step_mask = step_mask.fillna(False)
            else:
                raise _filter_error(
                    f"Operator '{op}' requires a valid numeric value or YYYY-MM-DD date on DATETIME columns."
                )

        elif op == "between":
            low_raw, high_raw = _split_two_bounds(rule)
            low_num = parse_numeric_value(low_raw)
            high_num = parse_numeric_value(high_raw)
            if low_num is None or high_num is None:
                raise _filter_error("Operator 'between' requires two valid numeric bounds.")
            if low_num > high_num:
                raise _filter_error("Lower bound must be <= upper bound for 'between' filter.")
            num_series = parse_numeric_series(col_series)
            step_mask = ((num_series >= low_num) & (num_series <= high_num)).fillna(False)

        elif op == "in_list":
            items = [item.strip() for item in rule.value.split(",") if item.strip()]
            if not items:
                raise _filter_error("Operator 'in_list' requires at least one non-empty value.")
            if col_type == "NUMERIC":
                num_targets = [parse_numeric_value(item) for item in items]
                if all(n is not None for n in num_targets):
                    num_series = parse_numeric_series(col_series)
                    step_mask = (~missing_mask) & num_series.isin(num_targets)
                else:
                    lowered = {item.lower() for item in items}
                    step_mask = (~missing_mask) & stripped.str.lower().isin(lowered)
            else:
                lowered = {item.lower() for item in items}
                step_mask = (~missing_mask) & stripped.str.lower().isin(lowered)

        elif op == "contains":
            needle = rule.value.strip().lower()
            step_mask = (~missing_mask) & stripped.str.lower().str.contains(needle, regex=False, na=False)

        elif op == "date_range":
            start_raw, end_raw = _split_two_bounds(rule)
            start_dt = _parse_bound_datetime(start_raw)
            end_dt = _parse_bound_datetime(end_raw)
            if len(end_raw.strip()) == 10 and end_dt.hour == 0 and end_dt.minute == 0 and end_dt.second == 0:
                end_dt = end_dt.replace(hour=23, minute=59, second=59, microsecond=999999)
            if start_dt > end_dt:
                raise _filter_error("Start date must be <= end date for 'date_range' filter.")
            dt_series = parse_lenient_datetime_series(col_series)
            step_mask = ((dt_series >= pd.Timestamp(start_dt)) & (dt_series <= pd.Timestamp(end_dt))).fillna(False)

        else:
            raise _filter_error(f"Unsupported filter operator '{op}'.")

        mask = mask & step_mask

    return df.loc[mask].copy()
