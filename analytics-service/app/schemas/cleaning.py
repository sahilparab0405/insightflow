from typing import Annotated, Any, Literal, Union

from pydantic import BaseModel, Field

from app.schemas.dataset import ProfileResponseSchema


class RemoveDuplicatesOp(BaseModel):
    type: Literal["remove_duplicates"]
    subset: list[str] | None = Field(default=None, max_length=100)


class TrimWhitespaceOp(BaseModel):
    type: Literal["trim_whitespace"]
    columns: list[str] | None = Field(default=None, max_length=100)


class DropRowsMissingThresholdOp(BaseModel):
    type: Literal["drop_rows_missing_threshold"]
    thresholdPercent: float = Field(gt=0.0, le=100.0)


class DropColumnsMissingThresholdOp(BaseModel):
    type: Literal["drop_columns_missing_threshold"]
    thresholdPercent: float = Field(gt=0.0, le=100.0)


class FillMissingNumericOp(BaseModel):
    type: Literal["fill_missing_numeric"]
    column: str = Field(min_length=1, max_length=255)
    strategy: Literal["mean", "median", "constant"]
    constantValue: float | None = None


class FillMissingCategoricalOp(BaseModel):
    type: Literal["fill_missing_categorical"]
    column: str = Field(min_length=1, max_length=255)
    strategy: Literal["mode", "constant"]
    constantValue: str | None = Field(default=None, max_length=1000)


class ConvertColumnTypeOp(BaseModel):
    type: Literal["convert_column_type"]
    column: str = Field(min_length=1, max_length=255)
    targetType: Literal["NUMERIC", "DATETIME", "BOOLEAN", "CATEGORICAL", "TEXT"]
    dateFormatPreference: Literal["AUTO_STRICT", "DMY", "MDY"] = "AUTO_STRICT"


CleaningOperationSchema = Annotated[
    Union[
        RemoveDuplicatesOp,
        TrimWhitespaceOp,
        DropRowsMissingThresholdOp,
        DropColumnsMissingThresholdOp,
        FillMissingNumericOp,
        FillMissingCategoricalOp,
        ConvertColumnTypeOp,
    ],
    Field(discriminator="type"),
]


class InternalCleanRequest(BaseModel):
    user_id: int = Field(gt=0)
    source_version: int = Field(ge=0)
    source_stored_name: str = Field(min_length=1, max_length=64)
    target_version: int = Field(ge=1)
    target_stored_name: str = Field(min_length=1, max_length=64)
    operation_id: str = Field(min_length=32, max_length=64)
    execution_budget_seconds: int = Field(default=27, ge=1, le=300)
    operations: list[CleaningOperationSchema] = Field(min_length=1, max_length=25)
    source_url: str | None = Field(default=None, max_length=4096)
    target_upload_url: str | None = Field(default=None, max_length=4096)


class OperationLogSchema(BaseModel):
    operationType: str
    rowsAffected: int = 0
    columnsAffected: int = 0
    cellsModified: int = 0
    message: str


class ColumnChangeSchema(BaseModel):
    name: str
    status: Literal["retained", "dropped", "converted"]
    typeBefore: str
    typeAfter: str | None = None
    missingBefore: int
    missingAfter: int | None = None


class CleanResponseSchema(BaseModel):
    datasetId: str
    sourceVersion: int
    newVersion: int
    storedName: str
    sizeBytes: int
    rowsBefore: int
    rowsAfter: int
    columnsBefore: int
    columnsAfter: int
    missingCellsBefore: int
    missingCellsAfter: int
    duplicateRowsBefore: int
    duplicateRowsAfter: int
    operationLogs: list[OperationLogSchema]
    columnChanges: list[ColumnChangeSchema]
    operationsApplied: list[dict[str, Any]]
    profile: ProfileResponseSchema
