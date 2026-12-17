import uuid
from pathlib import Path

import pandas as pd
from fastapi.testclient import TestClient

from app import insights_config as cfg
from app.main import create_app
from app.schemas.filters import FilterRuleSchema
from app.schemas.insights import InternalInsightsRequest
from app.services.insights import generate_insights

DEFAULT_INTERNAL_KEY = "change-me-local-internal-key-min-32-chars"


def _write_csv(tmp_path: Path, csv_text: str) -> tuple[str, Path]:
    dataset_id = str(uuid.uuid4())
    path = tmp_path / "v0.csv"
    path.write_text(csv_text, encoding="utf-8")
    return dataset_id, path


def test_missing_data_boundaries_and_critical_precedence(tmp_path: Path) -> None:
    # 20 rows:
    # ok_col: 1/20 = 5.0% missing -> <= 5.0 -> NO insight
    # warn_col: 2/20 = 10.0% missing -> > 5.0 -> WARNING
    # crit_col: 7/20 = 35.0% missing -> > 30.0 -> CRITICAL only (supersedes WARNING)
    lines = ["ok_col,warn_col,crit_col"]
    for i in range(20):
        ok_val = "" if i == 0 else str((i % 4) + 1)
        warn_val = "" if i < 2 else str((i % 4) + 10)
        crit_val = "" if i < 7 else str((i % 4) + 20)
        lines.append(f"{ok_val},{warn_val},{crit_val}")

    ds_id, path = _write_csv(tmp_path, "\n".join(lines) + "\n")
    res = generate_insights(
        ds_id,
        InternalInsightsRequest(user_id=1, dataset_version=0),
        path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )

    missing_insights = [ins for ins in res.insights if ins.type == "MISSING_DATA"]
    assert [ins.columns[0] for ins in missing_insights] == ["crit_col", "warn_col"]
    assert missing_insights[0].severity == "CRITICAL"
    assert missing_insights[0].evidence["missingPercent"] == 35.0
    assert missing_insights[1].severity == "WARNING"
    assert missing_insights[1].evidence["missingPercent"] == 10.0


def test_duplicates_percentage_and_thresholds(tmp_path: Path) -> None:
    # Case 1: 4 rows, 1 extra duplicate beyond first -> 25.0% -> WARNING
    ds1, p1 = _write_csv(tmp_path, "cat,v\nA,1\nA,1\nB,2\nC,3\n")
    r1 = generate_insights(ds1, InternalInsightsRequest(user_id=1, dataset_version=0), p1, max_file_size_mb=25, max_rows=100000, max_columns=100)
    dup1 = next(ins for ins in r1.insights if ins.type == "DUPLICATES")
    assert dup1.severity == "WARNING"
    assert dup1.evidence == {"duplicateCount": 1, "totalRows": 4, "duplicatePercent": 25.0}

    # Case 2: 25 rows, 1 extra duplicate -> 4.0% (<= 5.0%) -> INFO
    lines = ["cat,v"] + [f"G{i % 5},{i}" for i in range(24)] + ["G0,0"]
    ds2, p2 = _write_csv(tmp_path, "\n".join(lines) + "\n")
    r2 = generate_insights(ds2, InternalInsightsRequest(user_id=1, dataset_version=0), p2, max_file_size_mb=25, max_rows=100000, max_columns=100)
    dup2 = next(ins for ins in r2.insights if ins.type == "DUPLICATES")
    assert dup2.severity == "INFO"
    assert dup2.evidence["duplicatePercent"] == 4.0


