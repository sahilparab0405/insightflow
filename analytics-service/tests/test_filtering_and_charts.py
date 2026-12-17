import uuid
from pathlib import Path

import pandas as pd
import pytest
from fastapi import HTTPException

from app.schemas.charts import InternalChartRequest
from app.schemas.filters import FilterRuleSchema
from app.services.charts import build_chart_data
from app.services.filtering import apply_filters


def test_all_eight_filter_operators() -> None:
    df = pd.DataFrame(
        {
            "category": ["North", "South", "East", "North America", ""],
            "amount": ["10", "50", "1,200", "30", "NA"],
            "order_date": ["2025-01-10", "2025-03-15", "2025-06-20", "2025-02-01", "2025-04-01"],
        }
    )

    assert len(apply_filters(df, [FilterRuleSchema(column="category", operator="equals", value="north")])) == 1
    assert len(apply_filters(df, [FilterRuleSchema(column="category", operator="not_equals", value="north")])) == 4
    assert len(apply_filters(df, [FilterRuleSchema(column="amount", operator="greater", value="40")])) == 2
    assert len(apply_filters(df, [FilterRuleSchema(column="amount", operator="less", value="40")])) == 2
    assert len(apply_filters(df, [FilterRuleSchema(column="amount", operator="between", value="20,60")])) == 2
    assert len(apply_filters(df, [FilterRuleSchema(column="category", operator="in_list", value="North,East")])) == 2
    assert len(apply_filters(df, [FilterRuleSchema(column="category", operator="contains", value="north")])) == 2
    assert len(apply_filters(df, [FilterRuleSchema(column="order_date", operator="date_range", value="2025-02-01,2025-04-30")])) == 3

    with pytest.raises(HTTPException):
        apply_filters(df, [FilterRuleSchema(column="missing_col", operator="equals", value="x")])


def test_charts_scatter_cap_line_bucketing_and_aggregations(tmp_path: Path) -> None:
    dataset_id = str(uuid.uuid4())
    csv_path = tmp_path / "v0.csv"
    lines = ["day,x,y,grp"]
    # 2,400 rows across 700 distinct days -> tests scatter cap (<=2000) and line date bucketing (<=500)
    base_dates = pd.date_range("2022-01-01", periods=700, freq="D")
    for i in range(2400):
        d = base_dates[i % 700].strftime("%Y-%m-%d")
        grp = f"G{i % 10}"
        lines.append(f"{d},{i},{i * 2},{grp}")
    csv_path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    scatter = build_chart_data(
        dataset_id,
        InternalChartRequest(
            user_id=1,
            dataset_version=0,
            chart_type="scatter",
            x_column="x",
            y_column="y",
        ),
        csv_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert scatter.sampled is True
    assert scatter.totalMatchingPoints == 2400
    assert scatter.returnedPoints == 2000
    assert len(scatter.data) == 2000

    line = build_chart_data(
        dataset_id,
        InternalChartRequest(
            user_id=1,
            dataset_version=0,
            chart_type="line",
            x_column="day",
            y_column="y",
            aggregation="mean",
        ),
        csv_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert line.originalDistinctPoints == 700
    assert line.bucketGranularity in ("week", "month")
    assert line.returnedPoints <= 500
    assert len(line.data) == line.returnedPoints

    pie = build_chart_data(
        dataset_id,
        InternalChartRequest(
            user_id=1,
            dataset_version=0,
            chart_type="pie",
            x_column="grp",
            y_column="y",
            aggregation="sum",
        ),
        csv_path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    # 10 groups capped at 8 + Other = 9 slices
    assert len(pie.data) == 9
    assert pie.data[-1]["label"] == "Other"
