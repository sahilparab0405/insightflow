import logging
import os
import tempfile
from pathlib import Path
from urllib.parse import urlparse

import httpx
from fastapi import HTTPException, status

logger = logging.getLogger("insightflow.analytics")

_CHUNK_SIZE = 65536


def _storage_error(code: str, message: str, http_status: int) -> HTTPException:
    return HTTPException(
        status_code=http_status,
        detail={
            "code": code,
            "message": message,
            "details": [],
        },
    )


def validate_signed_url(
    raw_url: str | None,
    *,
    allowed_hosts: tuple[str, ...],
    allow_insecure_local: bool = False,
) -> str:
    """Validate a Java-issued signed storage URL strictly against configured hosts and path prefix.

    Returns a redacted '<scheme>://<host><path>' string safe for error logging without query tokens.
    """
    if not raw_url or not isinstance(raw_url, str) or not raw_url.strip():
        raise _storage_error(
            "VALIDATION_ERROR",
            "Signed storage URL is required in url storage mode.",
            status.HTTP_400_BAD_REQUEST,
        )

    parsed = urlparse(raw_url.strip())
    scheme = (parsed.scheme or "").lower()
    host = (parsed.hostname or "").lower()
    path = parsed.path or ""

    if not host:
        raise _storage_error("VALIDATION_ERROR", "Invalid signed storage URL host.", status.HTTP_400_BAD_REQUEST)

    is_local_test_host = host in ("127.0.0.1", "localhost")
    if scheme == "https":
        pass
    elif scheme == "http" and allow_insecure_local and is_local_test_host:
        pass
    else:
        raise _storage_error(
            "VALIDATION_ERROR",
            "Signed storage URL must use HTTPS.",
            status.HTTP_400_BAD_REQUEST,
        )

    if not allowed_hosts or host not in allowed_hosts:
        raise _storage_error(
            "FORBIDDEN_STORAGE_HOST",
            "Signed storage URL host is not in ALLOWED_SIGNED_URL_HOSTS.",
            status.HTTP_403_FORBIDDEN,
        )

    if not path.startswith("/storage/v1/object/"):
        raise _storage_error(
            "VALIDATION_ERROR",
            "Signed storage URL path must target /storage/v1/object/.",
            status.HTTP_400_BAD_REQUEST,
        )

    return f"{scheme}://{host}{path}"


