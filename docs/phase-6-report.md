# InsightFlow – Phase 6 Report (Deterministic Insights Engine)

**Date:** 2026-12-16  
**Status:** Phase 6 Closed & Accepted (Ready for Phase 7 Planning Upon Explicit Approval)  
**Scope:** Centralized Section 14 threshold configuration, 8 deterministic statistical insight rules, ID-like exclusion metadata, filter sensitivity, Spring Boot `Analysis`/`Insight` persistence and retrieval APIs, React `DatasetInsightsTab` UI integration with `InsightCard` and filter-context warnings, plus unit, H2, MySQL 8.4.9, frontend, and live 3-service E2E tests.

---

## 1. What Was Implemented

### Python Analytics Service (`analytics-service/`)
- **`app/insights_config.py`:** Centralized threshold configuration constants for missing data (`>5% WARNING`, `>30% CRITICAL`), duplicate rate (`>0% INFO`, `>5% WARNING`), IQR outlier severity (`>=5% WARNING`, else `INFO` per decision `D23`), skewness (`|skewness| > 1.0`), correlation (`>=0.4 moderate`, `>=0.7 strong`, `>=0.95 redundant`, minimum `30` non-null pairs, max `25` eligible numeric columns), time-series trend bounds (`[6, 60]` non-empty buckets across `day`/`month`/`year`, `>=10%` overall delta or `>=30%` spike), category dominance (`>50% INFO`, `>80% WARNING` of valid rows), and low variance (`uniqueCount == 1` or `CV < 1e-6`).
- **`app/schemas/insights.py` & `app/services/insights.py`:** Implements `generate_insights` with:
  - Whitelisted row filtering (`apply_filters`) before rule evaluation.
  - Strict ID-like column exclusion (`is_id_like`), reported cleanly in `excludedIdColumns` without emitting misleading ID warning cards.
  - Severity precedence (higher severity wins when multiple thresholds overlap) and JSON-safe scalar sanitization (zero `NaN`/`Infinity`).
  - Safe edge cases: `duplicateCount / totalRows * 100` for duplicate rows beyond the first occurrence; parsed numeric uniqueness via `parse_numeric_series().dropna()` for `NUMERIC` constant-column detection (so `1`, `1.0`, `1.00` collapse to 1 unique value and missing values are excluded); linear quartile IQR fences for small samples with `zScoreUnavailable: true` when valid observations `< 2`; `CV = std / abs(mean)` returning `None` when `mean == 0`; coarsest valid non-empty date granularity in `[6, 60]` with `percentChange: None` when `firstValue == 0`.
- **`app/routers/datasets.py`:** Added `POST /internal/v1/datasets/{dataset_id}/insights` protected by `X-Internal-Key`.

### Spring Boot Backend (`backend/`)
- **Repositories & DTOs:**
  - `AnalysisRepository.java`: Added deterministic `findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc`.
  - `InsightRepository.java`: Added `findByAnalysisIdOrderByIdAsc`.
  - Created `InternalInsightsResponse.java`, `InsightsRequest.java`, and `InsightsResponse.java` (returning typed `List<String> columns`, `Map<String, Object> evidence`, `List<FilterRuleDto> filters`, `List<String> excludedIdColumns`, and `Instant generatedAt`).
- **Services & Controller:**
  - `AnalyticsClient.java`: Added `generateInsights` calling `/internal/v1/datasets/{id}/insights`.
  - `DatasetTransactionHelper.java`: Added `recordInsightsAnalysis` saving a `COMPLETED` `INSIGHTS` `Analysis` (with explicit `finishedAt`) and child `Insight` rows (even when `0` insights are triggered) in one short transaction.
  - `DatasetService.java` & `DatasetController.java`: Added `POST /api/v1/datasets/{id}/insights` and `GET /api/v1/datasets/{id}/insights?version=N` enforcing `requireRecoveryReady()` (`503`), dataset ownership (`404`), ready state (`409`), version isolation, persisted `filters` deserialization, and `generatedAt = analysis.getFinishedAt()`.
- **No Flyway migration or dependency changes:** Reused `analyses` and `insights` tables from `V1__baseline.sql`.

