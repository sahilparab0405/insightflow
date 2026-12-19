import logging
import os
import uuid
from dataclasses import dataclass
from pathlib import Path

from dotenv import load_dotenv

logger = logging.getLogger("insightflow.analytics")

_REPO_ROOT = Path(__file__).resolve().parents[2]
load_dotenv(_REPO_ROOT / ".env", override=False)
ANALYTICS_INSTANCE_ID = str(uuid.uuid4())


def _resolve_storage_root() -> Path:
    raw = os.getenv("STORAGE_ROOT", "").strip()
    if not raw or raw == "./storage":
        candidate = _REPO_ROOT / "storage"
    else:
        candidate = Path(raw)
        if not candidate.is_absolute():
            candidate = _REPO_ROOT / candidate

    resolved = Path(os.path.realpath(candidate))

    # Guard against placing uploaded files inside any public/static frontend or backend folder
    forbidden_markers = (
        str((_REPO_ROOT / "frontend" / "public").resolve()),
        str((_REPO_ROOT / "backend" / "src" / "main" / "resources" / "static").resolve()),
    )
    for marker in forbidden_markers:
        if str(resolved).lower().startswith(marker.lower()):
            raise RuntimeError(f"STORAGE_ROOT must not reside inside web static directory: {resolved}")

    resolved.mkdir(parents=True, exist_ok=True)
    (resolved / "uploads").mkdir(parents=True, exist_ok=True)
    (resolved / "reports").mkdir(parents=True, exist_ok=True)
    return resolved


def _parse_storage_mode() -> str:
    mode = os.getenv("STORAGE_MODE", "local").strip().lower()
    if mode not in ("local", "url"):
        raise RuntimeError(f"Unsupported STORAGE_MODE '{mode}'; expected 'local' or 'url'.")
    return mode


def _parse_allowed_hosts() -> tuple[str, ...]:
    raw = os.getenv("ALLOWED_SIGNED_URL_HOSTS", "").strip()
    if not raw:
        return ()
    return tuple(h.strip().lower() for h in raw.split(",") if h.strip())


@dataclass(frozen=True)
class Settings:
    """Runtime settings loaded from environment variables."""

    app_name: str = "InsightFlow Analytics Service"
    app_version: str = "0.1.0"
    env: str = "development"
    instance_id: str = ANALYTICS_INSTANCE_ID
    host: str = "127.0.0.1"
    port: int = 8001
    internal_api_key: str = "change-me-local-internal-key-min-32-chars"
    storage_mode: str = "local"
    storage_root: Path | None = _REPO_ROOT / "storage"
    allowed_signed_url_hosts: tuple[str, ...] = ()
    allow_insecure_local_urls: bool = False
    max_file_size_mb: int = 25
    max_rows: int = 100000
    max_columns: int = 100
    max_preview_page_size: int = 100
    max_filters: int = 20
    max_scatter_points: int = 2000
    max_line_points: int = 500
    max_bar_categories: int = 15
    max_pie_categories: int = 8
    max_correlation_columns: int = 25
    default_clean_budget_seconds: int = 27


def get_settings() -> Settings:
    storage_mode = _parse_storage_mode()
    storage_root = _resolve_storage_root() if storage_mode == "local" else None
    allow_insecure = os.getenv("ALLOW_INSECURE_LOCAL_URLS", "false").strip().lower() in ("1", "true", "yes")
    return Settings(
        env=os.getenv("ENV", "development").strip().lower(),
        instance_id=ANALYTICS_INSTANCE_ID,
        host=os.getenv("ANALYTICS_HOST", "0.0.0.0" if os.getenv("PORT") else "127.0.0.1"),
        port=int(os.getenv("PORT", os.getenv("ANALYTICS_PORT", "8001"))),
        internal_api_key=os.getenv(
            "INTERNAL_API_KEY", "change-me-local-internal-key-min-32-chars"
        ),
        storage_mode=storage_mode,
        storage_root=storage_root,
        allowed_signed_url_hosts=_parse_allowed_hosts(),
        allow_insecure_local_urls=allow_insecure,
        max_file_size_mb=int(os.getenv("MAX_FILE_SIZE_MB", "25")),
        max_rows=int(os.getenv("MAX_ROWS", "100000")),
        max_columns=int(os.getenv("MAX_COLUMNS", "100")),
        max_preview_page_size=int(os.getenv("MAX_PREVIEW_PAGE_SIZE", "100")),
    )