def download_signed_csv(
    url: str,
    *,
    max_file_size_mb: int,
    allowed_hosts: tuple[str, ...],
    allow_insecure_local: bool = False,
    timeout_seconds: float = 30.0,
) -> Path:
    """Stream a CSV from a short-lived signed URL to a temporary local file, enforcing max size."""
    safe_target = validate_signed_url(
        url,
        allowed_hosts=allowed_hosts,
        allow_insecure_local=allow_insecure_local,
    )
    max_bytes = max_file_size_mb * 1024 * 1024
    fd, tmp_name = tempfile.mkstemp(prefix="if_src_", suffix=".csv")
    os.close(fd)
    tmp_path = Path(tmp_name)

    try:
        with httpx.Client(timeout=timeout_seconds, follow_redirects=False) as client:
            with client.stream("GET", url) as resp:
                if 300 <= resp.status_code < 400:
                    logger.warning("Blocked unexpected HTTP redirect (%s) for %s", resp.status_code, safe_target)
                    raise _storage_error(
                        "STORAGE_REDIRECT_BLOCKED",
                        "Cloud storage returned an unexpected redirect.",
                        status.HTTP_502_BAD_GATEWAY,
                    )
                if resp.status_code in (401, 403):
                    logger.warning("Signed URL read rejected (%s) for %s", resp.status_code, safe_target)
                    raise _storage_error(
                        "STORAGE_URL_EXPIRED",
                        "Signed storage URL is expired or unauthorized.",
                        status.HTTP_502_BAD_GATEWAY,
                    )
                if resp.status_code == 404:
                    logger.warning("Storage object not found (404) at %s", safe_target)
                    raise _storage_error(
                        "STORAGE_OBJECT_NOT_FOUND",
                        "Dataset file was not found in cloud storage.",
                        status.HTTP_404_NOT_FOUND,
                    )
                if resp.status_code >= 400:
                    logger.error("Storage fetch failed (%s) at %s", resp.status_code, safe_target)
                    raise _storage_error(
                        "STORAGE_FETCH_FAILED",
                        "Failed to retrieve dataset file from cloud storage.",
                        status.HTTP_502_BAD_GATEWAY,
                    )

                content_len = resp.headers.get("Content-Length")
                if content_len and content_len.isdigit() and int(content_len) > max_bytes:
                    raise _storage_error(
                        "FILE_TOO_LARGE",
                        f"Dataset file exceeds the {max_file_size_mb} MB limit.",
                        status.HTTP_413_CONTENT_TOO_LARGE,
                    )

                total_bytes = 0
                with tmp_path.open("wb") as handle:
                    for chunk in resp.iter_bytes(chunk_size=_CHUNK_SIZE):
                        total_bytes += len(chunk)
                        if total_bytes > max_bytes:
                            raise _storage_error(
                                "FILE_TOO_LARGE",
                                f"Dataset file exceeds the {max_file_size_mb} MB limit.",
                                status.HTTP_413_CONTENT_TOO_LARGE,
                            )
                        handle.write(chunk)
        return tmp_path
    except HTTPException:
        tmp_path.unlink(missing_ok=True)
        raise
    except httpx.RequestError as exc:
        tmp_path.unlink(missing_ok=True)
        logger.error("Network error fetching %s: %s", safe_target, type(exc).__name__)
        raise _storage_error(
            "STORAGE_FETCH_FAILED",
            "Could not reach cloud storage to download dataset file.",
            status.HTTP_502_BAD_GATEWAY,
        ) from exc
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def upload_signed_csv(
    url: str,
    file_path: Path,
    *,
    allowed_hosts: tuple[str, ...],
    allow_insecure_local: bool = False,
    timeout_seconds: float = 30.0,
) -> None:
    """Upload a cleaned CSV file via HTTP PUT to a short-lived signed upload URL."""
    safe_target = validate_signed_url(
        url,
        allowed_hosts=allowed_hosts,
        allow_insecure_local=allow_insecure_local,
    )
    payload = file_path.read_bytes()
    try:
        with httpx.Client(timeout=timeout_seconds, follow_redirects=False) as client:
            resp = client.put(url, content=payload, headers={"Content-Type": "text/csv"})
        if 300 <= resp.status_code < 400:
            logger.warning("Blocked unexpected HTTP redirect (%s) uploading to %s", resp.status_code, safe_target)
            raise _storage_error(
                "STORAGE_REDIRECT_BLOCKED",
                "Cloud storage returned an unexpected redirect during upload.",
                status.HTTP_502_BAD_GATEWAY,
            )
        if resp.status_code in (401, 403):
            logger.warning("Signed upload URL rejected (%s) for %s", resp.status_code, safe_target)
            raise _storage_error(
                "STORAGE_URL_EXPIRED",
                "Signed upload URL is expired or unauthorized.",
                status.HTTP_502_BAD_GATEWAY,
            )
        if resp.status_code >= 400:
            logger.error("Storage upload failed (%s) at %s", resp.status_code, safe_target)
            raise _storage_error(
                "STORAGE_UPLOAD_FAILED",
                "Failed to upload cleaned dataset file to cloud storage.",
                status.HTTP_502_BAD_GATEWAY,
            )
    except HTTPException:
        raise
    except httpx.RequestError as exc:
        logger.error("Network error uploading to %s: %s", safe_target, type(exc).__name__)
        raise _storage_error(
            "STORAGE_UPLOAD_FAILED",
            "Could not reach cloud storage to upload cleaned dataset.",
            status.HTTP_502_BAD_GATEWAY,
        ) from exc
