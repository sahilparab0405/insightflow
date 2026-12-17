import math
from pathlib import Path

from app.schemas.dataset import (
    ColumnProfileSchema,
    PreviewPageSchema,
    ProfileResponseSchema,
)
from app.services.parsing import ParsedCsv, parse_and_validate_csv
from app.services.typing import detect_column_type, is_missing_cell
from app.utils.json_sanitize import sanitize_json_value


def build_preview_page(parsed: ParsedCsv, page: int, size: int) -> PreviewPageSchema:
    total_rows = parsed.row_count
    total_pages = math.ceil(total_rows / size) if total_rows > 0 else 0
    start = page * size
    end = start + size
    slice_df = parsed.dataframe.iloc[start:end]

    rows = []
    for record in slice_df.to_dict(orient="records"):
        cleaned_row = {
            col: (None if is_missing_cell(val) else sanitize_json_value(val))
            for col, val in record.items()
        }
        rows.append(cleaned_row)

    return PreviewPageSchema(
        columns=parsed.columns,
        rows=rows,
        page=page,
        size=size,
        totalRows=total_rows,
        totalPages=total_pages,
    )


def profile_dataset(
    dataset_id: str,
    version: int,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    preview_page_size: int = 25,
    type_overrides: dict[str, str] | None = None,
    parsed_csv: ParsedCsv | None = None,
) -> ProfileResponseSchema:
    parsed = parsed_csv or parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    df = parsed.dataframe

    columns_profile: list[ColumnProfileSchema] = []
    type_summary = {
        "NUMERIC": 0,
        "CATEGORICAL": 0,
        "DATETIME": 0,
        "BOOLEAN": 0,
        "TEXT": 0,
    }

    for pos, col_name in enumerate(parsed.columns):
        detected_type, missing_count, unique_count, is_id_like = detect_column_type(df[col_name])
        if type_overrides and col_name in type_overrides:
            detected_type = type_overrides[col_name]
        type_summary[detected_type] = type_summary.get(detected_type, 0) + 1
        columns_profile.append(
            ColumnProfileSchema(
                name=col_name,
                position=pos,
                detectedType=detected_type,
                missingCount=missing_count,
                uniqueCount=unique_count,
                isIdLike=is_id_like,
            )
        )

    duplicate_count = int(df.duplicated().sum())
    memory_bytes = int(df.memory_usage(deep=True).sum())
    preview = build_preview_page(parsed, page=0, size=preview_page_size)

    return ProfileResponseSchema(
        datasetId=dataset_id,
        datasetVersion=version,
        rowCount=parsed.row_count,
        columnCount=parsed.column_count,
        duplicateCount=duplicate_count,
        memoryBytes=memory_bytes,
        encoding=parsed.encoding,
        delimiter=parsed.delimiter,
        typeSummary=type_summary,
        columns=columns_profile,
        preview=preview,
    )


def preview_dataset(
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    page: int,
    size: int,
) -> PreviewPageSchema:
    parsed = parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    return build_preview_page(parsed, page=page, size=size)
