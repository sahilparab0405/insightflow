"""
Documented deterministic thresholds for InsightFlow Phase 6 rule-based insights (Section 14).
All constants are tested explicitly in tests/test_insights.py.
"""

# Missing data thresholds (percentage of rows missing in a column)
MISSING_WARNING_PERCENT: float = 5.0
MISSING_CRITICAL_PERCENT: float = 30.0

# Duplicate rows threshold (extra duplicate rows beyond first occurrence / total rows * 100)
DUPLICATE_WARNING_PERCENT: float = 5.0

# Outlier detection (IQR fence + secondary |z| > 3 evidence + D23 severity threshold)
IQR_MULTIPLIER: float = 1.5
ZSCORE_THRESHOLD: float = 3.0
OUTLIER_WARNING_PERCENT: float = 5.0
MAX_EXTREME_SAMPLES: int = 5

# Skewness threshold (Fisher-Pearson sample skewness)
SKEWNESS_ABS_THRESHOLD: float = 1.0
SKEWNESS_MIN_COUNT: int = 3

# Correlation thresholds (Pearson r on non-ID, non-constant pairs)
CORR_MODERATE_ABS: float = 0.4
CORR_STRONG_ABS: float = 0.7
CORR_REDUNDANT_ABS: float = 0.95
CORR_MIN_PAIRS: int = 30

# Trend thresholds (OLS over chronological non-empty day/month/year buckets)
TREND_MIN_PERIODS: int = 6
TREND_MAX_BUCKETS: int = 60
TREND_MIN_R_SQUARED: float = 0.3

# Category dominance thresholds (share of non-missing valid values in column)
CATEGORY_DOMINANCE_PERCENT: float = 50.0
CATEGORY_HIGH_DOMINANCE_PERCENT: float = 80.0

# Low variance thresholds (single unique value or near-zero CV when mean != 0)
LOW_VARIANCE_MIN_COUNT: int = 2
NEAR_ZERO_CV_THRESHOLD: float = 1e-6

# ID-like column exclusion criteria (mirrored from typing.py)
ID_LIKE_UNIQUE_RATIO: float = 0.95
ID_LIKE_MIN_COUNT: int = 10
