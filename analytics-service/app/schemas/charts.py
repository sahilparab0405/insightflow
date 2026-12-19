from typing import Any, Literal

from pydantic import BaseModel, Field

from app.schemas.filters import FilterRuleSchema

ChartType = Literal["bar", "line", "histogram", "scatter", "pie", "donut", "box"]
ChartAggregation = Literal["count", "sum", "mean", "min", "max"]


class InternalChartRequest(BaseModel):
    user_id: int = Field(gt=0)
    dataset_version: int = Field(ge=0)
    stored_name: str | None = Field(default=None, max_length=64)
    chart_type: ChartType
    x_column: str = Field(min_length=1, max_length=255)
    y_column: str | None = Field(default=None, max_length=255)
    aggregation: ChartAggregation = "count"
    bins: int = Field(default=12, ge=5, le=50)
    filters: list[FilterRuleSchema] = Field(default_factory=list, max_length=20)
    source_url: str | None = Field(default=None, max_length=4096)


class BoxSummarySchema(BaseModel):
    group: str
    count: int
    min: float
    q1: float
    median: float
    q3: float
    max: float
    iqr: float
    outlierCount: int
    outliers: list[float] = Field(default_factory=list)


class ChartResponseSchema(BaseModel):
    datasetId: str
    datasetVersion: int
    chartType: ChartType
    xColumn: str
    yColumn: str | None = None
    aggregation: ChartAggregation
    totalRowsBeforeFilter: int
    filteredRowCount: int
    excludedMissingCount: int = 0
    bucketGranularity: str | None = None
    originalDistinctPoints: int | None = None
    returnedPoints: int = 0
    sampled: bool = False
    totalMatchingPoints: int | None = None
    data: list[dict[str, Any]] = Field(default_factory=list)
    boxSummaries: list[BoxSummarySchema] = Field(default_factory=list)