def test_outliers_boundary_5pct_small_samples_and_zscore(tmp_path: Path) -> None:
    # Spread 19 non-outlier values evenly over [10..15] so IQR > 0, plus 1 spike (1000) -> exactly 1/20 = 5.0% -> WARNING
    base19 = [str(10 + (i % 6)) for i in range(19)]
    rows = ["val"] + base19 + ["1000"]
    ds1, p1 = _write_csv(tmp_path, "\n".join(rows) + "\n")
    r1 = generate_insights(ds1, InternalInsightsRequest(user_id=1, dataset_version=0), p1, max_file_size_mb=25, max_rows=100000, max_columns=100)
    out1 = next(ins for ins in r1.insights if ins.type == "OUTLIERS")
    assert out1.severity == "WARNING"
    assert out1.evidence["outlierPercent"] == 5.0
    assert out1.evidence["zscoreOutlierCount"] >= 1
    assert len(out1.evidence["extremeSamples"]) <= cfg.MAX_EXTREME_SAMPLES

    # 21 values with 1 spike = 4.76% (< 5.0% -> INFO)
    base20 = [str(10 + (i % 6)) for i in range(20)]
    rows2 = ["val"] + base20 + ["1000"]
    ds2, p2 = _write_csv(tmp_path, "\n".join(rows2) + "\n")
    r2 = generate_insights(ds2, InternalInsightsRequest(user_id=1, dataset_version=0), p2, max_file_size_mb=25, max_rows=100000, max_columns=100)
    out2 = next(ins for ins in r2.insights if ins.type == "OUTLIERS")
    assert out2.severity == "INFO"
    assert out2.evidence["outlierPercent"] == 4.76

    # Small samples n=1, 2, 3 -> runs safely without arbitrary n>=4 crash or NaN/Inf
    for small_csv in ("val\n10\n", "val\n10\n20\n", "val\n10\n20\n1000\n"):
        ds_s, p_s = _write_csv(tmp_path, small_csv)
        rs = generate_insights(ds_s, InternalInsightsRequest(user_id=1, dataset_version=0), p_s, max_file_size_mb=25, max_rows=100000, max_columns=100)
        assert isinstance(rs.insights, list)


def test_skewness_category_dominance_and_low_variance_zero_mean(tmp_path: Path) -> None:
    # - zero_mean_var: mean = 0 (-5, 5, -5, 5) -> CV must be None (no near-zero-CV insight!)
    # - const_zero: constant 0 -> WARNING LOW_VARIANCE
    # - tiny_cv: mean=1000000000, vals 1e9 and 1e9+0.001 -> INFO near-zero CV
    # - dom_warn: 5/6 A (>80% valid, with 1 missing excluded from denominator!) -> WARNING CATEGORY_DOMINANCE
    # - skew_col: 1,1,1,1,1,500 -> skewness > 1 -> INFO SKEWNESS
    csv_text = (
        "zero_mean_var,const_zero,tiny_cv,dom_warn,skew_col\n"
        "-5,0,1000000000,A,1\n"
        "5,0,1000000000.001,A,1\n"
        "-5,0,1000000000,A,1\n"
        "5,0,1000000000.001,A,1\n"
        "-5,0,1000000000,A,1\n"
        "5,0,1000000000.001,B,500\n"
        ",,,,\n"
    )
    ds, path = _write_csv(tmp_path, csv_text)
    res = generate_insights(ds, InternalInsightsRequest(user_id=1, dataset_version=0), path, max_file_size_mb=25, max_rows=100000, max_columns=100)

    lv_insights = [ins for ins in res.insights if ins.type == "LOW_VARIANCE"]
    assert all("zero_mean_var" not in ins.columns for ins in lv_insights)
    const_ins = next(ins for ins in lv_insights if ins.columns == ["const_zero"])
    assert const_ins.severity == "WARNING"
    assert const_ins.evidence["coefficientOfVariation"] is None

    tiny_ins = next(ins for ins in lv_insights if ins.columns == ["tiny_cv"])
    assert tiny_ins.severity == "INFO"

    dom_ins = next(ins for ins in res.insights if ins.type == "CATEGORY_DOMINANCE")
    assert dom_ins.severity == "WARNING"
    assert dom_ins.evidence["totalValid"] == 6  # missing row excluded from denominator
    assert dom_ins.evidence["sharePercent"] == 83.33

    skew_ins = next(ins for ins in res.insights if ins.type == "SKEWNESS" and ins.columns == ["skew_col"])
    assert skew_ins.severity == "INFO"
    assert skew_ins.evidence["skewness"] > cfg.SKEWNESS_ABS_THRESHOLD


