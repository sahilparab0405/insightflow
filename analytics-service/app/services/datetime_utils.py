import re
from datetime import datetime
from typing import Literal

import pandas as pd
from fastapi import HTTPException, status

from app.services.typing import is_missing_cell

DateFormatPreference = Literal["AUTO_STRICT", "DMY", "MDY"]

_AMBIGUOUS_NUMERIC_DATE_RE = re.compile(r"^\d{1,2}[/-]\d{1,2}[/-]\d{2,4}(?:\s+\d{1,2}:\d{2}(?::\d{2})?)?$")
_ISO_YMD_DATE_RE = re.compile(r"^\d{4}[-/]\d{1,2}[-/]\d{1,2}(?:[T\s].*)?$")

_ISO_FORMATS = (
    "%Y-%m-%d",
    "%Y/%m/%d",
    "%Y-%m-%d %H:%M:%S",
    "%Y-%m-%d %H:%M",
    "%Y-%m-%dT%H:%M:%S",
    "%Y-%m-%dT%H:%M",
)

_NAMED_MONTH_FORMATS = (
    "%d-%b-%Y",
    "%d %b %Y",
    "%d-%B-%Y",
    "%d %B %Y",
    "%b %d, %Y",
    "%B %d, %Y",
    "%b %d %Y",
    "%B %d %Y",
)

_DMY_FORMATS = (
    "%d/%m/%Y",
    "%d-%m-%Y",
    "%d/%m/%Y %H:%M:%S",
    "%d-%m-%Y %H:%M:%S",
    "%d/%m/%Y %H:%M",
    "%d-%m-%Y %H:%M",
)

_MDY_FORMATS = (
    "%m/%d/%Y",
    "%m-%d-%Y",
    "%m/%d/%Y %H:%M:%S",
    "%m-%d-%Y %H:%M:%S",
    "%m/%d/%Y %H:%M",
    "%m-%d-%Y %H:%M",
)


def _validation_error(code: str, message: str) -> HTTPException:
    return HTTPException(
        status_code=status.HTTP_400_BAD_REQUEST,
        detail={"code": code, "message": message, "details": []},
    )


def _try_formats(text: str, formats: tuple[str, ...]) -> datetime | None:
    for fmt in formats:
        try:
            return datetime.strptime(text, fmt)
        except ValueError:
            continue
    return None


def parse_single_datetime(
    text: str,
    preference: DateFormatPreference = "AUTO_STRICT",
) -> tuple[datetime | None, bool]:
    """
    Parse a trimmed non-missing datetime string strictly.
    Returns (parsed_datetime, is_ambiguous_numeric).
    """
    if _ISO_YMD_DATE_RE.fullmatch(text):
        parsed = _try_formats(text, _ISO_FORMATS)
        if parsed is not None:
            return parsed, False
        try:
            ts = pd.Timestamp(text)
            if pd.notna(ts):
                dt = ts.to_pydatetime()
                return dt.replace(tzinfo=None) if dt.tzinfo is not None else dt, False
        except (ValueError, TypeError):
            return None, False
        return None, False

    named = _try_formats(text, _NAMED_MONTH_FORMATS)
    if named is not None:
        return named, False

    if _AMBIGUOUS_NUMERIC_DATE_RE.fullmatch(text):
        if preference == "AUTO_STRICT":
            return None, True
        formats = _DMY_FORMATS if preference == "DMY" else _MDY_FORMATS
        return _try_formats(text, formats), False

    return None, False


def parse_datetime_column_strict(
    series: pd.Series,
    column_name: str,
    preference: DateFormatPreference = "AUTO_STRICT",
) -> tuple[list[datetime | None], bool]:
    """
    Parse a full CSV column strictly under the given DateFormatPreference.
    Raises HTTP 400 AMBIGUOUS_DATE_FORMAT or CONVERSION_FAILED on invalid values.
    Returns (parsed_values, has_non_midnight_time).
    """
    parsed_values: list[datetime | None] = []
    has_time_component = False
    invalid_rows: list[int] = []

    for idx, raw in enumerate(series.tolist(), start=1):
        if is_missing_cell(raw):
            parsed_values.append(None)
            continue
        text = str(raw).strip()
        dt, is_ambiguous = parse_single_datetime(text, preference=preference)
        if is_ambiguous:
            raise _validation_error(
                "AMBIGUOUS_DATE_FORMAT",
                f"Column '{column_name}' contains ambiguous numeric date at row {idx} "
                f"(DD/MM/YYYY vs MM/DD/YYYY). Select Day-First (DMY) or Month-First (MDY) explicitly.",
            )
        if dt is None:
            invalid_rows.append(idx)
            continue
        if dt.hour != 0 or dt.minute != 0 or dt.second != 0 or dt.microsecond != 0:
            has_time_component = True
        parsed_values.append(dt)

    if invalid_rows:
        sample = ", ".join(str(r) for r in invalid_rows[:3])
        raise _validation_error(
            "CONVERSION_FAILED",
            f"Column '{column_name}' has {len(invalid_rows)} value(s) incompatible with DATETIME "
            f"(e.g. row(s) {sample}).",
        )

    return parsed_values, has_time_component


def parse_lenient_datetime_series(series: pd.Series) -> pd.Series:
    """
    Parse datetime values for non-mutating EDA/filtering/charting without swapping day/month silently.
    ISO and named-month strings parse deterministically; ambiguous slash/dash values become NaT.
    """
    parsed: list[pd.Timestamp] = []
    for raw in series.tolist():
        if is_missing_cell(raw):
            parsed.append(pd.NaT)
            continue
        text = str(raw).strip()
        dt, _ = parse_single_datetime(text, preference="AUTO_STRICT")
        if dt is None:
            # Fallback only when first segment > 12 (unambiguously DMY)
            dt_dmy, _ = parse_single_datetime(text, preference="DMY")
            if dt_dmy is not None and re.match(r"^(?:1[3-9]|2\d|3[01])[/-]", text):
                parsed.append(pd.Timestamp(dt_dmy))
                continue
            parsed.append(pd.NaT)
        else:
            parsed.append(pd.Timestamp(dt))
    return pd.Series(parsed, index=series.index, dtype="datetime64[ns]")
