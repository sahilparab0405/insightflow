import math
import re
from typing import Any

import numpy as np
import pandas as pd

_NEG_NUMERIC_RE = re.compile(r"^-(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$")
_DANGEROUS_PREFIXES = ("=", "+", "-", "@", "\t", "\r", "\n")


def sanitize_csv_cell(value: Any) -> str:
    """Neutralize CSV/spreadsheet formula-injection payloads without corrupting finite numbers (D13)."""
    if value is None or value is pd.NA:
        return ""
    # Check bool before int because bool is a subclass of int in Python
    if isinstance(value, bool):
        return "True" if value else "False"
    if isinstance(value, (int, np.integer)):
        return str(int(value))
    if isinstance(value, (float, np.floating)):
        fval = float(value)
        if not math.isfinite(fval):
            return ""
        return str(fval)

    try:
        if pd.isna(value):
            return ""
    except (TypeError, ValueError):
        pass

    s = str(value)
    if s == "":
        return ""

    if _NEG_NUMERIC_RE.fullmatch(s):
        try:
            if math.isfinite(float(s)):
                return s
        except (ValueError, OverflowError):
            pass
        # Overflowing negative exponent such as "-1e999" -> quote as formula risk
        return "'" + s

    stripped = s.lstrip(" \t\r\n")
    if s.startswith(_DANGEROUS_PREFIXES) or (stripped and stripped.startswith(_DANGEROUS_PREFIXES)):
        return "'" + s

    return s
