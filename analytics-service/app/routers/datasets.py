from fastapi import APIRouter, Depends, Response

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
from app.utils.path_resolver import resolve_dataset_version_path

router = APIRouter(prefix="/datasets", tags=["datasets"])


@router.post("/{dataset_id}/profile", response_model=ProfileResponseSchema)
def profile_endpoint(
    dataset_id: str,
    payload: InternalDatasetRequest,
    settings: Settings = Depends(get_settings),
) -> ProfileResponseSchema:
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
    file_path = resolve_dataset_version_path(
        settings.storage_root,
        payload.user_id,
        dataset_id,
        payload.dataset_version,
        stored_name=payload.stored_name,
        must_exist=True,
    )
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
