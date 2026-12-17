import csv
from dataclasses import dataclass
from pathlib import Path

import pandas as pd
from fastapi import HTTPException, status

CANDIDATE_DELIMITERS = (",", ";", "\t")


class CsvValidationError(HTTPException):
    def __init__(self, message: str, *, status_code: int = status.HTTP_400_BAD_REQUEST, code: str = "INVALID_CSV"):
        super().__init__(
            status_code=status_code,
            detail={"code": code, "message": message, "details": []},
        )


@dataclass(frozen=True)
class ParsedCsv:
    dataframe: pd.DataFrame
    columns: list[str]
    encoding: str
    delimiter: str
    row_count: int
    column_count: int


def _detect_encoding_and_delimiter(file_path: Path) -> tuple[str, str]:
    raw_sample = file_path.read_bytes()[:16384]
    if not raw_sample or not raw_sample.strip():
        raise CsvValidationError("Uploaded CSV file is empty.")

    try:
        sample_text = raw_sample.decode("utf-8-sig")
        encoding = "utf-8-sig"
    except UnicodeDecodeError:
        sample_text = raw_sample.decode("latin-1")
        encoding = "latin-1"

    lines = [line for line in sample_text.splitlines() if line.strip()][:10]
    if not lines:
        raise CsvValidationError("Uploaded CSV file has no readable header or rows.")

    best_delimiter = ","
    best_cols = 1
    for delim in CANDIDATE_DELIMITERS:
        try:
            parsed = [row for row in csv.reader(lines, delimiter=delim) if row]
        except csv.Error:
            continue
        if not parsed:
            continue
        col_counts = {len(r) for r in parsed}
        if len(col_counts) == 1:
            cols = next(iter(col_counts))
            if cols > best_cols:
                best_cols = cols
                best_delimiter = delim

    return encoding, best_delimiter


def _stream_validate(
    file_path: Path, encoding: str, delimiter: str, max_rows: int, max_columns: int
) -> tuple[list[str], int]:
    try:
        with file_path.open("r", encoding=encoding, newline="") as handle:
            reader = csv.reader(handle, delimiter=delimiter)
            try:
                raw_header = next(reader)
            except StopIteration as exc:
                raise CsvValidationError("CSV file is empty or missing a header row.") from exc

            columns = [col.strip() for col in raw_header]
            if not columns or any(col == "" for col in columns):
                raise CsvValidationError("CSV header contains an empty column name.")
            if len(set(columns)) != len(columns):
                raise CsvValidationError("CSV header contains duplicate column names.")
            if len(columns) > max_columns:
                raise CsvValidationError(
                    f"CSV has {len(columns)} columns, exceeding the limit of {max_columns}."
                )

            expected_cols = len(columns)
            row_count = 0
            for line_num, row in enumerate(reader, start=2):
                if not row:
                    continue
                if len(row) != expected_cols:
                    raise CsvValidationError(
                        f"Row {line_num} has {len(row)} columns, expected {expected_cols}."
                    )
                row_count += 1
                if row_count > max_rows:
                    raise CsvValidationError(
                        f"CSV exceeds the maximum limit of {max_rows} rows."
                    )

            if row_count == 0:
                raise CsvValidationError("CSV file contains a header row but no data rows.")

            return columns, row_count
    except csv.Error as exc:
        raise CsvValidationError(f"Malformed CSV syntax: {exc}") from exc


def parse_and_validate_csv(
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
) -> ParsedCsv:
    """Validate CSV limits via streaming csv.reader before loading into pandas."""
    if not file_path.exists():
        raise CsvValidationError("Dataset file not found.", status_code=status.HTTP_404_NOT_FOUND, code="NOT_FOUND")

    size_bytes = file_path.stat().st_size
    if size_bytes == 0:
        raise CsvValidationError("Uploaded CSV file is empty.")
    if size_bytes > max_file_size_mb * 1024 * 1024:
        raise CsvValidationError(
            f"Uploaded file exceeds the {max_file_size_mb} MB limit.",
            status_code=status.HTTP_413_CONTENT_TOO_LARGE,
            code="FILE_TOO_LARGE",
        )

    encoding, delimiter = _detect_encoding_and_delimiter(file_path)
    try:
        columns, row_count = _stream_validate(file_path, encoding, delimiter, max_rows, max_columns)
    except UnicodeDecodeError:
        encoding = "latin-1"
        columns, row_count = _stream_validate(file_path, encoding, delimiter, max_rows, max_columns)

    df = pd.read_csv(
        file_path,
        sep=delimiter,
        encoding=encoding,
        dtype=str,
        keep_default_na=False,
        skip_blank_lines=True,
    )
    df.columns = columns

    return ParsedCsv(
        dataframe=df,
        columns=columns,
        encoding=encoding,
        delimiter=delimiter,
        row_count=row_count,
        column_count=len(columns),
    )
