# InsightFlow – Phase 5 Report (Analytics Engine & MVP Checkpoint 2)

**Date:** 2026-12-16  
**Status:** Phase 5 Implemented & Verified (Awaiting Review & Phase 6 Approval)  
**Scope:** Data cleaning with immutable versioning, active-version switching, EDA statistics/distributions/correlations, whitelisted filtering, interactive custom charts + PNG export, cross-process lease recovery, and live 3-service verification.

---

## 1. What Was Implemented

### Python Analytics Service (`analytics-service/`)
- **Cross-Process Lease & Path Safety:**
  - `app/utils/file_lock.py`: Exclusive byte-range `ExclusiveFileLock` using `msvcrt.locking` on Windows and `fcntl.lockf` elsewhere on existing `running.lock` and bounded `promote.lock` files (never recreating missing locks/workspaces).
  - `app/utils/path_resolver.py`: Enforces `^v(0|[1-9]\d*)\.csv$` stored-filename validation, UUID validation, symlink checks, storage-root containment, and `.ops/{operation_id}` staging paths.
  - `app/routers/health.py` & `app/config.py`: Emits process-scoped `instanceId` and bounds (`max_filters=20`, `max_scatter_points=2000`, `max_line_points=500`, `max_correlation_columns=25`, `default_clean_budget_seconds=27`).
- **Cleaning & Datetime Handling:**
  - `app/services/datetime_utils.py`: Enforces `AUTO_STRICT` vs explicit `DMY`/`MDY` conversion rules, rejecting ambiguous numeric dates like `03/04/2025` with `400 AMBIGUOUS_DATE_FORMAT`.
  - `app/services/cleaning.py`: Supports ordered pipeline execution of `remove_duplicates`, `trim_whitespace`, `drop_rows_missing_threshold` (`>= thresholdPercent`), `drop_columns_missing_threshold`, `fill_missing_numeric` (`mean`/`median`/`constant`), `fill_missing_categorical` (`mode` with alphabetical tie-break / `constant`), and `convert_column_type` (`NUMERIC`/`DATETIME`/`BOOLEAN`/`CATEGORICAL`/`TEXT`), plus no-op rejection (`NO_CLEANING_CHANGES`), staging pre-validation (`parse_and_validate_csv` + `profile_dataset`), and atomic non-overwriting `os.link()` promotion.
- **Filtering, EDA, Correlations & Charts:**
  - `app/services/filtering.py`: Safe boolean-mask filtering across all 8 whitelisted operators (`equals`, `not_equals`, `greater`, `less`, `between`, `in_list`, `contains`, `date_range`) without `eval`/`query`.
  - `app/services/statistics.py` & `app/services/correlation.py`: Real `ddof=1` sample standard deviation, linear quartiles (`Q1`/`Q2`/`Q3`), IQR fences and extreme outlier samples, Fisher-Pearson skewness, histograms/category frequencies, Pearson correlations, and pure-pandas rank-based Spearman correlations (`df.rank(method="average").corr(method="pearson")`), capped deterministically to the first 25 eligible non-ID numeric columns.
  - `app/services/charts.py`: Real `bar`, `line` (auto-bucketed `<= 500` dates/numeric bins), `histogram`, `scatter` (`<= 2,000` deterministically sampled points), `pie`/`donut`, and `box` summary series.

### Spring Boot Backend (`backend/`)
- **Storage & Recovery:**
  - `StorageService.java`: Single-creation `.ops/{operationId}/` workspaces (`running.lock`, `promote.lock`, `meta.properties`), lock-fenced `revokeOperationTombstone` retaining `running.lock` through revocation and failing closed on `promote.lock` contention, tombstone GC after Python restart (`instanceId` change) or drain horizon, and orphan version reconciliation preserving all `READY` files.
  - `StorageRecoveryService.java`: Extended startup recovery handling stale `PROCESSING` and contended `FAILED` `DatasetVersion` rows cleanly with `JOIN FETCH` queries.