### React Frontend (`frontend/`)
- **`src/api/datasetsApi.js`:** Added `generateDatasetInsights` and `getDatasetInsights`.
- **`src/features/datasets/DatasetInsightsTab.jsx` & `src/features/datasets/DatasetDetailPage.jsx`:**
  - Automatically fetches latest persisted insights on open or version switch.
  - Displays summary counts, `generatedAt` timestamp, excluded ID-like column metadata, severity filter pills (`ALL`, `CRITICAL`, `WARNING`, `INFO`), and `InsightCard` items.
  - Compares stored `filters` returned by `GET` against active workspace `FilterBar` filters and renders a warning banner with **"Restore Saved Filters"** and **"Re-run With Current Filters"** actions.
  - Clearly separates ungenerated runs (`generated === false`) from completed zero-finding runs (`generated === true && insights.length === 0`).

### Documentation Updates
- Updated `docs/DECISIONS.md` (`D23`), `docs/api-contracts.md`, and `docs/checklist.md`.
- Created `docs/phase-6-report.md` and `docs/walkthrough-phase-6.md`.

---

## 2. Verification & Test Results

- **Python (`analytics-service\.venv\Scripts\python.exe -m pytest -v`):**
  - **`28 passed, 1 warning in 2.17s`**, including 9 tests in `tests/test_insights.py` covering all 8 rules, zero-insight clean dataset, exact boundary checks (`5.0%` missing/outliers/duplicates, `50%/80%` category dominance, `0.4/0.7/0.95` correlation, `CV=null` on zero mean), parsed numeric uniqueness (`1, 1.0, 1.00` with missing excluded), ID column exclusion, small-sample outliers (`n=1,2,3`), empty/zero-start trends, and row filtering.
- **Backend H2 & Unit Tests (`backend\mvnw.cmd test`):**
  - **`28 tests run, 0 failures, 0 errors, 0 skipped` (`BUILD SUCCESS`)**, including 3 tests in `DatasetPhase6MockMvcTest.java` verifying typed `columns`/`evidence`, zero-insight `COMPLETED` persistence, latest-run retrieval + filter restoration + version isolation (`v0` vs `v1`), `404` cross-user isolation, `409` on `PROCESSING`, and `503` on incomplete recovery.
- **Live MySQL 8.4.9 Integration Test (`backend\mvnw.cmd test "-Dtest=LiveMySqlIT"`):**
  - **`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)**, verifying `POST /api/v1/datasets/{id}/insights`, `GET /api/v1/datasets/{id}/insights?version=1` with persisted filter rules, and cascading deletion of `insights` rows when deleting a `Dataset`.
- **Frontend (`frontend\`):**
  - `npm test -- --run`: **7 test files passed (`18 passed`)**, including 3 tests in `DatasetPhase6.test.jsx`.
  - `npm run lint`: Passed (`0` errors).
  - `npm run build`: Passed (`dist/` bundle built cleanly with Vite `v7.3.8`).
- **Live 3-Service End-to-End Flow (`uvicorn` port `8001` + Spring Boot `mysql` profile port `8080` + MySQL `8.4.9`):**
  - Registered user → uploaded real CSV (`order_id`, `category`, `revenue`, `status`) → confirmed ungenerated `GET` → generated `v0` insights (`MISSING_DATA`, `DUPLICATES`, `OUTLIERS`, `CATEGORY_DOMINANCE`, `SKEWNESS`, `LOW_VARIANCE`) → verified filtered `POST`/`GET` round-trip → cleaned to `v1` (`remove_duplicates` + `fill_missing_numeric`) → verified `v1` resolved duplicate & missing rules and listed `order_id` in `excludedIdColumns` while preserving `v0` history → verified `DELETE` cleanup (`204` then `404`).

---

## 3. Known Limitations / Next Phase Readiness
- Phase 6 scope strictly excludes the global `/dashboard/summary` page (Phase 7) and PDF/CSV summary exports (Phase 8).
- Insight suggestions remain purely advisory and read-only (`v0` and `v1+` files are never auto-modified).
- Phase 6 is closed and verified; the workspace is ready for **Phase 7 – Dashboard Integration** planning upon explicit user approval.
