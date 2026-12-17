import time
import uuid
from pathlib import Path

from app.schemas.charts import InternalChartRequest
from app.schemas.eda import InternalEdaRequest
from app.schemas.reports import InternalExportSummaryRequest, InternalReportRequest
from app.services.charts import build_chart_data
from app.services.exports import build_summary_export
from app.services.profiling import profile_dataset
from app.services.reporting import build_pdf_report
from app.services.statistics import compute_eda


def _write_10k_csv(tmp_path: Path) -> tuple[str, Path]:
    ds_id = str(uuid.uuid4())
    path = tmp_path / "benchmark_10k.csv"
    regions = ("North", "South", "East", "West")
    cats = ("Software", "Hardware", "Services", "Support", "Training")
    lines = ["record_id,order_date,region,category,revenue,cost,units,discount,is_returned,notes"]
    for i in range(1, 10_001):
        month = ((i - 1) % 12) + 1
        day = ((i - 1) % 28) + 1
        region = regions[i % 4]
        cat = cats[i % 5]
        revenue = f"{(i % 500) * 1.75 + (5000 if i % 250 == 0 else 0):.2f}"
        cost = "" if i % 50 == 0 else f"{(i % 300) * 0.95:.2f}"
        units = str((i % 20) + 1)
        discount = f"{((i % 10) * 0.02):.2f}"
        ret = "true" if i % 15 == 0 else "false"
        note = "Standard order" if i % 7 else "Priority order"
        lines.append(
            f"{100000 + i},2026-{month:02d}-{day:02d},{region},{cat},{revenue},{cost},{units},{discount},{ret},{note}"
        )
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return ds_id, path


def test_10000_row_performance_benchmarks(tmp_path: Path) -> None:
    ds_id, csv_path = _write_10k_csv(tmp_path)

    # Warm-up pass (small call to initialize pandas/numpy/matplotlib font caches cleanly)
    warm_csv = tmp_path / "warm.csv"
    warm_csv.write_text("a,b\nX,1\nY,2\n", encoding="utf-8")
    profile_dataset(ds_id, 0, warm_csv, max_file_size_mb=25, max_rows=100_000, max_columns=100)
    compute_eda(
        ds_id,
        InternalEdaRequest(user_id=1, dataset_version=0),
        warm_csv,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    build_chart_data(
        ds_id,
        InternalChartRequest(user_id=1, dataset_version=0, chart_type="bar", x_column="a", aggregation="count"),
        warm_csv,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )

    # 1. Profile benchmark (< 3.0s target)
    t0 = time.perf_counter()
    prof = profile_dataset(ds_id, 0, csv_path, max_file_size_mb=25, max_rows=100_000, max_columns=100)
    profile_s = time.perf_counter() - t0
    assert prof.rowCount == 10_000

    # 2. EDA benchmark (< 2.0s target)
    t1 = time.perf_counter()
    eda = compute_eda(
        ds_id,
        InternalEdaRequest(user_id=1, dataset_version=0, correlation_method="pearson"),
        csv_path,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    eda_s = time.perf_counter() - t1
    assert eda.filteredRowCount == 10_000

    # 3. Chart benchmark (< 2.0s target)
    t2 = time.perf_counter()
    chart = build_chart_data(
        ds_id,
        InternalChartRequest(
            user_id=1, dataset_version=0, chart_type="bar", x_column="category", y_column="revenue", aggregation="sum"
        ),
        csv_path,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    chart_s = time.perf_counter() - t2
    assert chart.filteredRowCount == 10_000

    # 4. Single-pass PDF & CSV Export benchmarks (< 30.0s synchronous budget)
    t3 = time.perf_counter()
    export_bytes, _ = build_summary_export(
        ds_id,
        InternalExportSummaryRequest(user_id=1, dataset_version=0, dataset_name="bench_10k", format="csv"),
        csv_path,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    export_s = time.perf_counter() - t3
    assert len(export_bytes) > 500

    t4 = time.perf_counter()
    pdf_bytes = build_pdf_report(
        ds_id,
        InternalReportRequest(
            user_id=1, dataset_version=0, dataset_name="bench_10k", include_raw_stats=True, include_insights=True
        ),
        csv_path,
        max_file_size_mb=25,
        max_rows=100_000,
        max_columns=100,
    )
    pdf_s = time.perf_counter() - t4
    assert pdf_bytes.startswith(b"%PDF-")

    print(
        f"\n[10k BENCHMARK] profile={profile_s:.3f}s (<3s), eda={eda_s:.3f}s (<2s), "
        f"chart={chart_s:.3f}s (<2s), export_csv={export_s:.3f}s, pdf_report={pdf_s:.3f}s"
    )

    assert profile_s < 3.0, f"Profile took {profile_s:.3f}s (target < 3.0s)"
    assert eda_s < 2.0, f"EDA took {eda_s:.3f}s (target < 2.0s)"
    assert chart_s < 2.0, f"Chart took {chart_s:.3f}s (target < 2.0s)"
    assert export_s < 10.0, f"Export took {export_s:.3f}s"
    assert pdf_s < 15.0, f"PDF took {pdf_s:.3f}s"
