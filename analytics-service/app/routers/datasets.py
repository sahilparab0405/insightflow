from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Response, status

from app.config import Settings, get_settings
from app.schemas.charts import ChartResponseSchema, InternalChartRequest
from app.schemas.cleaning import CleanResponseSchema, InternalCleanRequest
from app.schemas.dataset import (
    InternalDatasetRequest,
    InternalPreviewRequest,
    PreviewPageSchema,
    ProfileResponseSchema,
)
from app.schemas.eda import EdaResponseSchema, InternalEdaRequest
from app.schemas.insights import InsightsResponseSchema, InternalInsightsRequest
from app.schemas.reports import InternalExportSummaryRequest, InternalReportRequest
from app.services.charts import build_chart_data
from app.services.cleaning import clean_dataset_version
from app.services.exports import build_summary_export
from app.services.insights import generate_insights
from app.services.profiling import preview_dataset, profile_dataset
from app.services.reporting import build_pdf_report
from app.services.statistics import compute_eda
from app.utils.path_resolver import resolve_dataset_version_path, validate_stored_version_name
from app.utils.remote_file import download_signed_csv

router = APIRouter(prefix="/datasets", tags=["datasets"])


@contextmanager
def _resolve_input_csv(
    dataset_id: str,
    payload: InternalDatasetRequest,
    settings: Settings,
) -> Iterator[Path]:
    if settings.storage_mode == "url":
        try:
            UUID(str(dataset_id))
        except ValueError as exc:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail={"code": "VALIDATION_ERROR", "message": "dataset_id must be a valid UUID.", "details": []},
            ) from exc
        if payload.dataset_version < 0:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail={"code": "VALIDATION_ERROR", "message": "dataset_version must be non-negative.", "details": []},
            )
        validate_stored_version_name(payload.dataset_version, payload.stored_name)
        temp_path = download_signed_csv(
            payload.source_url or "",
            max_file_size_mb=settings.max_file_size_mb,
            allowed_hosts=settings.allowed_signed_url_hosts,
            allow_insecure_local=settings.allow_insecure_local_urls,
        )
        try:
            yield temp_path
        finally:
            temp_path.unlink(missing_ok=True)
        return

    assert settings.storage_root is not None
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
    yield file_path


@router.post("/{dataset_id}/profile", response_model=ProfileResponseSchema)
def profile_endpoint(
    dataset_id: str,
    payload: InternalDatasetRequest,
    settings: Settings = Depends(get_settings),
) -> ProfileResponseSchema:
    with _resolve_input_csv(dataset_id, payload, settings) as file_path:
        return profile_dataset(
            dataset_id,
            payload.dataset_version,
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
        )


@router.post("/{dataset_id}/preview", response_model=PreviewPageSchema)
def preview_endpoint(
    dataset_id: str,
    payload: InternalPreviewRequest,
    settings: Settings = Depends(get_settings),
) -> PreviewPageSchema:
    with _resolve_input_csv(dataset_id, payload, settings) as file_path:
        return preview_dataset(
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
            page=payload.page,
            size=min(payload.size, settings.max_preview_page_size),
        )


@router.post("/{dataset_id}/clean", response_model=CleanResponseSchema)
def clean_endpoint(
    dataset_id: str,
    payload: InternalCleanRequest,
    settings: Settings = Depends(get_settings),
) -> CleanResponseSchema:
    return clean_dataset_version(
        dataset_id,
        payload,
        storage_root=settings.storage_root,
        storage_mode=settings.storage_mode,
        allowed_signed_url_hosts=settings.allowed_signed_url_hosts,
        allow_insecure_local_urls=settings.allow_insecure_local_urls,
        max_file_size_mb=settings.max_file_size_mb,
        max_rows=settings.max_rows,
        max_columns=settings.max_columns,
    )


@router.post("/{dataset_id}/eda", response_model=EdaResponseSchema)
def eda_endpoint(
    dataset_id: str,
    payload: InternalEdaRequest,
    settings: Settings = Depends(get_settings),
) -> EdaResponseSchema:
    with _resolve_input_csv(
        dataset_id,
        InternalDatasetRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            source_url=payload.source_url,
        ),
        settings,
    ) as file_path:
        return compute_eda(
            dataset_id,
            payload,
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
            max_filters=settings.max_filters,
            max_correlation_columns=settings.max_correlation_columns,
        )


@router.post("/{dataset_id}/chart", response_model=ChartResponseSchema)
def chart_endpoint(
    dataset_id: str,
    payload: InternalChartRequest,
    settings: Settings = Depends(get_settings),
) -> ChartResponseSchema:
    with _resolve_input_csv(
        dataset_id,
        InternalDatasetRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            source_url=payload.source_url,
        ),
        settings,
    ) as file_path:
        return build_chart_data(
            dataset_id,
            payload,
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
            max_filters=settings.max_filters,
            max_scatter_points=settings.max_scatter_points,
            max_line_points=settings.max_line_points,
            max_bar_categories=settings.max_bar_categories,
            max_pie_categories=settings.max_pie_categories,
        )


@router.post("/{dataset_id}/insights", response_model=InsightsResponseSchema)
def insights_endpoint(
    dataset_id: str,
    payload: InternalInsightsRequest,
    settings: Settings = Depends(get_settings),
) -> InsightsResponseSchema:
    with _resolve_input_csv(
        dataset_id,
        InternalDatasetRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            source_url=payload.source_url,
        ),
        settings,
    ) as file_path:
        return generate_insights(
            dataset_id,
            payload,
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
            max_filters=settings.max_filters,
        )


@router.post("/{dataset_id}/export/summary")
def export_summary_endpoint(
    dataset_id: str,
    payload: InternalExportSummaryRequest,
    settings: Settings = Depends(get_settings),
) -> Response:
    with _resolve_input_csv(
        dataset_id,
        InternalDatasetRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            source_url=payload.source_url,
        ),
        settings,
    ) as file_path:
        body, media_type = build_summary_export(
            dataset_id,
            payload,
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
            max_filters=settings.max_filters,
            max_correlation_columns=settings.max_correlation_columns,
        )
        return Response(
            content=body,
            media_type=media_type,
            headers={"X-Content-Type-Options": "nosniff"},
        )


@router.post("/{dataset_id}/report")
def report_endpoint(
    dataset_id: str,
    payload: InternalReportRequest,
    settings: Settings = Depends(get_settings),
) -> Response:
    with _resolve_input_csv(
        dataset_id,
        InternalDatasetRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            source_url=payload.source_url,
        ),
        settings,
    ) as file_path:
        pdf_bytes = build_pdf_report(
            dataset_id,
            payload,
            file_path,
            max_file_size_mb=settings.max_file_size_mb,
            max_rows=settings.max_rows,
            max_columns=settings.max_columns,
            max_filters=settings.max_filters,
            max_correlation_columns=settings.max_correlation_columns,
        )
        return Response(
            content=pdf_bytes,
            media_type="application/pdf",
            headers={"X-Content-Type-Options": "nosniff"},
        )
