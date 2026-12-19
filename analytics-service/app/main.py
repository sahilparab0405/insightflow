import hmac
import logging
from contextlib import asynccontextmanager
from datetime import datetime, timezone

from fastapi import Depends, FastAPI, Header, HTTPException, Request, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.config import Settings, get_settings
from app.routers.datasets import router as datasets_router
from app.routers.health import router as health_router

logger = logging.getLogger("insightflow.analytics")


def verify_internal_key(
    x_internal_key: str | None = Header(default=None, alias="X-Internal-Key"),
    settings: Settings = Depends(get_settings),
) -> None:
    """Require matching X-Internal-Key header on all internal analytics endpoints."""
    if not x_internal_key or not hmac.compare_digest(x_internal_key, settings.internal_api_key):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail={
                "timestamp": datetime.now(timezone.utc).isoformat(),
                "status": status.HTTP_401_UNAUTHORIZED,
                "code": "UNAUTHORIZED_INTERNAL_CALL",
                "message": "Invalid or missing X-Internal-Key header.",
                "details": [],
            },
        )


def validate_production_settings(settings: Settings) -> None:
    """Fail fast in production if default secrets or missing storage host allowlist are detected."""
    if settings.env != "production":
        return
    if (
        not settings.internal_api_key
        or settings.internal_api_key.startswith("change-me-local")
        or len(settings.internal_api_key) < 32
    ):
        raise RuntimeError(
            "INTERNAL_API_KEY must be a non-default secret of at least 32 characters in production."
        )
    if settings.storage_mode == "url" and not settings.allowed_signed_url_hosts:
        raise RuntimeError(
            "ALLOWED_SIGNED_URL_HOSTS must be configured when ENV=production and STORAGE_MODE=url."
        )


@asynccontextmanager
async def _lifespan(_app: FastAPI):
    settings = get_settings()
    validate_production_settings(settings)
    if settings.storage_mode == "url":
        logger.info(
            "Analytics service initialized (storageMode=url, allowedHosts=%s).",
            len(settings.allowed_signed_url_hosts),
        )
    else:
        logger.info("Analytics service initialized. Resolved storage root: %s", settings.storage_root)
    yield


def create_app() -> FastAPI:
    app = FastAPI(
        title="InsightFlow Analytics Service",
        version="0.1.0",
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        lifespan=_lifespan,
    )

    @app.exception_handler(RequestValidationError)
    async def handle_request_validation(
        _request: Request, exc: RequestValidationError
    ) -> JSONResponse:
        details = [
            f"{'.'.join(str(part) for part in err.get('loc', []) if part != 'body') or 'request'}: {err.get('msg', 'Invalid value')}"
            for err in exc.errors()
        ]
        return JSONResponse(
            status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
            content={
                "timestamp": datetime.now(timezone.utc).isoformat(),
                "status": status.HTTP_422_UNPROCESSABLE_CONTENT,
                "code": "VALIDATION_ERROR",
                "message": "Request validation failed.",
                "details": details,
            },
        )

    @app.exception_handler(Exception)
    async def handle_unexpected_exception(_request: Request, exc: Exception) -> JSONResponse:
        logger.exception("Unhandled exception in analytics-service", exc_info=exc)
        return JSONResponse(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            content={
                "timestamp": datetime.now(timezone.utc).isoformat(),
                "status": status.HTTP_500_INTERNAL_SERVER_ERROR,
                "code": "INTERNAL_ERROR",
                "message": "An unexpected internal analytics error occurred.",
                "details": [],
            },
        )

    app.include_router(
        health_router,
        prefix="/internal/v1",
        dependencies=[Depends(verify_internal_key)],
    )
    app.include_router(
        datasets_router,
        prefix="/internal/v1",
        dependencies=[Depends(verify_internal_key)],
    )
    return app


app = create_app()
