import math
from typing import Any


def sanitize_json_value(value: Any) -> Any:
    """Convert NaN/Inf floats and non-standard scalars into strict JSON-safe primitives."""
    if value is None:
        return None
    if isinstance(value, bool):
        return value
    if isinstance(value, float):
        return value if math.isfinite(value) else None
    if isinstance(value, dict):
        return {str(k): sanitize_json_value(v) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [sanitize_json_value(item) for item in value]
    # Handle numpy/pandas scalars cleanly without importing heavy types unnecessarily
    if hasattr(value, "item"):
        return sanitize_json_value(value.item())
    return value
