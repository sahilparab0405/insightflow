from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.charts import ChartAggregation, ChartType
from app.schemas.filters import FilterRuleSchema


class ReportChartSpecSchema(BaseModel):
    chart_type: ChartType
    x_column: str = Field(min_length=1, max_length=255)
    y_column: str | None = Field(default=None, max_length=255)
    aggregation: ChartAggregation = "count"
    bins: int = Field(default=12, ge=5, le=50)


class InternalExportSummaryRequest(BaseModel):
    user_id: int = Field(gt=0)
    dataset_version: int = Field(ge=0)
    stored_name: str | None = Field(default=None, max_length=64)
    dataset_name: str = Field(default="dataset", min_length=1, max_length=255)
    format: Literal["csv", "json"]
    filters: list[FilterRuleSchema] = Field(default_factory=list, max_length=20)
    source_url: str | None = Field(default=None, max_length=4096)


class InternalReportRequest(BaseModel):
    user_id: int = Field(gt=0)
    dataset_version: int = Field(ge=0)
    stored_name: str | None = Field(default=None, max_length=64)
    dataset_name: str = Field(default="dataset", min_length=1, max_length=255)
    title: str | None = Field(default=None, max_length=200)
    include_raw_stats: bool = True
    include_insights: bool = True
    charts: list[ReportChartSpecSchema] = Field(default_factory=list, max_length=4)
    filters: list[FilterRuleSchema] = Field(default_factory=list, max_length=20)
    source_url: str | None = Field(default=None, max_length=4096)
