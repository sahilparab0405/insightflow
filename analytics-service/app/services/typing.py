import math
import re
import warnings

import pandas as pd

MISSING_TOKENS = {"", "na", "n/a", "null", "none", "nan"}
_PLAIN_NUMBER_RE = re.compile(r"^[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$")
_THOUSANDS_NUMBER_RE = re.compile(r"^[+-]?\d{1,3}(?:,\d{3})+(?:\.\d+)?$")
_BOOLEAN_TOKENS = {"true", "false", "yes", "no"}
_BOOLEAN_TRUE = {"true", "yes", "1"}
_BOOLEAN_FALSE = {"false", "no", "0"}


def is_missing_cell(value: object) -> bool:
    if value is None:
        return True
    if isinstance(value, str):
        return value.strip().lower() in MISSING_TOKENS
    try:
        if pd.isna(value):
            return True
    except (TypeError, ValueError):
        pass
    text = str(value).strip().lower()
    return text in MISSING_TOKENS


def _is_numeric_string(text: str) -> bool:
    return bool(_PLAIN_NUMBER_RE.fullmatch(text) or _THOUSANDS_NUMBER_RE.fullmatch(text))


def parse_numeric_value(value: object) -> float | None:
    """Parse a raw CSV cell (including thousands-separated strings) into a finite float or None."""
    if is_missing_cell(value):
        return None
    text = str(value).strip()
    if _THOUSANDS_NUMBER_RE.fullmatch(text):
        text = text.replace(",", "")
    elif not _PLAIN_NUMBER_RE.fullmatch(text):
        return None
    try:
        parsed = float(text)
    except ValueError:
        return None
    return parsed if math.isfinite(parsed) else None


def parse_numeric_series(series: pd.Series) -> pd.Series:
    """Convert a string CSV column into a float64 Series using NaN for missing/unparseable cells."""
    return pd.Series(
        [parse_numeric_value(v) for v in series.tolist()],
        index=series.index,
        dtype="float64",
    )


def parse_boolean_value(value: object) -> bool | None:
    """Parse boolean cell tokens (true/false/yes/no/1/0) case-insensitively."""
    if is_missing_cell(value):
        return None
    lowered = str(value).strip().lower()
    if lowered in _BOOLEAN_TRUE:
        return True
    if lowered in _BOOLEAN_FALSE:
        return False
    return None


def detect_column_type(series: pd.Series) -> tuple[str, int, int, bool]:
    """
    Detect column type after CSV parsing.
    Returns (detected_type, missing_count, unique_count, is_id_like).
    """
    missing_mask = series.map(is_missing_cell)
    missing_count = int(missing_mask.sum())

    non_missing = series.loc[~missing_mask].map(lambda x: str(x).strip())
    non_missing_count = len(non_missing)
    if non_missing_count == 0:
        return "TEXT", missing_count, 0, False

    unique_count = int(non_missing.nunique())
    unique_ratio = unique_count / non_missing_count
    is_id_like = non_missing_count >= 10 and unique_ratio > 0.95

    if non_missing.map(_is_numeric_string).all():
        return "NUMERIC", missing_count, unique_count, is_id_like

    lowered = non_missing.str.lower()
    if lowered.isin(_BOOLEAN_TOKENS).all():
        return "BOOLEAN", missing_count, unique_count, False

    # Check datetime formats after numeric so plain numeric years/ids stay NUMERIC
    try:
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            pd.to_datetime(non_missing, format="mixed", errors="raise")
        return "DATETIME", missing_count, unique_count, is_id_like
    except (ValueError, TypeError, OverflowError):
        pass

    if unique_ratio <= 0.5 or unique_count <= 50:
        return "CATEGORICAL", missing_count, unique_count, is_id_like

    return "TEXT", missing_count, unique_count, is_id_like