def test_correlation_min_pairs_redundancy_and_causation_note(tmp_path: Path) -> None:
    # 35 rows: x and y_redundant have r=1.0 (>= 0.95 -> WARNING); x and y_mod correlated ~0.55; small_pair has only 10 valid pairs (<30 -> skipped)
    lines = ["x,y_redundant,z_small"]
    for i in range(35):
        z_val = str(i * 3) if i < 10 else ""
        lines.append(f"{i % 10},{(i % 10) * 2},{z_val}")
    ds, path = _write_csv(tmp_path, "\n".join(lines) + "\n")
    res = generate_insights(ds, InternalInsightsRequest(user_id=1, dataset_version=0), path, max_file_size_mb=25, max_rows=100000, max_columns=100)

    corr_insights = [ins for ins in res.insights if ins.type == "CORRELATION"]
    assert len(corr_insights) == 1
    c = corr_insights[0]
    assert c.severity == "WARNING"
    assert c.columns == ["x", "y_redundant"]
    assert c.evidence["validPairs"] == 35
    assert "causation" in c.description.lower()


def test_trend_missing_dates_empty_periods_zero_start_and_60_bucket_limit(tmp_path: Path) -> None:
    # Case A: Monthly upward trend across 8 non-empty months (skips missing month cleanly), first period value = 0 -> percentChange is None
    lines = ["dt,sales"]
    months = ["2025-01-05", "2025-02-05", "2025-04-05", "2025-05-05", "2025-06-05", "2025-07-05", "2025-08-05", "2025-09-05"]
    # Wait: distinct days = 8 <= 60 so day granularity fits 6..60 cleanly with exact values 0, 10, 20...
    # Also include 1 invalid/missing date row & 1 missing sales row -> excluded deterministically
    for idx, d in enumerate(months):
        lines.append(f"{d},{idx * 10}")
    lines.append(",999")
    lines.append("2025-10-05,")
    ds, path = _write_csv(tmp_path, "\n".join(lines) + "\n")
    res = generate_insights(ds, InternalInsightsRequest(user_id=1, dataset_version=0), path, max_file_size_mb=25, max_rows=100000, max_columns=100)

    trend_ins = next(ins for ins in res.insights if ins.type == "TREND")
    assert trend_ins.evidence["validRowsUsed"] == 8
    assert trend_ins.evidence["percentChange"] is None  # firstValue == 0 guarded
    assert trend_ins.evidence["direction"] == "upward"
    assert trend_ins.evidence["rSquared"] == 1.0

    # Case B: 70 distinct days spanning only 3 months (>60 days AND <6 months AND 1 year <6) -> no granularity produces 6..60 -> skipped cleanly
    dates_70 = pd.date_range("2025-01-01", periods=70, freq="D")
    rows_b = ["dt,sales"] + [f"{d.strftime('%Y-%m-%d')},{i * 5}" for i, d in enumerate(dates_70)]
    ds_b, p_b = _write_csv(tmp_path, "\n".join(rows_b) + "\n")
    res_b = generate_insights(ds_b, InternalInsightsRequest(user_id=1, dataset_version=0), p_b, max_file_size_mb=25, max_rows=100000, max_columns=100)
    assert not any(ins.type == "TREND" for ins in res_b.insights)


