import math

import numpy as np
import pandas as pd

from app.utils.csv_safety import sanitize_csv_cell


def test_native_numbers_bools_and_missing_values() -> None:
    assert sanitize_csv_cell(-42) == "-42"
    assert sanitize_csv_cell(-3.14) == "-3.14"
    assert sanitize_csv_cell(0) == "0"
    assert sanitize_csv_cell(np.int64(-99)) == "-99"
    assert sanitize_csv_cell(np.float64(-2.25)) == "-2.25"
    assert sanitize_csv_cell(True) == "True"
    assert sanitize_csv_cell(False) == "False"
    assert sanitize_csv_cell(None) == ""
    assert sanitize_csv_cell(pd.NA) == ""
    assert sanitize_csv_cell(float("nan")) == ""
    assert sanitize_csv_cell(float("inf")) == ""
    assert sanitize_csv_cell(float("-inf")) == ""


def test_valid_finite_negative_numeric_strings_preserved() -> None:
    for raw in ("-42", "-3.14159", "-.5", "-1e5", "-1.5E-3", "-1e308", "-0.0"):
        assert math.isfinite(float(raw))
        assert sanitize_csv_cell(raw) == raw


def test_overflowing_negative_exponent_strings_are_quoted() -> None:
    assert sanitize_csv_cell("-1e999") == "'-1e999"
    assert sanitize_csv_cell("-1e309") == "'-1e309"


def test_formula_injection_payloads_are_neutralized() -> None:
    payloads = [
        "=1+1",
        "+1+1",
        "@SUM(1,1)",
        "-1+1",
        "-2*3",
        "-A1",
        "--5",
        "-cmd|' /C calc'!A0",
        " =1+1",
        "\t=1+1",
        "\r-1+1",
        "\n+cmd",
    ]
    for payload in payloads:
        assert sanitize_csv_cell(payload) == "'" + payload


def test_safe_non_numeric_strings_unchanged() -> None:
    assert sanitize_csv_cell("user@example.com") == "user@example.com"
    assert sanitize_csv_cell("Item - A") == "Item - A"
    assert sanitize_csv_cell("5 + 3 = 8") == "5 + 3 = 8"
    assert sanitize_csv_cell("") == ""
