from datetime import datetime, timezone

from fastapi import APIRouter, Depends

from app.config import Settings, get_settings

router = APIRouter(tags=["health"])


@router.get("/health")
def health_check(settings: Settings = Depends(get_settings)) -> dict[str, object]:
    """Return service health, storage mode/root, and runtime limits without exposing secrets."""
    return {
        "status": "UP",
        "service": "analytics-service",
        "version": settings.app_version,
        "instanceId": settings.instance_id,
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "storageMode": settings.storage_mode,
        "storageRoot": str(settings.storage_root) if settings.storage_root is not None else None,
        "limits": {
            "maxFileSizeMb": settings.max_file_size_mb,
            "maxRows": settings.max_rows,
            "maxColumns": settings.max_columns,
        },
    }
