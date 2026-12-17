import os
import re
from dataclasses import dataclass
from pathlib import Path
from uuid import UUID

from fastapi import HTTPException, status

STORED_VERSION_NAME_RE = re.compile(r"^v(0|[1-9]\d*)\.csv$")


def _validation_error(
    code: str,
    message: str,
    *,
    http_status: int = status.HTTP_400_BAD_REQUEST,
) -> HTTPException:
    return HTTPException(
        status_code=http_status,
        detail={
            "code": code,
            "message": message,
            "details": [],
        },
    )


def validate_stored_version_name(version: int, stored_name: str | None) -> str:
    """Validate optional authoritative DatasetVersion.storedName against safe v{version}.csv rules."""
    expected = f"v{version}.csv"
    if stored_name is None:
        return expected
    if "/" in stored_name or "\\" in stored_name or ".." in stored_name:
        raise _validation_error("VALIDATION_ERROR", "stored_name must not contain path separators or traversal.")
    if not STORED_VERSION_NAME_RE.fullmatch(stored_name):
        raise _validation_error("VALIDATION_ERROR", "stored_name must match v<version>.csv.")
    if stored_name != expected:
        raise _validation_error(
            "VALIDATION_ERROR",
            f"stored_name '{stored_name}' does not match requested version {version}.",
        )
    return stored_name


def _resolve_dataset_dir(storage_root: Path, user_id: int, dataset_id: str) -> tuple[Path, Path]:
    if user_id <= 0:
        raise _validation_error("VALIDATION_ERROR", "user_id must be a positive integer.")

    try:
        parsed_uuid = UUID(str(dataset_id))
    except ValueError as exc:
        raise _validation_error("VALIDATION_ERROR", "dataset_id must be a valid UUID.") from exc

    root_real = Path(os.path.realpath(storage_root))
    uploads_dir = root_real / "uploads"
    user_dir = uploads_dir / str(user_id)
    dataset_dir = user_dir / str(parsed_uuid)

    for candidate in (uploads_dir, user_dir, dataset_dir):
        if candidate.is_symlink():
            raise _validation_error("VALIDATION_ERROR", "Symbolic links are not allowed in storage.")

    return uploads_dir, dataset_dir


def resolve_dataset_version_path(
    storage_root: Path,
    user_id: int,
    dataset_id: str,
    version: int,
    *,
    stored_name: str | None = None,
    must_exist: bool = True,
) -> Path:
    """Resolve v{version}.csv strictly under STORAGE_ROOT/uploads/{user_id}/{dataset_id}/."""
    if version < 0:
        raise _validation_error("VALIDATION_ERROR", "dataset_version must be non-negative.")

    safe_name = validate_stored_version_name(version, stored_name)
    uploads_dir, dataset_dir = _resolve_dataset_dir(storage_root, user_id, dataset_id)
    target_file = dataset_dir / safe_name

    if target_file.is_symlink():
        raise _validation_error("VALIDATION_ERROR", "Symbolic links are not allowed in storage.")

    resolved_target = target_file.resolve(strict=must_exist)
    if not resolved_target.is_relative_to(uploads_dir):
        raise _validation_error("VALIDATION_ERROR", "Resolved dataset path escapes storage root.")

    return resolved_target


@dataclass(frozen=True)
class CleaningLeasePaths:
    dataset_dir: Path
    ops_root: Path
    op_dir: Path
    running_lock: Path
    promote_lock: Path
    revoked_marker: Path
    staging_file: Path
    target_file: Path


def resolve_cleaning_lease_paths(
    storage_root: Path,
    user_id: int,
    dataset_id: str,
    operation_id: str,
    target_version: int,
    target_stored_name: str,
) -> CleaningLeasePaths:
    """Resolve an existing Java-initialized .ops/{operation_id} lease workspace strictly inside dataset_dir."""
    if target_version <= 0:
        raise _validation_error("VALIDATION_ERROR", "Target version must be >= 1; v0 is immutable.")

    try:
        parsed_op = UUID(str(operation_id))
    except ValueError as exc:
        raise _validation_error("VALIDATION_ERROR", "operation_id must be a valid UUID.") from exc

    safe_target_name = validate_stored_version_name(target_version, target_stored_name)
    uploads_dir, dataset_dir = _resolve_dataset_dir(storage_root, user_id, dataset_id)
    if not dataset_dir.is_dir():
        raise _validation_error("NOT_FOUND", "Dataset directory does not exist.", http_status=status.HTTP_404_NOT_FOUND)

    real_dataset_dir = dataset_dir.resolve(strict=True)
    if not real_dataset_dir.is_relative_to(uploads_dir):
        raise _validation_error("VALIDATION_ERROR", "Dataset directory escapes storage root.")

    ops_root = real_dataset_dir / ".ops"
    op_dir = ops_root / str(parsed_op)
    running_lock = op_dir / "running.lock"
    promote_lock = op_dir / "promote.lock"
    revoked_marker = op_dir / "revoked"
    staging_file = op_dir / "staging.csv"
    target_file = real_dataset_dir / safe_target_name

    for candidate in (ops_root, op_dir, running_lock, promote_lock, revoked_marker, staging_file, target_file):
        if candidate.is_symlink():
            raise _validation_error("VALIDATION_ERROR", "Symbolic links are not allowed in storage.")

    if not op_dir.is_dir() or not running_lock.is_file() or not promote_lock.is_file():
        raise _validation_error(
            "OPERATION_REVOKED",
            "Operation lease workspace does not exist or has already been retired.",
            http_status=status.HTTP_409_CONFLICT,
        )

    if revoked_marker.exists():
        raise _validation_error(
            "OPERATION_REVOKED",
            "Cleaning operation was revoked and cannot run.",
            http_status=status.HTTP_409_CONFLICT,
        )

    return CleaningLeasePaths(
        dataset_dir=real_dataset_dir,
        ops_root=ops_root,
        op_dir=op_dir.resolve(strict=True),
        running_lock=running_lock.resolve(strict=True),
        promote_lock=promote_lock.resolve(strict=True),
        revoked_marker=revoked_marker,
        staging_file=staging_file,
        target_file=target_file,
    )