def test_id_like_exclusion_no_insight_case_and_filter_sensitivity(tmp_path: Path) -> None:
    # 12 rows:
    # row_id: 1..12 -> >95% unique (n>=10) -> is_id_like -> excluded completely (never emits insight card!)
    # val: [10, 12, 11, 13, 12, 11, 10, 12, 11, 13, 12, 11] -> clean, zero missing, zero dup, no outliers, low skew
    # grp: A, B, C repeated evenly (33.3% each <= 50%)
    rows = ["row_id,val,grp"]
    vals = [10, 12, 11, 13, 12, 11, 10, 12, 11, 13, 12, 11]
    grps = ["A", "B", "C"] * 4
    for i in range(12):
        rows.append(f"{i + 1},{vals[i]},{grps[i]}")
    ds, path = _write_csv(tmp_path, "\n".join(rows) + "\n")

    res = generate_insights(
        ds,
        InternalInsightsRequest(user_id=1, dataset_version=0),
        path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert res.excludedIdColumns == ["row_id"]
    # Clean fixture must yield 0 insights (no ID-column card generated)
    assert res.insights == []

    # Filter sensitivity: filtering to grp=A creates single-unique constant grp -> triggers insight!
    res_filtered = generate_insights(
        ds,
        InternalInsightsRequest(
            user_id=1,
            dataset_version=0,
            filters=[FilterRuleSchema(column="grp", operator="equals", value="A")],
        ),
        path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )
    assert res_filtered.filteredRowCount == 4
    assert any(ins.type == "LOW_VARIANCE" and ins.columns == ["grp"] for ins in res_filtered.insights)


def test_internal_insights_http_endpoint(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setenv("INTERNAL_API_KEY", DEFAULT_INTERNAL_KEY)
    monkeypatch.setenv("STORAGE_ROOT", str(tmp_path))
    client = TestClient(create_app())

    dataset_id = str(uuid.uuid4())
    ds_dir = tmp_path / "uploads" / "1" / dataset_id
    ds_dir.mkdir(parents=True, exist_ok=True)
    (ds_dir / "v0.csv").write_text("region,amount\nNorth,10\nNorth,10\nNorth,\n", encoding="utf-8")

    res = client.post(
        f"/internal/v1/datasets/{dataset_id}/insights",
        headers={"X-Internal-Key": DEFAULT_INTERNAL_KEY},
        json={"user_id": 1, "dataset_version": 0, "stored_name": "v0.csv", "filters": []},
    )
    assert res.status_code == 200
    body = res.json()
    assert len(body["insights"]) >= 1


def test_numeric_constant_column_uses_parsed_uniqueness_and_excludes_missing(tmp_path: Path) -> None:
    # - num_const: "1", "1.0", "1.00" -> 1 parsed numeric unique value -> LOW_VARIANCE WARNING (not INFO near-zero CV)
    # - num_const_missing: "2", "", "2.0", "NA" -> 2 valid rows, 1 unique numeric value (missing excluded) -> LOW_VARIANCE WARNING
    # - num_varying: 10, 20, 30, 40 -> no constant-column warning
    # - cat_distinct: A, B, C, D -> distinct textual values -> no constant-column warning
    csv_text = (
        "num_const,num_const_missing,num_varying,cat_distinct\n"
        "1,2,10,A\n"
        "1.0,,20,B\n"
        "1.00,2.0,30,C\n"
        "1.0,NA,40,D\n"
    )
    ds_id, path = _write_csv(tmp_path, csv_text)
    res = generate_insights(
        ds_id,
        InternalInsightsRequest(user_id=1, dataset_version=0),
        path,
        max_file_size_mb=25,
        max_rows=100000,
        max_columns=100,
    )

    lv_insights = [ins for ins in res.insights if ins.type == "LOW_VARIANCE"]

    const_num = next(ins for ins in lv_insights if ins.columns == ["num_const"])
    assert const_num.severity == "WARNING"
    assert const_num.evidence["uniqueCount"] == 1
    assert const_num.evidence["validCount"] == 4
    assert const_num.evidence["stdDev"] == 0.0
    assert const_num.evidence["coefficientOfVariation"] is None

    const_missing = next(ins for ins in lv_insights if ins.columns == ["num_const_missing"])
    assert const_missing.severity == "WARNING"
    assert const_missing.evidence["uniqueCount"] == 1
    assert const_missing.evidence["validCount"] == 2
    assert const_missing.evidence["stdDev"] == 0.0

    assert all("num_varying" not in ins.columns for ins in lv_insights)
    assert all("cat_distinct" not in ins.columns for ins in lv_insights)

