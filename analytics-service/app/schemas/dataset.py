from typing import Any

from pydantic import BaseModel, Field


class InternalDatasetRequest(BaseModel):
    user_id: int = Field(gt=0)
    dataset_version: int = Field(ge=0)
    stored_name: str | None = Field(default=None, max_length=64)
    source_url: str | None = Field(default=None, max_length=4096)


class InternalPreviewRequest(InternalDatasetRequest):
    page: int = Field(default=0, ge=0)
    size: int = Field(default=25, ge=1, le=100)


class ColumnProfileSchema(BaseModel):
    name: str
    position: int
    detectedType: str
    missingCount: int
    uniqueCount: int
    isIdLike: bool


class PreviewPageSchema(BaseModel):
    columns: list[str]
    rows: list[dict[str, Any]]
    page: int
    size: int
    totalRows: int
    totalPages: int


class ProfileResponseSchema(BaseModel):
    datasetId: str
    datasetVersion: int
    rowCount: int
    columnCount: int
    duplicateCount: int
    memoryBytes: int
    encoding: str
    delimiter: str
    typeSummary: dict[str, int]
    columns: list[ColumnProfileSchema]
    preview: PreviewPageSchema
