from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.filters import FilterRuleSchema


class InternalEdaRequest(BaseModel):
    user_id: int = Field(gt=0)
    dataset_version: int = Field(ge=0)
    stored_name: str | None = Field(default=None, max_length=64)
    correlation_method: Literal["pearson", "spearman"] = "pearson"
    filters: list[FilterRuleSchema] = Field(default_factory=list, max_length=20)
    source_url: str | None = Field(default=None, max_length=4096)


class NumericColumnStatsSchema(BaseModel):
    column: str
    count: int
    missingCount: int
    missingPercent: float
    mean: float | None = None
    median: float | None = None
    mode: float | None = None
    min: float | None = None
    max: float | None = None
    stdDev: float | None = None
    q1: float | None = None
    q2: float | None = None
    q3: float | None = None
    iqr: float | None = None
    skewness: float | None = None
    lowerFence: float | None = None
    upperFence: float | None = None
    outlierCount: int = 0
    outlierPercent: float = 0.0
    extremeSamples: list[float] = Field(default_factory=list)
    note: str | None = None


class CategoryCountSchema(BaseModel):
    value: str
    count: int
    percent: float


class CategoricalColumnStatsSchema(BaseModel):
    column: str
    detectedType: str
    count: int
    missingCount: int
    missingPercent: float
    uniqueCount: int
    mode: str | None = None
    topCategories: list[CategoryCountSchema] = Field(default_factory=list)


class HistogramBinSchema(BaseModel):
    label: str
    binStart: float
    binEnd: float
    count: int


class DistributionItemSchema(BaseModel):
    column: str
    detectedType: str
    kind: Literal["histogram", "frequency"]
    bins: list[HistogramBinSchema] = Field(default_factory=list)
    categories: list[CategoryCountSchema] = Field(default_factory=list)


class ExcludedCorrelationColumnSchema(BaseModel):
    column: str
    reason: str


class CorrelationMatrixSchema(BaseModel):
    method: Literal["pearson", "spearman"]
    columns: list[str]
    matrix: list[list[float | None]]
    truncated: bool = False
    excludedColumns: list[ExcludedCorrelationColumnSchema] = Field(default_factory=list)


class EdaResponseSchema(BaseModel):
    datasetId: str
    datasetVersion: int
    totalRowsBeforeFilter: int
    filteredRowCount: int
    columnCount: int
    duplicateRowCount: int
    excludedIdColumns: list[str]
    numericStats: list[NumericColumnStatsSchema]
    categoricalStats: list[CategoricalColumnStatsSchema]
    distributions: list[DistributionItemSchema]
    correlation: CorrelationMatrixSchema
