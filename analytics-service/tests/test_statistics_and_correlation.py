import math
import uuid
from pathlib import Path

from app.schemas.eda import InternalEdaRequest
from app.services.statistics import compute_eda


def test_hand_calculated_statistics_outliers_and_correlations(tmp_path: Path) -> None:
    dataset_id = str(uuid.uuid4())
    csv_path = tmp_path / "v0.csv"
    # Hand-calculated numbers:
    # x: [10, 20, 30, 40, 100] -> mean=40.0, median=30.0, Q1=20.0, Q3=40.0, IQR=20.0
    # upper_fence = 40 + 1.5*20 = 70.0 -> 100 is 1 outlier!
    # sample std (ddof=1): variance = ((30^2+20^2+10^2+0^2+60^2)/4) = (900+400+100+3600)/4 = 1250 -> sqrt=35.3553
    # y: [20, 40, 60, 80, 200] -> exact linear multiple -> Pearson r == 1.0, Spearman rho == 1.0
    # c: [5, 5, 5, 5, 5] -> constant -> skewness None, excluded from correlation
    csv_path.write_text(
        "x,y,c,cat\n"
        "10,20,5,A\n"
        "20,40,5,B\n"
        "30,60,5,A\n"
        "40,80,5,C\n"
        "100,200,5,A\n",
        encoding="utf-8",
    )

    eda = compute_eda(
        dataset_id,
        InternalEdaRequest(user_id=1, dataset_version=0, correlation_method="pearson"),
        csv_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )

    assert eda.filteredRowCount == 5
    x_stats = next(s for s in eda.numericStats if s.column == "x")
    assert x_stats.mean == 40.0
    assert x_stats.median == 30.0
    assert x_stats.q1 == 20.0
    assert x_stats.q3 == 40.0
    assert x_stats.iqr == 20.0
    assert x_stats.upperFence == 70.0
    assert x_stats.outlierCount == 1
    assert x_stats.extremeSamples == [100.0]
    assert x_stats.stdDev == round(math.sqrt(1250.0), 4)

    c_stats = next(s for s in eda.numericStats if s.column == "c")
    assert c_stats.skewness is None
    assert "Constant" in (c_stats.note or "")

    assert eda.correlation.columns == ["x", "y"]
    assert eda.correlation.matrix == [[1.0, 1.0], [1.0, 1.0]]
    assert any(ex.column == "c" and ex.reason == "Constant column" for ex in eda.correlation.excludedColumns)

    # Pure-pandas tied Spearman rank correlation test
    spearman = compute_eda(
        dataset_id,
        InternalEdaRequest(user_id=1, dataset_version=0, correlation_method="spearman"),
        csv_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert spearman.correlation.matrix == [[1.0, 1.0], [1.0, 1.0]]

    # Histogram counts must sum to total non-missing rows
    x_hist = next(d for d in eda.distributions if d.column == "x")
    assert sum(b.count for b in x_hist.bins) == 5


def test_correlation_caps_at_25_columns_and_excludes_id_like(tmp_path: Path) -> None:
    dataset_id = str(uuid.uuid4())
    csv_path = tmp_path / "v0.csv"
    headers = ["row_id"] + [f"m{i}" for i in range(1, 28)]
    rows = [",".join([str(r)] + [str(((r + i) % 5) * i + 1) for i in range(1, 28)]) for r in range(1, 15)]
    csv_path.write_text(",".join(headers) + "\n" + "\n".join(rows) + "\n", encoding="utf-8")

    eda = compute_eda(
        dataset_id,
        InternalEdaRequest(user_id=1, dataset_version=0, correlation_method="pearson"),
        csv_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
        max_correlation_columns=25,
    )
    assert "row_id" in eda.excludedIdColumns
    assert eda.correlation.truncated is True
    assert len(eda.correlation.columns) == 25
    assert eda.correlation.columns == [f"m{i}" for i in range(1, 26)]