- **Concurrency-Safe Versioning & APIs:**
  - `DatasetVersionRepository.java`, `DatasetTransactionHelper.java`, `DatasetService.java`, `DatasetController.java`, `AnalyticsClient.java`, and DTOs (`CleanDatasetRequest`, `SwitchVersionRequest`, `EdaRequest`, `ChartRequest`, `DatasetVersionSummaryDto`, internal client DTOs): Short-transaction version reservation with `PESSIMISTIC_WRITE`, targeted `uq_dataset_version` `409` mapping (without masking unrelated integrity errors), `FAILED` retirement on uncertain timeout (`ANALYTICS_TIMEOUT`), active-version switching (`PATCH /api/v1/datasets/{id}/active-version`), and `CLEANING`/`EDA`/`CHART` persistence in `analyses`.
  - **No Flyway schema change needed:** Reused existing `V1__baseline.sql` tables (`dataset_versions`, `dataset_columns`, `analyses`).

### React Frontend (`frontend/`)
- Updated `src/api/datasetsApi.js` and `src/features/datasets/DatasetDetailPage.jsx` with a live version switcher (`v0 (Original)` vs `v1+`).
- Built `src/features/datasets/DatasetCleaningTab.jsx` (ordered operation builder + before/after summary + column changes) and `src/features/datasets/DatasetEdaTab.jsx` (connected `FilterBar`, summary tables, distributions, Pearson/Spearman heatmap, interactive Recharts custom chart builder, and `ChartCard` PNG export).

---

## 2. Verification & Test Results

- **Python (`analytics-service` `.venv\Scripts\python.exe -m pytest -v`):**
  - `19 passed in 2.85s` across `test_cleaning.py`, `test_filtering_and_charts.py`, `test_statistics_and_correlation.py`, `test_internal_phase5_api.py`, `test_health.py`, and `test_parsing_and_profile.py` (including whitespace trimming preserving missing values).
- **Backend H2 + Cross-Process Windows Lock Suite (`backend\mvnw.cmd test`):**
  - `25 tests run, 0 failures, 0 errors, 0 skipped` (`BUILD SUCCESS`), including:
    - `CrossProcessFileLockTest`: Verified bidirectional contention and release between Java `FileChannel.tryLock(0, 1, false)` and Python `msvcrt.locking` on Windows NTFS.
    - `StorageRecoveryServicePhase5Test`: Verified active `running.lock` protection across restarts, fail-closed `promote.lock` contention, `FAILED` tombstone cleanup on subsequent unlocked recovery, `READY` file preservation, and fail-closed readiness on storage scan / `.ops` listing failures (`isReady() == false`, failed startup, preserved `PROCESSING` state and files).
    - `DatasetPhase5MockMvcTest`: Verified cleaning `v1` creation, `v0` SHA-256 immutability, version switching, `EDA`/`CHART` analysis history, timeout version retirement (`v1 -> FAILED`, next `v2`), `409 DATASET_PROCESSING`, `404` ownership checks, targeted `uq_dataset_version` exception mapping, and HTTP `503 SERVICE_INITIALIZING` across all protected dataset endpoints during incomplete recovery.
- **Live MySQL 8.4.9 Integration (`backend\mvnw.cmd test "-Dtest=LiveMySqlIT"`):**
  - `1 test run, 0 failures, 0 errors` (`BUILD SUCCESS`) — Flyway `V1__baseline.sql` validated against MySQL `8.4.9`, exercising real CSV upload, clean (`v1`), `EDA`/`CHART` analysis records, active-version switch (`v0`), and full cascade deletion.
- **Frontend (`frontend/`):**
  - Vitest (`npm test -- --run`): `6 test files passed, 15 tests passed`.
  - ESLint (`npm run lint`): exited `0` (zero errors).
  - Vite build (`npm run build`): `dist/` built cleanly (`745 modules transformed`).
- **Live 3-Service End-to-End Check (`Python :8001` + `Spring Boot :8080` + `MySQL 8.4.9`):**
  - Registered user, uploaded real 4-row CSV (`v0`), applied ordered cleaning (`trim_whitespace` + `remove_duplicates` + `fill_missing_numeric` median -> `v1`, `4 -> 3` rows), switched `v0 <-> v1` cleanly, executed filtered vs unfiltered `EDA` (`filteredRowCount: 3 -> 1`), generated live `bar` aggregation chart (`East: 3000`, `South: 2000`, `North: 1000`), and deleted test dataset (`204 No Content`).

---

## 3. Known Limitations & Next Gate
- Single-backend-instance MVP model remains documented in `StorageRecoveryService.java`; multi-instance backend scaling would require database heartbeat leases in a future iteration.
- Ready for review and **`Approved, start Phase 6`** (Deterministic Insights Engine).
