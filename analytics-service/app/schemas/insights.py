from typing import Any, Literal

from pydantic import BaseModel, Field

from app.schemas.filters import FilterRuleSchema

InsightSeverity = Literal["INFO", "WARNING", "CRITICAL"]


class InternalInsightsRequest(BaseModel):
    user_id: int = Field(gt=0)
    dataset_version: int = Field(ge=0)
    stored_name: str | None = Field(default=None, max_length=64)
    filters: list[FilterRuleSchema] = Field(default_factory=list, max_length=20)
    source_url: str | None = Field(default=None, max_length=4096)


class InsightItemSchema(BaseModel):
    type: str
    severity: InsightSeverity
    title: str
    description: str
    columns: list[str]
    evidence: dict[str, Any]
    suggestion: str


class InsightsResponseSchema(BaseModel):
    datasetId: str
    datasetVersion: int
    totalRowsBeforeFilter: int
    filteredRowCount: int
    excludedIdColumns: list[str]
    insights: list[InsightItemSchema]
